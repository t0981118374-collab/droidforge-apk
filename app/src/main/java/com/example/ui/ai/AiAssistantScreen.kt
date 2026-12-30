package com.example.ui.ai

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.model.AiPatchProposal
import com.example.model.ChatMessage
import com.example.model.IdeUiState
import com.example.model.PatchStatus
import com.example.model.SnapshotEntry
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalIdePalette

@Composable
fun AiAssistantScreen(
    state: IdeUiState,
    onSelectModel: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectGeminiKey: (String) -> Unit,
    onOpenVault: () -> Unit,
    onToggleAttachLog: () -> Unit,
    onToggleAiBackgroundMode: () -> Unit,
    onSendMessage: (String) -> Unit,
    onStopAi: () -> Unit,
    onClearChat: () -> Unit,
    onResendMessage: (messageId: String, newText: String) -> Unit,
    onUpdateAiSettings: (
        systemPrompt: String,
        useSystemPrompt: Boolean,
        thinkingBudget: Int,
        temperature: Float,
        maxOutputTokens: Int
    ) -> Unit,
    onOpenDiff: (AiPatchProposal) -> Unit,
    onApplyPatch: (String) -> Unit,
    onRejectPatch: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onRevertSnapshot: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    val context = LocalContext.current
    var inputText by remember { mutableStateOf("") }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var keyMenuExpanded by remember { mutableStateOf(false) }
    var showSnapshotDialog by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var notificationPromptedOnce by remember { mutableStateOf(false) }
    var pendingPromptForPermission by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        val pending = pendingPromptForPermission
        pendingPromptForPermission = null
        if (!pending.isNullOrBlank()) {
            onSendMessage(pending)
        }
    }

    val activeProject = state.projects.firstOrNull { it.id == state.activeProjectId }
    val activeKeyEntry = state.vaultKeys.geminiKeys.firstOrNull {
        it.id == state.vaultKeys.activeGeminiKeyId
    }

    fun copyToClipboard(label: String, text: String, toastMessage: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
    }

    fun triggerSend(toSend: String) {
        val needsNotificationPrompt = state.aiBackgroundModeEnabled &&
            !notificationPromptedOnce &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        if (needsNotificationPrompt) {
            notificationPromptedOnce = true
            pendingPromptForPermission = toSend
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onSendMessage(toSend)
        }
    }

    LaunchedEffect(state.chatMessages.size) {
        if (state.chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(state.chatMessages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .imePadding()
    ) {
        // Top Bar: Model selector + Key switcher + Settings + New Chat
        Surface(
            color = palette.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Model Selector
                    Box(modifier = Modifier.weight(1f)) {
                        Surface(
                            color = palette.surfaceElevated,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, palette.aiAccent.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { modelMenuExpanded = true }
                                .testTag("gemini_model_selector")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    tint = palette.aiAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = state.selectedGeminiModel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    imageVector = Icons.Outlined.ExpandMore,
                                    contentDescription = "Chọn model",
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = modelMenuExpanded,
                            onDismissRequest = { modelMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Outlined.Refresh,
                                            contentDescription = null,
                                            tint = palette.primaryAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            if (state.isLoadingModels) "Đang tải mô hình..."
                                            else "Tải toàn bộ mô hình từ API Key",
                                            color = palette.primaryAccent
                                        )
                                    }
                                },
                                onClick = { onRefreshModels() }
                            )
                            HorizontalDivider(thickness = 1.dp, color = palette.border)
                            state.availableGeminiModels.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = option.id,
                                                    color = if (option.id == state.selectedGeminiModel) palette.aiAccent else palette.textPrimary,
                                                    fontWeight = if (option.id == state.selectedGeminiModel) FontWeight.Bold else FontWeight.Normal
                                                )
                                                if (option.displayName != option.id) {
                                                    Text(
                                                        text = option.displayName,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = palette.textMuted
                                                    )
                                                }
                                            }
                                            Text(
                                                text = if (option.isFreeTierFriendly) "FREE" else "PRO",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (option.isFreeTierFriendly) palette.success else palette.warning
                                            )
                                        }
                                    },
                                    onClick = {
                                        modelMenuExpanded = false
                                        onSelectModel(option.id)
                                    }
                                )
                            }
                        }
                    }

                    // Active Gemini API Key Switcher
                    Box {
                        Surface(
                            color = palette.surfaceElevated,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(
                                1.dp,
                                if (activeKeyEntry != null) palette.primaryAccent.copy(alpha = 0.5f) else palette.warning
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { keyMenuExpanded = true }
                                .testTag("gemini_key_switcher")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Key,
                                    contentDescription = null,
                                    tint = if (activeKeyEntry != null) palette.primaryAccent else palette.warning,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = activeKeyEntry?.label ?: "Key",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textPrimary,
                                    maxLines = 1
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = keyMenuExpanded,
                            onDismissRequest = { keyMenuExpanded = false }
                        ) {
                            state.vaultKeys.geminiKeys.forEach { entry ->
                                val isSelected = entry.id == state.vaultKeys.activeGeminiKeyId
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "${entry.label} (•••${entry.apiKey.takeLast(4)})",
                                            color = if (isSelected) palette.primaryAccent else palette.textPrimary,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        keyMenuExpanded = false
                                        onSelectGeminiKey(entry.id)
                                    }
                                )
                            }
                            HorizontalDivider(thickness = 1.dp, color = palette.border)
                            DropdownMenuItem(
                                text = { Text("Quản lý / Đổi API Key trong Vault", color = palette.aiAccent) },
                                onClick = {
                                    keyMenuExpanded = false
                                    onOpenVault()
                                }
                            )
                        }
                    }

                    // Per-project AI Settings Button
                    IconButton(
                        onClick = { showSettingsSheet = true },
                        modifier = Modifier.testTag("ai_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "Cài đặt AI theo dự án",
                            tint = palette.aiAccent
                        )
                    }

                    // New Chat / Clear Conversation Button
                    IconButton(
                        onClick = {
                            if (state.chatMessages.size > 1) {
                                showClearConfirm = true
                            } else {
                                onClearChat()
                            }
                        },
                        modifier = Modifier.testTag("ai_new_chat_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteSweep,
                            contentDescription = "Cuộc trò chuyện mới",
                            tint = palette.textMuted
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    state.activeFilePath?.let { path ->
                        ContextChip(
                            label = path.substringAfterLast('/'),
                            active = true,
                            onClick = { onOpenFile(path) }
                        )
                    }
                    ContextChip(
                        label = if (state.errorBlocks.isNotEmpty()) {
                            "Đính kèm lỗi build (${state.errorBlocks.size})"
                        } else {
                            "Đính kèm log gần nhất"
                        },
                        active = state.attachLatestLogToAi,
                        onClick = onToggleAttachLog
                    )
                    ContextChip(
                        label = if (state.aiBackgroundModeEnabled) "Chạy ngầm: BẬT" else "Chạy ngầm: TẮT",
                        active = state.aiBackgroundModeEnabled,
                        onClick = onToggleAiBackgroundMode,
                        modifier = Modifier.testTag("ai_background_mode_chip")
                    )
                    if (state.snapshots.isNotEmpty()) {
                        ContextChip(
                            label = "Hoàn tác (${state.snapshots.size})",
                            active = false,
                            onClick = { showSnapshotDialog = true },
                            modifier = Modifier.testTag("ai_snapshot_undo_button")
                        )
                    }
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = palette.border)

        // Chat Messages List
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            items(state.chatMessages, key = { it.id }) { msg ->
                ChatBubbleItem(
                    message = msg,
                    patches = state.pendingPatches.filter { it.id in msg.patchIds },
                    onCopyCode = { code ->
                        copyToClipboard("AI Code", code, "Đã copy code")
                    },
                    onCopyMessage = { text ->
                        copyToClipboard("AI Chat", text, "Đã copy tin nhắn")
                    },
                    onResend = {
                        onResendMessage(msg.id, msg.text)
                    },
                    onEditAndResend = {
                        editingMessage = msg
                    },
                    onOpenDiff = onOpenDiff,
                    onApplyPatch = onApplyPatch,
                    onRejectPatch = onRejectPatch,
                    onOpenFile = onOpenFile
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = palette.border)

        // Bottom Input Bar
        Surface(
            color = palette.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onToggleAttachLog,
                    modifier = Modifier.testTag("ai_attach_log_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AttachFile,
                        contentDescription = "Đính kèm log lỗi",
                        tint = if (state.attachLatestLogToAi) palette.aiAccent else palette.textMuted
                    )
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Yêu cầu Gemini đọc/sửa code...") },
                    minLines = 1,
                    maxLines = 4,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_prompt_input")
                )

                if (state.isAiThinking) {
                    Surface(
                        color = palette.danger,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .size(48.dp)
                            .clickable(onClick = onStopAi)
                            .testTag("ai_stop_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Stop,
                                contentDescription = "Dừng phản hồi AI",
                                tint = palette.background,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        color = if (inputText.isNotBlank()) palette.aiAccent else palette.surfaceElevated,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .size(48.dp)
                            .clickable(enabled = inputText.isNotBlank()) {
                                val toSend = inputText
                                inputText = ""
                                triggerSend(toSend)
                            }
                            .testTag("ai_send_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Gửi cho AI",
                                tint = if (inputText.isNotBlank()) palette.background else palette.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        AiSettingsSheet(
            project = activeProject,
            selectedModel = state.selectedGeminiModel,
            availableModels = state.availableGeminiModels,
            onSelectModel = onSelectModel,
            onDismiss = { showSettingsSheet = false },
            onSave = onUpdateAiSettings
        )
    }

    if (showSnapshotDialog) {
        SnapshotUndoDialog(
            snapshots = state.snapshots,
            onDismiss = { showSnapshotDialog = false },
            onRevert = { id ->
                showSnapshotDialog = false
                onRevertSnapshot(id)
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Bắt đầu cuộc trò chuyện mới?") },
            text = {
                Text(
                    "Toàn bộ lịch sử chat hiện tại sẽ được làm mới. Cài đặt AI của dự án vẫn được giữ nguyên.",
                    color = palette.textMuted
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirm = false
                        onClearChat()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.danger,
                        contentColor = palette.background
                    ),
                    modifier = Modifier.testTag("confirm_clear_chat_button")
                ) {
                    Text("Xóa chat")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    editingMessage?.let { msg ->
        EditAndResendDialog(
            initialText = msg.text,
            onDismiss = { editingMessage = null },
            onConfirm = { updatedText ->
                editingMessage = null
                onResendMessage(msg.id, updatedText)
            }
        )
    }
}

@Composable
private fun ChatBubbleItem(
    message: ChatMessage,
    patches: List<AiPatchProposal>,
    onCopyCode: (String) -> Unit,
    onCopyMessage: (String) -> Unit,
    onResend: () -> Unit,
    onEditAndResend: () -> Unit,
    onOpenDiff: (AiPatchProposal) -> Unit,
    onApplyPatch: (String) -> Unit,
    onRejectPatch: (String) -> Unit,
    onOpenFile: (String) -> Unit
) {
    val palette = LocalIdePalette.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.isUser) Alignment.End else Alignment.Start
    ) {
        if (message.toolChips.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                message.toolChips.forEach { chip ->
                    Surface(
                        color = palette.surfaceElevated,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, palette.aiAccent.copy(alpha = 0.4f))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            if (chip.isCompleted) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = palette.success,
                                    modifier = Modifier.size(13.dp)
                                )
                            } else {
                                CircularProgressIndicator(
                                    color = palette.aiAccent,
                                    strokeWidth = 1.5.dp,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = chip.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textMuted
                            )
                        }
                    }
                }
            }
        }

        Surface(
            color = if (message.isUser) palette.surfaceElevated else palette.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(
                1.dp,
                if (message.isError) palette.danger.copy(alpha = 0.7f) else palette.border
            ),
            modifier = Modifier.widthIn(max = 560.dp)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (message.attachedContext.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        message.attachedContext.forEach { tag ->
                            Surface(
                                color = palette.background,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, palette.border)
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.primaryAccent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                val segments = remember(message.text) { splitMarkdownCodeBlocks(message.text) }
                segments.forEach { seg ->
                    if (seg.isCode) {
                        Surface(
                            color = palette.background,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(palette.surfaceElevated)
                                        .padding(start = 10.dp, end = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = seg.language.ifBlank { "code" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textMuted
                                    )
                                    TextButton(
                                        onClick = { onCopyCode(seg.content) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("copy_code_block_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = "Copy code",
                                            tint = palette.primaryAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "Copy",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.primaryAccent
                                        )
                                    }
                                }
                                SelectionContainer {
                                    Text(
                                        text = seg.content,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textPrimary,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(10.dp)
                                    )
                                }
                            }
                        }
                    } else if (seg.content.isNotBlank()) {
                        SelectionContainer {
                            Text(
                                text = seg.content,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (message.isError) palette.danger else palette.textPrimary
                            )
                        }
                    }
                }
            }
        }

        // Standard chat actions row: Copy (all messages), Retry & Edit (user messages)
        Row(
            modifier = Modifier.padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BubbleActionButton(
                icon = Icons.Outlined.ContentCopy,
                label = "Copy",
                contentDescription = "Copy tin nhắn",
                onClick = { onCopyMessage(message.text) },
                modifier = Modifier.testTag("copy_message_button")
            )
            if (message.isUser) {
                BubbleActionButton(
                    icon = Icons.Outlined.Replay,
                    label = "Gửi lại",
                    contentDescription = "Gửi lại câu hỏi",
                    onClick = onResend,
                    modifier = Modifier.testTag("resend_message_button")
                )
                BubbleActionButton(
                    icon = Icons.Outlined.Edit,
                    label = "Sửa",
                    contentDescription = "Sửa và gửi lại",
                    onClick = onEditAndResend,
                    modifier = Modifier.testTag("edit_message_button")
                )
            }
        }

        patches.forEach { patch ->
            Spacer(Modifier.height(8.dp))
            AiPatchCard(
                patch = patch,
                onOpenDiff = { onOpenDiff(patch) },
                onApply = { onApplyPatch(patch.id) },
                onReject = { onRejectPatch(patch.id) },
                onOpenFile = { onOpenFile(patch.filePath) }
            )
        }
    }
}

@Composable
private fun BubbleActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = palette.textMuted,
            modifier = Modifier.size(15.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textMuted
        )
    }
}

@Composable
private fun EditAndResendDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val palette = LocalIdePalette.current
    var editedText by remember(initialText) { mutableStateOf(initialText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceElevated,
        title = { Text("Sửa & gửi lại câu hỏi") },
        text = {
            OutlinedTextField(
                value = editedText,
                onValueChange = { editedText = it },
                minLines = 3,
                maxLines = 8,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_resend_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(editedText) },
                enabled = editedText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.aiAccent,
                    contentColor = palette.background
                ),
                modifier = Modifier.testTag("confirm_edit_resend_button")
            ) {
                Text("Gửi lại", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        }
    )
}

@Composable
private fun AiPatchCard(
    patch: AiPatchProposal,
    onOpenDiff: () -> Unit,
    onApply: () -> Unit,
    onReject: () -> Unit,
    onOpenFile: () -> Unit
) {
    val palette = LocalIdePalette.current
    val accentColor = palette.aiAccent

    Surface(
        color = palette.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDiff)
            .drawBehind {
                drawRect(
                    color = accentColor,
                    topLeft = Offset.Zero,
                    size = Size(3.dp.toPx(), size.height)
                )
            }
            .testTag("ai_patch_card_${patch.id}")
    ) {
        Column(
            modifier = Modifier.padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = patch.filePath.substringAfterLast('/'),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "+${patch.addedLines}",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.success
                    )
                    Text(
                        text = "-${patch.removedLines}",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.danger
                    )
                }
            }

            if (patch.summary.isNotBlank()) {
                Text(
                    text = patch.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            }

            Text(
                text = "Chạm để xem Diff chi tiết",
                style = MaterialTheme.typography.labelMedium,
                color = palette.aiAccent
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onReject,
                    enabled = patch.status == PatchStatus.PENDING,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Từ chối", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onOpenFile,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Mở file", style = MaterialTheme.typography.labelMedium)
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
                ) {
                    Text(
                        text = when (patch.status) {
                            PatchStatus.PENDING -> "Áp dụng"
                            PatchStatus.APPLIED -> "Đã sửa"
                            PatchStatus.REJECTED -> "Đã hủy"
                            PatchStatus.REVERTED -> "Hoàn tác"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ContextChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    Surface(
        color = if (active) palette.primaryAccent.copy(alpha = 0.16f) else palette.surfaceElevated,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, if (active) palette.primaryAccent else palette.border),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) palette.primaryAccent else palette.textMuted,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun SnapshotUndoDialog(
    snapshots: List<SnapshotEntry>,
    onDismiss: () -> Unit,
    onRevert: (String) -> Unit
) {
    val palette = LocalIdePalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceElevated,
        title = { Text("Lịch sử Snapshot (.ai_history)") },
        text = {
            LazyColumn(
                modifier = Modifier.height(260.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(snapshots, key = { it.id }) { snap ->
                    Surface(
                        color = palette.surface,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onRevert(snap.id) }
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = snap.filePath,
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.primaryAccent
                            )
                            Text(
                                text = snap.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        }
    )
}

private data class MessageSegment(val isCode: Boolean, val language: String, val content: String)

private fun splitMarkdownCodeBlocks(raw: String): List<MessageSegment> {
    val regex = Regex("""```([a-zA-Z0-9_+-]*)\n([\s\S]*?)```""")
    val out = mutableListOf<MessageSegment>()
    var lastEnd = 0
    for (match in regex.findAll(raw)) {
        if (match.range.first > lastEnd) {
            val prose = raw.substring(lastEnd, match.range.first).trim()
            if (prose.isNotEmpty()) out.add(MessageSegment(false, "", prose))
        }
        out.add(
            MessageSegment(
                isCode = true,
                language = match.groupValues[1],
                content = match.groupValues[2].trimEnd()
            )
        )
        lastEnd = match.range.last + 1
    }
    if (lastEnd < raw.length) {
        val tail = raw.substring(lastEnd)
        val unclosedMatch = Regex("""```([a-zA-Z0-9_+-]*)\n([\s\S]*)$""").find(tail)
        if (unclosedMatch != null) {
            val before = tail.substring(0, unclosedMatch.range.first).trim()
            if (before.isNotEmpty()) out.add(MessageSegment(false, "", before))
            out.add(
                MessageSegment(
                    isCode = true,
                    language = unclosedMatch.groupValues[1],
                    content = unclosedMatch.groupValues[2].trimEnd()
                )
            )
        } else {
            val trimmedTail = tail.trim()
            if (trimmedTail.isNotEmpty()) out.add(MessageSegment(false, "", trimmedTail))
        }
    }
    return out
}
