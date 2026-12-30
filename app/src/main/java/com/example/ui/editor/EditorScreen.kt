package com.example.ui.editor

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.FileNode
import com.example.model.IdeUiState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalIdePalette
import kotlinx.coroutines.launch

@Composable
fun EditorScreen(
    state: IdeUiState,
    onOpenFile: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onCodeChanged: (String) -> Unit,
    onSelectionChanged: (String) -> Unit,
    onSaveFile: () -> Unit,
    onToggleWordWrap: () -> Unit,
    onOpenGitPushSheet: () -> Unit,
    onBuildAndRun: () -> Unit,
    onAskAi: () -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onCreateFile: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onImportZip: (Uri) -> Unit,
    onRenameBinary: (String) -> Unit,
    onReplaceBinary: (Uri) -> Unit,
    onDeleteBinary: (String) -> Unit,
    onExitProject: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val bridgeHandle = remember { EditorBridgeHandle() }

    var showNewFileDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newEntryPath by remember { mutableStateOf("") }

    val zipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportZip(uri)
    }
    val replaceBinaryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onReplaceBinary(uri)
    }

    if (drawerState.isOpen) {
        BackHandler {
            scope.launch { drawerState.close() }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = palette.surface,
                drawerContentColor = palette.textPrimary,
                modifier = Modifier.width(310.dp)
            ) {
                FileDrawerContent(
                    projectName = state.activeProjectName,
                    nodes = state.fileTree,
                    activeFilePath = state.activeFilePath,
                    searchQuery = state.fileSearchQuery,
                    onSearchChange = onSearchQueryChanged,
                    onNewFileClick = {
                        newEntryPath = "app/src/main/java/NewFile.kt"
                        showNewFileDialog = true
                    },
                    onNewFolderClick = {
                        newEntryPath = "app/src/main/cpp"
                        showNewFolderDialog = true
                    },
                    onImportZipClick = {
                        zipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                    },
                    onNodeClick = { node ->
                        if (!node.isDirectory) {
                            onOpenFile(node.relativePath)
                            scope.launch { drawerState.close() }
                        }
                    },
                    onExitProjectClick = {
                        scope.launch { drawerState.close() }
                        onExitProject()
                    }
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .imePadding()
        ) {
            // Top Bar (52dp)
            Surface(
                color = palette.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { scope.launch { drawerState.open() } },
                        modifier = Modifier.testTag("open_file_drawer_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Menu,
                            contentDescription = "Mở cây thư mục",
                            tint = palette.textPrimary
                        )
                    }

                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = state.activeFilePath?.substringAfterLast('/') ?: state.activeProjectName,
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (state.hasUnsavedChanges) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(palette.warning, CircleShape)
                            )
                        }
                    }

                    IconButton(
                        onClick = onToggleWordWrap,
                        modifier = Modifier.testTag("toggle_word_wrap_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.WrapText,
                            contentDescription = "Bật/tắt ngắt dòng",
                            tint = if (state.wordWrapEnabled) palette.primaryAccent else palette.textMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = onOpenGitPushSheet,
                        modifier = Modifier.testTag("editor_update_git_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudUpload,
                            contentDescription = "Update lên Git",
                            tint = palette.success,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = onSaveFile,
                        enabled = state.hasUnsavedChanges,
                        modifier = Modifier.testTag("save_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Save,
                            contentDescription = "Lưu file",
                            tint = if (state.hasUnsavedChanges) palette.warning else palette.textMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Button(
                        onClick = onBuildAndRun,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.primaryAccent,
                            contentColor = palette.background
                        ),
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .height(36.dp)
                            .testTag("build_and_run_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Build & Run",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = palette.border)

            // Open Tabs Bar (36dp)
            if (state.openTabs.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .background(palette.surface)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    state.openTabs.forEach { tabPath ->
                        val isSelected = tabPath == state.activeFilePath
                        val fileName = tabPath.substringAfterLast('/')
                        val (badgeText, badgeColor) = languageBadge(fileName, palette)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxHeight()
                                .background(if (isSelected) palette.background else palette.surface)
                                .clickable { onOpenFile(tabPath) }
                                .padding(start = 10.dp, end = 4.dp)
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = fileName,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) palette.textPrimary else palette.textMuted,
                                maxLines = 1
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { onCloseTab(tabPath) }
                                    .padding(horizontal = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Đóng tab $fileName",
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(palette.border)
                        )
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = palette.border)
            }

            // Main Editor / Binary Inspector Area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.activeFilePath == null -> {
                        EmptyEditorPlaceholder(
                            onOpenDrawer = { scope.launch { drawerState.open() } }
                        )
                    }
                    state.isBinaryFile && state.binaryInfo != null -> {
                        BinaryInspectorCard(
                            info = state.binaryInfo,
                            onRename = onRenameBinary,
                            onReplaceClick = { replaceBinaryLauncher.launch(arrayOf("*/*")) },
                            onDelete = { onDeleteBinary(state.activeFilePath) }
                        )
                    }
                    else -> {
                        CodeEditorWebView(
                            filePath = state.activeFilePath,
                            content = state.activeFileContent,
                            wordWrap = state.wordWrapEnabled,
                            bridgeHandle = bridgeHandle,
                            onContentChanged = onCodeChanged,
                            onSelectionChanged = onSelectionChanged,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            // Floating Accessory Bar (40dp) when editing text code
            if (state.activeFilePath != null && !state.isBinaryFile) {
                HorizontalDivider(thickness = 1.dp, color = palette.border)
                EditorAccessoryBar(
                    hasSelection = state.editorCursorSelection.isNotBlank(),
                    onInsertSnippet = { bridgeHandle.insertText(it) },
                    onUndo = { bridgeHandle.undo() },
                    onRedo = { bridgeHandle.redo() },
                    onAskAi = onAskAi
                )
            }
        }
    }

    if (showNewFileDialog) {
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Tạo file mới") },
            text = {
                OutlinedTextField(
                    value = newEntryPath,
                    onValueChange = { newEntryPath = it },
                    singleLine = true,
                    label = { Text("Đường dẫn tương đối") }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNewFileDialog = false
                        onCreateFile(newEntryPath)
                    }
                ) { Text("Tạo") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Hủy") }
            }
        )
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Tạo thư mục mới") },
            text = {
                OutlinedTextField(
                    value = newEntryPath,
                    onValueChange = { newEntryPath = it },
                    singleLine = true,
                    label = { Text("Đường dẫn thư mục") }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNewFolderDialog = false
                        onCreateFolder(newEntryPath)
                    }
                ) { Text("Tạo") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Hủy") }
            }
        )
    }
}

