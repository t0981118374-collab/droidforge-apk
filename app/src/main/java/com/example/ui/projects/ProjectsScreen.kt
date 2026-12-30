package com.example.ui.projects

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Source
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.ConnectionStatus
import com.example.model.GeminiApiKeyEntry
import com.example.model.GitHubRepoSummary
import com.example.model.IdeUiState
import com.example.model.ProjectConfig
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalIdePalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProjectsScreen(
    state: IdeUiState,
    onSelectProject: (String) -> Unit,
    onCreateProject: (name: String, packageName: String, owner: String, repo: String, branch: String) -> Unit,
    onCreateEmptyAndClone: (name: String, packageName: String, owner: String, repo: String, branch: String) -> Unit,
    onFetchGitHubRepos: () -> Unit,
    onAssignGitHubRepo: (GitHubRepoSummary) -> Unit,
    onCreateGitHubRepo: (name: String, description: String, isPrivate: Boolean, onSuccess: () -> Unit) -> Unit,
    onClearCreateRepoError: () -> Unit,
    onUpdateActiveRepo: (owner: String, repo: String, branch: String) -> Unit,
    onSetProjectPreferredAi: (model: String, keyId: String?) -> Unit,
    onOpenGitPushSheet: () -> Unit,
    onImportZip: (Uri) -> Unit,
    onExportZip: (Uri) -> Unit,
    onSavePlatformTokens: (github: String, spawndroid: String) -> Unit,
    onAddGeminiKey: (label: String, key: String) -> Unit,
    onSelectGeminiKey: (keyId: String) -> Unit,
    onRemoveGeminiKey: (keyId: String) -> Unit,
    onToggleAutoRotateGeminiKeys: () -> Unit,
    onTestGeminiKey: (keyId: String) -> Unit,
    onTestGithub: () -> Unit,
    onTestSpawndroid: () -> Unit,
    onToggleAiBackgroundMode: () -> Unit,
    onOpenSelfHost: () -> Unit,
    onRestoreSelfHost: () -> Unit,
    onExitProject: () -> Unit,
    onDeleteProject: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activeProject = state.projects.firstOrNull { it.id == state.activeProjectId }

    var showNewProjectDialog by remember { mutableStateOf(false) }
    var showCloneProjectDialog by remember { mutableStateOf(false) }
    var showRepoPickerDialog by remember { mutableStateOf(false) }
    var showCreateRepoDialog by remember { mutableStateOf(false) }
    var showAddGeminiKeyDialog by remember { mutableStateOf(false) }
    var pendingDeleteProject by remember { mutableStateOf<ProjectConfig?>(null) }
    var modelDropdownExpanded by remember { mutableStateOf(false) }
    var keyDropdownExpanded by remember { mutableStateOf(false) }

    var canInstallApks by remember {
        mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls())
    }
    var notificationsGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var ignoringBatteryOptimizations by remember {
        mutableStateOf(
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canInstallApks = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                    context.packageManager.canRequestPackageInstalls()
                notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                ignoringBatteryOptimizations =
                    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                        ?.isIgnoringBatteryOptimizations(context.packageName) ?: false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsGranted = granted
    }

    var repoOwnerInput by remember(activeProject?.id, activeProject?.githubOwner) {
        mutableStateOf(activeProject?.githubOwner.orEmpty())
    }
    var repoNameInput by remember(activeProject?.id, activeProject?.githubRepo) {
        mutableStateOf(activeProject?.githubRepo.orEmpty())
    }
    var repoBranchInput by remember(activeProject?.id, activeProject?.branch) {
        mutableStateOf(activeProject?.branch ?: "main")
    }

    var githubInput by remember { mutableStateOf(state.vaultKeys.githubToken) }
    var spawndroidInput by remember { mutableStateOf(state.vaultKeys.spawndroidKey) }

    LaunchedEffect(state.vaultKeys.githubToken, state.vaultKeys.spawndroidKey) {
        if (githubInput.isEmpty() && state.vaultKeys.githubToken.isNotEmpty()) githubInput = state.vaultKeys.githubToken
        if (spawndroidInput.isEmpty() && state.vaultKeys.spawndroidKey.isNotEmpty()) spawndroidInput = state.vaultKeys.spawndroidKey
    }

    val importZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportZip(uri)
    }
    val exportZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) onExportZip(uri)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header & Project Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Dự án Android",
                style = MaterialTheme.typography.titleLarge,
                color = palette.textPrimary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onExitProject,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("projects_exit_to_hub_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ExitToApp,
                        contentDescription = "Thoát về màn hình chọn dự án",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Thoát", color = palette.textPrimary)
                }
                Button(
                    onClick = { showNewProjectDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("new_project_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Mới")
                }
            }
        }

        Button(
            onClick = {
                if (state.githubRepos.isEmpty() && state.vaultKeys.githubToken.isNotBlank()) {
                    onFetchGitHubRepos()
                }
                showCloneProjectDialog = true
            },
            enabled = !state.isCloningRepo,
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.surfaceElevated,
                contentColor = palette.primaryAccent
            ),
            border = BorderStroke(1.dp, palette.primaryAccent),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("clone_git_project_button")
        ) {
            if (state.isCloningRepo) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Đang clone toàn bộ kho Git về dự án...")
            } else {
                Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Tạo dự án trống & Clone từ Git")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { importZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("import_zip_button")
            ) {
                Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import ZIP")
            }
            OutlinedButton(
                onClick = {
                    val safeName = (activeProject?.name ?: "project").replace(" ", "_").lowercase()
                    exportZipLauncher.launch("$safeName.zip")
                },
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("export_zip_button")
            ) {
                Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Export ZIP")
            }
        }

        SelfHostCard(
            hasBundledSelfSource = state.hasBundledSelfSource,
            selfSourceFileCount = state.selfSourceFileCount,
            isSelfHostActive = state.activeProjectId == com.example.data.workspace.WorkspaceManager.SELF_HOST_PROJECT_ID,
            onOpenSelfHost = onOpenSelfHost,
            onRestoreSelfHost = onRestoreSelfHost
        )

        // Projects List
        state.projects.forEach { project ->
            val selected = project.id == state.activeProjectId
            ProjectItemCard(
                project = project,
                selected = selected,
                onClick = { onSelectProject(project.id) },
                onDeleteClick = { pendingDeleteProject = project }
            )
        }

        // Active Project GitHub Repo, version.json Push & Per-Project AI Settings
        if (activeProject != null) {
            Surface(
                color = palette.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Kho Git & Đồng bộ (${activeProject.name})",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (state.githubRepos.isEmpty()) onFetchGitHubRepos()
                                showRepoPickerDialog = true
                            },
                            border = BorderStroke(1.dp, palette.primaryAccent),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("pick_github_repo_button")
                        ) {
                            Icon(Icons.Outlined.Source, contentDescription = null, tint = palette.primaryAccent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Chọn kho Git", color = palette.primaryAccent, style = MaterialTheme.typography.labelMedium)
                        }
                        Button(
                            onClick = {
                                onClearCreateRepoError()
                                showCreateRepoDialog = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("create_github_repo_button")
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Tạo kho mới", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = repoOwnerInput,
                            onValueChange = { repoOwnerInput = it },
                            label = { Text("Owner") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = repoNameInput,
                            onValueChange = { repoNameInput = it },
                            label = { Text("Repo") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = repoBranchInput,
                            onValueChange = { repoBranchInput = it },
                            label = { Text("Branch") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onUpdateActiveRepo(repoOwnerInput, repoNameInput, repoBranchInput) },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("save_repo_config_button")
                        ) {
                            Text("Lưu Repo")
                        }
                    }

                    Button(
                        onClick = onOpenGitPushSheet,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.success,
                            contentColor = palette.background
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("projects_update_git_button")
                    ) {
                        Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Update lên Git (version.json / Chọn file)", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Per-project AI selection card
            Surface(
                color = palette.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = palette.aiAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "AI mặc định cho dự án ${activeProject.name}",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            OutlinedButton(
                                onClick = { modelDropdownExpanded = true },
                                border = BorderStroke(1.dp, palette.aiAccent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("project_ai_model_picker")
                            ) {
                                Text(
                                    text = "Model: ${activeProject.preferredAiModel}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.aiAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            DropdownMenu(
                                expanded = modelDropdownExpanded,
                                onDismissRequest = { modelDropdownExpanded = false }
                            ) {
                                state.availableGeminiModels.forEach { opt ->
                                    DropdownMenuItem(
                                        text = { Text(opt.id) },
                                        onClick = {
                                            modelDropdownExpanded = false
                                            onSetProjectPreferredAi(opt.id, activeProject.preferredGeminiKeyId)
                                        }
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            val selectedKeyLabel = state.vaultKeys.geminiKeys
                                .firstOrNull { it.id == activeProject.preferredGeminiKeyId }?.label
                                ?: "Key đang bật"
                            OutlinedButton(
                                onClick = { keyDropdownExpanded = true },
                                border = BorderStroke(1.dp, palette.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("project_ai_key_picker")
                            ) {
                                Text(
                                    text = "Key: $selectedKeyLabel",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            DropdownMenu(
                                expanded = keyDropdownExpanded,
                                onDismissRequest = { keyDropdownExpanded = false }
                            ) {
                                state.vaultKeys.geminiKeys.forEach { entry ->
                                    DropdownMenuItem(
                                        text = { Text(entry.label) },
                                        onClick = {
                                            keyDropdownExpanded = false
                                            onSetProjectPreferredAi(activeProject.preferredAiModel, entry.id)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // System Permissions Card
        Surface(
            color = palette.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Security,
                        contentDescription = null,
                        tint = palette.warning,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Quyền hệ thống & Chạy ngầm AI",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Cho phép AI & Git chạy ngầm (Foreground Service + WakeLock)",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Giữ AI sửa mã & đẩy Git không bị hệ thống ngắt khi tắt màn hình hoặc chuyển app",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = state.aiBackgroundModeEnabled,
                        onCheckedChange = { onToggleAiBackgroundMode() },
                        modifier = Modifier.testTag("ai_background_mode_switch")
                    )
                }

                PermissionStatusRow(
                    title = "Bỏ qua tối ưu pin (Chạy ngầm bất chấp)",
                    granted = ignoringBatteryOptimizations,
                    onRequest = {
                        val directIntent = Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}")
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        val launched = runCatching { context.startActivity(directIntent) }.isSuccess
                        if (!launched) {
                            runCatching {
                                val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(fallback)
                            }
                        }
                    },
                    testTag = "request_battery_optimization_button"
                )

                PermissionStatusRow(
                    title = "Cài đặt gói APK từ nguồn ngoài",
                    granted = canInstallApks,
                    onRequest = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            runCatching {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }
                        }
                    },
                    testTag = "request_install_permission_button"
                )

                PermissionStatusRow(
                    title = "Thông báo trạng thái Build & AI chạy ngầm",
                    granted = notificationsGranted,
                    onRequest = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    testTag = "request_notifications_permission_button"
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = palette.border)

        // Encrypted Vault Card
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = palette.aiAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Vault Bảo Mật (Android Keystore AES-256)",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Lưu 1 lần, mã hóa phần cứng tại thiết bị",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                }

                // Multi-Key Gemini Vault Section
                Surface(
                    color = palette.background,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Key,
                                    contentDescription = null,
                                    tint = palette.aiAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "GEMINI_API_KEY (${state.vaultKeys.geminiKeys.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary
                                )
                            }
                            OutlinedButton(
                                onClick = { showAddGeminiKeyDialog = true },
                                border = BorderStroke(1.dp, palette.aiAccent),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("add_gemini_key_button")
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = null, tint = palette.aiAccent, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Thêm Key", color = palette.aiAccent, style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        Text(
                            text = "1 API key dùng được cho tất cả mô hình miễn phí của project đó. Có thể lưu nhiều key để đổi nhanh hoặc xoay vòng khi hết quota.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )

                        if (state.vaultKeys.geminiKeys.isEmpty()) {
                            Text(
                                text = "Chưa có Gemini API key nào. Bấm \"Thêm Key\" và dán key lấy từ aistudio.google.com.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.warning
                            )
                        } else {
                            state.vaultKeys.geminiKeys.forEach { entry ->
                                GeminiKeyRow(
                                    entry = entry,
                                    isActive = entry.id == state.vaultKeys.activeGeminiKeyId,
                                    onSelect = { onSelectGeminiKey(entry.id) },
                                    onTest = { onTestGeminiKey(entry.id) },
                                    onDelete = { onRemoveGeminiKey(entry.id) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Tự động đổi key khác khi hết quota (429)",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = state.vaultKeys.autoRotateGeminiKeys,
                                onCheckedChange = { onToggleAutoRotateGeminiKeys() }
                            )
                        }
                    }
                }

                VaultKeyField(
                    label = "GITHUB_TOKEN (PAT: Contents & Actions)",
                    value = githubInput,
                    onValueChange = { githubInput = it },
                    status = state.vaultKeys.githubStatus,
                    statusMessage = state.vaultKeys.githubMessage,
                    helperText = "Có thể dán nhanh hoặc thay đổi bất kỳ lúc nào rồi bấm Lưu & Mã hóa Token.",
                    onTestClick = {
                        onSavePlatformTokens(githubInput, spawndroidInput)
                        onTestGithub()
                    },
                    testTagPrefix = "github_vault"
                )

                VaultKeyField(
                    label = "SPAWNDROID_API_KEY (spawn_live_...)",
                    value = spawndroidInput,
                    onValueChange = { spawndroidInput = it },
                    status = state.vaultKeys.spawndroidStatus,
                    statusMessage = state.vaultKeys.spawndroidMessage,
                    onTestClick = {
                        onSavePlatformTokens(githubInput, spawndroidInput)
                        onTestSpawndroid()
                    },
                    testTagPrefix = "spawndroid_vault"
                )

                Button(
                    onClick = { onSavePlatformTokens(githubInput, spawndroidInput) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.success,
                        contentColor = palette.background
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_vault_keys_button")
                ) {
                    Text("Lưu & Mã hóa Token vào Vault", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showNewProjectDialog) {
        NewProjectDialog(
            onDismiss = { showNewProjectDialog = false },
            onCreate = { name, pkg, owner, repo, branch ->
                showNewProjectDialog = false
                onCreateProject(name, pkg, owner, repo, branch)
            }
        )
    }

    if (showCloneProjectDialog) {
        CloneGitProjectDialog(
            repos = state.githubRepos,
            isLoadingRepos = state.isLoadingRepos,
            onRefreshRepos = onFetchGitHubRepos,
            onDismiss = { showCloneProjectDialog = false },
            onClone = { name, pkg, owner, repo, branch ->
                showCloneProjectDialog = false
                onCreateEmptyAndClone(name, pkg, owner, repo, branch)
            }
        )
    }

    if (showRepoPickerDialog) {
        GitHubRepoPickerDialog(
            repos = state.githubRepos,
            isLoading = state.isLoadingRepos,
            onRefresh = onFetchGitHubRepos,
            onOpenCreateRepo = {
                showRepoPickerDialog = false
                onClearCreateRepoError()
                showCreateRepoDialog = true
            },
            onSelect = { repo ->
                showRepoPickerDialog = false
                onAssignGitHubRepo(repo)
            },
            onDismiss = { showRepoPickerDialog = false }
        )
    }

    if (showCreateRepoDialog) {
        val suggestedName = remember(activeProject?.name) {
            (activeProject?.name ?: "droidforge-app")
                .lowercase()
                .replace(Regex("[^a-z0-9._-]+"), "-")
                .trim('-')
                .ifBlank { "droidforge-app" }
        }
        CreateGitHubRepoDialog(
            suggestedName = suggestedName,
            isCreating = state.isCreatingRepo,
            errorMessage = state.createRepoError,
            onDismiss = {
                if (!state.isCreatingRepo) {
                    onClearCreateRepoError()
                    showCreateRepoDialog = false
                }
            },
            onCreate = { name, desc, isPrivate ->
                onCreateGitHubRepo(name, desc, isPrivate) {
                    showCreateRepoDialog = false
                }
            }
        )
    }

    if (showAddGeminiKeyDialog) {
        AddGeminiKeyDialog(
            defaultIndex = state.vaultKeys.geminiKeys.size + 1,
            onDismiss = { showAddGeminiKeyDialog = false },
            onAdd = { label, key ->
                showAddGeminiKeyDialog = false
                onAddGeminiKey(label, key)
            }
        )
    }

    pendingDeleteProject?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProject = null },
            containerColor = palette.surfaceElevated,
            title = { Text("Xóa dự án?") },
            text = {
                val extra = if (target.id == com.example.data.workspace.WorkspaceManager.SELF_HOST_PROJECT_ID) {
                    " Bạn vẫn có thể khôi phục lại mã nguồn DroidForge từ APK sau này."
                } else ""
                Text(
                    text = "Bạn có chắc muốn xóa dự án \"${target.name}\" cùng toàn bộ file bên trong?$extra",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteProject = null
                        onDeleteProject(target.id)
                    },
                    modifier = Modifier.testTag("projects_confirm_delete_project_button")
                ) {
                    Text("Xóa dự án", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteProject = null }) {
                    Text("Hủy")
                }
            }
        )
    }
}

@Composable
private fun ProjectItemCard(
    project: ProjectConfig,
    selected: Boolean,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val palette = LocalIdePalette.current
    val dateStr = remember(project.lastModifiedMillis) {
        SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(project.lastModifiedMillis))
    }

    Surface(
        color = if (selected) palette.surfaceElevated else palette.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, if (selected) palette.primaryAccent else palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("project_card_${project.id}")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = project.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary
                    )
                    if (project.id == com.example.data.workspace.WorkspaceManager.SELF_HOST_PROJECT_ID) {
                        Surface(
                            color = palette.aiAccent.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "Self-Host",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.aiAccent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = project.packageName,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.primaryAccent
                )
                Text(
                    text = "${project.githubOwner.ifBlank { "owner" }}/${project.githubRepo.ifBlank { "repo" }} (${project.branch}) • $dateStr",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = "Dự án đang mở",
                        tint = palette.success,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
                IconButton(
                    onClick = onDeleteClick,
                    modifier = Modifier.testTag("delete_project_${project.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Xóa dự án ${project.name}",
                        tint = palette.danger,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VaultKeyField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    status: ConnectionStatus,
    statusMessage: String,
    onTestClick: () -> Unit,
    testTagPrefix: String,
    helperText: String? = null
) {
    val palette = LocalIdePalette.current
    val context = LocalContext.current
    var visible by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(label) },
                singleLine = true,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val clipText = clipboard?.primaryClip
                                    ?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)
                                    ?.coerceToText(context)
                                    ?.toString()
                                    ?.trim()
                                if (!clipText.isNullOrEmpty()) {
                                    onValueChange(clipText)
                                }
                            },
                            modifier = Modifier.testTag("${testTagPrefix}_paste_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentPaste,
                                contentDescription = "Dán từ bộ nhớ tạm",
                                tint = palette.primaryAccent
                            )
                        }
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                imageVector = if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (visible) "Ẩn khóa" else "Hiện khóa",
                                tint = palette.textMuted
                            )
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("${testTagPrefix}_input")
            )

            OutlinedButton(
                onClick = onTestClick,
                enabled = status != ConnectionStatus.TESTING,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("${testTagPrefix}_test_button")
            ) {
                if (status == ConnectionStatus.TESTING) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                } else {
                    Text("Test", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        if (!helperText.isNullOrBlank()) {
            Text(
                text = helperText,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted
            )
        }

        if (status != ConnectionStatus.UNTESTED) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val dotColor = when (status) {
                    ConnectionStatus.CONNECTED -> palette.success
                    ConnectionStatus.FAILED -> palette.danger
                    ConnectionStatus.TESTING -> palette.primaryAccent
                    ConnectionStatus.UNTESTED -> palette.textMuted
                }
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(dotColor, CircleShape)
                )
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = dotColor
                )
            }
        }
    }
}

@Composable
private fun NewProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, String, String, String) -> Unit
) {
    val palette = LocalIdePalette.current
    var name by remember { mutableStateOf("Native Audio App") }
    var pkg by remember { mutableStateOf("com.example.nativeaudio") }
    var owner by remember { mutableStateOf("") }
    var repo by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf("main") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceElevated,
        title = { Text("Tạo dự án Android mới") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên dự án") }, singleLine = true)
                OutlinedTextField(value = pkg, onValueChange = { pkg = it }, label = { Text("Package Name") }, singleLine = true)
                OutlinedTextField(value = owner, onValueChange = { owner = it }, label = { Text("GitHub Owner") }, singleLine = true)
                OutlinedTextField(value = repo, onValueChange = { repo = it }, label = { Text("GitHub Repo") }, singleLine = true)
                OutlinedTextField(value = branch, onValueChange = { branch = it }, label = { Text("Branch") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name, pkg, owner, repo, branch) }) {
                Text("Tạo dự án")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}

@Composable
private fun GeminiKeyRow(
    entry: GeminiApiKeyEntry,
    isActive: Boolean,
    onSelect: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = LocalIdePalette.current
    Surface(
        color = if (isActive) palette.surfaceElevated else palette.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, if (isActive) palette.aiAccent else palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .testTag("gemini_key_row_${entry.id}")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = isActive,
                    onClick = onSelect
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isActive) palette.aiAccent else palette.textPrimary
                    )
                    Text(
                        text = "••••••${entry.apiKey.takeLast(6)}",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                }
                OutlinedButton(
                    onClick = onTest,
                    enabled = entry.status != ConnectionStatus.TESTING,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.height(48.dp)
                ) {
                    if (entry.status == ConnectionStatus.TESTING) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    } else {
                        Text("Test", style = MaterialTheme.typography.labelMedium)
                    }
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_gemini_key_${entry.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Xóa key ${entry.label}",
                        tint = palette.danger,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (entry.status != ConnectionStatus.UNTESTED && entry.statusMessage.isNotBlank()) {
                val dotColor = when (entry.status) {
                    ConnectionStatus.CONNECTED -> palette.success
                    ConnectionStatus.FAILED -> palette.danger
                    ConnectionStatus.TESTING -> palette.primaryAccent
                    ConnectionStatus.UNTESTED -> palette.textMuted
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(start = 12.dp)
                ) {
                    Box(modifier = Modifier.size(7.dp).background(dotColor, CircleShape))
                    Text(entry.statusMessage, style = MaterialTheme.typography.bodySmall, color = dotColor)
                }
            }
        }
    }
}

