package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.background.AiBackgroundService
import com.example.core.logparser.LogParser
import com.example.core.security.VaultManager
import com.example.data.remote.gemini.GeminiApiClient
import com.example.data.remote.gemini.GeminiRequestOptions
import com.example.data.remote.gemini.GeminiToolDelegate
import com.example.data.remote.gemini.QuotaExceededException
import com.example.data.remote.github.GitHubApiClient
import com.example.data.remote.spawndroid.SpawndroidApiClient
import com.example.data.workspace.WorkspaceManager
import com.example.model.AiPatchProposal
import com.example.model.ChatMessage
import com.example.model.ConnectionStatus
import com.example.model.DEFAULT_DROIDFORGE_SYSTEM_PROMPT
import com.example.model.FunctionCallChip
import com.example.model.GeminiApiKeyEntry
import com.example.model.GitHubRepoSummary
import com.example.model.GitPushConflictStrategy
import com.example.model.GitPushMode
import com.example.model.GitPushProgress
import com.example.model.IdeTab
import kotlinx.coroutines.CancellationException
import com.example.model.IdeUiState
import com.example.model.LogFilter
import com.example.model.LogLevel
import com.example.model.LogLine
import com.example.model.PatchStatus
import com.example.model.PipelineState
import com.example.model.ProjectConfig
import com.example.model.RunMode
import com.example.model.VaultKeysState
import com.example.model.defaultFreeFriendlyGeminiModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

class IdeViewModel(application: Application) : AndroidViewModel(application) {

    private val workspace = WorkspaceManager(application)
    private val vault = VaultManager(application)
    private val githubClient = GitHubApiClient()
    private val geminiClient = GeminiApiClient()
    private val spawndroidClient = SpawndroidApiClient()

    private val _uiState = MutableStateFlow(IdeUiState())
    val uiState: StateFlow<IdeUiState> = _uiState.asStateFlow()

    private var pipelineJob: Job? = null
    private var aiJob: Job? = null
    private var activeAiLiveProgressId: String? = null
    private var activeRunId: Long? = null
    private var activeCloudSessionId: String? = null
    private var lastRemoteVersionJson: String? = null

    init {
        val savedGeminiKeys = vault.getGeminiKeys()
        val existingProjects = workspace.loadProjects()
        val lastActiveId = workspace.getLastActiveProjectId()
        val restoredProject = lastActiveId?.let { id ->
            existingProjects.firstOrNull { it.id == id }
        }
        val activeKeyId = restoredProject?.preferredGeminiKeyId?.let { prefId ->
            savedGeminiKeys.firstOrNull { it.id == prefId }?.id
        } ?: vault.getActiveGeminiKeyId()
        val activeKeyEntry = savedGeminiKeys.firstOrNull { it.id == activeKeyId }
        val activeKeyValue = activeKeyEntry?.apiKey ?: vault.getGeminiApiKey()
        if (restoredProject?.preferredGeminiKeyId != null && activeKeyEntry != null) {
            vault.saveGeminiKeys(savedGeminiKeys, activeKeyEntry.id)
        }
        val keys = VaultKeysState(
            geminiKey = activeKeyValue,
            geminiKeys = savedGeminiKeys,
            activeGeminiKeyId = activeKeyId,
            autoRotateGeminiKeys = vault.isAutoRotateGeminiKeys(),
            githubToken = vault.getGithubToken(),
            spawndroidKey = vault.getSpawndroidApiKey()
        )
        val shouldBootstrapDefaults = !workspace.hasInitializedDefaultProjects()

        _uiState.update {
            it.copy(
                projects = existingProjects,
                activeProjectId = restoredProject?.id.orEmpty(),
                activeProjectName = restoredProject?.name.orEmpty(),
                selectedGeminiModel = restoredProject?.preferredAiModel ?: it.selectedGeminiModel,
                vaultKeys = keys,
                showWelcomeScreen = restoredProject == null,
                isBootstrappingProjects = shouldBootstrapDefaults,
                chatMessages = listOf(
                    ChatMessage(
                        id = "welcome_msg",
                        isUser = false,
                        text = "Chào bạn! Tôi là trợ lý Gemini tích hợp trong DroidForge. Tôi có thể đọc cây thư mục, sửa code Kotlin/C++ NDK, tạo file mới và kích hoạt build GitHub Actions cho bạn."
                    )
                )
            )
        }
        if (restoredProject != null) {
            workspace.syncVersionJson(restoredProject.id)
            refreshProjectWorkspace(restoredProject.id, openDefaultFile = true)
        }
        bootstrapDefaultProjectsAndMeta()
        if (activeKeyValue.isNotBlank()) {
            refreshAvailableGeminiModels()
        }
    }

    private fun bootstrapDefaultProjectsAndMeta() {
        viewModelScope.launch {
            val (hasAsset, fileCount, projectsList) = withContext(Dispatchers.IO) {
                val present = workspace.hasBundledSelfSource()
                val count = if (present) workspace.countBundledSelfSourceFiles() else 0
                workspace.ensureDefaultProjects()
                val freshList = workspace.loadProjects()
                Triple(present, count, freshList)
            }
            val savedLastId = workspace.getLastActiveProjectId()
            val shouldRestoreFromDisk = _uiState.value.activeProjectId.isBlank() &&
                !savedLastId.isNullOrBlank() &&
                projectsList.any { it.id == savedLastId }
            val restoredAfterBootstrap = if (shouldRestoreFromDisk) {
                projectsList.firstOrNull { it.id == savedLastId }
            } else null

            _uiState.update { current ->
                val activeId = restoredAfterBootstrap?.id ?: current.activeProjectId
                val activeStillExists = activeId.isNotBlank() && projectsList.any { it.id == activeId }
                val keepCurrentOpen = !current.showWelcomeScreen && current.activeProjectId.isNotBlank()
                current.copy(
                    projects = projectsList,
                    activeProjectId = activeId,
                    activeProjectName = restoredAfterBootstrap?.name ?: current.activeProjectName,
                    selectedGeminiModel = restoredAfterBootstrap?.preferredAiModel ?: current.selectedGeminiModel,
                    hasBundledSelfSource = hasAsset,
                    selfSourceFileCount = fileCount,
                    isBootstrappingProjects = false,
                    showWelcomeScreen = when {
                        restoredAfterBootstrap != null -> false
                        keepCurrentOpen && activeStillExists -> false
                        !activeStillExists -> true
                        else -> current.showWelcomeScreen
                    }
                )
            }
            if (restoredAfterBootstrap != null) {
                applyProjectAiPreferences(restoredAfterBootstrap)
                refreshProjectWorkspace(restoredAfterBootstrap.id, openDefaultFile = true)
            }
        }
    }

    fun selectTab(tab: IdeTab) {
        _uiState.update { it.copy(currentTab = tab) }
    }

    fun clearStatusBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    private fun refreshProjectWorkspace(projectId: String, openDefaultFile: Boolean = false) {
        val nodes = workspace.listFileNodes(projectId, _uiState.value.fileSearchQuery)
        val snapshots = workspace.listSnapshots(projectId)
        _uiState.update { it.copy(fileTree = nodes, snapshots = snapshots) }
        if (openDefaultFile) {
            val defaultFile = nodes.firstOrNull { it.relativePath.endsWith("MainActivity.kt") }
                ?: nodes.firstOrNull { !it.isDirectory && !it.isBinary }
            if (defaultFile != null) {
                openFile(defaultFile.relativePath)
            }
        }
    }

    fun setFileSearchQuery(query: String) {
        val projectId = _uiState.value.activeProjectId
        val nodes = workspace.listFileNodes(projectId, query)
        _uiState.update { it.copy(fileSearchQuery = query, fileTree = nodes) }
    }

    fun openFile(relativePath: String) {
        val state = _uiState.value
        if (state.hasUnsavedChanges && state.activeFilePath != null && !state.isBinaryFile) {
            workspace.writeTextFile(state.activeProjectId, state.activeFilePath, state.activeFileContent)
        }
        val isBin = workspace.isBinaryPath(relativePath)
        val tabs = if (relativePath in state.openTabs) state.openTabs else state.openTabs + relativePath
        if (isBin) {
            val binInfo = workspace.inspectBinary(state.activeProjectId, relativePath)
            _uiState.update {
                it.copy(
                    openTabs = tabs,
                    activeFilePath = relativePath,
                    activeFileContent = "",
                    isBinaryFile = true,
                    binaryInfo = binInfo,
                    hasUnsavedChanges = false,
                    editorCursorSelection = ""
                )
            }
        } else {
            val content = workspace.readTextFile(state.activeProjectId, relativePath)
            _uiState.update {
                it.copy(
                    openTabs = tabs,
                    activeFilePath = relativePath,
                    activeFileContent = content,
                    isBinaryFile = false,
                    binaryInfo = null,
                    hasUnsavedChanges = false,
                    editorCursorSelection = ""
                )
            }
        }
    }

    fun closeTab(relativePath: String) {
        val state = _uiState.value
        if (state.hasUnsavedChanges && state.activeFilePath == relativePath && !state.isBinaryFile) {
            workspace.writeTextFile(state.activeProjectId, relativePath, state.activeFileContent)
        }
        val remaining = state.openTabs.filterNot { it == relativePath }
        if (state.activeFilePath == relativePath) {
            val next = remaining.lastOrNull()
            _uiState.update { it.copy(openTabs = remaining) }
            if (next != null) {
                openFile(next)
            } else {
                _uiState.update {
                    it.copy(
                        activeFilePath = null,
                        activeFileContent = "",
                        isBinaryFile = false,
                        binaryInfo = null,
                        hasUnsavedChanges = false
                    )
                }
            }
        } else {
            _uiState.update { it.copy(openTabs = remaining) }
        }
    }

    fun onCodeEdited(newContent: String) {
        if (newContent == _uiState.value.activeFileContent) return
        _uiState.update {
            it.copy(activeFileContent = newContent, hasUnsavedChanges = true)
        }
    }

    fun updateEditorSelection(selectedText: String) {
        _uiState.update { it.copy(editorCursorSelection = selectedText) }
    }

    fun saveActiveFile() {
        val state = _uiState.value
        val path = state.activeFilePath ?: return
        if (state.isBinaryFile) return
        val ok = workspace.writeTextFile(state.activeProjectId, path, state.activeFileContent)
        if (ok) {
            workspace.syncVersionJson(state.activeProjectId)
            refreshProjectWorkspace(state.activeProjectId)
            _uiState.update {
                it.copy(
                    hasUnsavedChanges = false,
                    projects = workspace.loadProjects(),
                    statusBanner = "Đã lưu ${path.substringAfterLast('/')}"
                )
            }
        }
    }

    fun toggleWordWrap() {
        _uiState.update { it.copy(wordWrapEnabled = !it.wordWrapEnabled) }
    }