@Composable
private fun EditorAccessoryBar(
    hasSelection: Boolean,
    onInsertSnippet: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onAskAi: () -> Unit
) {
    val palette = LocalIdePalette.current
    val snippets = listOf(
        "Tab" to "    ",
        "{ }" to "{}",
        "( )" to "()",
        "[ ]" to "[]",
        ";" to ";",
        "=" to "=",
        "->" to " -> ",
        "//" to "// "
    )

    Surface(
        color = palette.surface,
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                color = if (hasSelection) palette.aiAccent else palette.aiAccent.copy(alpha = 0.2f),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onAskAi)
                    .testTag("accessory_ask_ai_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = "Hỏi AI",
                        tint = if (hasSelection) palette.background else palette.aiAccent,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (hasSelection) "Hỏi AI (đã chọn)" else "Hỏi AI",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hasSelection) palette.background else palette.aiAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            IconButton(
                onClick = onUndo,
                modifier = Modifier.testTag("accessory_undo_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Undo,
                    contentDescription = "Undo",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = onRedo,
                modifier = Modifier.testTag("accessory_redo_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Redo,
                    contentDescription = "Redo",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }

            snippets.forEach { (label, code) ->
                Surface(
                    color = palette.surfaceElevated,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable { onInsertSnippet(code) }
                ) {
                    Text(
                        text = label,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FileDrawerContent(
    projectName: String,
    nodes: List<FileNode>,
    activeFilePath: String?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onNewFileClick: () -> Unit,
    onNewFolderClick: () -> Unit,
    onImportZipClick: () -> Unit,
    onNodeClick: (FileNode) -> Unit,
    onExitProjectClick: () -> Unit
) {
    val palette = LocalIdePalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = projectName,
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DrawerActionChip("File", Icons.Outlined.NoteAdd, onNewFileClick, Modifier.weight(1f))
            DrawerActionChip("Folder", Icons.Outlined.CreateNewFolder, onNewFolderClick, Modifier.weight(1f))
            DrawerActionChip("ZIP", Icons.Outlined.FolderZip, onImportZipClick, Modifier.weight(1f))
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            singleLine = true,
            leadingIcon = {
                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
            },
            placeholder = { Text("Tìm file (.kt, .cpp, .so...)") },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth()
        )

        HorizontalDivider(thickness = 1.dp, color = palette.border)

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(nodes, key = { it.relativePath }) { node ->
                val isSelected = node.relativePath == activeFilePath
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isSelected) palette.primaryAccent.copy(alpha = 0.14f)
                            else palette.surface
                        )
                        .clickable { onNodeClick(node) }
                        .alpha(if (node.isDimmed) 0.45f else 1f)
                        .padding(
                            start = (8 + node.depth * 14).dp,
                            end = 8.dp,
                            top = 10.dp,
                            bottom = 10.dp
                        )
                ) {
                    Icon(
                        imageVector = when {
                            node.isDirectory -> Icons.Outlined.Folder
                            node.isBinary -> Icons.Outlined.Memory
                            else -> Icons.Outlined.Description
                        },
                        contentDescription = null,
                        tint = when {
                            node.isDirectory -> palette.warning
                            node.isBinary -> palette.aiAccent
                            isSelected -> palette.primaryAccent
                            else -> palette.textMuted
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isSelected) palette.primaryAccent else palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = palette.border)

        Surface(
            color = palette.surfaceElevated,
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clickable(onClick = onExitProjectClick)
                .testTag("drawer_exit_to_hub_button")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ExitToApp,
                    contentDescription = "Thoát về màn hình chọn dự án",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Thoát về màn hình dự án",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary
                )
            }
        }
    }
}

@Composable
private fun DrawerActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    Surface(
        color = palette.surfaceElevated,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier
            .height(48.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        ) {
            Icon(icon, contentDescription = label, tint = palette.primaryAccent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
        }
    }
}

@Composable
private fun EmptyEditorPlaceholder(onOpenDrawer: () -> Unit) {
    val palette = LocalIdePalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Outlined.Description,
            contentDescription = null,
            tint = palette.textMuted,
            modifier = Modifier.size(48.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Chưa có file nào đang mở",
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Mở cây thư mục bên trái để chỉnh sửa Kotlin, C++ NDK, CMake hoặc kiểm tra file .so.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textMuted
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onOpenDrawer,
            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent)
        ) {
            Text("Mở cây thư mục")
        }
    }
}

private fun languageBadge(fileName: String, palette: com.example.ui.theme.IdePalette): Pair<String, androidx.compose.ui.graphics.Color> {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "kt" -> "KT" to palette.aiAccent
        "cpp", "cc", "c", "h", "hpp" -> "C++" to palette.primaryAccent
        "xml" -> "XML" to palette.warning
        "kts", "gradle" -> "GRD" to palette.success
        "yml", "yaml" -> "YML" to palette.warning
        "so", "jar", "apk" -> ".SO" to palette.danger
        else -> "TXT" to palette.textMuted
    }
}