@Composable
private fun AddGeminiKeyDialog(
    defaultIndex: Int,
    onDismiss: () -> Unit,
    onAdd: (label: String, key: String) -> Unit
) {
    val palette = LocalIdePalette.current
    var label by remember { mutableStateOf("Project #$defaultIndex (Free)") }
    var apiKey by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceElevated,
        title = { Text("Thêm GEMINI_API_KEY") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Lấy miễn phí tại aistudio.google.com -> Get API key. Dùng chung cho tất cả mô hình của project đó.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Tên gợi nhớ") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key (AIza...)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = apiKey.isNotBlank(),
                onClick = { onAdd(label, apiKey) }
            ) {
                Text("Lưu Key")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}

@Composable
private fun PermissionStatusRow(
    title: String,
    granted: Boolean,
    onRequest: () -> Unit,
    testTag: String
) {
    val palette = LocalIdePalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textPrimary
            )
            Text(
                text = if (granted) "Đã cấp quyền" else "Chưa cấp quyền",
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) palette.success else palette.warning
            )
        }
        if (!granted) {
            OutlinedButton(
                onClick = onRequest,
                border = BorderStroke(1.dp, palette.warning),
                modifier = Modifier
                    .height(48.dp)
                    .testTag(testTag)
            ) {
                Text("Cấp quyền", color = palette.warning, style = MaterialTheme.typography.labelMedium)
            }
        } else {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = "Đã cấp quyền",
                tint = palette.success,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun CloneGitProjectDialog(
    repos: List<GitHubRepoSummary>,
    isLoadingRepos: Boolean,
    onRefreshRepos: () -> Unit,
    onDismiss: () -> Unit,
    onClone: (String, String, String, String, String) -> Unit
) {
    val palette = LocalIdePalette.current
    var name by remember { mutableStateOf("") }
    var pkg by remember { mutableStateOf("com.example.cloned") }
    var owner by remember { mutableStateOf("") }
    var repo by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf("main") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceElevated,
        title = { Text("Tạo dự án trống & Clone Git") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Chọn nhanh kho Git hoặc nhập thủ công:",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onRefreshRepos) {
                        Text(if (isLoadingRepos) "Đang tải..." else "Tải Repo")
                    }
                }
                if (repos.isNotEmpty()) {
                    LazyColumn(modifier = Modifier.heightIn(max = 130.dp)) {
                        items(repos, key = { it.id }) { item ->
                            Surface(
                                color = palette.background,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, palette.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clickable {
                                        owner = item.owner
                                        repo = item.name
                                        branch = item.defaultBranch
                                        if (name.isBlank()) name = item.name
                                    }
                            ) {
                                Text(
                                    text = "${item.fullName} (${item.defaultBranch})",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.primaryAccent,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên dự án") }, singleLine = true)
                OutlinedTextField(value = pkg, onValueChange = { pkg = it }, label = { Text("Package Name") }, singleLine = true)
                OutlinedTextField(value = owner, onValueChange = { owner = it }, label = { Text("GitHub Owner") }, singleLine = true)
                OutlinedTextField(value = repo, onValueChange = { repo = it }, label = { Text("GitHub Repo") }, singleLine = true)
                OutlinedTextField(value = branch, onValueChange = { branch = it }, label = { Text("Branch") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                enabled = owner.isNotBlank() && repo.isNotBlank(),
                onClick = { onClone(name, pkg, owner, repo, branch) }
            ) {
                Text("Clone về dự án")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}

@Composable
private fun GitHubRepoPickerDialog(
    repos: List<GitHubRepoSummary>,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onOpenCreateRepo: () -> Unit,
    onSelect: (GitHubRepoSummary) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIdePalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceElevated,
        title = { Text("Chọn kho GitHub") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onOpenCreateRepo,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("picker_create_github_repo_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Tạo kho GitHub mới")
                }

                if (isLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                    }
                } else if (repos.isEmpty()) {
                    Text(
                        text = "Chưa có danh sách repo. Bấm \"Tạo kho GitHub mới\" ở trên hoặc kiểm tra GITHUB_TOKEN rồi bấm Tải lại.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                } else {
                    Text(
                        text = "Hoặc chọn kho có sẵn (khi đẩy mặc định sẽ gộp & ghi đè file trùng tên):",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        items(repos, key = { it.id }) { repo ->
                            Surface(
                                color = palette.background,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, palette.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clickable { onSelect(repo) }
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = repo.fullName,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.primaryAccent
                                    )
                                    Text(
                                        text = "Branch: ${repo.defaultBranch} • ${if (repo.isPrivate) "Private" else "Public"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRefresh) { Text("Tải lại") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        }
    )
}

@Composable
private fun CreateGitHubRepoDialog(
    suggestedName: String,
    isCreating: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onCreate: (name: String, description: String, isPrivate: Boolean) -> Unit
) {
    val palette = LocalIdePalette.current
    var name by remember { mutableStateOf(suggestedName) }
    var description by remember { mutableStateOf("Created with DroidForge") }
    var isPrivate by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceElevated,
        title = { Text("Tạo kho GitHub mới") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Tự tạo nhánh main kèm commit khởi tạo để đẩy mã ngay. Nếu trùng tên với kho cũ, hệ thống sẽ báo lỗi để bạn chọn kho cũ hoặc đổi tên khác.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    enabled = !isCreating,
                    label = { Text("Tên kho (VD: my-android-app)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_repo_name_input")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    enabled = !isCreating,
                    label = { Text("Mô tả (tuỳ chọn)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isPrivate) "Kho riêng tư (Private)" else "Kho công khai (Public)",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary
                        )
                        Text(
                            text = if (isPrivate) "Chỉ mình bạn và token truy cập được" else "Mọi người đều có thể xem mã nguồn",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted
                        )
                    }
                    Switch(
                        checked = isPrivate,
                        enabled = !isCreating,
                        onCheckedChange = { isPrivate = it },
                        modifier = Modifier.testTag("create_repo_private_switch")
                    )
                }
                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        color = palette.danger.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, palette.danger.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.danger,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name, description, isPrivate) },
                enabled = !isCreating && name.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("confirm_create_github_repo_button")
            ) {
                if (isCreating) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = palette.background, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Đang tạo...")
                } else {
                    Text("Tạo kho")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isCreating
            ) {
                Text("Hủy")
            }
        }
    )
}
