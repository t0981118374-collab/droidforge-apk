package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.background.AiBackgroundService
import com.example.core.logparser.LogParser
import com.example.core.security.VaultManager
import com.example.data.remote.gemini.GeminiApiClient
import com.example.data.remote.gemini.GeminiToolDelegate
import com.example.data.remote.gemini.QuotaExceededException
import com.example.data.remote.github.GitHubApiClient
import com.example.data.remote.spawndroid.SpawndroidApiClient
import com.example.data.workspace.WorkspaceManager
import com.example.model.AiPatchProposal
import com.example.model.ChatMessage
import com.example.model.ConnectionStatus
import com.example.model.FunctionCallChip
import com.example.model.GeminiApiKeyEntry
import com.example.model.GitHubRepoSummary
import com.example.model.GitPushMode
import com.example.model.GitPushProgress
import com.example.model.IdeTab
import com.example.model.IdeUiState
import com.example.model.LogFilter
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
import java.util.UUID

class IdeViewModel(application: Application) : AndroidViewModel(application) {

    private val workspace = WorkspaceManager(application)
    private val vault = VaultManager(application)
    private val githubClient = GitHubApiClient()
    private val geminiClient = GeminiApiClient()
    private val spawndroidClient = SpawndroidApiClient()

    private val _uiState = MutableStateFlow(IdeUiState())
    val uiState: StateFlow<IdeUiState> = _uiState.asStateFlow()

    private var pipelineJob: Job? = null
    private var activeRunId: Long? = null
    private var activeCloudSessionId: String? = null
    private var lastRemoteVersionJson: String? = null

    init {
        val projects = workspace.ensureStarterProject()
        val first = projects.first()
        workspace.syncVersionJson(first.id)
        val savedGeminiKeys = vault.getGeminiKeys()
        val preferredKeyEntry = first.preferredGeminiKeyId?.let { prefId ->
            savedGeminiKeys.firstOrNull { it.id == prefId }
        }
        val activeKeyId = preferredKeyEntry?.id ?: vault.getActiveGeminiKeyId()
        val activeKeyValue = preferredKeyEntry?.apiKey ?: vault.getGeminiApiKey()
        if (preferredKeyEntry != null) {
            vault.saveGeminiKeys(savedGeminiKeys, preferredKeyEntry.id)
        }
        val keys = VaultKeysState(
            geminiKey = activeKeyValue,
            geminiKeys = savedGeminiKeys,
            activeGeminiKeyId = activeKeyId,
            autoRotateGeminiKeys = vault.isAutoRotateGeminiKeys(),
            githubToken = vault.getGithubToken(),
            spawndroidKey = vault.getSpawndroidApiKey()
        )
        _uiState.update {
            it.copy(
                projects = projects,
                activeProjectId = first.id,
                activeProjectName = first.name,
                selectedGeminiModel = first.preferredAiModel,
                vaultKeys = keys,
                chatMessages = listOf(
                    ChatMessage(
                        id = "welcome_msg",
                        isUser = false,
                        text = "Chào bạn! Tôi là trợ lý Gemini tích hợp trong DroidForge. Tôi có thể đọc cây thư mục, sửa code Kotlin/C++ NDK, tạo file mới và kích hoạt build GitHub Actions cho bạn."
                    )
                )
            )
        }
        refreshProjectWorkspace(first.id, openDefaultFile = true)
        initSelfHostedSource()
        if (activeKeyValue.isNotBlank()) {
            refreshAvailableGeminiModels()
        }
    }

