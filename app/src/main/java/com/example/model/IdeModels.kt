package com.example.model

enum class IdeTab { CODE, AI, RUN, PROJECTS }

enum class RunMode { LOCAL_INSTALL, SPAWNDROID_CLOUD }

enum class LogLevel { INFO, WARNING, ERROR, SECTION }

enum class LogFilter { ALL, ERRORS_ONLY, WARNINGS_ONLY, FAILED_STEP }

enum class PatchStatus { PENDING, APPLIED, REJECTED, REVERTED }

enum class ConnectionStatus { UNTESTED, TESTING, CONNECTED, FAILED }

enum class GitPushMode { VERSION_JSON_DIFF, SELECTED_FILES, ALL_FILES }

enum class GitPushConflictStrategy { MERGE_OVERWRITE, REPLACE_ALL }

data class LogLine(
    val index: Int,
    val text: String,
    val level: LogLevel,
    val stepName: String = ""
)

data class ErrorBlock(
    val id: String,
    val title: String,
    val startLineIndex: Int,
    val endLineIndex: Int,
    val stepName: String,
    val lines: List<LogLine>
)

data class ActionStepInfo(
    val number: Int,
    val name: String,
    val status: String,
    val conclusion: String?,
    val durationSec: Int,
    val htmlUrl: String?
)

sealed interface PipelineState {
    data object Idle : PipelineState
    data class Syncing(val changedFiles: Int) : PipelineState
    data class Building(
        val runId: Long,
        val elapsedSec: Int,
        val stepLabel: String,
        val runHtmlUrl: String? = null
    ) : PipelineState
    data class DownloadingApk(val progress: Float, val artifactName: String = "") : PipelineState
    data class ReadyToInstall(
        val artifactName: String,
        val sizeBytes: Long,
        val localApkPath: String?,
        val artifactDownloadUrl: String,
        val runHtmlUrl: String?
    ) : PipelineState
    data class CloudRunning(
        val sessionId: String,
        val status: String,
        val elapsedSec: Int,
        val runUrl: String?,
        val remainingMinutes: Int?
    ) : PipelineState
    data class CloudFinished(
        val passed: Boolean,
        val sessionId: String,
        val runUrl: String?,
        val summary: String
    ) : PipelineState
    data class Failed(
        val stage: String,
        val errorSummary: String,
        val fullLog: String,
        val githubJobUrl: String?
    ) : PipelineState
}

data class AiPatchProposal(
    val id: String,
    val filePath: String,
    val beforeContent: String,
    val afterContent: String,
    val addedLines: Int,
    val removedLines: Int,
    val summary: String = "",
    val status: PatchStatus = PatchStatus.PENDING
)

data class FunctionCallChip(
    val id: String,
    val toolName: String,
    val label: String,
    val isCompleted: Boolean = true
)

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val attachedContext: List<String> = emptyList(),
    val toolChips: List<FunctionCallChip> = emptyList(),
    val patchIds: List<String> = emptyList(),
    val isError: Boolean = false
)

data class FileNode(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val depth: Int,
    val sizeBytes: Long,
    val isBinary: Boolean,
    val isDimmed: Boolean
)

data class BinaryInfo(
    val relativePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val extension: String,
    val detectedAbi: String?,
    val sha256: String
)

data class ProjectConfig(
    val id: String,
    val name: String,
    val packageName: String,
    val githubOwner: String,
    val githubRepo: String,
    val branch: String = "main",
    val preferredAiModel: String = "gemini-3.5-flash-lite",
    val preferredGeminiKeyId: String? = null,
    val aiSystemPrompt: String = "",
    val useAiSystemPrompt: Boolean = true,
    val aiThinkingBudget: Int = -1,
    val aiTemperature: Float = 0.3f,
    val aiMaxOutputTokens: Int = 4096,
    val lastModifiedMillis: Long = System.currentTimeMillis()
)

const val DEFAULT_DROIDFORGE_SYSTEM_PROMPT: String =
    "Bạn là trợ lý lập trình Android/Kotlin & NDK C++ tích hợp trong DroidForge Mobile IDE.\n" +
    "Môi trường chạy trên điện thoại Android, build APK qua GitHub Actions (workflow .github/workflows/build-and-test.yml).\n" +
    "Luôn trả lời bằng tiếng Việt ngắn gọn, kỹ thuật chuẩn xác.\n" +
    "Sử dụng các hàm Function Calling (list_files, read_file) để kiểm tra cấu trúc và đọc file dự án trước khi đề xuất sửa lỗi.\n" +
    "Khi sửa file có sẵn, ưu tiên gọi patch_file với target_block khớp chính xác để người dùng xem Diff và duyệt.\n" +
    "Không tự ý xóa file nhị phân (.so, .apk, keystore) trừ khi người dùng yêu cầu rõ."

data class GitHubRepoSummary(
    val id: Long,
    val name: String,
    val fullName: String,
    val owner: String,
    val defaultBranch: String,
    val isPrivate: Boolean
)

data class VersionFileEntry(
    val path: String,
    val version: Int,
    val modifiedAt: String,
    val sha1: String,
    val sizeBytes: Long
)

data class VersionComparisonItem(
    val path: String,
    val localVersion: Int,
    val remoteVersion: Int,
    val modifiedAt: String,
    val sizeBytes: Long,
    val isNewerOrNew: Boolean
)

