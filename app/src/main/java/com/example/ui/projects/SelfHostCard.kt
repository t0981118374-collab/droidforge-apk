package com.example.ui.projects

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalIdePalette

@Composable
fun SelfHostCard(
    hasBundledSelfSource: Boolean,
    selfSourceFileCount: Int,
    isSelfHostActive: Boolean,
    onOpenSelfHost: () -> Unit,
    onRestoreSelfHost: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!hasBundledSelfSource) return

    val palette = LocalIdePalette.current
    var showConfirmRestore by remember { mutableStateOf(false) }

    Surface(
        color = palette.surfaceElevated,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, palette.aiAccent.copy(alpha = 0.7f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("self_host_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .background(
                            color = palette.aiAccent.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp)
                        )
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Terminal,
                        contentDescription = "Mã nguồn DroidForge tự biên dịch",
                        tint = palette.aiAccent,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "DroidForge Self-Host",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary
                        )
                        Surface(
                            color = palette.aiAccent.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = if (selfSourceFileCount > 0) "$selfSourceFileCount file" else "Có sẵn",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.aiAccent,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "APK này chứa sẵn mã nguồn của chính nó (không kèm key/.env). Mở để chỉnh sửa bằng AI, đẩy lên GitHub và tự biên dịch lại APK.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onOpenSelfHost,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.aiAccent,
                        contentColor = palette.background
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_self_host_button")
                ) {
                    Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isSelfHostActive) "Đang mở" else "Mở mã nguồn",
                        fontWeight = FontWeight.SemiBold
                    )
                }
                OutlinedButton(
                    onClick = { showConfirmRestore = true },
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("restore_self_host_button")
                ) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Khôi phục từ APK",
                        color = palette.textPrimary,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }

    if (showConfirmRestore) {
        AlertDialog(
            onDismissRequest = { showConfirmRestore = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Khôi phục mã nguồn gốc?") },
            text = {
                Text(
                    text = "Các thay đổi hiện tại trong dự án \"DroidForge Self-Host\" sẽ được ghi đè bằng bản mã nguồn gốc đóng gói trong APK này. Cấu hình GitHub repo & Vault sẽ được giữ nguyên.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmRestore = false
                        onRestoreSelfHost()
                    },
                    modifier = Modifier.testTag("confirm_restore_self_host_button")
                ) {
                    Text("Khôi phục", color = palette.warning)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmRestore = false }) {
                    Text("Hủy")
                }
            }
        )
    }
}
