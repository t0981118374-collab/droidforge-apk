package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.IdeTab
import com.example.model.IdeUiState
import com.example.ui.ai.AiAssistantScreen
import com.example.ui.ai.DiffViewerSheet
import com.example.ui.editor.EditorScreen
import com.example.ui.projects.GitPushSheet
import com.example.ui.projects.ProjectsScreen
import com.example.ui.runner.RunnerScreen
import com.example.ui.theme.LocalIdePalette
import com.example.ui.welcome.WelcomeScreen

@Composable
fun IdeApp(
    viewModel: IdeViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val palette = LocalIdePalette.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    if (state.showWelcomeScreen) {
        Scaffold(
            containerColor = palette.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = palette.surfaceElevated,
                        contentColor = palette.textPrimary
                    )
                }
            }
        ) { _ ->
            WelcomeScreen(
                state = state,
                onOpenProject = viewModel::selectProject,
                onOpenSelfHost = viewModel::openSelfHostedProject,
                onOpenStarterTemplate = viewModel::openStarterTemplateProject,
                onCreateProject = viewModel::createProject,
                onCloneProject = viewModel::createEmptyProjectAndClone,
                onFetchGitHubRepos = viewModel::fetchGitHubRepos,
                onImportZip = viewModel::importProjectZip,
                onDeleteProject = viewModel::deleteProject
            )
        }
        return
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        val isWideLayout = maxWidth >= 840.dp

        if (!isWideLayout && state.currentTab != IdeTab.CODE) {
            BackHandler { viewModel.selectTab(IdeTab.CODE) }
        }

        Scaffold(
            containerColor = palette.background,
            contentWindowInsets = WindowInsets.statusBars,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = palette.surfaceElevated,
                        contentColor = palette.textPrimary
                    )
                }
            },
            bottomBar = {
                if (!isWideLayout) {
                    IdeBottomNavigationBar(
                        currentTab = state.currentTab,
                        onSelectTab = viewModel::selectTab
                    )
                }
            }
        ) { innerPadding ->
            if (isWideLayout) {
                val rightTab = if (state.currentTab == IdeTab.CODE) IdeTab.AI else state.currentTab
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(0.55f)
                            .fillMaxHeight()
                    ) {
                        EditorTabContent(state = state, viewModel = viewModel)
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(palette.border)
                    )
                    Column(
                        modifier = Modifier
                            .weight(0.45f)
                            .fillMaxHeight()
                    ) {
                        WideSecondarySwitcher(
                            selected = rightTab,
                            onSelect = viewModel::selectTab
                        )
                        HorizontalDivider(thickness = 1.dp, color = palette.border)
                        Box(modifier = Modifier.weight(1f)) {
                            when (rightTab) {
                                IdeTab.AI -> AiTabContent(state = state, viewModel = viewModel)
                                IdeTab.RUN -> RunTabContent(state = state, viewModel = viewModel)
                                IdeTab.PROJECTS -> ProjectsTabContent(state = state, viewModel = viewModel)
                                IdeTab.CODE -> AiTabContent(state = state, viewModel = viewModel)
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    when (state.currentTab) {
                        IdeTab.CODE -> EditorTabContent(state = state, viewModel = viewModel)
                        IdeTab.AI -> AiTabContent(state = state, viewModel = viewModel)
                        IdeTab.RUN -> RunTabContent(state = state, viewModel = viewModel)
                        IdeTab.PROJECTS -> ProjectsTabContent(state = state, viewModel = viewModel)
                    }
                }
            }
        }
    }

    state.activeDiffPatch?.let { patch ->
        DiffViewerSheet(
            patch = patch,
            onDismiss = viewModel::closeDiffViewer,
            onApply = { viewModel.applyPatch(patch.id) },
            onReject = { viewModel.rejectPatch(patch.id) },
            onOpenFile = {
                viewModel.closeDiffViewer()
                viewModel.openFile(patch.filePath)
                viewModel.selectTab(IdeTab.CODE)
            }
        )
    }

    if (state.showGitPushSheet) {
        val activeProject = state.projects.firstOrNull { it.id == state.activeProjectId }
        GitPushSheet(
            state = state,
            activeProject = activeProject,
            onDismiss = viewModel::closeGitPushSheet,
            onConfirmPush = viewModel::executeGitPush
        )
    }
}