data class GitPushProgress(
    val isRunning: Boolean = false,
    val uploadedCount: Int = 0,
    val totalCount: Int = 0,
    val checkpointsCommitted: Int = 0,
    val statusLabel: String = ""
)

data class SnapshotEntry(
    val id: String,
    val timestamp: Long,
    val filePath: String,
    val description: String
)

data class GeminiApiKeyEntry(
    val id: String,
    val label: String,
    val apiKey: String,
    val status: ConnectionStatus = ConnectionStatus.UNTESTED,
    val statusMessage: String = ""
)

data class GeminiModelOption(
    val id: String,
    val displayName: String,
    val description: String = "",
    val isFreeTierFriendly: Boolean = true
)

data class VaultKeysState(
    val geminiKey: String = "",
    val geminiKeys: List<GeminiApiKeyEntry> = emptyList(),
    val activeGeminiKeyId: String? = null,
    val autoRotateGeminiKeys: Boolean = true,
    val githubToken: String = "",
    val spawndroidKey: String = "",
    val geminiStatus: ConnectionStatus = ConnectionStatus.UNTESTED,
    val geminiMessage: String = "",
    val githubStatus: ConnectionStatus = ConnectionStatus.UNTESTED,
    val githubMessage: String = "",
    val spawndroidStatus: ConnectionStatus = ConnectionStatus.UNTESTED,
    val spawndroidMessage: String = ""
)

data class IdeUiState(
    val currentTab: IdeTab = IdeTab.CODE,
    val projects: List<ProjectConfig> = emptyList(),
    val activeProjectId: String = "",
    val activeProjectName: String = "",
    val fileTree: List<FileNode> = emptyList(),
    val fileSearchQuery: String = "",
    val openTabs: List<String> = emptyList(),
    val activeFilePath: String? = null,
    val activeFileContent: String = "",
    val editorCursorSelection: String = "",
    val isBinaryFile: Boolean = false,
    val binaryInfo: BinaryInfo? = null,
    val hasUnsavedChanges: Boolean = false,
    val wordWrapEnabled: Boolean = false,
    val runMode: RunMode = RunMode.LOCAL_INSTALL,
    val buildType: String = "debug",
    val pipelineState: PipelineState = PipelineState.Idle,
    val actionSteps: List<ActionStepInfo> = emptyList(),
    val logLines: List<LogLine> = emptyList(),
    val errorBlocks: List<ErrorBlock> = emptyList(),
    val logFilter: LogFilter = LogFilter.ALL,
    val rangeAnchorLine: Int? = null,
    val selectedGeminiModel: String = "gemini-3.5-flash-lite",
    val availableGeminiModels: List<GeminiModelOption> = defaultFreeFriendlyGeminiModels(),
    val isLoadingModels: Boolean = false,
    val chatMessages: List<ChatMessage> = emptyList(),
    val isAiThinking: Boolean = false,
    val pendingPatches: List<AiPatchProposal> = emptyList(),
    val activeDiffPatch: AiPatchProposal? = null,
    val snapshots: List<SnapshotEntry> = emptyList(),
    val attachLatestLogToAi: Boolean = false,
    val spawndroidRemainingMinutes: Int? = null,
    val vaultKeys: VaultKeysState = VaultKeysState(),
    val githubRepos: List<GitHubRepoSummary> = emptyList(),
    val isLoadingRepos: Boolean = false,
    val isCreatingRepo: Boolean = false,
    val createRepoError: String? = null,
    val isCloningRepo: Boolean = false,
    val showGitPushSheet: Boolean = false,
    val isLoadingVersionDiff: Boolean = false,
    val versionComparisons: List<VersionComparisonItem> = emptyList(),
    val gitPushProgress: GitPushProgress = GitPushProgress(),
    val aiBackgroundModeEnabled: Boolean = true,
    val hasBundledSelfSource: Boolean = false,
    val selfSourceFileCount: Int = 0,
    val showWelcomeScreen: Boolean = true,
    val isBootstrappingProjects: Boolean = false,
    val statusBanner: String? = null
)

fun defaultFreeFriendlyGeminiModels(): List<GeminiModelOption> = listOf(
    GeminiModelOption("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", "Nhanh, ổn định, hỗ trợ Function Calling & Free Tier (khuyên dùng)", true),
    GeminiModelOption("gemini-flash-lite-latest", "Gemini Flash-Lite Latest", "Phản hồi rất nhanh, hỗ trợ Free Tier", true),
    GeminiModelOption("gemini-3.8-flash", "Gemini 3.8 Flash", "Hỗ trợ coding & Function Calling (có thể quá tải giờ cao điểm)", true),
    GeminiModelOption("gemini-helium", "Gemini Helium", "Cân bằng tốc độ & đa bước (Free Tier)", true),
    GeminiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Thế hệ mới, hỗ trợ Free Tier", true),
    GeminiModelOption("gemma-4-26b-a4b-it", "Gemma 4 26B", "Open Weights, miễn phí sử dụng", true),
    GeminiModelOption("gemini-4-carbon", "Gemini 4 Carbon", "Suy luận sâu (thường yêu cầu Pay-as-you-go)", false)
)
