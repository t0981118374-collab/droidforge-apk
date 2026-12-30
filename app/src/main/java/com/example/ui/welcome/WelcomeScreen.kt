package com.example.ui.welcome

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.workspace.WorkspaceManager
import com.example.model.GitHubRepoSummary
import com.example.model.IdeUiState
import com.example.model.ProjectConfig
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalIdePalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WelcomeScreen(
    state: IdeUiState,
    onOpenProject: (String) -> Unit,
    onOpenSelfHost: () -> Unit,
    onOpenStarterTemplate: () -> Unit,
    onCreateProject: (name: String, packageName: String, owner: String, repo: String, branch: String) -> Unit,
    onCloneProject: (name: String, packageName: String, owner: String, repo: String, branch: String) -> Unit,
    onFetchGitHubRepos: () -> Unit,
    onImportZip: (Uri) -> Unit,
    onDeleteProject: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var showCloneDialog by remember { mutableStateOf(false) }
    var pendingDeleteProject by remember { mutableStateOf<ProjectConfig?>(null) }

    val importZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportZip(uri)
    }

    val hasSelfHostInList = state.projects.any { it.id == WorkspaceManager.SELF_HOST_PROJECT_ID }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.aiAccent.copy(alpha = 0.14f), palette.background.copy(alpha = 0f)),
                        center = Offset(size.width * 0.22f, size.height * 0.10f),
                        radius = size.width * 0.85f
                    ),
                    radius = size.width * 0.85f,
                    center = Offset(size.width * 0.22f, size.height * 0.10f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.primaryAccent.copy(alpha = 0.10f), palette.background.copy(alpha = 0f)),
                        center = Offset(size.width * 0.85f, size.height * 0.28f),
                        radius = size.width * 0.70f
                    ),
                    radius = size.width * 0.70f,
                    center = Offset(size.width * 0.85f, size.height * 0.28f)
                )
            }
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Hero welcome header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, palette.aiAccent.copy(alpha = 0.6f)),
                    color = palette.surfaceElevated,
                    modifier = Modifier.size(60.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_art_1798561625231),
                        contentDescription = "Biểu tượng DroidForge",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(16.dp))
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "Chào mừng đến DroidForge",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "IDE Android di động tự biên dịch mã nguồn của chính mình",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted
                    )
                }
            }

            // Compact quick-start guide
            Surface(
                color = palette.surface,
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Bắt đầu nhanh",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.primaryAccent
                    )
                    GuideStepRow(
                        icon = Icons.Outlined.FolderOpen,
                        iconTint = palette.aiAccent,
                        title = "1. Chọn dự án hoặc tạo mới",
                        description = "Vào thẳng DroidForge Self-Host (mã nguồn app) hoặc tạo dự án mới / mở mẫu cơ bản."
                    )
                    GuideStepRow(
                        icon = Icons.Outlined.AutoAwesome,
                        iconTint = palette.primaryAccent,
                        title = "2. Chỉnh sửa mã với AI",
                        description = "Thêm Gemini API key trong tab Projects → Vault để AI đọc cây file & đề xuất patch."
                    )
                    GuideStepRow(
                        icon = Icons.Outlined.RocketLaunch,
                        iconTint = palette.success,
                        title = "3. Đẩy Git & tự build APK",
                        description = "Khi vào một dự án, app sẽ tự nhớ và mở lại dự án đó mỗi lần bạn quay lại."
                    )
                }
            }

            // Projects section
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Dự án trên máy (${state.projects.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    if (state.isBootstrappingProjects) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            Text(
                                text = "Đang chuẩn bị...",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted
                            )
                        }
                    }
                }

                if (state.projects.isEmpty() && !state.isBootstrappingProjects) {
                    Surface(
                        color = palette.surface,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = null,
                                tint = palette.textMuted,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = "Chưa có dự án nào",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "Bạn có thể tạo dự án mới, mở dự án mẫu cơ bản hoặc khôi phục mã nguồn DroidForge từ APK.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted
                            )
                        }
                    }
                } else {
                    state.projects.forEachIndexed { index, project ->
                        val isSelfHost = project.id == WorkspaceManager.SELF_HOST_PROJECT_ID
                        WelcomeProjectCard(
                            project = project,
                            isDefaultFirst = isSelfHost || index == 0,
                            isSelfHost = isSelfHost,
                            selfSourceFileCount = state.selfSourceFileCount,
                            onOpen = { onOpenProject(project.id) },
                            onDeleteClick = { pendingDeleteProject = project }
                        )
                    }
                }

                if (state.hasBundledSelfSource && !hasSelfHostInList && !state.isBootstrappingProjects) {
                    OutlinedButton(
                        onClick = onOpenSelfHost,
                        border = BorderStroke(1.dp, palette.aiAccent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("welcome_restore_self_host_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            tint = palette.aiAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Tạo lại DroidForge Self-Host từ APK",
                            color = palette.aiAccent,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = palette.border)

            // Create / Basic Starter / Clone / Import actions
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Tạo hoặc mở dự án khác",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { showCreateDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.primaryAccent,
                            contentColor = palette.background
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("welcome_create_project_button")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Tạo dự án mới", fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = onOpenStarterTemplate,
                        border = BorderStroke(1.dp, palette.success.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("welcome_open_basic_starter_button")
                    ) {
                        Icon(
                            Icons.Outlined.Code,
                            contentDescription = null,
                            tint = palette.success,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Dự án cơ bản",
                            color = palette.success,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            if (state.githubRepos.isEmpty() && state.vaultKeys.githubToken.isNotBlank()) {
                                onFetchGitHubRepos()
                            }
                            showCloneDialog = true
                        },
                        enabled = !state.isCloningRepo,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("welcome_clone_git_button")
                    ) {
                        if (state.isCloningRepo) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        } else {
                            Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Clone từ Git")
                    }

                    OutlinedButton(
                        onClick = {
                            importZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                        },
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("welcome_import_zip_button")
                    ) {
                        Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import ZIP")
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        WelcomeNewProjectDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, pkg, owner, repo, branch ->
                showCreateDialog = false
                onCreateProject(name, pkg, owner, repo, branch)
            }
        )
    }

    if (showCloneDialog) {
        WelcomeCloneDialog(
            hasGithubToken = state.vaultKeys.githubToken.isNotBlank(),
            repos = state.githubRepos,
            isLoadingRepos = state.isLoadingRepos,
            onRefreshRepos = onFetchGitHubRepos,
            onDismiss = { showCloneDialog = false },
            onClone = { name, pkg, owner, repo, branch ->
                showCloneDialog = false
                onCloneProject(name, pkg, owner, repo, branch)
            }
        )
    }

    pendingDeleteProject?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProject = null },
            containerColor = palette.surfaceElevated,
            title = { Text("Xóa dự án?") },
            text = {
                val extra = if (target.id == WorkspaceManager.SELF_HOST_PROJECT_ID) {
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
                    modifier = Modifier.testTag("confirm_delete_project_button")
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
private fun GuideStepRow(
    icon: ImageVector,
    iconTint: androidx.compose.ui.graphics.Color,
    title: String,
    description: String
) {
    val palette = LocalIdePalette.current
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(28.dp)
                .background(iconTint.copy(alpha = 0.14f), CircleShape)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = palette.textPrimary
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted
            )
        }
    }
}

