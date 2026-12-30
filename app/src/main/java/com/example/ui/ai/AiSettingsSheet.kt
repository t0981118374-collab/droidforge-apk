package com.example.ui.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.DEFAULT_DROIDFORGE_SYSTEM_PROMPT
import com.example.model.GeminiModelOption
import com.example.model.ProjectConfig
import com.example.ui.theme.LocalIdePalette
import java.util.Locale

private val THINKING_PRESETS = listOf(
    -1 to "Tự động",
    0 to "Tắt",
    1024 to "Thấp",
    4096 to "Vừa",
    8192 to "Cao"
)

private val MAX_TOKEN_PRESETS = listOf(2048, 4096, 8192)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSettingsSheet(
    project: ProjectConfig?,
    selectedModel: String,
    availableModels: List<GeminiModelOption>,
    onSelectModel: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (
        systemPrompt: String,
        useSystemPrompt: Boolean,
        thinkingBudget: Int,
        temperature: Float,
        maxOutputTokens: Int
    ) -> Unit
) {
    val palette = LocalIdePalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var useSystemPrompt by remember(project?.id) {
        mutableStateOf(project?.useAiSystemPrompt ?: true)
    }
    var systemPrompt by remember(project?.id) {
        mutableStateOf(project?.aiSystemPrompt?.ifBlank { DEFAULT_DROIDFORGE_SYSTEM_PROMPT } ?: DEFAULT_DROIDFORGE_SYSTEM_PROMPT)
    }
    var thinkingBudget by remember(project?.id) {
        mutableIntStateOf(project?.aiThinkingBudget ?: -1)
    }
    var temperature by remember(project?.id) {
        mutableFloatStateOf((project?.aiTemperature ?: 0.3f).coerceIn(0f, 1.5f))
    }
    var maxOutputTokens by remember(project?.id) {
        mutableIntStateOf(project?.aiMaxOutputTokens ?: 4096)
    }
    var localModel by remember(selectedModel) { mutableStateOf(selectedModel) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = palette.aiAccent
                )
                Column {
                    Text(
                        text = "Cài đặt AI theo dự án",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = project?.name ?: "Dự án hiện tại",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }
            }

            // Free Tier note
            Surface(
                color = palette.primaryAccent.copy(alpha = 0.1f),
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, palette.primaryAccent.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = palette.primaryAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Gói Gemini Free hỗ trợ Quy tắc chính (system_instruction), chọn model, nhiệt độ, maxOutputTokens và mức suy luận trên các model hỗ trợ (Gemini 2.5+) trong hạn mức RPM/RPD. Mức suy luận cao tiêu tốn quota nhanh hơn.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textPrimary
                    )
                }
            }

            // Model selection chips
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Mô hình AI",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableModels.forEach { option ->
                        val active = option.id == localModel
                        SettingOptionChip(
                            label = if (option.isFreeTierFriendly) option.id else "${option.id} (PRO)",
                            selected = active,
                            onClick = { localModel = option.id },
                            modifier = Modifier.testTag("ai_setting_model_${option.id}")
                        )
                    }
                }
            }

            HorizontalDivider(color = palette.border)

            // System Prompt toggle + editor
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Quy tắc chính / Prompt khởi động",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Gửi ngầm qua API system_instruction, KHÔNG bao giờ tự dán vào ô chat.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                    Switch(
                        checked = useSystemPrompt,
                        onCheckedChange = { useSystemPrompt = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = palette.aiAccent),
                        modifier = Modifier.testTag("toggle_system_prompt_switch")
                    )
                }

                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    enabled = useSystemPrompt,
                    label = { Text("Hướng dẫn môi trường & quy tắc cho AI") },
                    minLines = 4,
                    maxLines = 8,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("system_prompt_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            systemPrompt = DEFAULT_DROIDFORGE_SYSTEM_PROMPT
                            useSystemPrompt = true
                        },
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("restore_default_prompt_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Mẫu DroidForge", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { systemPrompt = "" },
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("clear_system_prompt_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Xóa trắng", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            HorizontalDivider(color = palette.border)

            // Thinking budget
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Mức độ suy luận (thinkingBudget)",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary
                )
                Text(
                    text = "Nếu model không hỗ trợ thinkingConfig, app sẽ tự thử lại an toàn mà không gửi tham số này.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    THINKING_PRESETS.forEach { (budget, label) ->
                        val suffix = if (budget > 0) " ($budget)" else ""
                        SettingOptionChip(
                            label = "$label$suffix",
                            selected = thinkingBudget == budget,
                            onClick = { thinkingBudget = budget },
                            modifier = Modifier.testTag("thinking_budget_$budget")
                        )
                    }
                }
            }

            // Temperature slider
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Nhiệt độ (temperature)",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textPrimary
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f", temperature),
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.aiAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "Thấp (0.0–0.4): chính xác cho code. Cao (0.7–1.5): sáng tạo hơn.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
                Slider(
                    value = temperature,
                    onValueChange = { temperature = (it * 10f).toInt() / 10f },
                    valueRange = 0f..1.5f,
                    steps = 14,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.aiAccent,
                        activeTrackColor = palette.aiAccent
                    ),
                    modifier = Modifier.testTag("ai_temperature_slider")
                )
            }

            // Max Output Tokens
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Giới hạn độ dài phản hồi (maxOutputTokens)",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MAX_TOKEN_PRESETS.forEach { tokens ->
                        SettingOptionChip(
                            label = "$tokens tokens",
                            selected = maxOutputTokens == tokens,
                            onClick = { maxOutputTokens = tokens },
                            modifier = Modifier.testTag("max_tokens_$tokens")
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("cancel_ai_settings_button")
                ) {
                    Text("Đóng")
                }
                Button(
                    onClick = {
                        if (localModel != selectedModel) {
                            onSelectModel(localModel)
                        }
                        val promptToSave = if (systemPrompt.trim() == DEFAULT_DROIDFORGE_SYSTEM_PROMPT.trim()) {
                            ""
                        } else {
                            systemPrompt
                        }
                        onSave(promptToSave, useSystemPrompt, thinkingBudget, temperature, maxOutputTokens)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.aiAccent,
                        contentColor = palette.background
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("save_ai_settings_button")
                ) {
                    Text("Lưu cài đặt", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SettingOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    Surface(
        color = if (selected) palette.aiAccent.copy(alpha = 0.2f) else palette.surfaceElevated,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, if (selected) palette.aiAccent else palette.border),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) palette.aiAccent else palette.textPrimary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}