    fun createNewFile(relativePath: String, initialContent: String = "") {
        val state = _uiState.value
        val cleanPath = relativePath.trim().trimStart('/')
        if (cleanPath.isBlank()) return
        if (workspace.writeTextFile(state.activeProjectId, cleanPath, initialContent)) {
            workspace.syncVersionJson(state.activeProjectId)
            refreshProjectWorkspace(state.activeProjectId)
            openFile(cleanPath)
        }
    }

    fun createNewFolder(relativePath: String) {
        val state = _uiState.value
        val cleanPath = relativePath.trim().trimStart('/')
        if (cleanPath.isBlank()) return
        if (workspace.createFolder(state.activeProjectId, cleanPath)) {
            workspace.syncVersionJson(state.activeProjectId)
            refreshProjectWorkspace(state.activeProjectId)
        }
    }

    fun deletePath(relativePath: String) {
        val state = _uiState.value
        if (workspace.deletePath(state.activeProjectId, relativePath)) {
            if (relativePath in state.openTabs) closeTab(relativePath)
            workspace.syncVersionJson(state.activeProjectId)
            refreshProjectWorkspace(state.activeProjectId)
            _uiState.update { it.copy(statusBanner = "Đã xóa $relativePath") }
        }
    }

    fun renameActiveBinary(newName: String) {
        val state = _uiState.value
        val path = state.activeFilePath ?: return
        val renamed = workspace.renameFile(state.activeProjectId, path, newName)
        if (renamed != null) {
            val newTabs = state.openTabs.map { if (it == path) renamed else it }
            _uiState.update { it.copy(openTabs = newTabs) }
            workspace.syncVersionJson(state.activeProjectId)
            refreshProjectWorkspace(state.activeProjectId)
            openFile(renamed)
            _uiState.update { it.copy(statusBanner = "Đã đổi tên thành $newName") }
        }
    }

    fun replaceActiveBinary(uri: Uri) {
        val state = _uiState.value
        val path = state.activeFilePath ?: return
        if (workspace.replaceBinaryFromUri(state.activeProjectId, path, uri)) {
            workspace.syncVersionJson(state.activeProjectId)
            refreshProjectWorkspace(state.activeProjectId)
            openFile(path)
            _uiState.update { it.copy(statusBanner = "Đã thay thế file nhị phân $path") }
        }
    }

    fun askAiAboutSelection(customQuestion: String = "") {
        val state = _uiState.value
        val file = state.activeFilePath
        val selection = state.editorCursorSelection.trim()
        val prompt = buildString {
            if (customQuestion.isNotBlank()) {
                appendLine(customQuestion)
            } else {
                appendLine("Hãy phân tích và tối ưu hoặc sửa lỗi đoạn code này giúp tôi:")
            }
            if (file != null) appendLine("File: `$file`")
            if (selection.isNotBlank()) {
                appendLine("```")
                appendLine(selection)
                appendLine("```")
            }
        }.trim()
        _uiState.update { it.copy(currentTab = IdeTab.AI) }
        if (selection.isNotBlank() || customQuestion.isNotBlank()) {
            sendAiPrompt(prompt)
        }
    }

    // --- AI Assistant ---

    fun selectGeminiModel(model: String) {
        val activeId = _uiState.value.activeProjectId
        val project = _uiState.value.projects.firstOrNull { it.id == activeId }
        if (project != null) {
            workspace.updateProjectConfig(project.copy(preferredAiModel = model))
        }
        _uiState.update {
            it.copy(
                selectedGeminiModel = model,
                projects = workspace.loadProjects()
            )
        }
    }

    fun toggleAttachLatestLog() {
        _uiState.update { it.copy(attachLatestLogToAi = !it.attachLatestLogToAi) }
    }

    fun toggleAiBackgroundMode() {
        val next = !_uiState.value.aiBackgroundModeEnabled
        _uiState.update {
            it.copy(
                aiBackgroundModeEnabled = next,
                statusBanner = if (next) {
                    "Đã bật chế độ AI & Git chạy ngầm (Foreground Service + WakeLock)"
                } else {
                    "Đã tắt chế độ chạy ngầm"
                }
            )
        }
        if (!next) {
            AiBackgroundService.stop(getApplication())
        }
    }

    private fun stopBackgroundIfIdle() {
        val s = _uiState.value
        if (!s.isAiThinking && !s.gitPushProgress.isRunning) {
            AiBackgroundService.stop(getApplication())
        }
    }

    fun sendErrorToAi(errorText: String) {
        _uiState.update { it.copy(currentTab = IdeTab.AI, attachLatestLogToAi = true) }
        sendAiPrompt("Hãy kiểm tra lỗi build dưới đây, đọc các file liên quan trong dự án và đề xuất patch sửa lỗi:\n```\n$errorText\n```")
    }

    fun updateProjectAiSettings(
        systemPrompt: String,
        useSystemPrompt: Boolean,
        thinkingBudget: Int,
        temperature: Float,
        maxOutputTokens: Int
    ) {
        val state = _uiState.value
        val activeProject = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        val updated = activeProject.copy(
            aiSystemPrompt = systemPrompt.trim(),
            useAiSystemPrompt = useSystemPrompt,
            aiThinkingBudget = thinkingBudget,
            aiTemperature = temperature.coerceIn(0f, 1.5f),
            aiMaxOutputTokens = maxOutputTokens.coerceIn(256, 32768)
        )
        workspace.updateProjectConfig(updated)
        _uiState.update {
            it.copy(
                projects = workspace.loadProjects(),
                statusBanner = "Đã lưu cài đặt AI cho dự án ${updated.name}"
            )
        }
    }

