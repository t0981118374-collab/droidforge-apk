package com.example.ui.runner

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.core.logparser.LogParser
import com.example.model.ActionStepInfo
import com.example.model.ErrorBlock
import com.example.model.IdeUiState
import com.example.model.LogFilter
import com.example.model.LogLevel
import com.example.model.LogLine
import com.example.model.PipelineState
import com.example.model.RunMode
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalIdePalette
import com.example.ui.theme.TerminalLogTextStyle

import java.io.File

@Composable
fun RunnerScreen(
    state: IdeUiState,
    onSelectRunMode: (RunMode) -> Unit,
    onSelectBuildType: (String) -> Unit,
    onStartPipeline: () -> Unit,
    onStopPipeline: () -> Unit,
    onRefreshLatestRun: () -> Unit,
    onRetryDownloadApk: (archiveDownloadUrl: String, artifactName: String, runHtmlUrl: String?) -> Unit,
    onSelectLogFilter: (LogFilter) -> Unit,
    onSetRangeAnchor: (Int?) -> Unit,
    onSendErrorToAi: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    val context = LocalContext.current
    var copyMenuExpanded by remember { mutableStateOf(false) }
    var showInstallPermissionDialog by remember { mutableStateOf(false) }
    var askedNotificationOnce by remember { mutableStateOf(false) }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        onStartPipeline()
    }

    val handleStartWithPermission = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !askedNotificationOnce &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotificationOnce = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onStartPipeline()
        }
    }

    val filteredLines = remember(state.logLines, state.logFilter, state.actionSteps) {
        when (state.logFilter) {
            LogFilter.ALL -> state.logLines
            LogFilter.ERRORS_ONLY -> state.logLines.filter { it.level == LogLevel.ERROR }
            LogFilter.WARNINGS_ONLY -> state.logLines.filter { it.level == LogLevel.WARNING }
            LogFilter.FAILED_STEP -> {
                val failedStepName = state.actionSteps.firstOrNull { it.conclusion == "failure" }?.name
                if (failedStepName != null) {
                    state.logLines.filter {
                        it.stepName.contains(failedStepName, ignoreCase = true) || it.level == LogLevel.ERROR
                    }
                } else {
                    state.logLines.filter { it.level == LogLevel.ERROR }
                }
            }
        }
    }

    val githubRunUrl = when (val p = state.pipelineState) {
        is PipelineState.Building -> p.runHtmlUrl
        is PipelineState.ReadyToInstall -> p.runHtmlUrl
        is PipelineState.Failed -> p.githubJobUrl
        else -> state.actionSteps.firstOrNull { it.conclusion == "failure" }?.htmlUrl
            ?: state.actionSteps.firstOrNull()?.htmlUrl
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Segmented Control: Local vs Cloud (Spawndroid)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = palette.surface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(modifier = Modifier.padding(4.dp)) {
                        ModeSegmentButton(
                            label = "Máy thật (Local)",
                            icon = Icons.Outlined.PhoneAndroid,
                            selected = state.runMode == RunMode.LOCAL_INSTALL,
                            onClick = { onSelectRunMode(RunMode.LOCAL_INSTALL) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mode_local_button")
                        )
                        ModeSegmentButton(
                            label = "Cloud (Spawndroid)",
                            icon = Icons.Outlined.CloudQueue,
                            selected = state.runMode == RunMode.SPAWNDROID_CLOUD,
                            onClick = { onSelectRunMode(RunMode.SPAWNDROID_CLOUD) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mode_cloud_button")
                        )
                    }
                }

                // Debug/Release toggle pill
                Surface(
                    color = palette.surfaceElevated,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable {
                            onSelectBuildType(if (state.buildType == "debug") "release" else "debug")
                        }
                        .testTag("build_type_toggle")
                ) {
                    Text(
                        text = state.buildType.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.primaryAccent,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }

            // Hero Pipeline Card
            HeroPipelineCard(
                state = state,
                onStartPipeline = handleStartWithPermission,
                onStopPipeline = onStopPipeline,
                onCopyFailure = { text ->
                    copyToClipboard(context, "lỗi build", text)
                },
                onSendFailureToAi = onSendErrorToAi,
                onInstallApk = { apkPath ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                        !context.packageManager.canRequestPackageInstalls()
                    ) {
                        showInstallPermissionDialog = true
                    } else {
                        installApkFile(context, File(apkPath))
                    }
                },
                onRetryDownloadApk = onRetryDownloadApk,
                onOpenUrl = { url -> openExternalUrl(context, url) }
            )

            // GitHub Actions Step List
            if (state.actionSteps.isNotEmpty()) {
                Surface(
                    color = palette.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "GitHub Actions Steps (${state.actionSteps.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary
                        )
                        Spacer(Modifier.height(8.dp))
                        state.actionSteps.forEach { step ->
                            StepItemRow(
                                step = step,
                                onOpenGitHub = { step.htmlUrl?.let { openExternalUrl(context, it) } }
                            )
                        }
                    }
                }
            }

            // Error Block Cards (with 1-hand Copy & Range Selection)
            if (state.errorBlocks.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Cụm lỗi phát hiện (${state.errorBlocks.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.danger
                    )
                    state.errorBlocks.forEach { block ->
                        ErrorBlockCard(
                            block = block,
                            rangeAnchorLine = state.rangeAnchorLine,
                            onCopyBlock = {
                                val text = block.lines.joinToString("\n") { it.text }
                                copyToClipboard(context, "Error Block", text)
                            },
                            onAnchorClick = { lineIdx ->
                                val anchor = state.rangeAnchorLine
                                if (anchor == null) {
                                    onSetRangeAnchor(lineIdx)
                                } else {
                                    val from = minOf(anchor, lineIdx)
                                    val to = maxOf(anchor, lineIdx)
                                    val slice = state.logLines
                                        .filter { it.index in from..to }
                                        .joinToString("\n") { it.text }
                                    copyToClipboard(context, "Log Range", slice)
                                    onSetRangeAnchor(null)
                                }
                            }
                        )
                    }
                }
            }

            // Dedicated Live Build Progress & Error Log Console (always visible)
            val failedPipeline = state.pipelineState as? PipelineState.Failed
            val consoleHasContent = state.logLines.isNotEmpty() || failedPipeline != null
            Surface(
                color = palette.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(
                    1.dp,
                    if (failedPipeline != null) palette.danger.copy(alpha = 0.7f) else palette.border
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            val dotColor = when (state.pipelineState) {
                                is PipelineState.Failed -> palette.danger
                                is PipelineState.ReadyToInstall -> palette.success
                                is PipelineState.Syncing,
                                is PipelineState.Building,
                                is PipelineState.DownloadingApk,
                                is PipelineState.CloudRunning -> palette.primaryAccent
                                else -> palette.textMuted
                            }
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(dotColor, CircleShape)
                            )
                            Text(
                                text = "Tiến trình & Log Git (${state.logLines.size} dòng)",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = onRefreshLatestRun,
                                modifier = Modifier.testTag("refresh_github_run_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = "Tải trạng thái & log build gần nhất từ GitHub",
                                    tint = palette.primaryAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            if (consoleHasContent) {
                                IconButton(
                                    onClick = {
                                        val payload = when {
                                            state.logLines.isNotEmpty() -> state.logLines.joinToString("\n") { it.text }
                                            failedPipeline != null -> buildString {
                                                appendLine("[${failedPipeline.stage}] ${failedPipeline.errorSummary}")
                                                if (failedPipeline.fullLog.isNotBlank()) appendLine(failedPipeline.fullLog)
                                                if (!failedPipeline.githubJobUrl.isNullOrBlank()) appendLine("GitHub: ${failedPipeline.githubJobUrl}")
                                            }.trim()
                                            else -> ""
                                        }
                                        if (payload.isNotBlank()) {
                                            copyToClipboard(context, "log GitHub", payload)
                                        }
                                    },
                                    modifier = Modifier.testTag("console_copy_all_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = "Copy toàn bộ log biên dịch",
                                        tint = palette.textPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = palette.border)

                    if (state.logLines.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.background)
                                .heightIn(min = 180.dp, max = 440.dp)
                        ) {
                            if (filteredLines.size <= 3000) {
                                SingleAnnotatedLogViewer(lines = filteredLines)
                            } else {
                                LargeLogWebView(lines = filteredLines)
                            }
                        }
                    } else if (failedPipeline != null) {
                        SelectionContainer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.errorBlockBg)
                                .padding(12.dp)
                        ) {
                            Text(
                                text = "[${failedPipeline.stage}] ${failedPipeline.errorSummary}\n${failedPipeline.fullLog}".trim(),
                                style = TerminalLogTextStyle,
                                color = palette.danger
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Chưa có log biên dịch. Bấm Build để xem tiến trình trực tiếp tại đây, hoặc tải lần build gần nhất trên GitHub.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted
                            )
                            OutlinedButton(
                                onClick = onRefreshLatestRun,
                                border = BorderStroke(1.dp, palette.primaryAccent),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("check_latest_github_build_button")
                            ) {
                                Icon(Icons.Outlined.Refresh, contentDescription = null, tint = palette.primaryAccent, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Kiểm tra build gần nhất trên Git", color = palette.primaryAccent, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }

        // Sticky 2-Row Smart Copy Action Bar
        if (state.logLines.isNotEmpty() || state.errorBlocks.isNotEmpty() || state.pipelineState is PipelineState.Failed) {
            HorizontalDivider(thickness = 1.dp, color = palette.border)
            Surface(
                color = palette.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Row 1: Filters
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LogFilterChip(
                            label = "Tất cả",
                            selected = state.logFilter == LogFilter.ALL,
                            onClick = { onSelectLogFilter(LogFilter.ALL) }
                        )
                        LogFilterChip(
                            label = "Chỉ lỗi đỏ (${state.errorBlocks.size})",
                            selected = state.logFilter == LogFilter.ERRORS_ONLY,
                            onClick = { onSelectLogFilter(LogFilter.ERRORS_ONLY) }
                        )
                        LogFilterChip(
                            label = "Cảnh báo",
                            selected = state.logFilter == LogFilter.WARNINGS_ONLY,
                            onClick = { onSelectLogFilter(LogFilter.WARNINGS_ONLY) }
                        )
                        LogFilterChip(
                            label = "Step đang lỗi",
                            selected = state.logFilter == LogFilter.FAILED_STEP,
                            onClick = { onSelectLogFilter(LogFilter.FAILED_STEP) }
                        )
                    }

                    // Row 2: Smart Copy & AI Fix
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val failedPayload = (state.pipelineState as? PipelineState.Failed)?.let { f ->
                            buildString {
                                appendLine("[${f.stage}] ${f.errorSummary}")
                                if (f.fullLog.isNotBlank() && f.fullLog != f.errorSummary) appendLine(f.fullLog)
                                if (!f.githubJobUrl.isNullOrBlank()) appendLine("GitHub: ${f.githubJobUrl}")
                            }.trim()
                        }.orEmpty()
                        Button(
                            onClick = {
                                val errPayload = LogParser.formatAllErrorBlocks(state.errorBlocks, githubRunUrl)
                                copyToClipboard(
                                    context,
                                    "lỗi đỏ",
                                    errPayload
                                        .ifBlank { failedPayload }
                                        .ifBlank { filteredLines.joinToString("\n") { it.text } }
                                )
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.danger,
                                contentColor = palette.textPrimary
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("copy_red_errors_button")
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (state.errorBlocks.isNotEmpty()) "Copy lỗi đỏ (${state.errorBlocks.size})" else "Copy lỗi",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }

                        Box {
                            OutlinedButton(
                                onClick = { copyMenuExpanded = true },
                                border = BorderStroke(1.dp, palette.border),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("copy_options_button")
                            ) {
                                Text("Copy tùy chọn", style = MaterialTheme.typography.labelMedium)
                                Icon(Icons.Outlined.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            DropdownMenu(
                                expanded = copyMenuExpanded,
                                onDismissRequest = { copyMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Copy tất cả log đang xem") },
                                    onClick = {
                                        copyMenuExpanded = false
                                        copyToClipboard(context, "Visible Log", filteredLines.joinToString("\n") { it.text })
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Chỉ dòng đỏ thuần") },
                                    onClick = {
                                        copyMenuExpanded = false
                                        val redOnly = state.logLines.filter { it.level == LogLevel.ERROR }.joinToString("\n") { it.text }
                                        copyToClipboard(context, "Pure Red Lines", redOnly)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Copy kèm link GitHub Run") },
                                    onClick = {
                                        copyMenuExpanded = false
                                        val withLink = LogParser.formatAllErrorBlocks(state.errorBlocks, githubRunUrl)
                                        copyToClipboard(context, "Errors + Link", withLink)
                                    }
                                )
                            }
                        }

                        Button(
                            onClick = {
                                val text = LogParser.formatAllErrorBlocks(state.errorBlocks, githubRunUrl)
                                    .ifBlank { filteredLines.takeLast(40).joinToString("\n") { it.text } }
                                onSendErrorToAi(text)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.aiAccent,
                                contentColor = palette.background
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("ai_fix_errors_button")
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("AI sửa", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }

                        if (!githubRunUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { openExternalUrl(context, githubRunUrl) },
                                border = BorderStroke(1.dp, palette.border),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("open_github_run_button")
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Mở GitHub", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInstallPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showInstallPermissionDialog = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Cấp quyền cài đặt APK") },
            text = {
                Text(
                    text = "Android yêu cầu cấp quyền \"Cài đặt ứng dụng không xác định nguồn gốc\" cho DroidForge để cài trực tiếp file .apk vừa biên dịch từ GitHub.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textPrimary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showInstallPermissionDialog = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            runCatching {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }
                        }
                    }
                ) {
                    Text("Mở Cài đặt cấp quyền")
                }
            },
            dismissButton = {
                TextButton(onClick = { showInstallPermissionDialog = false }) {
                    Text("Để sau")
                }
            }
        )
    }
}

@Composable
private fun ModeSegmentButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    Surface(
        color = if (selected) palette.surfaceElevated else palette.surface,
        shape = RoundedCornerShape(8.dp),
        border = if (selected) BorderStroke(1.dp, palette.primaryAccent.copy(alpha = 0.6f)) else null,
        modifier = modifier
            .height(40.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) palette.primaryAccent else palette.textMuted,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) palette.textPrimary else palette.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HeroPipelineCard(
    state: IdeUiState,
    onStartPipeline: () -> Unit,
    onStopPipeline: () -> Unit,
    onCopyFailure: (String) -> Unit,
    onSendFailureToAi: (String) -> Unit,
    onInstallApk: (String) -> Unit,
    onRetryDownloadApk: (archiveDownloadUrl: String, artifactName: String, runHtmlUrl: String?) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val palette = LocalIdePalette.current
    val p = state.pipelineState

    val failedStageIndex = if (p is PipelineState.Failed) {
        when {
            p.stage.contains("Đồng bộ", ignoreCase = true) || p.stage.contains("sync", ignoreCase = true) -> 0
            p.stage.contains("Tải", ignoreCase = true) || p.stage.contains("Artifact", ignoreCase = true) -> 2
            p.stage.contains("Cloud", ignoreCase = true) || p.stage.contains("Spawndroid", ignoreCase = true) -> 3
            else -> 1
        }
    } else -1

    val activeStageIndex = when (p) {
        is PipelineState.Idle -> -1
        is PipelineState.Syncing -> 0
        is PipelineState.Building -> 1
        is PipelineState.DownloadingApk -> 2
        is PipelineState.ReadyToInstall -> 3
        is PipelineState.CloudRunning -> 3
        is PipelineState.CloudFinished -> 3
        is PipelineState.Failed -> failedStageIndex
    }

    val isRunning = p is PipelineState.Syncing || p is PipelineState.Building ||
        p is PipelineState.DownloadingApk || p is PipelineState.CloudRunning

    Surface(
        color = palette.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.runMode == RunMode.LOCAL_INSTALL) {
                            "Luồng A • Build & Xuất Artifact"
                        } else {
                            "Luồng B • Cloud Test (Spawndroid)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary
                    )
                    val statusSubtitle = when (p) {
                        is PipelineState.Idle -> "Sẵn sàng chạy workflow build-and-test.yml"
                        is PipelineState.Syncing -> "Đang đồng bộ ${p.changedFiles} file thay đổi (Delta SHA-1)..."
                        is PipelineState.Building -> "${p.stepLabel} • ${formatSeconds(p.elapsedSec)}"
                        is PipelineState.DownloadingApk -> "Đang tải APK từ GitHub (${(p.progress * 100).toInt()}%) • ${p.artifactName}"
                        is PipelineState.ReadyToInstall -> "Sẵn sàng • ${p.artifactName} (${formatBytes(p.sizeBytes)})"
                        is PipelineState.CloudRunning -> "Phiên ${p.sessionId} • ${p.status} (${formatSeconds(p.elapsedSec)})"
                        is PipelineState.CloudFinished -> p.summary
                        is PipelineState.Failed -> "${p.stage}: ${p.errorSummary}"
                    }
                    Text(
                        text = statusSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = when (p) {
                            is PipelineState.Failed -> palette.danger
                            is PipelineState.ReadyToInstall -> palette.success
                            is PipelineState.CloudFinished -> if (p.passed) palette.success else palette.danger
                            else -> palette.textMuted
                        }
                    )
                }

                if (state.runMode == RunMode.SPAWNDROID_CLOUD && state.spawndroidRemainingMinutes != null) {
                    val lowQuota = state.spawndroidRemainingMinutes <= 30
                    Surface(
                        color = if (lowQuota) palette.warningBlockBg else palette.surfaceElevated,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, if (lowQuota) palette.warning else palette.border)
                    ) {
                        Text(
                            text = "${state.spawndroidRemainingMinutes} phút",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (lowQuota) palette.warning else palette.textMuted,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // 4-step pipeline bar
            val stepLabels = listOf(
                "Đồng bộ",
                "Build APK",
                "Xuất artifact",
                if (state.runMode == RunMode.LOCAL_INSTALL) "Tải APK" else "Cloud Test"
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                stepLabels.forEachIndexed { idx, label ->
                    val failed = p is PipelineState.Failed && idx == failedStageIndex
                    val done = if (p is PipelineState.Failed) {
                        idx < failedStageIndex
                    } else {
                        activeStageIndex > idx || p is PipelineState.ReadyToInstall || p is PipelineState.CloudFinished
                    }
                    val active = activeStageIndex == idx && isRunning
                    val barColor = when {
                        failed -> palette.danger
                        done -> palette.success
                        active -> palette.primaryAccent
                        else -> palette.border
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .background(barColor, RoundedCornerShape(2.dp))
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (done || active) palette.textPrimary else palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isRunning) {
                    Button(
                        onClick = onStopPipeline,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.danger,
                            contentColor = palette.textPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("stop_pipeline_button")
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stop", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = onStartPipeline,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.primaryAccent,
                            contentColor = palette.background
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("start_pipeline_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (state.runMode == RunMode.LOCAL_INSTALL) "Build & Xuất Artifact" else "Build & Test Cloud",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (p is PipelineState.Failed) {
                val failureCopyText = buildString {
                    appendLine("[${p.stage}] ${p.errorSummary}")
                    if (p.fullLog.isNotBlank() && p.fullLog != p.errorSummary) appendLine(p.fullLog)
                    if (!p.githubJobUrl.isNullOrBlank()) appendLine("GitHub: ${p.githubJobUrl}")
                }.trim()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onCopyFailure(failureCopyText) },
                        border = BorderStroke(1.dp, palette.danger),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("hero_copy_failure_button")
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, tint = palette.danger, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy lỗi gửi ngay", color = palette.danger, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { onSendFailureToAi(failureCopyText) },
                        border = BorderStroke(1.dp, palette.aiAccent),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("hero_ai_fix_failure_button")
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = palette.aiAccent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("AI sửa", color = palette.aiAccent, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            if (p is PipelineState.DownloadingApk) {
                LinearProgressIndicator(
                    progress = { p.progress.coerceIn(0.05f, 1f) },
                    color = palette.primaryAccent,
                    trackColor = palette.border,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                )
            }

            if (p is PipelineState.ReadyToInstall) {
                if (!p.localApkPath.isNullOrBlank()) {
                    Button(
                        onClick = { onInstallApk(p.localApkPath) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.success,
                            contentColor = palette.background
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("install_apk_now_button")
                    ) {
                        Icon(Icons.Outlined.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Cài đặt APK ngay (${formatBytes(p.sizeBytes)})",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (p.artifactDownloadUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onRetryDownloadApk(p.artifactDownloadUrl, p.artifactName, p.runHtmlUrl) },
                            border = BorderStroke(1.dp, palette.primaryAccent),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("fetch_apk_from_git_button")
                        ) {
                            Icon(Icons.Outlined.CloudDownload, contentDescription = null, tint = palette.primaryAccent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Lấy APK từ Git",
                                color = palette.primaryAccent,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    if (!p.runHtmlUrl.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = { onOpenUrl(p.runHtmlUrl) },
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("open_artifact_github_button")
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Mở GitHub",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }

            if (p is PipelineState.CloudRunning && !p.runUrl.isNullOrBlank()) {
                OutlinedButton(
                    onClick = { onOpenUrl(p.runUrl) },
                    border = BorderStroke(1.dp, palette.primaryAccent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Mở Web Report Spawndroid")
                }
            } else if (p is PipelineState.CloudFinished && !p.runUrl.isNullOrBlank()) {
                OutlinedButton(
                    onClick = { onOpenUrl(p.runUrl) },
                    border = BorderStroke(1.dp, palette.primaryAccent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Xem Web Report (${p.sessionId})")
                }
            }
        }
    }
}

@Composable
private fun StepItemRow(
    step: ActionStepInfo,
    onOpenGitHub: () -> Unit
) {
    val palette = LocalIdePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when {
            step.status == "in_progress" -> {
                CircularProgressIndicator(
                    color = palette.primaryAccent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
            }
            step.conclusion == "success" -> {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = palette.success, modifier = Modifier.size(16.dp))
            }
            step.conclusion == "failure" -> {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = palette.danger, modifier = Modifier.size(16.dp))
            }
            else -> {
                Icon(Icons.Outlined.Schedule, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
            }
        }

        Text(
            text = "${step.number}. ${step.name}",
            style = MaterialTheme.typography.bodySmall,
            color = if (step.conclusion == "failure") palette.danger else palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        if (step.durationSec > 0) {
            Text(
                text = "${step.durationSec}s",
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted
            )
        }

        if (!step.htmlUrl.isNullOrBlank()) {
            IconButton(
                onClick = onOpenGitHub,
                modifier = Modifier.testTag("open_step_github_${step.number}")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = "Mở step trên GitHub",
                    tint = palette.primaryAccent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun ErrorBlockCard(
    block: ErrorBlock,
    rangeAnchorLine: Int?,
    onCopyBlock: () -> Unit,
    onAnchorClick: (Int) -> Unit
) {
    val palette = LocalIdePalette.current
    Surface(
        color = palette.errorBlockBg,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, palette.danger.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${block.stepName} • Dòng ${block.startLineIndex + 1}..${block.endLineIndex + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.danger,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        color = palette.surfaceElevated,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { onAnchorClick(block.startLineIndex) }
                    ) {
                        Text(
                            text = if (rangeAnchorLine == null) "Từ đây →" else "→ Đến đây",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.warning,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Surface(
                        color = palette.surfaceElevated,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, palette.danger),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onCopyBlock)
                    ) {
                        Text(
                            text = "Copy cụm này",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Text(
                text = block.lines.joinToString("\n") { it.text },
                style = TerminalLogTextStyle,
                color = palette.textPrimary,
                modifier = Modifier.horizontalScroll(rememberScrollState())
            )
        }
    }
}

@Composable
private fun SingleAnnotatedLogViewer(lines: List<LogLine>) {
    val palette = LocalIdePalette.current
    val annotated = remember(lines) {
        buildAnnotatedString {
            lines.forEachIndexed { i, line ->
                val color = when (line.level) {
                    LogLevel.ERROR -> palette.danger
                    LogLevel.WARNING -> palette.warning
                    LogLevel.SECTION -> palette.primaryAccent
                    LogLevel.INFO -> palette.textPrimary
                }
                withStyle(SpanStyle(color = palette.textMuted)) {
                    append("%4d  ".format(line.index + 1))
                }
                withStyle(SpanStyle(color = color)) {
                    append(line.text)
                }
                if (i < lines.lastIndex) append('\n')
            }
        }
    }

    SelectionContainer(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .horizontalScroll(rememberScrollState())
            .padding(12.dp)
    ) {
        Text(
            text = annotated,
            style = TerminalLogTextStyle
        )
    }
}

@Composable
private fun LargeLogWebView(lines: List<LogLine>) {
    val palette = LocalIdePalette.current
    SelectionContainer {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .horizontalScroll(rememberScrollState())
                .padding(10.dp)
                .testTag("large_native_log_viewer")
        ) {
            items(lines, key = { it.index }) { line ->
                val color = when (line.level) {
                    LogLevel.ERROR -> palette.danger
                    LogLevel.WARNING -> palette.warning
                    LogLevel.SECTION -> palette.primaryAccent
                    LogLevel.INFO -> palette.textPrimary
                }
                Text(
                    text = "${line.index + 1}  ${line.text}",
                    style = TerminalLogTextStyle,
                    color = color,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun LogFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalIdePalette.current
    Surface(
        color = if (selected) palette.primaryAccent.copy(alpha = 0.2f) else palette.surfaceElevated,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, if (selected) palette.primaryAccent else palette.border),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) palette.primaryAccent else palette.textMuted,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Đã copy $label", Toast.LENGTH_SHORT).show()
}

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        context.startActivity(intent)
    }
}

private fun installApkFile(context: Context, apkFile: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

private fun formatSeconds(sec: Int): String {
    val m = sec / 60
    val s = sec % 60
    return "%02d:%02d".format(m, s)
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "GitHub Artifact"
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024f)
        else -> String.format("%.1f MB", bytes / (1024f * 1024f))
    }
}