@Composable
private fun WelcomeProjectCard(
    project: ProjectConfig,
    isDefaultFirst: Boolean,
    isSelfHost: Boolean,
    selfSourceFileCount: Int,
    onOpen: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val palette = LocalIdePalette.current
    val dateStr = remember(project.lastModifiedMillis) {
        SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(project.lastModifiedMillis))
    }
    val accent = if (isSelfHost) palette.aiAccent else palette.primaryAccent

    Surface(
        color = if (isDefaultFirst) palette.surfaceElevated else palette.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelfHost) palette.aiAccent.copy(alpha = 0.7f) else palette.border
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag("welcome_project_card_${project.id}")
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .background(accent.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
            ) {
                Icon(
                    imageVector = if (isSelfHost) Icons.Outlined.Terminal else Icons.Outlined.Code,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = project.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isSelfHost) {
                        Surface(
                            color = palette.aiAccent.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = if (selfSourceFileCount > 0) "Mặc định • $selfSourceFileCount file" else "Mặc định",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.aiAccent,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = project.packageName,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isSelfHost) {
                        "Mã nguồn gốc của app • Cập nhật $dateStr"
                    } else {
                        "${project.githubOwner.ifBlank { "local" }}/${project.githubRepo.ifBlank { project.branch }} • $dateStr"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onDeleteClick,
                modifier = Modifier.testTag("welcome_delete_project_${project.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Xóa dự án ${project.name}",
                    tint = palette.danger,
                    modifier = Modifier.size(20.dp)
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                contentDescription = "Mở dự án ${project.name}",
                tint = accent,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .size(20.dp)
            )
        }
    }
}

@Composable
private fun WelcomeNewProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, String, String, String) -> Unit
) {
    val palette = LocalIdePalette.current
    var name by remember { mutableStateOf("My Android App") }
    var pkg by remember { mutableStateOf("com.example.myapp") }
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
                OutlinedTextField(value = owner, onValueChange = { owner = it }, label = { Text("GitHub Owner (tùy chọn)") }, singleLine = true)
                OutlinedTextField(value = repo, onValueChange = { repo = it }, label = { Text("GitHub Repo (tùy chọn)") }, singleLine = true)
                OutlinedTextField(value = branch, onValueChange = { branch = it }, label = { Text("Branch") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name, pkg, owner, repo, branch) }) {
                Text("Tạo & Mở")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}

@Composable
private fun WelcomeCloneDialog(
    hasGithubToken: Boolean,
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
        title = { Text("Clone dự án từ GitHub") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!hasGithubToken) {
                    Text(
                        text = "Lưu ý: Hãy mở một dự án và thêm GITHUB_TOKEN trong tab Projects → Vault để clone kho private hoặc lấy danh sách repo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warning
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Chọn nhanh kho Git:",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRefreshRepos) {
                            Text(if (isLoadingRepos) "Đang tải..." else "Tải Repo")
                        }
                    }
                }
                if (repos.isNotEmpty()) {
                    LazyColumn(modifier = Modifier.heightIn(max = 120.dp)) {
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
                enabled = hasGithubToken && owner.isNotBlank() && repo.isNotBlank(),
                onClick = { onClone(name, pkg, owner, repo, branch) }
            ) {
                Text("Clone & Mở")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}