@Composable
private fun EditorTabContent(state: IdeUiState, viewModel: IdeViewModel) {
    EditorScreen(
        state = state,
        onOpenFile = viewModel::openFile,
        onCloseTab = viewModel::closeTab,
        onCodeChanged = viewModel::onCodeEdited,
        onSelectionChanged = viewModel::updateEditorSelection,
        onSaveFile = viewModel::saveActiveFile,
        onToggleWordWrap = viewModel::toggleWordWrap,
        onOpenGitPushSheet = viewModel::openGitPushSheet,
        onBuildAndRun = viewModel::startBuildPipeline,
        onAskAi = { viewModel.askAiAboutSelection() },
        onSearchQueryChanged = viewModel::setFileSearchQuery,
        onCreateFile = { path -> viewModel.createNewFile(path) },
        onCreateFolder = viewModel::createNewFolder,
        onImportZip = viewModel::importProjectZip,
        onRenameBinary = viewModel::renameActiveBinary,
        onReplaceBinary = viewModel::replaceActiveBinary,
        onDeleteBinary = viewModel::deletePath,
        onExitProject = viewModel::exitToProjectHub
    )
}

@Composable
private fun AiTabContent(state: IdeUiState, viewModel: IdeViewModel) {
    AiAssistantScreen(
        state = state,
        onSelectModel = viewModel::selectGeminiModel,
        onRefreshModels = viewModel::refreshAvailableGeminiModels,
        onSelectGeminiKey = viewModel::selectActiveGeminiKey,
        onOpenVault = { viewModel.selectTab(IdeTab.PROJECTS) },
        onToggleAttachLog = viewModel::toggleAttachLatestLog,
        onToggleAiBackgroundMode = viewModel::toggleAiBackgroundMode,
        onSendMessage = viewModel::sendAiPrompt,
        onStopAi = viewModel::stopAiGeneration,
        onClearChat = viewModel::clearChatConversation,
        onResendMessage = viewModel::resendOrEditMessage,
        onUpdateAiSettings = viewModel::updateProjectAiSettings,
        onOpenDiff = viewModel::openDiffViewer,
        onApplyPatch = viewModel::applyPatch,
        onRejectPatch = viewModel::rejectPatch,
        onOpenFile = { path ->
            viewModel.openFile(path)
            viewModel.selectTab(IdeTab.CODE)
        },
        onRevertSnapshot = viewModel::revertSnapshot
    )
}

@Composable
private fun RunTabContent(state: IdeUiState, viewModel: IdeViewModel) {
    RunnerScreen(
        state = state,
        onSelectRunMode = viewModel::setRunMode,
        onSelectBuildType = viewModel::setBuildType,
        onStartPipeline = viewModel::startBuildPipeline,
        onStopPipeline = viewModel::stopPipeline,
        onRefreshLatestRun = viewModel::refreshLatestGitHubRun,
        onRetryDownloadApk = viewModel::downloadLatestApk,
        onSelectLogFilter = viewModel::setLogFilter,
        onSetRangeAnchor = viewModel::setRangeAnchor,
        onSendErrorToAi = viewModel::sendErrorToAi
    )
}

