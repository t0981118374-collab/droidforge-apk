package com.example.ui.projects

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.GitPushConflictStrategy
import com.example.model.GitPushMode
import com.example.model.IdeUiState
import com.example.model.ProjectConfig
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalIdePalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitPushSheet(
    state: IdeUiState,
    activeProject: ProjectConfig?,
    onDismiss: () -> Unit,
    onConfirmPush: (
        mode: GitPushMode,
        selectedPaths: Set<String>,
        concurrency: Int,
        disable100Limit: Boolean,
        bypassLimitHeavyFiles: Set<String>,
        commitMessage: String,
        conflictStrategy: GitPushConflictStrategy
    ) -> Unit
) {
    val palette = LocalIdePalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var mode by remember { mutableStateOf(GitPushMode.VERSION_JSON_DIFF) }
    var conflictStrategy by remember { mutableStateOf(GitPushConflictStrategy.MERGE_OVERWRITE) }
    var showReplaceConfirmDialog by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf(setOf<String>()) }
    var concurrency by remember { mutableIntStateOf(2) }
    var showAdvancedSettings by remember { mutableStateOf(false) }
    var disable100Limit by remember { mutableStateOf(false) }
    var bypassLimitHeavyFiles by remember { mutableStateOf(setOf<String>()) }
    var commitMessage by remember { mutableStateOf("DroidForge update via version.json") }

    LaunchedEffect(state.versionComparisons) {
        selectedPaths = state.versionComparisons.filter { it.isNewerOrNew }.map { it.path }.toSet()
    }

    val candidatePaths = remember(mode, selectedPaths, state.versionComparisons) {
        when (mode) {
            GitPushMode.VERSION_JSON_DIFF -> state.versionComparisons.filter { it.isNewerOrNew }.map { it.path }
            GitPushMode.SELECTED_FILES -> selectedPaths.toList()
            GitPushMode.ALL_FILES -> state.versionComparisons.map { it.path }
        }
    }

    val isReplaceAll = conflictStrategy == GitPushConflictStrategy.REPLACE_ALL
    val (plannedCount, skippedCount) = remember(candidatePaths, disable100Limit, bypassLimitHeavyFiles, isReplaceAll) {
        if (disable100Limit || isReplaceAll) {
            candidatePaths.size to 0
        } else {
            val forced = candidatePaths.count { it in bypassLimitHeavyFiles }
            val normal = candidatePaths.count { it !in bypassLimitHeavyFiles }
            val planned = minOf(normal, 100) + forced
            val skipped = (normal - 100).coerceAtLeast(0)
            planned to skipped
        }
    }

    val isPushing = state.gitPushProgress.isRunning

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceElevated,
        contentColor = palette.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudUpload,
                    contentDescription = null,
                    tint = palette.primaryAccent,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Update lên Git (version.json)",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "${activeProject?.githubOwner.orEmpty()}/${activeProject?.githubRepo.orEmpty()} (${activeProject?.branch ?: "main"})",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.primaryAccent
                    )
                }
            }

            // Push mode chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SheetOptionChip(
                    label = "Theo version.json",
                    selected = mode == GitPushMode.VERSION_JSON_DIFF,
                    enabled = !isPushing,
                    onClick = {
                        mode = GitPushMode.VERSION_JSON_DIFF
                        selectedPaths = state.versionComparisons.filter { it.isNewerOrNew }.map { it.path }.toSet()
                    },
                    modifier = Modifier.testTag("push_mode_version_diff")
                )
                SheetOptionChip(
                    label = "Chọn từng file",
                    selected = mode == GitPushMode.SELECTED_FILES,
                    enabled = !isPushing,
                    onClick = { mode = GitPushMode.SELECTED_FILES },
                    modifier = Modifier.testTag("push_mode_selected")
                )
                SheetOptionChip(
                    label = "Toàn bộ dự án",
                    selected = mode == GitPushMode.ALL_FILES,
                    enabled = !isPushing,
                    onClick = {
                        mode = GitPushMode.ALL_FILES
                        selectedPaths = state.versionComparisons.map { it.path }.toSet()
                    },
                    modifier = Modifier.testTag("push_mode_all")
                )
            }

            // Conflict / target repository strategy selector
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Kho đích:",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textMuted
                    )
                    SheetOptionChip(
                        label = "Gộp & ghi đè trùng tên",
                        selected = !isReplaceAll,
                        enabled = !isPushing,
                        onClick = { conflictStrategy = GitPushConflictStrategy.MERGE_OVERWRITE },
                        modifier = Modifier.testTag("push_strategy_merge")
                    )
                    SheetOptionChip(
                        label = "Xóa sạch kho cũ rồi đẩy",
                        selected = isReplaceAll,
                        enabled = !isPushing,
                        isWarning = true,
                        onClick = {
                            conflictStrategy = GitPushConflictStrategy.REPLACE_ALL
                            mode = GitPushMode.ALL_FILES
                            selectedPaths = state.versionComparisons.map { it.path }.toSet()
                            disable100Limit = true
                        },
                        modifier = Modifier.testTag("push_strategy_replace")
                    )
                }
                Text(
                    text = if (isReplaceAll) {
                        "Commit mới chỉ giữ lại $plannedCount file này (mọi file cũ khác trên branch bị gỡ khỏi nhánh, vẫn còn trong lịch sử Git). Tự tắt giới hạn 100 file."
                    } else {
                        "Giữ nguyên các file khác trên kho. Nếu trùng tên file, bản trên máy sẽ ghi đè bản trên GitHub."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isReplaceAll) palette.warning else palette.textMuted
                )
            }

            // Concurrency Mode Selector (Tuần tự x1 / Song song x2 / Song ba x3)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Luồng đẩy:",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textMuted
                )
                SheetOptionChip(
                    label = "Tuần tự (x1)",
                    selected = concurrency == 1,
                    enabled = !isPushing,
                    onClick = { concurrency = 1 },
                    modifier = Modifier.testTag("push_concurrency_1")
                )
                SheetOptionChip(
                    label = "Song song (x2)",
                    selected = concurrency == 2,
                    enabled = !isPushing,
                    onClick = { concurrency = 2 },
                    modifier = Modifier.testTag("push_concurrency_2")
                )
                SheetOptionChip(
                    label = "Song ba (x3)",
                    selected = concurrency == 3,
                    enabled = !isPushing,
                    onClick = { concurrency = 3 },
                    modifier = Modifier.testTag("push_concurrency_3")
                )
            }

            // Advanced Settings Expandable Section
            Surface(
                color = palette.surface,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clickable(enabled = !isPushing) { showAdvancedSettings = !showAdvancedSettings }
                            .testTag("toggle_advanced_push_settings"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = null,
                                tint = palette.aiAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (disable100Limit) {
                                    "Cài đặt nâng cao • Đang tắt giới hạn 100 file"
                                } else {
                                    "Cài đặt nâng cao • Giới hạn 100 file/lượt"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (disable100Limit) palette.warning else palette.textPrimary
                            )
                        }
                        Icon(
                            imageVector = if (showAdvancedSettings) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = "Mở cài đặt nâng cao",
                            tint = palette.textMuted
                        )
                    }

                    if (showAdvancedSettings) {
                        HorizontalDivider(thickness = 1.dp, color = palette.border)
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Tắt giới hạn tối đa 100 file/lượt",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textPrimary
                                    )
                                    Text(
                                        text = "Mặc định chặn 100 file (bất kể x1/x2/x3) để tránh timeout. Bật nếu bạn muốn đẩy hết 1 lượt.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textMuted
                                    )
                                }
                                Switch(
                                    checked = disable100Limit,
                                    enabled = !isPushing,
                                    onCheckedChange = { disable100Limit = it },
                                    modifier = Modifier.testTag("disable_100_limit_switch")
                                )
                            }
                            Text(
                                text = "• Tự động commit & cập nhật version.json (nếu có) ngay sau mỗi 50 file và tại file cuối cùng.\n• Chạm nút \"Bất chấp\" trên từng file nặng tải lâu để luôn đẩy dù vượt giới hạn 100 file.",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.primaryAccent
                            )
                        }
                    }
                }
            }

            if (isPushing) {
                val p = state.gitPushProgress
                val fraction = if (p.totalCount > 0) p.uploadedCount.toFloat() / p.totalCount else 0.1f
                Surface(
                    color = palette.background,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, palette.primaryAccent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = p.statusLabel.ifBlank { "Đang đẩy..." },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.primaryAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${p.uploadedCount}/${p.totalCount} • ${p.checkpointsCommitted} mốc",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.success
                            )
                        }
                        LinearProgressIndicator(
                            progress = { fraction.coerceIn(0.05f, 1f) },
                            color = palette.success,
                            trackColor = palette.border,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )
                    }
                }
            } else if (state.isLoadingVersionDiff) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Đang so sánh version.json với kho Git...",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }
            } else if (state.versionComparisons.isEmpty()) {
                Text(
                    text = "Không có file nào trong dự án.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            } else {
                val newerCount = state.versionComparisons.count { it.isNewerOrNew }
                Text(
                    text = if (skippedCount > 0) {
                        "Mới hơn: $newerCount/${state.versionComparisons.size} • Lượt này đẩy $plannedCount file (chờ $skippedCount file cho lượt sau)."
                    } else {
                        "Mới hơn: $newerCount/${state.versionComparisons.size} • Cập nhật version.json mỗi 50 file & file cuối."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (skippedCount > 0) palette.warning else palette.textMuted
                )

                Surface(
                    color = palette.background,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 110.dp, max = 230.dp)
                ) {
                    LazyColumn {
                        items(state.versionComparisons, key = { it.path }) { item ->
                            val isChecked = when (mode) {
                                GitPushMode.VERSION_JSON_DIFF -> item.isNewerOrNew
                                GitPushMode.SELECTED_FILES -> item.path in selectedPaths
                                GitPushMode.ALL_FILES -> true
                            }
                            val isBypassPinned = item.path in bypassLimitHeavyFiles
                            val isHeavyFile = item.sizeBytes >= 100 * 1024 ||
                                item.path.endsWith(".so") ||
                                item.path.endsWith(".jar") ||
                                item.path.endsWith(".apk")

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isPushing) {
                                        mode = GitPushMode.SELECTED_FILES
                                        selectedPaths = if (item.path in selectedPaths) {
                                            selectedPaths - item.path
                                        } else {
                                            selectedPaths + item.path
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    enabled = !isPushing,
                                    onCheckedChange = { checked ->
                                        mode = GitPushMode.SELECTED_FILES
                                        selectedPaths = if (checked) {
                                            selectedPaths + item.path
                                        } else {
                                            selectedPaths - item.path
                                        }
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.path,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (item.isNewerOrNew) palette.textPrimary else palette.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${formatCompactSize(item.sizeBytes)} • v${item.localVersion}←v${item.remoteVersion}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (item.isNewerOrNew) palette.success else palette.textMuted
                                    )
                                }

                                // Heavy-file / bypass 100-limit toggle
                                Surface(
                                    color = when {
                                        isBypassPinned -> palette.warningBlockBg
                                        isHeavyFile -> palette.surfaceElevated
                                        else -> palette.surface
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        when {
                                            isBypassPinned -> palette.warning
                                            isHeavyFile -> palette.aiAccent.copy(alpha = 0.7f)
                                            else -> palette.border
                                        }
                                    ),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable(enabled = !isPushing) {
                                            bypassLimitHeavyFiles = if (isBypassPinned) {
                                                bypassLimitHeavyFiles - item.path
                                            } else {
                                                mode = GitPushMode.SELECTED_FILES
                                                selectedPaths = selectedPaths + item.path
                                                bypassLimitHeavyFiles + item.path
                                            }
                                        }
                                        .testTag("bypass_limit_${item.path}")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Bolt,
                                            contentDescription = "Đẩy file nặng bất chấp giới hạn 100 file",
                                            tint = if (isBypassPinned) palette.warning else palette.textMuted,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(Modifier.width(2.dp))
                                        Text(
                                            text = if (isBypassPinned) "Bất chấp" else if (isHeavyFile) "Nặng" else "Ưu tiên",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isBypassPinned) palette.warning else palette.textMuted
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(thickness = 1.dp, color = palette.border.copy(alpha = 0.5f))
                        }
                    }
                }
            }

            OutlinedTextField(
                value = commitMessage,
                onValueChange = { commitMessage = it },
                enabled = !isPushing,
                label = { Text("Commit message") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !isPushing,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .weight(0.32f)
                        .height(48.dp)
                ) {
                    Text("Đóng")
                }
                Button(
                    onClick = {
                        if (isReplaceAll) {
                            showReplaceConfirmDialog = true
                        } else {
                            onConfirmPush(
                                mode,
                                selectedPaths,
                                concurrency,
                                disable100Limit,
                                bypassLimitHeavyFiles,
                                commitMessage,
                                conflictStrategy
                            )
                        }
                    },
                    enabled = !isPushing && !state.isLoadingVersionDiff && plannedCount > 0,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isReplaceAll) palette.danger else palette.success,
                        contentColor = if (isReplaceAll) palette.textPrimary else palette.background
                    ),
                    modifier = Modifier
                        .weight(0.68f)
                        .height(48.dp)
                        .testTag("confirm_git_push_button")
                ) {
                    Text(
                        text = when {
                            isPushing -> "Đang đẩy (x$concurrency)..."
                            isReplaceAll -> "Xóa cũ & Đẩy $plannedCount file"
                            else -> "Đẩy $plannedCount file (x$concurrency)"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    if (showReplaceConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showReplaceConfirmDialog = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Xác nhận xóa sạch kho cũ?") },
            text = {
                Text(
                    text = "Nhánh ${activeProject?.branch ?: "main"} của ${activeProject?.githubOwner.orEmpty()}/${activeProject?.githubRepo.orEmpty()} sẽ được thay thế bằng $plannedCount file hiện tại. Các file cũ khác sẽ không còn trên nhánh này (nhưng vẫn khôi phục được qua lịch sử commit Git).",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showReplaceConfirmDialog = false
                        onConfirmPush(
                            mode,
                            selectedPaths,
                            concurrency,
                            true,
                            bypassLimitHeavyFiles,
                            commitMessage,
                            GitPushConflictStrategy.REPLACE_ALL
                        )
                    },
                    modifier = Modifier.testTag("confirm_replace_all_push_button")
                ) {
                    Text("Xóa cũ & Đẩy mới", color = palette.danger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showReplaceConfirmDialog = false }) {
                    Text("Hủy")
                }
            }
        )
    }
}

@Composable
private fun SheetOptionChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isWarning: Boolean = false
) {
    val palette = LocalIdePalette.current
    val accent = if (isWarning) palette.warning else palette.primaryAccent
    Surface(
        color = if (selected) accent.copy(alpha = 0.2f) else palette.surface,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, if (selected) accent else palette.border),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) accent else palette.textMuted,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        }
    }
}

private fun formatCompactSize(bytes: Long): String {
    return when {
        bytes < 1024 -> "${bytes}B"
        bytes < 1024 * 1024 -> "${bytes / 1024}KB"
        else -> String.format("%.1fMB", bytes / (1024f * 1024f))
    }
}