    private fun initSelfHostedSource() {
        viewModelScope.launch {
            val hadSelfHostBefore = _uiState.value.projects.any {
                it.id == WorkspaceManager.SELF_HOST_PROJECT_ID
            }
            val (hasAsset, fileCount, ensuredConfig, refreshedProjects) = withContext(Dispatchers.IO) {
                val present = workspace.hasBundledSelfSource()
                val count = if (present) workspace.countBundledSelfSourceFiles() else 0
                val config = if (present) workspace.ensureSelfHostedProject() else null
                val list = workspace.loadProjects()
                Quad(present, count, config, list)
            }
            _uiState.update {
                it.copy(
                    projects = refreshedProjects,
                    hasBundledSelfSource = hasAsset,
                    selfSourceFileCount = fileCount,
                    statusBanner = if (!hadSelfHostBefore && ensuredConfig != null) {
                        "Đã giải nén sẵn mã nguồn DroidForge Self-Host ($fileCount file)"
                    } else {
                        it.statusBanner
                    }
                )
            }
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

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

    fun sendAiPrompt(promptText: String) {
        val trimmed = promptText.trim()
        if (trimmed.isBlank() || _uiState.value.isAiThinking) return
        val state = _uiState.value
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
        val liveChips = mutableListOf<FunctionCallChip>()

        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + userMsg,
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

        viewModelScope.launch {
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
                val errMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = "Chưa có GEMINI_API_KEY. Hãy thêm key trong Tab Projects -> Vault hoặc nút Chọn API Key ở thanh trên."
                )
                _uiState.update { current ->
                    current.copy(
                        chatMessages = current.chatMessages + errMsg,
                        isAiThinking = false
                    )
                }
                return@launch
            }

            val model = _uiState.value.selectedGeminiModel
            val bgEnabled = _uiState.value.aiBackgroundModeEnabled
            var finalResult: Result<com.example.data.remote.gemini.GeminiAgentResult>? = null
            var usedEntry: GeminiApiKeyEntry? = null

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
                    val attempt = geminiClient.runAgentChat(
                        apiKey = keyEntry.apiKey,
                        model = model,
                        userPrompt = trimmed,
                        contextSummary = contextSummary,
                        delegate = delegate,
                        onToolProgress = { chip ->
                            val existingIdx = liveChips.indexOfFirst { it.id == chip.id }
                            if (existingIdx >= 0) {
                                liveChips[existingIdx] = chip
                            } else {
                                liveChips.add(chip)
                            }
                            if (bgEnabled) {
                                AiBackgroundService.startOrUpdate(
                                    getApplication(),
                                    "AI đang thao tác mã (${state.activeProjectName})",
                                    chip.label
                                )
                            }
                            _uiState.update { current ->
                                val withoutLive = current.chatMessages.filterNot { it.id == liveProgressId }
                                val progressMsg = ChatMessage(
                                    id = liveProgressId,
                                    isUser = false,
                                    text = "Đang xử lý (${keyEntry.label})...",
                                    toolChips = liveChips.toList()
                                )
                                current.copy(chatMessages = withoutLive + progressMsg)
                            }
                        }
                    )
                    finalResult = attempt
                    val err = attempt.exceptionOrNull()
                    if (attempt.isSuccess || err !is QuotaExceededException || idx == orderedKeys.lastIndex) {
                        break
                    }
                }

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
                        toolChips = liveChips.toList()
                    )
                    _uiState.update { current ->
                        val cleaned = current.chatMessages.filterNot { it.id == liveProgressId }
                        current.copy(
                            chatMessages = cleaned + errMsg,
                            isAiThinking = false
                        )
                    }
                }
            } finally {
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

            if (changed.isNotEmpty() || deleted.isNotEmpty()) {
                val syncRes = githubClient.deltaSyncCommit(
                    token = ghToken,
                    owner = project.githubOwner,
                    repo = project.githubRepo,
                    branch = project.branch,
                    changedFiles = changed,
                    deletedPaths = deleted
                )
                if (syncRes.isFailure) {
                    val msg = syncRes.exceptionOrNull()?.message ?: "Delta Sync thất bại"
                    _uiState.update {
                        it.copy(
                            pipelineState = PipelineState.Failed(
                                stage = "Đồng bộ GitHub",
                                errorSummary = msg,
                                fullLog = msg,
                                githubJobUrl = null
                            )
                        )
                    }
                    return@launch
                }
                workspace.markSynced(project.id)
            }

            val runSpawndroid = state.runMode == RunMode.SPAWNDROID_CLOUD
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
                _uiState.update {
                    it.copy(
                        pipelineState = PipelineState.Failed(
                            stage = "Kích hoạt Workflow",
                            errorSummary = msg,
                            fullLog = msg,
                            githubJobUrl = null
                        )
                    )
                }
                return@launch
            }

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
            }
            if (runId == null) {
                _uiState.update {
                    it.copy(
                        pipelineState = PipelineState.Failed(
                            stage = "GitHub Actions",
                            errorSummary = "Không tìm thấy workflow run mới sau khi dispatch.",
                            fullLog = "Hãy kiểm tra file .github/workflows/build-and-test.yml trên nhánh ${project.branch}.",
                            githubJobUrl = null
                        )
                    )
                }
                return@launch
            }
            activeRunId = runId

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
                        _uiState.update { it.copy(logLines = parsedLines, errorBlocks = parsedBlocks) }

                        if (snap.conclusion != "success") {
                            val summary = parsedBlocks.firstOrNull()?.title
                                ?: "GitHub Actions kết thúc với trạng thái: ${snap.conclusion}"
                            _uiState.update {
                                it.copy(
                                    pipelineState = PipelineState.Failed(
                                        stage = "Build APK (${snap.conclusion ?: "failed"})",
                                        errorSummary = summary,
                                        fullLog = rawLog,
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
        workspace.syncVersionJson(project.id)
        _uiState.update {
            it.copy(
                activeProjectId = project.id,
                activeProjectName = project.name,
                openTabs = emptyList(),
                activeFilePath = null,
                activeFileContent = "",
                hasUnsavedChanges = false
            )
        }
        applyProjectAiPreferences(project)
        refreshProjectWorkspace(project.id, openDefaultFile = true)
    }

    fun createProject(name: String, packageName: String, owner: String, repo: String, branch: String) {
        val created = workspace.createProject(name, packageName, owner, repo, branch)
        _uiState.update {
            it.copy(
                projects = workspace.loadProjects(),
                activeProjectId = created.id,
                activeProjectName = created.name,
                openTabs = emptyList(),
                activeFilePath = null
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
            selectTab(IdeTab.CODE)
            return
        }
        viewModelScope.launch {
            val (ensured, allProjects, fileCount) = withContext(Dispatchers.IO) {
                val cfg = workspace.ensureSelfHostedProject()
                val count = workspace.countBundledSelfSourceFiles()
                Triple(cfg, workspace.loadProjects(), count)
            }
            if (ensured != null) {
                _uiState.update {
                    it.copy(
                        projects = allProjects,
                        activeProjectId = ensured.id,
                        activeProjectName = ensured.name,
                        openTabs = emptyList(),
                        activeFilePath = null,
                        hasBundledSelfSource = true,
                        selfSourceFileCount = fileCount,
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
                _uiState.update {
                    it.copy(
                        projects = workspace.loadProjects(),
                        activeProjectId = config.id,
                        activeProjectName = config.name,
                        openTabs = emptyList(),
                        activeFilePath = null,
                        hasUnsavedChanges = false,
                        selfSourceFileCount = count,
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
                val allProjects = workspace.loadProjects()
                _uiState.update {
                    it.copy(
                        isCloningRepo = false,
                        projects = allProjects,
                        activeProjectId = created.id,
                        activeProjectName = created.name,
                        openTabs = emptyList(),
                        activeFilePath = null,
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
        commitMessage: String
    ) {
        val state = _uiState.value
        val project = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        val ghToken = state.vaultKeys.githubToken
        if (ghToken.isBlank() || project.githubOwner.isBlank() || project.githubRepo.isBlank()) return

        _uiState.update {
            it.copy(
                gitPushProgress = GitPushProgress(
                    isRunning = true,
                    statusLabel = "Đang lập kế hoạch đẩy file..."
                )
            )
        }
        viewModelScope.launch {
            val bgEnabled = _uiState.value.aiBackgroundModeEnabled
            try {
                val plan = workspace.planGitPush(
                    projectId = project.id,
                    mode = mode,
                    selectedPaths = selectedPaths,
                    remoteVersionJson = lastRemoteVersionJson,
                    enforceBatchLimit100 = !disable100Limit,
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
                        "Đang đẩy ${plan.orderedFiles.size} file lên GitHub",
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
                            statusLabel = "Bắt đầu đẩy ${plan.orderedFiles.size} file (x${concurrency.coerceIn(1, 3)})..."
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
                                remoteVersionJson = lastRemoteVersionJson
                            )
                        } else null
                    },
                    commitMessage = commitMessage.ifBlank { "DroidForge update via version.json" },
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
                    _uiState.update {
                        it.copy(
                            gitPushProgress = GitPushProgress(),
                            showGitPushSheet = false,
                            statusBanner = "Đã đẩy ${summary.pushedFilesCount} file (${summary.checkpointsCommitted} đợt cập nhật version.json • ${summary.lastCommitSha})$skippedNote"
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
                _uiState.update {
                    it.copy(
                        projects = workspace.loadProjects(),
                        activeProjectId = imported.id,
                        activeProjectName = imported.name,
                        openTabs = emptyList(),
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
                    )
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