@Composable
private fun ProjectsTabContent(state: IdeUiState, viewModel: IdeViewModel) {
    ProjectsScreen(
        state = state,
        onSelectProject = { id ->
            viewModel.selectProject(id)
            viewModel.selectTab(IdeTab.CODE)
        },
        onCreateProject = { name, pkg, owner, repo, branch ->
            viewModel.createProject(name, pkg, owner, repo, branch)
            viewModel.selectTab(IdeTab.CODE)
        },
        onCreateEmptyAndClone = viewModel::createEmptyProjectAndClone,
        onFetchGitHubRepos = viewModel::fetchGitHubRepos,
        onAssignGitHubRepo = viewModel::assignGitHubRepoToProject,
        onCreateGitHubRepo = { name, desc, isPrivate, onSuccess ->
            viewModel.createGitHubRepo(name, desc, isPrivate) { onSuccess() }
        },
        onClearCreateRepoError = viewModel::clearCreateRepoError,
        onUpdateActiveRepo = viewModel::updateActiveProjectGitHub,
        onSetProjectPreferredAi = viewModel::setProjectPreferredAi,
        onOpenGitPushSheet = viewModel::openGitPushSheet,
        onImportZip = viewModel::importProjectZip,
        onExportZip = viewModel::exportActiveProjectZip,
        onSavePlatformTokens = viewModel::savePlatformTokens,
        onAddGeminiKey = viewModel::addGeminiKey,
        onSelectGeminiKey = viewModel::selectActiveGeminiKey,
        onRemoveGeminiKey = viewModel::removeGeminiKey,
        onToggleAutoRotateGeminiKeys = viewModel::toggleAutoRotateGeminiKeys,
        onTestGeminiKey = { keyId -> viewModel.testGeminiConnection(keyId) },
        onTestGithub = viewModel::testGithubConnection,
        onTestSpawndroid = viewModel::testSpawndroidConnection,
        onToggleAiBackgroundMode = viewModel::toggleAiBackgroundMode,
        onOpenSelfHost = viewModel::openSelfHostedProject,
        onRestoreSelfHost = viewModel::restoreSelfHostedProject,
        onExitProject = viewModel::exitToProjectHub,
        onDeleteProject = viewModel::deleteProject
    )
}

@Composable
private fun IdeBottomNavigationBar(
    currentTab: IdeTab,
    onSelectTab: (IdeTab) -> Unit
) {
    val palette = LocalIdePalette.current
    Column(modifier = Modifier.background(palette.surface)) {
        HorizontalDivider(thickness = 1.dp, color = palette.border)
        NavigationBar(
            containerColor = palette.surface,
            contentColor = palette.textPrimary,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets.navigationBars
        ) {
            val items = listOf(
                Triple(IdeTab.CODE, "Code", Icons.Filled.Code to Icons.Outlined.Code),
                Triple(IdeTab.AI, "AI", Icons.Filled.AutoAwesome to Icons.Outlined.AutoAwesome),
                Triple(IdeTab.RUN, "Run", Icons.Filled.PlayCircle to Icons.Outlined.PlayCircle),
                Triple(IdeTab.PROJECTS, "Projects", Icons.Filled.FolderCopy to Icons.Outlined.FolderCopy)
            )
            items.forEach { (tab, label, icons) ->
                val selected = currentTab == tab
                val accent = if (tab == IdeTab.AI) palette.aiAccent else palette.primaryAccent
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectTab(tab) },
                    icon = {
                        Icon(
                            imageVector = if (selected) icons.first else icons.second,
                            contentDescription = label
                        )
                    },
                    label = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = accent,
                        selectedTextColor = accent,
                        indicatorColor = accent.copy(alpha = 0.16f),
                        unselectedIconColor = palette.textMuted,
                        unselectedTextColor = palette.textMuted
                    ),
                    modifier = Modifier.testTag("bottom_nav_${tab.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
private fun WideSecondarySwitcher(
    selected: IdeTab,
    onSelect: (IdeTab) -> Unit
) {
    val palette = LocalIdePalette.current
    Surface(
        color = palette.surface,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                IdeTab.AI to "AI Assistant",
                IdeTab.RUN to "Build & Test",
                IdeTab.PROJECTS to "Projects & Vault"
            ).forEach { (tab, title) ->
                val isSelected = selected == tab
                val accent = if (tab == IdeTab.AI) palette.aiAccent else palette.primaryAccent
                Surface(
                    color = if (isSelected) accent.copy(alpha = 0.18f) else palette.surfaceElevated,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, if (isSelected) accent else palette.border),
                    modifier = Modifier
                        .clickable { onSelect(tab) }
                        .padding(vertical = 2.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isSelected) accent else palette.textMuted,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}