    fun stopAiGeneration() {
        val progressId = activeAiLiveProgressId
        activeAiLiveProgressId = null
        aiJob?.cancel()
        aiJob = null
        _uiState.update { current ->
            val cleaned = if (progressId != null) {
                current.chatMessages.filterNot { it.id == progressId }
            } else {
                current.chatMessages
            }
            val stoppedMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = "Đã dừng phản hồi AI."
            )
            current.copy(
                chatMessages = if (current.isAiThinking) cleaned + stoppedMsg else cleaned,
                isAiThinking = false
            )
        }
        stopBackgroundIfIdle()
    }

    fun clearChatConversation() {
        aiJob?.cancel()
        aiJob = null
        activeAiLiveProgressId = null
        _uiState.update {
            it.copy(
                chatMessages = listOf(
                    ChatMessage(
                        id = "welcome_msg",
                        isUser = false,
                        text = "Đã bắt đầu cuộc trò chuyện mới. Tôi có thể đọc cây thư mục, sửa code Kotlin/C++ NDK và kích hoạt build GitHub Actions cho bạn."
                    )
                ),
                isAiThinking = false,
                pendingPatches = emptyList(),
                activeDiffPatch = null,
                statusBanner = "Đã làm mới cuộc trò chuyện AI"
            )
        }
        stopBackgroundIfIdle()
    }

    fun resendOrEditMessage(messageId: String, newText: String) {
        val trimmed = newText.trim()
        if (trimmed.isBlank()) return
        if (_uiState.value.isAiThinking) {
            stopAiGeneration()
        }
        _uiState.update { current ->
            val idx = current.chatMessages.indexOfFirst { it.id == messageId }
            val truncated = if (idx >= 0) current.chatMessages.take(idx) else current.chatMessages
            current.copy(chatMessages = truncated)
        }
        sendAiPrompt(trimmed)
    }

    fun sendAiPrompt(promptText: String) {
        val trimmed = promptText.trim()
        if (trimmed.isBlank() || _uiState.value.isAiThinking) return
        val state = _uiState.value
        val activeProject = state.projects.firstOrNull { it.id == state.activeProjectId }
        val priorHistory = state.chatMessages
            .filter {
                !it.isError &&
                    it.id != "welcome_msg" &&
                    it.id != activeAiLiveProgressId &&
                    it.text.trim() != "Đã dừng phản hồi AI."
            }

        if (state.hasUnsavedChanges && state.activeFilePath != null && !state.isBinaryFile) {
            workspace.writeTextFile(state.activeProjectId, state.activeFilePath, state.activeFileContent)
            _uiState.update { it.copy(hasUnsavedChanges = false) }
        }

        val attachedContext = buildList {
            state.activeFilePath?.let { add(it.substringAfterLast('/')) }
            if (state.attachLatestLogToAi && state.errorBlocks.isNotEmpty()) {
                add("Lỗi build (${state.errorBlocks.size})")
            }
        }
        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = trimmed,
            attachedContext = attachedContext
        )
        val liveProgressId = UUID.randomUUID().toString()
        activeAiLiveProgressId = liveProgressId
        val liveChips = Collections.synchronizedList(mutableListOf<FunctionCallChip>())
        val initialModel = _uiState.value.selectedGeminiModel
        val initialThinkingMsg = ChatMessage(
            id = liveProgressId,
            isUser = false,
            text = "Đang gửi yêu cầu tới $initialModel...",
            toolChips = listOf(
                FunctionCallChip(
                    id = "init_wait",
                    toolName = "model",
                    label = "Đang chờ $initialModel phản hồi...",
                    isCompleted = false
                )
            )
        )

        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + userMsg + initialThinkingMsg,
                isAiThinking = true
            )
        }

        val contextSummary = buildString {
            appendLine("Active project: ${state.activeProjectName}")
            state.activeFilePath?.let { appendLine("Active open file: $it") }
            if (state.attachLatestLogToAi && state.errorBlocks.isNotEmpty()) {
                appendLine("Latest build errors:")
                appendLine(LogParser.formatAllErrorBlocks(state.errorBlocks).take(3500))
            }
        }

        val effectiveSystemPrompt = activeProject?.aiSystemPrompt?.takeIf { it.isNotBlank() }
            ?: DEFAULT_DROIDFORGE_SYSTEM_PROMPT
        val requestOptions = GeminiRequestOptions(
            systemPrompt = effectiveSystemPrompt,
            useSystemPrompt = activeProject?.useAiSystemPrompt ?: true,
            thinkingBudget = activeProject?.aiThinkingBudget ?: -1,
            temperature = activeProject?.aiTemperature ?: 0.3f,
            maxOutputTokens = activeProject?.aiMaxOutputTokens ?: 4096
        )

        val delegate = object : GeminiToolDelegate {
            override fun listFiles(path: String): String =
                workspace.listFilesForAi(state.activeProjectId, path)

            override fun readFile(path: String, startLine: Int?, endLine: Int?): String =
                workspace.readFileLines(state.activeProjectId, path, startLine, endLine)

            override fun proposePatch(
                path: String,
                targetBlock: String,
                replacementBlock: String,
                summary: String
            ): AiPatchProposal? {
                val before = workspace.readTextFile(state.activeProjectId, path)
                if (before.isBlank() || !before.contains(targetBlock)) return null
                val after = before.replaceFirst(targetBlock, replacementBlock)
                val beforeLines = targetBlock.lines().size
                val afterLines = replacementBlock.lines().size
                val proposal = AiPatchProposal(
                    id = "patch_${UUID.randomUUID().toString().take(8)}",
                    filePath = path,
                    beforeContent = before,
                    afterContent = after,
                    addedLines = afterLines,
                    removedLines = beforeLines,
                    summary = summary
                )
                _uiState.update { it.copy(pendingPatches = it.pendingPatches + proposal) }
                return proposal
            }

            override fun createOrUpdateFile(path: String, content: String): String {
                workspace.saveSnapshot(state.activeProjectId, path, "Trước khi AI tạo/ghi $path")
                val ok = workspace.writeTextFile(state.activeProjectId, path, content)
                return if (ok) "Created/updated $path successfully." else "Failed to write $path."
            }

            override fun deleteFile(path: String): String {
                val ok = workspace.deletePath(state.activeProjectId, path)
                return if (ok) "Deleted $path." else "Failed to delete $path."
            }

            override suspend fun triggerBuild(): String {
                startBuildPipeline()
                return "Build & GitHub Actions workflow đã được kích hoạt."
            }
        }

        aiJob = viewModelScope.launch {
            val vaultState = _uiState.value.vaultKeys
            val orderedKeys = buildList {
                val activeEntry = vaultState.geminiKeys.firstOrNull { it.id == vaultState.activeGeminiKeyId }
                if (activeEntry != null) add(activeEntry)
                if (vaultState.autoRotateGeminiKeys) {
                    addAll(vaultState.geminiKeys.filter { it.id != vaultState.activeGeminiKeyId })
                }
                if (isEmpty() && vaultState.geminiKey.isNotBlank()) {
                    add(GeminiApiKeyEntry("fallback", "Active Key", vaultState.geminiKey))
                }
            }

            if (orderedKeys.isEmpty()) {
                activeAiLiveProgressId = null
                val errMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = "Chưa có GEMINI_API_KEY. Hãy thêm key trong Tab Projects -> Vault hoặc nút Chọn API Key ở thanh trên.",
                    isError = true
                )
                _uiState.update { current ->
                    val cleaned = current.chatMessages.filterNot { it.id == liveProgressId }
                    current.copy(
                        chatMessages = cleaned + errMsg,
                        isAiThinking = false
                    )
                }
                return@launch
            }

            val model = _uiState.value.selectedGeminiModel
            val bgEnabled = _uiState.value.aiBackgroundModeEnabled
            var finalResult: Result<com.example.data.remote.gemini.GeminiAgentResult>? = null
            var usedEntry: GeminiApiKeyEntry? = null
            val requestStartedAt = System.currentTimeMillis()
            val liveStatusRef = AtomicReference("Đang chờ $model phản hồi...")
            val activeKeyLabelRef = AtomicReference(orderedKeys.first().label)

            fun publishLiveProgress(statusText: String) {
                if (activeAiLiveProgressId != liveProgressId) return
                val elapsedSec = ((System.currentTimeMillis() - requestStartedAt) / 1000L).coerceAtLeast(0L)
                val labelWithTimer = if (elapsedSec >= 3L) "$statusText (${elapsedSec}s)" else statusText
                if (bgEnabled) {
                    AiBackgroundService.startOrUpdate(
                        getApplication(),
                        "AI đang thao tác mã (${state.activeProjectName})",
                        labelWithTimer
                    )
                }
                val chipsSnapshot = synchronized(liveChips) {
                    if (liveChips.isEmpty()) {
                        listOf(
                            FunctionCallChip(
                                id = "init_wait",
                                toolName = "model",
                                label = labelWithTimer,
                                isCompleted = false
                            )
                        )
                    } else {
                        liveChips.toList()
                    }
                }
                val keyLabel = activeKeyLabelRef.get()
                val hasToolChips = synchronized(liveChips) { liveChips.isNotEmpty() }
                _uiState.update { current ->
                    if (activeAiLiveProgressId != liveProgressId) return@update current
                    val withoutLive = current.chatMessages.filterNot { it.id == liveProgressId }
                    val progressMsg = ChatMessage(
                        id = liveProgressId,
                        isUser = false,
                        text = if (!hasToolChips) {
                            "Đang xử lý ($keyLabel)..."
                        } else {
                            labelWithTimer
                        },
                        toolChips = chipsSnapshot
                    )
                    current.copy(chatMessages = withoutLive + progressMsg)
                }
            }

            val tickerJob = launch {
                while (isActive) {
                    delay(1000L)
                    publishLiveProgress(liveStatusRef.get())
                }
            }

            try {
                if (bgEnabled) {
                    AiBackgroundService.startOrUpdate(
                        getApplication(),
                        "AI đang sửa mã (${state.activeProjectName})",
                        "Model: $model • Đang phân tích yêu cầu..."
                    )
                }

                for ((idx, keyEntry) in orderedKeys.withIndex()) {
                    usedEntry = keyEntry
                    activeKeyLabelRef.set(keyEntry.label)
                    liveStatusRef.set("Đang chờ $model phản hồi...")
                    val attempt = geminiClient.runAgentChat(
                        apiKey = keyEntry.apiKey,
                        model = model,
                        userPrompt = trimmed,
                        contextSummary = contextSummary,
                        delegate = delegate,
                        options = requestOptions,
                        conversationHistory = priorHistory,
                        onStreamStatus = { status ->
                            liveStatusRef.set(status)
                            publishLiveProgress(status)
                        },
                        onToolProgress = { chip ->
                            synchronized(liveChips) {
                                val existingIdx = liveChips.indexOfFirst { it.id == chip.id }
                                if (existingIdx >= 0) {
                                    liveChips[existingIdx] = chip
                                } else {
                                    liveChips.add(chip)
                                }
                            }
                            liveStatusRef.set(chip.label)
                            publishLiveProgress(chip.label)
                        }
                    )
                    finalResult = attempt
                    val err = attempt.exceptionOrNull()
                    if (err is CancellationException) throw err
                    if (attempt.isSuccess || err !is QuotaExceededException || idx == orderedKeys.lastIndex) {
                        break
                    }
                }
                tickerJob.cancel()

                if (usedEntry != null && usedEntry.id != vaultState.activeGeminiKeyId && finalResult?.isSuccess == true) {
                    selectActiveGeminiKey(usedEntry.id)
                }

                workspace.syncVersionJson(state.activeProjectId)
                refreshProjectWorkspace(state.activeProjectId)
                val resolved = finalResult ?: Result.failure(IllegalStateException("Không thể gọi Gemini API"))
                resolved.onSuccess { res ->
                    val aiMsg = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        isUser = false,
                        text = res.assistantText,
                        toolChips = res.toolChips,
                        patchIds = res.proposals.map { it.id }
                    )
                    _uiState.update { current ->
                        val cleaned = current.chatMessages.filterNot { it.id == liveProgressId }
                        current.copy(
                            chatMessages = cleaned + aiMsg,
                            isAiThinking = false
                        )
                    }
                }.onFailure { err ->
                    val errMsg = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        isUser = false,
                        text = "Lỗi Gemini API: ${err.message ?: "Không xác định"}",
                        toolChips = liveChips.toList(),
                        isError = true
                    )
                    _uiState.update { current ->
                        val cleaned = current.chatMessages.filterNot { it.id == liveProgressId }
                        current.copy(
                            chatMessages = cleaned + errMsg,
                            isAiThinking = false
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val errMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = "Lỗi không mong muốn: ${e.message ?: e::class.java.simpleName}",
                    toolChips = liveChips.toList(),
                    isError = true
                )
                _uiState.update { current ->
                    val cleaned = current.chatMessages.filterNot { it.id == liveProgressId }
                    current.copy(
                        chatMessages = cleaned + errMsg,
                        isAiThinking = false
                    )
                }
            } finally {
                tickerJob.cancel()
                if (activeAiLiveProgressId == liveProgressId) {
                    activeAiLiveProgressId = null
                }
                aiJob = null
                stopBackgroundIfIdle()
            }
        }
    }

    fun openDiffViewer(patch: AiPatchProposal) {
        _uiState.update { it.copy(activeDiffPatch = patch) }
    }

    fun closeDiffViewer() {
        _uiState.update { it.copy(activeDiffPatch = null) }
    }

    fun applyPatch(patchId: String) {
        val state = _uiState.value
        val patch = state.pendingPatches.firstOrNull { it.id == patchId } ?: return
        workspace.saveSnapshot(
            state.activeProjectId,
            patch.filePath,
            patch.summary.ifBlank { "AI patch ${patch.filePath}" }
        )
        val ok = workspace.writeTextFile(state.activeProjectId, patch.filePath, patch.afterContent)
        if (ok) {
            workspace.syncVersionJson(state.activeProjectId)
            refreshProjectWorkspace(state.activeProjectId)
            val updatedPatches = state.pendingPatches.map {
                if (it.id == patchId) it.copy(status = PatchStatus.APPLIED) else it
            }
            val updatedActiveContent = if (state.activeFilePath == patch.filePath) {
                patch.afterContent
            } else {
                state.activeFileContent
            }
            _uiState.update {
                it.copy(
                    pendingPatches = updatedPatches,
                    activeFileContent = updatedActiveContent,
                    hasUnsavedChanges = if (state.activeFilePath == patch.filePath) false else state.hasUnsavedChanges,
                    activeDiffPatch = null,
                    snapshots = workspace.listSnapshots(state.activeProjectId),
                    statusBanner = "Đã áp dụng patch vào ${patch.filePath.substringAfterLast('/')}"
                )
            }
        }
    }

    fun rejectPatch(patchId: String) {
        _uiState.update { state ->
            state.copy(
                pendingPatches = state.pendingPatches.map {
                    if (it.id == patchId) it.copy(status = PatchStatus.REJECTED) else it
                },
                activeDiffPatch = null
            )
        }
    }

    fun revertSnapshot(snapshotId: String) {
        val state = _uiState.value
        val restoredPath = workspace.revertSnapshot(state.activeProjectId, snapshotId)
        if (restoredPath != null) {
            workspace.syncVersionJson(state.activeProjectId)
            refreshProjectWorkspace(state.activeProjectId)
            if (state.activeFilePath == restoredPath) {
                val content = workspace.readTextFile(state.activeProjectId, restoredPath)
                _uiState.update {
                    it.copy(activeFileContent = content, hasUnsavedChanges = false)
                }
            }
            _uiState.update {
                it.copy(statusBanner = "Đã hoàn tác ${restoredPath.substringAfterLast('/')}")
            }
        }
    }

    // --- Runner & Pipeline ---

    fun setRunMode(mode: RunMode) {
        _uiState.update { it.copy(runMode = mode) }
    }

    fun setBuildType(buildType: String) {
        _uiState.update { it.copy(buildType = buildType) }
    }

    fun setLogFilter(filter: LogFilter) {
        _uiState.update { it.copy(logFilter = filter) }
    }

    fun setRangeAnchor(lineIndex: Int?) {
        _uiState.update { it.copy(rangeAnchorLine = lineIndex) }
    }

    private fun appendPipelineLog(
        text: String,
        level: LogLevel = LogLevel.INFO,
        stepName: String = "Pipeline"
    ) {
        _uiState.update { s ->
            val nextIdx = s.logLines.size
            val updated = s.logLines + LogLine(
                index = nextIdx,
                text = text,
                level = level,
                stepName = stepName
            )
            val blocks = if (level == LogLevel.ERROR) {
                LogParser.extractErrorBlocks(updated)
            } else {
                s.errorBlocks
            }
            s.copy(logLines = updated, errorBlocks = blocks)
        }
    }

    fun refreshLatestGitHubRun() {
        val state = _uiState.value
        val project = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        val ghToken = state.vaultKeys.githubToken
        if (ghToken.isBlank() || project.githubOwner.isBlank() || project.githubRepo.isBlank()) {
            _uiState.update {
                it.copy(statusBanner = "Vui lòng cấu hình GITHUB_TOKEN và kho GitHub trước khi kiểm tra build.")
            }
            return
        }
        viewModelScope.launch {
            appendPipelineLog("=== Kiểm tra build gần nhất trên ${project.githubOwner}/${project.githubRepo} (${project.branch}) ===", LogLevel.SECTION, "GitHub Actions")
            val latestRes = githubClient.findLatestRunId(
                token = ghToken,
                owner = project.githubOwner,
                repo = project.githubRepo,
                branch = project.branch,
                event = null
            )
            if (latestRes.isFailure) {
                val msg = latestRes.exceptionOrNull()?.message ?: "Không tìm thấy workflow run"
                appendPipelineLog("ERROR: $msg", LogLevel.ERROR, "GitHub Actions")
                return@launch
            }
            val (runId, runHtmlUrl) = latestRes.getOrThrow()
            activeRunId = runId
            val snapRes = githubClient.getRunSnapshot(ghToken, project.githubOwner, project.githubRepo, runId)
            if (snapRes.isFailure) {
                val msg = snapRes.exceptionOrNull()?.message ?: "Không tải được trạng thái run #$runId"
                appendPipelineLog("ERROR: $msg", LogLevel.ERROR, "GitHub Actions")
                return@launch
            }
            val snap = snapRes.getOrThrow()
            val firstJob = snap.jobs.firstOrNull()
            val steps = firstJob?.steps.orEmpty()
            val currentStep = steps.firstOrNull { it.status == "in_progress" }?.name
                ?: steps.lastOrNull { it.status == "completed" }?.name
                ?: "Trạng thái: ${snap.status}"

            _uiState.update { it.copy(actionSteps = steps) }
            if (snap.status == "completed") {
                val rawLog = if (firstJob != null) {
                    githubClient.downloadJobLog(ghToken, project.githubOwner, project.githubRepo, firstJob.jobId)
                        .getOrDefault("")
                } else ""
                val (parsedLines, parsedBlocks) = LogParser.parseRawLog(rawLog)
                val finalLines = if (parsedLines.isNotEmpty()) {
                    parsedLines
                } else {
                    listOf(LogLine(0, "Run #$runId kết thúc: ${snap.conclusion ?: snap.status}", if (snap.conclusion == "success") LogLevel.INFO else LogLevel.ERROR, "GitHub Actions"))
                }
                _uiState.update { it.copy(logLines = finalLines, errorBlocks = parsedBlocks) }
                if (snap.conclusion == "success") {
                    val artifacts = githubClient.listArtifacts(ghToken, project.githubOwner, project.githubRepo, runId)
                        .getOrDefault(emptyList())
                    val apkArtifact = artifacts.firstOrNull { !it.expired } ?: artifacts.firstOrNull()
                    _uiState.update {
                        it.copy(
                            pipelineState = PipelineState.ReadyToInstall(
                                artifactName = apkArtifact?.name ?: "app-${state.buildType}-apk",
                                sizeBytes = apkArtifact?.sizeInBytes ?: 0L,
                                localApkPath = null,
                                artifactDownloadUrl = apkArtifact?.archiveDownloadUrl.orEmpty(),
                                runHtmlUrl = snap.htmlUrl ?: runHtmlUrl
                            )
                        )
                    }
                } else {
                    val summary = parsedBlocks.firstOrNull()?.title
                        ?: "GitHub Actions kết thúc: ${snap.conclusion ?: "failed"}"
                    _uiState.update {
                        it.copy(
                            pipelineState = PipelineState.Failed(
                                stage = "Build APK (${snap.conclusion ?: "failed"})",
                                errorSummary = summary,
                                fullLog = rawLog.ifBlank { summary },
                                githubJobUrl = firstJob?.htmlUrl ?: snap.htmlUrl ?: runHtmlUrl
                            )
                        )
                    }
                }
            } else {
                appendPipelineLog("Run #$runId đang chạy: $currentStep", LogLevel.INFO, "GitHub Actions")
                steps.forEach { step ->
                    val prefix = when {
                        step.status == "in_progress" -> "→ [Đang chạy]"
                        step.conclusion == "success" -> "✓ [Xong]"
                        step.conclusion == "failure" -> "✗ [Lỗi]"
                        else -> "• [Chờ]"
                    }
                    appendPipelineLog("$prefix ${step.number}. ${step.name}", if (step.conclusion == "failure") LogLevel.ERROR else LogLevel.INFO, step.name)
                }
                _uiState.update {
                    it.copy(
                        pipelineState = PipelineState.Building(
                            runId = runId,
                            elapsedSec = 0,
                            stepLabel = currentStep,
                            runHtmlUrl = snap.htmlUrl ?: runHtmlUrl
                        )
                    )
                }
            }
        }
    }

    fun startBuildPipeline() {
        val state = _uiState.value
        if (state.hasUnsavedChanges && state.activeFilePath != null && !state.isBinaryFile) {
            workspace.writeTextFile(state.activeProjectId, state.activeFilePath, state.activeFileContent)
            _uiState.update { it.copy(hasUnsavedChanges = false) }
        }
        val project = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        val ghToken = state.vaultKeys.githubToken
        val spawnKey = state.vaultKeys.spawndroidKey

        if (ghToken.isBlank()) {
            _uiState.update {
                it.copy(
                    currentTab = IdeTab.PROJECTS,
                    statusBanner = "Vui lòng cấu hình GITHUB_TOKEN trong Vault trước khi Build."
                )
            }
            return
        }
        if (project.githubOwner.isBlank() || project.githubRepo.isBlank()) {
            _uiState.update {
                it.copy(
                    currentTab = IdeTab.PROJECTS,
                    statusBanner = "Vui lòng điền GitHub Owner và Repo cho dự án."
                )
            }
            return
        }

        pipelineJob?.cancel()
        pipelineJob = viewModelScope.launch {
            val (changed, deleted) = workspace.computeDeltaChanges(project.id)
            _uiState.update {
                it.copy(
                    currentTab = IdeTab.RUN,
                    pipelineState = PipelineState.Syncing(changed.size + deleted.size),
                    actionSteps = emptyList(),
                    logLines = emptyList(),
                    errorBlocks = emptyList(),
                    rangeAnchorLine = null
                )
            }

            appendPipelineLog("=== Đồng bộ GitHub (${project.githubOwner}/${project.githubRepo}@${project.branch}) ===", LogLevel.SECTION, "Đồng bộ GitHub")
            if (changed.isNotEmpty() || deleted.isNotEmpty()) {
                appendPipelineLog("Phát hiện ${changed.size} file thay đổi/mới và ${deleted.size} file xóa.", LogLevel.INFO, "Đồng bộ GitHub")
                val syncRes = githubClient.deltaSyncCommit(
                    token = ghToken,
                    owner = project.githubOwner,
                    repo = project.githubRepo,
                    branch = project.branch,
                    changedFiles = changed,
                    deletedPaths = deleted,
                    onStatus = { status ->
                        appendPipelineLog(
                            text = status,
                            level = if (status.contains("thử lại") || status.contains("vừa thay đổi")) LogLevel.WARNING else LogLevel.INFO,
                            stepName = "Đồng bộ GitHub"
                        )
                    }
                )
                if (syncRes.isFailure) {
                    val msg = syncRes.exceptionOrNull()?.message ?: "Delta Sync thất bại"
                    val fullErr = "Repo: ${project.githubOwner}/${project.githubRepo} (${project.branch})\nLỗi đồng bộ GitHub: $msg"
                    appendPipelineLog(msg, LogLevel.ERROR, "Đồng bộ GitHub")
                    _uiState.update {
                        it.copy(
                            pipelineState = PipelineState.Failed(
                                stage = "Đồng bộ GitHub",
                                errorSummary = msg,
                                fullLog = fullErr,
                                githubJobUrl = "https://github.com/${project.githubOwner}/${project.githubRepo}/tree/${project.branch}"
                            )
                        )
                    }
                    return@launch
                }
                val commitSha = syncRes.getOrDefault("")
                appendPipelineLog("Đã đồng bộ thành công lên branch ${project.branch} (commit $commitSha).", LogLevel.INFO, "Đồng bộ GitHub")
                workspace.markSynced(project.id)
            } else {
                appendPipelineLog("Không có thay đổi cục bộ mới, bỏ qua bước đồng bộ.", LogLevel.INFO, "Đồng bộ GitHub")
            }

            val runSpawndroid = state.runMode == RunMode.SPAWNDROID_CLOUD
            appendPipelineLog("=== Kích hoạt Workflow build-and-test.yml (build_type=${state.buildType}) ===", LogLevel.SECTION, "Kích hoạt Workflow")
            val dispatchRes = githubClient.triggerWorkflow(
                token = ghToken,
                owner = project.githubOwner,
                repo = project.githubRepo,
                branch = project.branch,
                buildType = state.buildType,
                runSpawndroid = runSpawndroid
            )
            if (dispatchRes.isFailure) {
                val msg = dispatchRes.exceptionOrNull()?.message ?: "Không kích hoạt được workflow"
                appendPipelineLog(msg, LogLevel.ERROR, "Kích hoạt Workflow")
                _uiState.update {
                    it.copy(
                        pipelineState = PipelineState.Failed(
                            stage = "Kích hoạt Workflow",
                            errorSummary = msg,
                            fullLog = "Repo: ${project.githubOwner}/${project.githubRepo} (${project.branch})\n$msg",
                            githubJobUrl = "https://github.com/${project.githubOwner}/${project.githubRepo}/actions"
                        )
                    )
                }
                return@launch
            }
            appendPipelineLog("Đã gửi lệnh workflow_dispatch, đang chờ GitHub Actions khởi tạo run...", LogLevel.INFO, "GitHub Actions")

            // Wait briefly for GitHub Actions to register the new run
            var runId: Long? = null
            var runHtmlUrl: String? = null
            val startTime = System.currentTimeMillis()
            for (attempt in 0 until 6) {
                delay(2500)
                val latest = githubClient.findLatestRunId(ghToken, project.githubOwner, project.githubRepo, project.branch)
                if (latest.isSuccess) {
                    val pair = latest.getOrThrow()
                    runId = pair.first
                    runHtmlUrl = pair.second
                    break
                }
                appendPipelineLog("Đang tìm workflow run mới (${attempt + 1}/6)...", LogLevel.INFO, "GitHub Actions")
            }
            if (runId == null) {
                val summary = "Không tìm thấy workflow run mới sau khi dispatch."
                val detail = "Hãy kiểm tra file .github/workflows/build-and-test.yml trên nhánh ${project.branch}."
                appendPipelineLog("$summary $detail", LogLevel.ERROR, "GitHub Actions")
                _uiState.update {
                    it.copy(
                        pipelineState = PipelineState.Failed(
                            stage = "GitHub Actions",
                            errorSummary = summary,
                            fullLog = "$summary\n$detail",
                            githubJobUrl = "https://github.com/${project.githubOwner}/${project.githubRepo}/actions"
                        )
                    )
                }
                return@launch
            }
            activeRunId = runId
            appendPipelineLog("=== GitHub Actions Run #$runId ===", LogLevel.SECTION, "GitHub Actions")
            var lastLoggedStep = ""

            while (isActive) {
                val snapRes = githubClient.getRunSnapshot(ghToken, project.githubOwner, project.githubRepo, runId)
                if (snapRes.isSuccess) {
                    val snap = snapRes.getOrThrow()
                    val firstJob = snap.jobs.firstOrNull()
                    val steps = firstJob?.steps.orEmpty()
                    val currentStep = steps.firstOrNull { it.status == "in_progress" }?.name
                        ?: steps.lastOrNull { it.status == "completed" }?.name
                        ?: "Đang xếp hàng GitHub Runner..."
                    val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000L).toInt()

                    if (currentStep != lastLoggedStep) {
                        lastLoggedStep = currentStep
                        appendPipelineLog("[${"%02d:%02d".format(elapsedSec / 60, elapsedSec % 60)}] → $currentStep", LogLevel.INFO, currentStep)
                    }

                    _uiState.update {
                        it.copy(
                            actionSteps = steps,
                            pipelineState = PipelineState.Building(
                                runId = runId,
                                elapsedSec = elapsedSec,
                                stepLabel = currentStep,
                                runHtmlUrl = snap.htmlUrl ?: runHtmlUrl
                            )
                        )
                    }

                    if (snap.status == "completed") {
                        val rawLog = if (firstJob != null) {
                            githubClient.downloadJobLog(ghToken, project.githubOwner, project.githubRepo, firstJob.jobId)
                                .getOrDefault("")
                        } else ""
                        val (parsedLines, parsedBlocks) = LogParser.parseRawLog(rawLog)
                        if (parsedLines.isNotEmpty()) {
                            _uiState.update { it.copy(logLines = parsedLines, errorBlocks = parsedBlocks) }
                        }

                        if (snap.conclusion != "success") {
                            val summary = parsedBlocks.firstOrNull()?.title
                                ?: "GitHub Actions kết thúc với trạng thái: ${snap.conclusion}"
                            if (parsedLines.isEmpty()) {
                                appendPipelineLog(summary, LogLevel.ERROR, "Build APK")
                            }
                            _uiState.update {
                                it.copy(
                                    pipelineState = PipelineState.Failed(
                                        stage = "Build APK (${snap.conclusion ?: "failed"})",
                                        errorSummary = summary,
                                        fullLog = rawLog.ifBlank { summary },
                                        githubJobUrl = firstJob?.htmlUrl ?: snap.htmlUrl
                                    )
                                )
                            }
                            return@launch
                        }

                        // Build succeeded! Fetch artifact metadata
                        val artifactWebUrl = snap.htmlUrl ?: "https://github.com/${project.githubOwner}/${project.githubRepo}/actions/runs/$runId"
                        val artifacts = githubClient.listArtifacts(ghToken, project.githubOwner, project.githubRepo, runId)
                            .getOrDefault(emptyList())
                        val apkArtifact = artifacts.firstOrNull { !it.expired } ?: artifacts.firstOrNull()

                        if (state.runMode == RunMode.LOCAL_INSTALL) {
                            val zipUrl = apkArtifact?.archiveDownloadUrl.orEmpty()
                            val artifactName = apkArtifact?.name ?: "app-${state.buildType}-apk"
                            val expectedSize = apkArtifact?.sizeInBytes ?: 0L
                            downloadApkArtifactInternal(
                                token = ghToken,
                                archiveDownloadUrl = zipUrl,
                                artifactName = artifactName,
                                fallbackSizeBytes = expectedSize,
                                runHtmlUrl = artifactWebUrl
                            )
                            return@launch
                        } else {
                            // Flow B: Spawndroid Cloud session
                            runSpawndroidCloudFlow(spawnKey, project.name, apkArtifact?.archiveDownloadUrl ?: artifactWebUrl, startTime)
                            return@launch
                        }
                    }
                }
                delay(4500)
            }
        }
    }

    private suspend fun downloadApkArtifactInternal(
        token: String,
        archiveDownloadUrl: String,
        artifactName: String,
        fallbackSizeBytes: Long,
        runHtmlUrl: String?
    ) {
        if (archiveDownloadUrl.isBlank()) {
            _uiState.update {
                it.copy(
                    pipelineState = PipelineState.ReadyToInstall(
                        artifactName = artifactName,
                        sizeBytes = fallbackSizeBytes,
                        localApkPath = null,
                        artifactDownloadUrl = "",
                        runHtmlUrl = runHtmlUrl
                    )
                )
            }
            return
        }

        _uiState.update {
            it.copy(pipelineState = PipelineState.DownloadingApk(0.1f, artifactName))
        }
        val apksDir = File(getApplication<Application>().cacheDir, "apks")
        val dlRes = githubClient.downloadAndExtractApk(
            token = token,
            archiveDownloadUrl = archiveDownloadUrl,
            apksCacheDir = apksDir,
            onProgress = { progress ->
                _uiState.update { s ->
                    if (s.pipelineState is PipelineState.DownloadingApk) {
                        s.copy(pipelineState = PipelineState.DownloadingApk(progress, artifactName))
                    } else s
                }
            }
        )

        dlRes.onSuccess { apkFile ->
            _uiState.update {
                it.copy(
                    pipelineState = PipelineState.ReadyToInstall(
                        artifactName = apkFile.name,
                        sizeBytes = apkFile.length(),
                        localApkPath = apkFile.absolutePath,
                        artifactDownloadUrl = archiveDownloadUrl,
                        runHtmlUrl = runHtmlUrl
                    ),
                    statusBanner = "Đã tải xong ${apkFile.name}, sẵn sàng cài đặt"
                )
            }
        }.onFailure { err ->
            _uiState.update {
                it.copy(
                    pipelineState = PipelineState.ReadyToInstall(
                        artifactName = artifactName,
                        sizeBytes = fallbackSizeBytes,
                        localApkPath = null,
                        artifactDownloadUrl = archiveDownloadUrl,
                        runHtmlUrl = runHtmlUrl
                    ),
                    statusBanner = "Chưa tải được APK trực tiếp (${err.message}). Bạn có thể thử tải lại hoặc mở GitHub."
                )
            }
        }
    }

    fun downloadLatestApk(archiveDownloadUrl: String, artifactName: String, runHtmlUrl: String?) {
        val token = _uiState.value.vaultKeys.githubToken
        if (token.isBlank()) {
            _uiState.update { it.copy(statusBanner = "Thiếu GITHUB_TOKEN để tải APK từ GitHub") }
            return
        }
        viewModelScope.launch {
            downloadApkArtifactInternal(
                token = token,
                archiveDownloadUrl = archiveDownloadUrl,
                artifactName = artifactName,
                fallbackSizeBytes = 0L,
                runHtmlUrl = runHtmlUrl
            )
        }
    }

    private suspend fun runSpawndroidCloudFlow(
        spawnKey: String,
        projectName: String,
        artifactUrl: String,
        startTime: Long
    ) {
        if (spawnKey.isBlank()) {
            _uiState.update {
                it.copy(
                    pipelineState = PipelineState.Failed(
                        stage = "Spawndroid Cloud",
                        errorSummary = "Thiếu SPAWNDROID_API_KEY (spawn_live_...) trong Vault.",
                        fullLog = "Vui lòng cấu hình khóa Spawndroid ở Tab Projects -> Vault.",
                        githubJobUrl = null
                    )
                )
            }
            return
        }

        val sessionRes = spawndroidClient.startSession(spawnKey, projectName, artifactUrl)
        if (sessionRes.isFailure) {
            val msg = sessionRes.exceptionOrNull()?.message ?: "Không khởi tạo được phiên Spawndroid"
            _uiState.update {
                it.copy(
                    pipelineState = PipelineState.Failed(
                        stage = "Spawndroid Cloud",
                        errorSummary = msg,
                        fullLog = msg,
                        githubJobUrl = null
                    )
                )
            }
            return
        }

        var session = sessionRes.getOrThrow()
        activeCloudSessionId = session.sessionId
        while (true) {
            val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000L).toInt()
            _uiState.update {
                it.copy(
                    spawndroidRemainingMinutes = session.remainingMinutes ?: it.spawndroidRemainingMinutes,
                    pipelineState = PipelineState.CloudRunning(
                        sessionId = session.sessionId,
                        status = session.status,
                        elapsedSec = elapsedSec,
                        runUrl = session.runUrl,
                        remainingMinutes = session.remainingMinutes
                    )
                )
            }
            if (session.logcatChunk.isNotBlank()) {
                val (lines, blocks) = LogParser.parseRawLog(session.logcatChunk)
                _uiState.update { it.copy(logLines = lines, errorBlocks = blocks) }
            }
            if (session.status in setOf("passed", "failed", "completed", "stopped", "error")) {
                val passed = session.status in setOf("passed", "completed")
                _uiState.update {
                    it.copy(
                        pipelineState = PipelineState.CloudFinished(
                            passed = passed,
                            sessionId = session.sessionId,
                            runUrl = session.runUrl,
                            summary = if (passed) "Kiểm thử cloud hoàn tất" else "Phiên cloud kết thúc: ${session.status}"
                        )
                    )
                }
                return
            }
            delay(4500)
            val next = spawndroidClient.getSessionStatus(spawnKey, session.sessionId)
            if (next.isFailure) break
            session = next.getOrThrow()
        }
    }

    fun stopPipeline() {
        val state = _uiState.value
        val project = state.projects.firstOrNull { it.id == state.activeProjectId }
        pipelineJob?.cancel()
        viewModelScope.launch {
            val runId = activeRunId
            if (runId != null && project != null && state.vaultKeys.githubToken.isNotBlank()) {
                githubClient.cancelRun(state.vaultKeys.githubToken, project.githubOwner, project.githubRepo, runId)
            }
            val sessionId = activeCloudSessionId
            if (sessionId != null && state.vaultKeys.spawndroidKey.isNotBlank()) {
                spawndroidClient.stopSession(state.vaultKeys.spawndroidKey, sessionId)
            }
            _uiState.update {
                it.copy(
                    pipelineState = PipelineState.Idle,
                    statusBanner = "Đã gửi lệnh dừng tiến trình"
                )
            }
        }
    }

    // --- Projects & Vault ---

    private fun applyProjectAiPreferences(project: ProjectConfig) {
        val keys = _uiState.value.vaultKeys.geminiKeys
        val targetKey = project.preferredGeminiKeyId?.let { prefId ->
            keys.firstOrNull { it.id == prefId }
        }
        if (targetKey != null && targetKey.id != _uiState.value.vaultKeys.activeGeminiKeyId) {
            vault.saveGeminiKeys(keys, targetKey.id)
            _uiState.update {
                it.copy(
                    selectedGeminiModel = project.preferredAiModel,
                    vaultKeys = it.vaultKeys.copy(
                        geminiKey = targetKey.apiKey,
                        activeGeminiKeyId = targetKey.id
                    )
                )
            }
            refreshAvailableGeminiModels()
        } else {
            _uiState.update { it.copy(selectedGeminiModel = project.preferredAiModel) }
        }
    }

    fun selectProject(projectId: String) {
        val project = _uiState.value.projects.firstOrNull { it.id == projectId } ?: return
        workspace.setLastActiveProjectId(project.id)
        workspace.syncVersionJson(project.id)
        _uiState.update {
            it.copy(
                activeProjectId = project.id,
                activeProjectName = project.name,
                openTabs = emptyList(),
                activeFilePath = null,
                activeFileContent = "",
                isBinaryFile = false,
                binaryInfo = null,
                hasUnsavedChanges = false,
                showWelcomeScreen = false,
                currentTab = IdeTab.CODE
            )
        }
        applyProjectAiPreferences(project)
        refreshProjectWorkspace(project.id, openDefaultFile = true)
    }

    fun exitToProjectHub() {
        val state = _uiState.value
        if (state.hasUnsavedChanges && state.activeFilePath != null && !state.isBinaryFile && state.activeProjectId.isNotBlank()) {
            workspace.writeTextFile(state.activeProjectId, state.activeFilePath, state.activeFileContent)
        }
        workspace.setLastActiveProjectId(null)
        _uiState.update {
            it.copy(
                projects = workspace.loadProjects(),
                activeProjectId = "",
                activeProjectName = "",
                fileTree = emptyList(),
                openTabs = emptyList(),
                activeFilePath = null,
                activeFileContent = "",
                isBinaryFile = false,
                binaryInfo = null,
                hasUnsavedChanges = false,
                showWelcomeScreen = true,
                currentTab = IdeTab.CODE
            )
        }
    }

    fun deleteProject(projectId: String) {
        val state = _uiState.value
        val targetName = state.projects.firstOrNull { it.id == projectId }?.name ?: "dự án"
        val deletedActive = state.activeProjectId == projectId
        workspace.deleteProject(projectId)
        val remaining = workspace.loadProjects()
        _uiState.update {
            if (deletedActive) {
                it.copy(
                    projects = remaining,
                    activeProjectId = "",
                    activeProjectName = "",
                    fileTree = emptyList(),
                    openTabs = emptyList(),
                    activeFilePath = null,
                    activeFileContent = "",
                    isBinaryFile = false,
                    binaryInfo = null,
                    hasUnsavedChanges = false,
                    showWelcomeScreen = true,
                    currentTab = IdeTab.CODE,
                    statusBanner = "Đã xóa $targetName"
                )
            } else {
                it.copy(
                    projects = remaining,
                    statusBanner = "Đã xóa $targetName"
                )
            }
        }
    }

    fun openStarterTemplateProject() {
        viewModelScope.launch {
            val starter = withContext(Dispatchers.IO) {
                workspace.ensureStarterTemplateProject()
            }
            workspace.setLastActiveProjectId(starter.id)
            _uiState.update {
                it.copy(
                    projects = workspace.loadProjects(),
                    activeProjectId = starter.id,
                    activeProjectName = starter.name,
                    openTabs = emptyList(),
                    activeFilePath = null,
                    activeFileContent = "",
                    isBinaryFile = false,
                    binaryInfo = null,
                    hasUnsavedChanges = false,
                    showWelcomeScreen = false,
                    currentTab = IdeTab.CODE,
                    statusBanner = "Đã mở dự án mẫu ${starter.name}"
                )
            }
            applyProjectAiPreferences(starter)
            refreshProjectWorkspace(starter.id, openDefaultFile = true)
        }
    }

    fun createProject(name: String, packageName: String, owner: String, repo: String, branch: String) {
        val created = workspace.createProject(name, packageName, owner, repo, branch)
        workspace.setLastActiveProjectId(created.id)
        _uiState.update {
            it.copy(
                projects = workspace.loadProjects(),
                activeProjectId = created.id,
                activeProjectName = created.name,
                openTabs = emptyList(),
                activeFilePath = null,
                activeFileContent = "",
                isBinaryFile = false,
                binaryInfo = null,
                hasUnsavedChanges = false,
                showWelcomeScreen = false,
                currentTab = IdeTab.CODE
            )
        }
        applyProjectAiPreferences(created)
        refreshProjectWorkspace(created.id, openDefaultFile = true)
    }

    fun openSelfHostedProject() {
        val existing = _uiState.value.projects.firstOrNull {
            it.id == WorkspaceManager.SELF_HOST_PROJECT_ID
        }
        if (existing != null) {
            selectProject(existing.id)
            return
        }
        viewModelScope.launch {
            val (ensured, allProjects, fileCount) = withContext(Dispatchers.IO) {
                val cfg = workspace.ensureSelfHostedProject()
                val count = workspace.countBundledSelfSourceFiles()
                Triple(cfg, workspace.loadProjects(), count)
            }
            if (ensured != null) {
                workspace.setLastActiveProjectId(ensured.id)
                _uiState.update {
                    it.copy(
                        projects = allProjects,
                        activeProjectId = ensured.id,
                        activeProjectName = ensured.name,
                        openTabs = emptyList(),
                        activeFilePath = null,
                        hasBundledSelfSource = true,
                        selfSourceFileCount = fileCount,
                        showWelcomeScreen = false,
                        currentTab = IdeTab.CODE,
                        statusBanner = "Đã mở mã nguồn DroidForge Self-Host ($fileCount file)"
                    )
                }
                applyProjectAiPreferences(ensured)
                refreshProjectWorkspace(ensured.id, openDefaultFile = true)
            } else {
                _uiState.update {
                    it.copy(statusBanner = "Bản build này chưa có gói mã nguồn DroidForge đính kèm.")
                }
            }
        }
    }

    fun restoreSelfHostedProject() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                workspace.restoreSelfHostedProject()
            }
            if (result != null) {
                val (config, count) = result
                workspace.setLastActiveProjectId(config.id)
                _uiState.update {
                    it.copy(
                        projects = workspace.loadProjects(),
                        activeProjectId = config.id,
                        activeProjectName = config.name,
                        openTabs = emptyList(),
                        activeFilePath = null,
                        hasUnsavedChanges = false,
                        selfSourceFileCount = count,
                        showWelcomeScreen = false,
                        currentTab = IdeTab.CODE,
                        statusBanner = "Đã khôi phục $count file mã nguồn DroidForge từ APK"
                    )
                }
                applyProjectAiPreferences(config)
                refreshProjectWorkspace(config.id, openDefaultFile = true)
            } else {
                _uiState.update {
                    it.copy(statusBanner = "Không thể khôi phục mã nguồn DroidForge từ APK")
                }
            }
        }
    }

    fun createEmptyProjectAndClone(
        name: String,
        packageName: String,
        owner: String,
        repo: String,
        branch: String
    ) {
        val ghToken = _uiState.value.vaultKeys.githubToken
        if (ghToken.isBlank()) {
            _uiState.update { it.copy(statusBanner = "Vui lòng lưu GITHUB_TOKEN trong Vault trước khi clone repo") }
            return
        }
        val cleanOwner = owner.trim()
        val cleanRepo = repo.trim()
        val cleanBranch = branch.trim().ifBlank { "main" }
        if (cleanOwner.isBlank() || cleanRepo.isBlank()) {
            _uiState.update { it.copy(statusBanner = "Thiếu GitHub Owner hoặc Repo") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isCloningRepo = true) }
            val created = workspace.createProject(
                name = name.ifBlank { cleanRepo },
                packageName = packageName.ifBlank { "com.example.${cleanRepo.lowercase().replace(Regex("[^a-z0-9]"), "")}" },
                githubOwner = cleanOwner,
                githubRepo = cleanRepo,
                branch = cleanBranch,
                empty = true
            )
            val cloneRes = githubClient.cloneRepository(ghToken, cleanOwner, cleanRepo, cleanBranch)
            cloneRes.onSuccess { files ->
                workspace.saveClonedRepositoryFiles(created.id, files)
                workspace.setLastActiveProjectId(created.id)
                val allProjects = workspace.loadProjects()
                _uiState.update {
                    it.copy(
                        isCloningRepo = false,
                        projects = allProjects,
                        activeProjectId = created.id,
                        activeProjectName = created.name,
                        openTabs = emptyList(),
                        activeFilePath = null,
                        showWelcomeScreen = false,
                        currentTab = IdeTab.CODE,
                        statusBanner = "Đã tạo dự án trống & clone ${files.size} file từ $cleanOwner/$cleanRepo"
                    )
                }
                applyProjectAiPreferences(created)
                refreshProjectWorkspace(created.id, openDefaultFile = true)
            }.onFailure { err ->
                workspace.projectDir(created.id).deleteRecursively()
                workspace.saveProjects(workspace.loadProjects().filterNot { it.id == created.id })
                _uiState.update {
                    it.copy(
                        isCloningRepo = false,
                        projects = workspace.loadProjects(),
                        statusBanner = "Clone Git thất bại: ${err.message ?: "Không xác định"}"
                    )
                }
            }
        }
    }

    fun fetchGitHubRepos() {
        val token = _uiState.value.vaultKeys.githubToken
        if (token.isBlank()) {
            _uiState.update { it.copy(statusBanner = "Vui lòng cấu hình GITHUB_TOKEN trong Vault để tải danh sách kho Git") }
            return
        }
        _uiState.update { it.copy(isLoadingRepos = true) }
        viewModelScope.launch {
            val res = githubClient.listUserRepos(token)
            res.onSuccess { repos ->
                _uiState.update {
                    it.copy(
                        githubRepos = repos,
                        isLoadingRepos = false,
                        statusBanner = "Đã tải ${repos.size} kho GitHub"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingRepos = false,
                        statusBanner = "Không lấy được danh sách repo: ${err.message}"
                    )
                }
            }
        }
    }

    fun assignGitHubRepoToProject(repo: GitHubRepoSummary) {
        updateActiveProjectGitHub(repo.owner, repo.name, repo.defaultBranch)
    }

    fun clearCreateRepoError() {
        _uiState.update { it.copy(createRepoError = null) }
    }

    fun createGitHubRepo(
        name: String,
        description: String,
        isPrivate: Boolean,
        onSuccess: (GitHubRepoSummary) -> Unit = {}
    ) {
        val token = _uiState.value.vaultKeys.githubToken
        if (token.isBlank()) {
            _uiState.update {
                it.copy(createRepoError = "Vui lòng cấu hình GITHUB_TOKEN trong Vault trước khi tạo kho.")
            }
            return
        }
        _uiState.update { it.copy(isCreatingRepo = true, createRepoError = null) }
        viewModelScope.launch {
            val res = githubClient.createRepository(token, name, description, isPrivate)
            res.onSuccess { created ->
                val updatedList = (listOf(created) + _uiState.value.githubRepos.filterNot { it.id == created.id })
                _uiState.update {
                    it.copy(
                        githubRepos = updatedList,
                        isCreatingRepo = false,
                        createRepoError = null
                    )
                }
                assignGitHubRepoToProject(created)
                _uiState.update {
                    it.copy(statusBanner = "Đã tạo kho mới ${created.fullName} và gắn vào dự án")
                }
                onSuccess(created)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCreatingRepo = false,
                        createRepoError = err.message ?: "Không tạo được kho GitHub"
                    )
                }
            }
        }
    }

    fun setProjectPreferredAi(model: String, keyId: String?) {
        val state = _uiState.value
        val current = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        val updated = current.copy(
            preferredAiModel = model,
            preferredGeminiKeyId = keyId
        )
        workspace.updateProjectConfig(updated)
        if (keyId != null) {
            val target = state.vaultKeys.geminiKeys.firstOrNull { it.id == keyId }
            if (target != null) {
                vault.saveGeminiKeys(state.vaultKeys.geminiKeys, target.id)
                _uiState.update {
                    it.copy(
                        vaultKeys = it.vaultKeys.copy(
                            geminiKey = target.apiKey,
                            activeGeminiKeyId = target.id
                        )
                    )
                }
                refreshAvailableGeminiModels()
            }
        }
        _uiState.update {
            it.copy(
                projects = workspace.loadProjects(),
                selectedGeminiModel = model,
                statusBanner = "Đã lưu AI mặc định ($model) cho dự án ${updated.name}"
            )
        }
    }

    fun openGitPushSheet() {
        val state = _uiState.value
        if (state.hasUnsavedChanges && state.activeFilePath != null && !state.isBinaryFile) {
            workspace.writeTextFile(state.activeProjectId, state.activeFilePath, state.activeFileContent)
            _uiState.update { it.copy(hasUnsavedChanges = false) }
        }
        val project = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        val ghToken = state.vaultKeys.githubToken
        if (ghToken.isBlank()) {
            _uiState.update {
                it.copy(
                    currentTab = IdeTab.PROJECTS,
                    statusBanner = "Vui lòng lưu GITHUB_TOKEN trong Vault trước khi Update lên Git"
                )
            }
            return
        }
        if (project.githubOwner.isBlank() || project.githubRepo.isBlank()) {
            _uiState.update {
                it.copy(
                    currentTab = IdeTab.PROJECTS,
                    statusBanner = "Vui lòng chọn kho GitHub cho dự án trước khi đẩy code"
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                showGitPushSheet = true,
                isLoadingVersionDiff = true,
                versionComparisons = emptyList()
            )
        }

        viewModelScope.launch {
            val remoteJson = githubClient.fetchRemoteFileText(
                token = ghToken,
                owner = project.githubOwner,
                repo = project.githubRepo,
                branch = project.branch,
                path = "version.json"
            ).getOrNull()
            lastRemoteVersionJson = remoteJson
            val comparisons = workspace.compareWithRemoteVersion(project.id, remoteJson)
            refreshProjectWorkspace(project.id)
            _uiState.update {
                it.copy(
                    isLoadingVersionDiff = false,
                    versionComparisons = comparisons
                )
            }
        }
    }

    fun closeGitPushSheet() {
        if (_uiState.value.gitPushProgress.isRunning) return
        _uiState.update { it.copy(showGitPushSheet = false, gitPushProgress = GitPushProgress()) }
    }

    fun executeGitPush(
        mode: GitPushMode,
        selectedPaths: Set<String>,
        concurrency: Int,
        disable100Limit: Boolean,
        bypassLimitHeavyFiles: Set<String>,
        commitMessage: String,
        conflictStrategy: GitPushConflictStrategy = GitPushConflictStrategy.MERGE_OVERWRITE
    ) {
        val state = _uiState.value
        val project = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        val ghToken = state.vaultKeys.githubToken
        if (ghToken.isBlank() || project.githubOwner.isBlank() || project.githubRepo.isBlank()) return

        val replaceAll = conflictStrategy == GitPushConflictStrategy.REPLACE_ALL
        val effectiveRemoteJson = if (replaceAll) null else lastRemoteVersionJson
        val effectiveEnforceLimit = if (replaceAll) false else !disable100Limit

        _uiState.update {
            it.copy(
                gitPushProgress = GitPushProgress(
                    isRunning = true,
                    statusLabel = if (replaceAll) {
                        "Đang chuẩn bị xóa sạch kho cũ & đẩy toàn bộ file mới..."
                    } else {
                        "Đang lập kế hoạch đẩy file..."
                    }
                )
            )
        }
        viewModelScope.launch {
            val bgEnabled = _uiState.value.aiBackgroundModeEnabled
            try {
                val plan = workspace.planGitPush(
                    projectId = project.id,
                    mode = if (replaceAll && mode == GitPushMode.VERSION_JSON_DIFF) GitPushMode.ALL_FILES else mode,
                    selectedPaths = selectedPaths,
                    remoteVersionJson = effectiveRemoteJson,
                    enforceBatchLimit100 = effectiveEnforceLimit,
                    bypassLimitHeavyFiles = bypassLimitHeavyFiles
                )
                if (plan.orderedFiles.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            gitPushProgress = GitPushProgress(),
                            showGitPushSheet = false,
                            statusBanner = "Không có file nào có version cao hơn hoặc được chọn để đẩy lên Git"
                        )
                    }
                    return@launch
                }

                if (bgEnabled) {
                    AiBackgroundService.startOrUpdate(
                        getApplication(),
                        if (replaceAll) {
                            "Đang xóa cũ & đẩy ${plan.orderedFiles.size} file lên GitHub"
                        } else {
                            "Đang đẩy ${plan.orderedFiles.size} file lên GitHub"
                        },
                        "${project.githubOwner}/${project.githubRepo} (${project.branch})"
                    )
                }

                _uiState.update {
                    it.copy(
                        gitPushProgress = GitPushProgress(
                            isRunning = true,
                            uploadedCount = 0,
                            totalCount = plan.orderedFiles.size,
                            checkpointsCommitted = 0,
                            statusLabel = if (replaceAll) {
                                "Đang thay thế sạch kho cũ bằng ${plan.orderedFiles.size} file..."
                            } else {
                                "Bắt đầu đẩy ${plan.orderedFiles.size} file (x${concurrency.coerceIn(1, 3)})..."
                            }
                        )
                    )
                }

                val pushRes = githubClient.uploadFilesInParallelCheckpoints(
                    token = ghToken,
                    owner = project.githubOwner,
                    repo = project.githubRepo,
                    branch = project.branch,
                    filesToPush = plan.orderedFiles,
                    concurrency = concurrency,
                    checkpointSize = 50,
                    versionJsonProvider = { pushedSoFar ->
                        if (plan.hasVersionJson) {
                            workspace.buildCheckpointVersionJson(
                                projectId = project.id,
                                pushedPathsSoFar = pushedSoFar,
                                remoteVersionJson = effectiveRemoteJson
                            )
                        } else null
                    },
                    commitMessage = commitMessage.ifBlank {
                        if (replaceAll) "DroidForge clean replace" else "DroidForge update via version.json"
                    },
                    replaceRemoteTree = replaceAll,
                    onProgress = { uploaded, total, checkpoints, label ->
                        if (bgEnabled) {
                            AiBackgroundService.startOrUpdate(
                                getApplication(),
                                "Đẩy Git (${uploaded}/${total})",
                                label
                            )
                        }
                        _uiState.update { s ->
                            s.copy(
                                gitPushProgress = GitPushProgress(
                                    isRunning = true,
                                    uploadedCount = uploaded,
                                    totalCount = total,
                                    checkpointsCommitted = checkpoints,
                                    statusLabel = label
                                )
                            )
                        }
                    }
                )

                pushRes.onSuccess { summary ->
                    workspace.markSynced(project.id)
                    refreshProjectWorkspace(project.id)
                    val skippedNote = if (plan.skippedByLimitCount > 0) {
                        " (còn ${plan.skippedByLimitCount} file vượt ngưỡng 100 file cho lượt sau)"
                    } else ""
                    val actionLabel = if (replaceAll) "Đã dọn sạch kho cũ & đẩy" else "Đã đẩy"
                    _uiState.update {
                        it.copy(
                            gitPushProgress = GitPushProgress(),
                            showGitPushSheet = false,
                            statusBanner = "$actionLabel ${summary.pushedFilesCount} file (${summary.checkpointsCommitted} đợt cập nhật version.json • ${summary.lastCommitSha})$skippedNote"
                        )
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            gitPushProgress = GitPushProgress(),
                            statusBanner = "Đẩy Git dừng giữa chừng (các mốc 50 file trước đó đã lưu): ${err.message}"
                        )
                    }
                }
            } finally {
                stopBackgroundIfIdle()
            }
        }
    }

    fun updateActiveProjectGitHub(owner: String, repo: String, branch: String) {
        val state = _uiState.value
        val current = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        val updated = current.copy(
            githubOwner = owner.trim(),
            githubRepo = repo.trim(),
            branch = branch.trim().ifBlank { "main" }
        )
        workspace.updateProjectConfig(updated)
        _uiState.update {
            it.copy(
                projects = workspace.loadProjects(),
                statusBanner = "Đã cập nhật repo ${updated.githubOwner}/${updated.githubRepo}"
            )
        }
    }

    fun importProjectZip(uri: Uri) {
        viewModelScope.launch {
            val imported = workspace.importZipIntoNewOrExistingProject(uri)
            if (imported != null) {
                workspace.syncVersionJson(imported.id)
                workspace.setLastActiveProjectId(imported.id)
                _uiState.update {
                    it.copy(
                        projects = workspace.loadProjects(),
                        activeProjectId = imported.id,
                        activeProjectName = imported.name,
                        openTabs = emptyList(),
                        showWelcomeScreen = false,
                        currentTab = IdeTab.CODE,
                        statusBanner = "Đã import dự án ZIP thành công"
                    )
                }
                applyProjectAiPreferences(imported)
                refreshProjectWorkspace(imported.id, openDefaultFile = true)
            } else {
                _uiState.update { it.copy(statusBanner = "Import ZIP thất bại") }
            }
        }
    }

    fun exportActiveProjectZip(uri: Uri) {
        val projectId = _uiState.value.activeProjectId
        viewModelScope.launch {
            val ok = workspace.exportProjectToZip(projectId, uri)
            _uiState.update {
                it.copy(statusBanner = if (ok) "Đã xuất dự án ra ZIP thành công" else "Xuất ZIP thất bại")
            }
        }
    }

    fun saveVaultKeys(geminiKey: String, githubToken: String, spawndroidKey: String) {
        vault.saveKeys(geminiKey, githubToken, spawndroidKey)
        val keys = vault.getGeminiKeys()
        val activeId = vault.getActiveGeminiKeyId()
        val activeKey = vault.getGeminiApiKey()
        _uiState.update {
            it.copy(
                vaultKeys = it.vaultKeys.copy(
                    geminiKey = activeKey,
                    geminiKeys = keys,
                    activeGeminiKeyId = activeId,
                    githubToken = githubToken.trim(),
                    spawndroidKey = spawndroidKey.trim()
                ),
                statusBanner = "Đã mã hóa AES-256 & lưu khóa vào Android Keystore"
            )
        }
        if (activeKey.isNotBlank()) refreshAvailableGeminiModels()
    }

    fun savePlatformTokens(githubToken: String, spawndroidKey: String) {
        vault.savePlatformTokens(githubToken, spawndroidKey)
        _uiState.update {
            it.copy(
                vaultKeys = it.vaultKeys.copy(
                    githubToken = githubToken.trim(),
                    spawndroidKey = spawndroidKey.trim()
                ),
                statusBanner = "Đã mã hóa AES-256 & lưu token GitHub/Spawndroid"
            )
        }
    }

    fun addGeminiKey(label: String, apiKey: String) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return
        val currentKeys = _uiState.value.vaultKeys.geminiKeys.toMutableList()
        val entry = GeminiApiKeyEntry(
            id = UUID.randomUUID().toString().take(8),
            label = label.trim().ifBlank { "Key #${currentKeys.size + 1}" },
            apiKey = cleanKey
        )
        currentKeys.add(entry)
        vault.saveGeminiKeys(currentKeys, entry.id)
        _uiState.update {
            it.copy(
                vaultKeys = it.vaultKeys.copy(
                    geminiKey = entry.apiKey,
                    geminiKeys = currentKeys,
                    activeGeminiKeyId = entry.id
                ),
                statusBanner = "Đã thêm ${entry.label} vào Vault"
            )
        }
        refreshAvailableGeminiModels()
    }

    fun selectActiveGeminiKey(keyId: String) {
        val currentKeys = _uiState.value.vaultKeys.geminiKeys
        val target = currentKeys.firstOrNull { it.id == keyId } ?: return
        vault.saveGeminiKeys(currentKeys, target.id)
        val activeProj = _uiState.value.projects.firstOrNull { it.id == _uiState.value.activeProjectId }
        if (activeProj != null) {
            workspace.updateProjectConfig(activeProj.copy(preferredGeminiKeyId = target.id))
        }
        _uiState.update {
            it.copy(
                projects = workspace.loadProjects(),
                vaultKeys = it.vaultKeys.copy(
                    geminiKey = target.apiKey,
                    activeGeminiKeyId = target.id
                ),
                statusBanner = "Đang dùng ${target.label}"
            )
        }
        refreshAvailableGeminiModels()
    }

    fun removeGeminiKey(keyId: String) {
        if (keyId == VaultManager.DEFAULT_GEMINI_KEY_ID) {
            vault.dismissDefaultGeminiKey()
        }
        val remaining = _uiState.value.vaultKeys.geminiKeys.filterNot { it.id == keyId }
        val nextActive = if (_uiState.value.vaultKeys.activeGeminiKeyId == keyId) {
            remaining.firstOrNull()?.id
        } else {
            _uiState.value.vaultKeys.activeGeminiKeyId
        }
        val activeVal = remaining.firstOrNull { it.id == nextActive }?.apiKey.orEmpty()
        vault.saveGeminiKeys(remaining, nextActive)
        _uiState.update {
            it.copy(
                vaultKeys = it.vaultKeys.copy(
                    geminiKey = activeVal,
                    geminiKeys = remaining,
                    activeGeminiKeyId = nextActive
                ),
                statusBanner = "Đã xóa key khỏi Vault"
            )
        }
    }

    fun toggleAutoRotateGeminiKeys() {
        val next = !_uiState.value.vaultKeys.autoRotateGeminiKeys
        vault.setAutoRotateGeminiKeys(next)
        _uiState.update {
            it.copy(vaultKeys = it.vaultKeys.copy(autoRotateGeminiKeys = next))
        }
    }

    fun refreshAvailableGeminiModels() {
        val key = _uiState.value.vaultKeys.geminiKey
        if (key.isBlank()) {
            _uiState.update { it.copy(availableGeminiModels = defaultFreeFriendlyGeminiModels()) }
            return
        }
        _uiState.update { it.copy(isLoadingModels = true) }
        viewModelScope.launch {
            val res = geminiClient.fetchSupportedModels(key)
            res.onSuccess { fetched ->
                if (fetched.isNotEmpty()) {
                    _uiState.update { s ->
                        val currentModel = s.selectedGeminiModel
                        val resolvedSelected = if (fetched.any { it.id == currentModel }) {
                            currentModel
                        } else {
                            fetched.firstOrNull { it.isFreeTierFriendly }?.id ?: fetched.first().id
                        }
                        s.copy(
                            availableGeminiModels = fetched,
                            selectedGeminiModel = resolvedSelected,
                            isLoadingModels = false
                        )
                    }
                } else {
                    _uiState.update { it.copy(isLoadingModels = false) }
                }
            }.onFailure {
                _uiState.update { it.copy(isLoadingModels = false) }
            }
        }
    }

    fun testGeminiConnection(keyId: String? = null) {
        val keys = _uiState.value.vaultKeys.geminiKeys
        val targetEntry = if (keyId != null) {
            keys.firstOrNull { it.id == keyId }
        } else {
            keys.firstOrNull { it.id == _uiState.value.vaultKeys.activeGeminiKeyId }
        }
        val key = targetEntry?.apiKey ?: _uiState.value.vaultKeys.geminiKey
        val model = _uiState.value.selectedGeminiModel

        _uiState.update { s ->
            val updatedList = s.vaultKeys.geminiKeys.map { entry ->
                if (entry.id == targetEntry?.id) {
                    entry.copy(status = ConnectionStatus.TESTING, statusMessage = "Đang kiểm tra...")
                } else entry
            }
            s.copy(
                vaultKeys = s.vaultKeys.copy(
                    geminiKeys = updatedList,
                    geminiStatus = ConnectionStatus.TESTING,
                    geminiMessage = "Đang kiểm tra..."
                )
            )
        }
        viewModelScope.launch {
            val res = geminiClient.testConnection(key, model)
            val ok = res.isSuccess
            val msg = res.getOrElse { it.message ?: "Lỗi kết nối" }
            _uiState.update { state ->
                val updatedList = state.vaultKeys.geminiKeys.map { entry ->
                    if (entry.id == targetEntry?.id) {
                        entry.copy(
                            status = if (ok) ConnectionStatus.CONNECTED else ConnectionStatus.FAILED,
                            statusMessage = msg
                        )
                    } else entry
                }
                state.copy(
                    vaultKeys = state.vaultKeys.copy(
                        geminiKeys = updatedList,
                        geminiStatus = if (ok) ConnectionStatus.CONNECTED else ConnectionStatus.FAILED,
                        geminiMessage = msg
                    ),
                    statusBanner = msg
                )
            }
            if (ok && (targetEntry == null || targetEntry.id == _uiState.value.vaultKeys.activeGeminiKeyId)) {
                refreshAvailableGeminiModels()
            }
        }
    }

    fun testGithubConnection() {
        val state = _uiState.value
        val project = state.projects.firstOrNull { it.id == state.activeProjectId }
        val token = state.vaultKeys.githubToken
        _uiState.update {
            it.copy(vaultKeys = it.vaultKeys.copy(githubStatus = ConnectionStatus.TESTING, githubMessage = "Đang kiểm tra..."))
        }
        viewModelScope.launch {
            val res = githubClient.testConnection(token, project?.githubOwner.orEmpty(), project?.githubRepo.orEmpty())
            _uiState.update { s ->
                s.copy(
                    vaultKeys = s.vaultKeys.copy(
                        githubStatus = if (res.isSuccess) ConnectionStatus.CONNECTED else ConnectionStatus.FAILED,
                        githubMessage = res.getOrElse { it.message ?: "Lỗi kết nối" }
                    )
                )
            }
        }
    }

    fun testSpawndroidConnection() {
        val key = _uiState.value.vaultKeys.spawndroidKey
        _uiState.update {
            it.copy(vaultKeys = it.vaultKeys.copy(spawndroidStatus = ConnectionStatus.TESTING, spawndroidMessage = "Đang kiểm tra..."))
        }
        viewModelScope.launch {
            val res = spawndroidClient.testConnection(key)
            _uiState.update { s ->
                s.copy(
                    spawndroidRemainingMinutes = res.getOrNull()?.remainingMinutes ?: s.spawndroidRemainingMinutes,
                    vaultKeys = s.vaultKeys.copy(
                        spawndroidStatus = if (res.isSuccess) ConnectionStatus.CONNECTED else ConnectionStatus.FAILED,
                        spawndroidMessage = res.map { it.message }.getOrElse { it.message ?: "Lỗi kết nối" }
                    )
                )
            }
        }
    }
}
