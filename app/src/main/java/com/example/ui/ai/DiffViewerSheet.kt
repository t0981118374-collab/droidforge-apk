package com.example.ui.ai

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AiPatchProposal
import com.example.model.PatchStatus
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalIdePalette

private enum class DiffOp { CONTEXT, ADDED, DELETED }

private data class DiffRow(val op: DiffOp, val lineNumber: Int, val text: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiffViewerSheet(
    patch: AiPatchProposal,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
    onReject: () -> Unit,
    onOpenFile: () -> Unit
) {
    val palette = LocalIdePalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val diffRows = remember(patch.id) { buildSimpleDiff(patch.beforeContent, patch.afterContent) }

    BackHandler(onBack = onDismiss)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceElevated,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = patch.filePath.substringAfterLast('/'),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "${patch.filePath}  •  +${patch.addedLines} / -${patch.removedLines}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Đóng Diff", tint = palette.textMuted)
                }
            }

            if (patch.summary.isNotBlank()) {
                Text(
                    text = patch.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.aiAccent
                )
            }

            Surface(
                color = palette.background,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 380.dp)
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 8.dp)
                ) {
                    diffRows.forEach { row ->
                        val bgColor = when (row.op) {
                            DiffOp.ADDED -> palette.diffAddedBg
                            DiffOp.DELETED -> palette.diffDeletedBg
                            DiffOp.CONTEXT -> palette.background
                        }
                        val prefix = when (row.op) {
                            DiffOp.ADDED -> "+"
                            DiffOp.DELETED -> "-"
                            DiffOp.CONTEXT -> " "
                        }
                        val textColor = when (row.op) {
                            DiffOp.ADDED -> palette.success
                            DiffOp.DELETED -> palette.danger
                            DiffOp.CONTEXT -> palette.textPrimary
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(bgColor)
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "%4d %s ".format(row.lineNumber, prefix),
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted
                            )
                            Text(
                                text = row.text,
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = textColor
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = palette.border)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onReject,
                    enabled = patch.status == PatchStatus.PENDING,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("diff_reject_button")
                ) {
                    Text("Từ chối", color = palette.danger)
                }

                OutlinedButton(
                    onClick = onOpenFile,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("diff_open_file_button")
                ) {
                    Text("Mở file", color = palette.textPrimary)
                }

                Button(
                    onClick = onApply,
                    enabled = patch.status == PatchStatus.PENDING,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.success,
                        contentColor = palette.background
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("diff_apply_button")
                ) {
                    Text(
                        text = if (patch.status == PatchStatus.APPLIED) "Đã áp dụng" else "Áp dụng",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

private fun buildSimpleDiff(before: String, after: String): List<DiffRow> {
    val beforeLines = before.lines()
    val afterLines = after.lines()
    val rows = mutableListOf<DiffRow>()

    var prefix = 0
    while (prefix < beforeLines.size && prefix < afterLines.size && beforeLines[prefix] == afterLines[prefix]) {
        prefix++
    }
    var suffix = 0
    while (
        suffix < (beforeLines.size - prefix) &&
        suffix < (afterLines.size - prefix) &&
        beforeLines[beforeLines.size - 1 - suffix] == afterLines[afterLines.size - 1 - suffix]
    ) {
        suffix++
    }

    val contextStart = (prefix - 3).coerceAtLeast(0)
    for (i in contextStart until prefix) {
        rows.add(DiffRow(DiffOp.CONTEXT, i + 1, beforeLines[i]))
    }
    for (i in prefix until (beforeLines.size - suffix)) {
        rows.add(DiffRow(DiffOp.DELETED, i + 1, beforeLines[i]))
    }
    for (i in prefix until (afterLines.size - suffix)) {
        rows.add(DiffRow(DiffOp.ADDED, i + 1, afterLines[i]))
    }
    val tailStart = afterLines.size - suffix
    val tailEnd = (tailStart + 3).coerceAtMost(afterLines.size)
    for (i in tailStart until tailEnd) {
        rows.add(DiffRow(DiffOp.CONTEXT, i + 1, afterLines[i]))
    }
    return rows
}
