package io.github.xnick417x.hatch.feature.home

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.files.AppStorageProvider
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.ui.components.AllFilesAccessCard
import io.github.xnick417x.hatch.ui.components.ConfirmDialog
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.DelayedLoadingPane
import io.github.xnick417x.hatch.ui.components.showFastSnackbar
import io.github.xnick417x.hatch.ui.components.NameDialog
import io.github.xnick417x.hatch.ui.components.WidthClass
import io.github.xnick417x.hatch.ui.components.WindowLayout
import io.github.xnick417x.hatch.ui.components.rememberAllFilesAccess
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout
import kotlinx.coroutines.launch

// Start screen: storage, quick access, tasks, bookmarks, recents.
@Composable
fun HomeScreen(
    onOpenFolder: (String) -> Unit,
    onOpenArchive: (String) -> Unit,
    onOpenTasks: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAppStorage: (treeUri: String, label: String) -> Unit = { _, _ -> },
    onOpenNetworkServer: (serverId: String) -> Unit = {},
    onOpenServerFolder: (serverId: String, path: String, isFile: Boolean) -> Unit = { id, _, _ -> onOpenNetworkServer(id) },
    onOpenAppStorageFolder: (treeUri: String, label: String, trail: List<Pair<String, String>>, isFile: Boolean) -> Unit =
        { uri, label, _, _ -> onOpenAppStorage(uri, label) },
    onOpenLocalFile: (path: String) -> Unit = { path -> onOpenFolder(path.substringBeforeLast('/')) },
    onRevealLocal: (path: String) -> Unit = { path -> onOpenFolder(path.substringBeforeLast('/')) },
    onProperties: (path: String) -> Unit = {},
    bannerShown: Boolean = false,
    banner: @Composable () -> Unit = {},
) {
    val app = LocalContext.current.applicationContext
    val viewModel: HomeViewModel = viewModel { HomeViewModel.create(app) }
    val appStorageRepo = remember(app) { FilesGraph.get(app).appStorage }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val hasAccess = rememberAllFilesAccess()
    LaunchedEffect(hasAccess) { viewModel.onAccessChanged(hasAccess) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }

    // Kept across recreation while the folder picker is open.
    var pendingAppLabel by rememberSaveable { mutableStateOf<String?>(null) }
    val grantTreeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val uri = if (res.resultCode == Activity.RESULT_OK) res.data?.data else null
        if (uri != null) viewModel.onAppStorageGranted(uri, pendingAppLabel)
        pendingAppLabel = null
    }

    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val openFolder by rememberUpdatedState(onOpenFolder)
    val openArchive by rememberUpdatedState(onOpenArchive)
    val openTasks by rememberUpdatedState(onOpenTasks)
    val openAppStorage by rememberUpdatedState(onOpenAppStorage)
    val openServerFolder by rememberUpdatedState(onOpenServerFolder)
    val openAppStorageFolder by rememberUpdatedState(onOpenAppStorageFolder)
    val openLocalFile by rememberUpdatedState(onOpenLocalFile)
    val revealLocal by rememberUpdatedState(onRevealLocal)
    LaunchedEffect(viewModel) {
        val scope = this
        viewModel.effects.collect { effect ->
            when (effect) {
                is HomeEffect.OpenFolder -> openFolder(effect.path)
                is HomeEffect.OpenArchive -> openArchive(effect.path)
                is HomeEffect.OpenAppStorage -> openAppStorage(effect.treeUri, effect.label)
                is HomeEffect.OpenServerFolder -> openServerFolder(effect.serverId, effect.path, effect.isFile)
                is HomeEffect.OpenAppStorageFolder -> openAppStorageFolder(effect.treeUri, effect.label, effect.trail, effect.isFile)
                is HomeEffect.OpenLocalFile -> openLocalFile(effect.path)
                is HomeEffect.RevealLocal -> revealLocal(effect.path)
                // A snackbar waits for its timeout; navigation must not wait behind it.
                is HomeEffect.Message -> scope.launch {
                    val message = effect.message
                    val text = when (message) {
                        is HomeMessage.RestoreStarted -> resources.getString(R.string.home_restore_started, message.name)
                        HomeMessage.RestoreNotStarted -> resources.getString(R.string.home_restore_not_started)
                        is HomeMessage.NotFound -> resources.getString(R.string.home_path_missing, message.name)
                        HomeMessage.SaveFailed -> resources.getString(R.string.home_save_failed)
                        HomeMessage.AccessNotKept -> resources.getString(R.string.home_access_not_kept)
                    }
                    val action = if (message is HomeMessage.RestoreStarted) resources.getString(R.string.home_view_tasks) else null
                    val result = snackbar.showFastSnackbar(text, actionLabel = action)
                    if (result == SnackbarResult.ActionPerformed) openTasks()
                }
            }
        }
    }

    val actions = remember(viewModel, onOpenFolder, onOpenArchive, onOpenTasks, onOpenTrash, onOpenSearch, onOpenSettings, onOpenAppStorage, onOpenNetworkServer) {
        HomeActions(
            openFolder = onOpenFolder,
            openArchive = onOpenArchive,
            openTasks = onOpenTasks,
            openTrash = onOpenTrash,
            openSearch = onOpenSearch,
            openSettings = onOpenSettings,
            refresh = viewModel::refresh,
            retry = viewModel::retry,
            continueTask = viewModel::continueTask,
            requestRestore = viewModel::requestRestore,
            confirmRestore = viewModel::confirmRestore,
            dismissDialog = viewModel::dismissDialog,
            openBookmark = viewModel::openBookmark,
            renameBookmark = viewModel::requestRenameBookmark,
            confirmRenameBookmark = viewModel::confirmRenameBookmark,
            removeBookmark = viewModel::removeBookmark,
            moveBookmark = viewModel::moveBookmark,
            openRecent = viewModel::openRecent,
            removeRecent = viewModel::removeRecent,
            goToLocation = { viewModel.goToLocation(it) },
            properties = onProperties,
            clearRecents = viewModel::requestClearRecents,
            confirmClearRecents = viewModel::confirmClearRecents,
            openOrGrantAppStorage = { provider ->
                val uri = provider.treeUri
                if (provider.granted && uri != null) {
                    onOpenAppStorage(uri, provider.label)
                } else {
                    pendingAppLabel = provider.label
                    runCatching { grantTreeLauncher.launch(appStorageRepo.grantIntent(provider.authority)) }
                }
            },
            addAppStorage = {
                pendingAppLabel = null
                runCatching { grantTreeLauncher.launch(appStorageRepo.grantIntent(null)) }
            },
            removeAppStorage = viewModel::removeAppStorage,
            openNetworkServer = onOpenNetworkServer,
            refreshNetworkServer = viewModel::refreshNetworkServer,
            removeNetworkServer = viewModel::removeNetworkServer,
        )
    }
    HomeContent(
        state = state,
        hasAccess = hasAccess,
        layout = rememberWindowLayout(),
        snackbar = snackbar,
        actions = actions,
        modifier = modifier,
        bannerShown = bannerShown,
        banner = banner,
    )
}

// Every Home event, passed as one parameter.
class HomeActions(
    val openFolder: (String) -> Unit,
    val openArchive: (String) -> Unit,
    val openTasks: () -> Unit,
    val openTrash: () -> Unit,
    val openSearch: () -> Unit,
    val openSettings: () -> Unit,
    val refresh: () -> Unit,
    val retry: () -> Unit,
    val continueTask: (Long) -> Unit,
    val requestRestore: (Long) -> Unit,
    val confirmRestore: () -> Unit,
    val dismissDialog: () -> Unit,
    val openBookmark: (String) -> Unit,
    val renameBookmark: (String) -> Unit,
    val confirmRenameBookmark: (String) -> Unit,
    val removeBookmark: (String) -> Unit,
    val moveBookmark: (path: String, up: Boolean) -> Unit,
    val openRecent: (path: String, isArchive: Boolean, isFile: Boolean) -> Unit,
    val removeRecent: (String) -> Unit,
    val goToLocation: (String) -> Unit = {},
    val properties: (String) -> Unit = {},
    val clearRecents: () -> Unit,
    val confirmClearRecents: () -> Unit,
    val openOrGrantAppStorage: (AppStorageProvider) -> Unit = {},
    val addAppStorage: () -> Unit = {},
    val removeAppStorage: (String) -> Unit = {},
    val openNetworkServer: (String) -> Unit = {},
    val refreshNetworkServer: (String) -> Unit = {},
    val removeNetworkServer: (String) -> Unit = {},
)

@Composable
fun HomeContent(
    state: HomeUiState,
    hasAccess: Boolean,
    layout: WindowLayout,
    snackbar: SnackbarHostState,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    bannerShown: Boolean = false,
    banner: @Composable () -> Unit = {},
) {
    // A collapsing title costs height a phone held sideways doesn't have.
    val scrollBehavior = if (layout.isShortLandscape) {
        TopAppBarDefaults.pinnedScrollBehavior()
    } else {
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    }
    // A pull opens the collapsed title before refreshing.
    val listScroll = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
    Scaffold(
        modifier = modifier,
        topBar = {
            HomeTopBar(
                short = layout.isShortLandscape,
                scrollBehavior = scrollBehavior,
                onSearch = actions.openSearch,
                onSettings = actions.openSettings,
                bannerShown = bannerShown,
                banner = banner,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val inner = Modifier.padding(padding).fillMaxSize()
        when {
            state.error != null -> ErrorPane(state.error, actions.retry, inner)
            state.loading -> DelayedLoadingPane(inner)
            else -> Box(inner) {
                HomeBody(state = state, hasAccess = hasAccess, layout = layout, actions = actions, scrollModifier = listScroll)
            }
        }
    }
    HomeDialogs(state.dialog, actions)
}

// Right below the search and settings buttons.
private val BANNER_TOP = 52.dp
private val BANNER_ROOM = 40.dp

@Composable
private fun HomeTopBar(
    short: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    bannerShown: Boolean,
    banner: @Composable () -> Unit,
) {
    val scrolled by remember(scrollBehavior) { derivedStateOf { scrollBehavior.state.collapsedFraction > 0.1f } }
    // The banner fills the gap above the title, which moves down only a little.
    val room by animateDpAsState(if (bannerShown && !scrolled && !short) BANNER_ROOM else 0.dp, label = "banner")
    val title: @Composable () -> Unit = {
        // The bar also lays out a small title beside the buttons; room there moves them.
        val small = LocalTextStyle.current.fontSize == MaterialTheme.typography.titleLarge.fontSize
        Column(Modifier.padding(top = if (small) 0.dp else room)) {
            Text(stringResource(R.string.home_title))
            Text(
                text = stringResource(R.string.home_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    val actions: @Composable RowScope.() -> Unit = {
        IconButton(onClick = onSearch) {
            Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.home_action_search))
        }
        IconButton(onClick = onSettings) {
            Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.home_action_settings))
        }
    }
    if (short) {
        Column {
            TopAppBar(title = title, actions = actions, scrollBehavior = scrollBehavior)
            AnimatedVisibility(visible = bannerShown) { banner() }
        }
        return
    }
    Box {
        MediumTopAppBar(
            title = title,
            actions = actions,
            expandedHeight = TopAppBarDefaults.MediumAppBarExpandedHeight + room,
            scrollBehavior = scrollBehavior,
        )
        AnimatedVisibility(
            visible = bannerShown && !scrolled,
            modifier = Modifier.windowInsetsPadding(TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Top)).padding(top = BANNER_TOP),
            enter = fadeIn(),
            exit = fadeOut(),
        ) { banner() }
    }
}

@Composable
private fun ErrorPane(error: HomeError, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    // Scrolls so the message and button stay reachable at large font sizes.
    Column(modifier.verticalScroll(rememberScrollState())) {
        EmptyState(
            icon = Icons.Outlined.ErrorOutline,
            title = stringResource(R.string.home_error_title),
            body = listOfNotNull(stringResource(R.string.home_error_body), error.detail).joinToString("\n\n"),
            action = { Button(onClick = onRetry) { Text(stringResource(R.string.home_retry)) } },
        )
    }
}

@Composable
private fun HomeBody(
    state: HomeUiState,
    hasAccess: Boolean,
    layout: WindowLayout,
    actions: HomeActions,
    scrollModifier: Modifier,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gutter = if (layout.isCompact) 16.dp else 24.dp
        val gap = if (layout.isCompact) 12.dp else 16.dp
        val maxColumns = when (layout.width) {
            WidthClass.COMPACT -> 1
            WidthClass.MEDIUM -> 2
            WidthClass.EXPANDED -> 3
        }
        val fits = columnsThatFit(maxWidth - gutter * 2, gap).coerceIn(1, maxColumns)
        val arrangement = homeArrangement(
            fits,
            hasActive = state.activeWork != null,
            hasContinue = state.hasContinue,
            hasAppStorage = false,
        )
        if (fits == 1) {
            SingleColumn(state, hasAccess, arrangement.columns.single(), gutter, gap, actions, scrollModifier)
        } else {
            MultiColumn(state, hasAccess, arrangement, gutter, gap, if (fits == 2) 1100.dp else 1440.dp, actions, scrollModifier)
        }
    }
}

private fun columnsThatFit(width: Dp, gap: Dp): Int = ((width + gap) / (MIN_COLUMN_WIDTH + gap)).toInt()

@Composable
private fun SingleColumn(
    state: HomeUiState,
    hasAccess: Boolean,
    sections: List<HomeSection>,
    gutter: Dp,
    gap: Dp,
    actions: HomeActions,
    scrollModifier: Modifier,
) {
    val itemModifier = Modifier.widthIn(max = READING_WIDTH).fillMaxWidth()
    val list = rememberLazyListState()
    // At its top the list stays there, so a card added above is seen.
    DisposableEffect(sections) {
        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
        onDispose {}
    }
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().then(scrollModifier),
        contentPadding = PaddingValues(start = gutter, end = gutter, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(gap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!hasAccess) item(key = "access") { AllFilesAccessCard(itemModifier) }
        if (!state.engineAvailable) item(key = "engine") { EngineNotice(state.engineProblem, itemModifier) }
        sections.forEach { section ->
            item(key = section.name) { HomeSectionView(section, state, actions, itemModifier) }
        }
    }
}

@Composable
private fun MultiColumn(
    state: HomeUiState,
    hasAccess: Boolean,
    arrangement: HomeArrangement,
    gutter: Dp,
    gap: Dp,
    maxWidth: Dp,
    actions: HomeActions,
    scrollModifier: Modifier,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(scrollModifier)
            .verticalScroll(rememberScrollState())
            .padding(start = gutter, end = gutter, top = 8.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = maxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            if (!hasAccess) AllFilesAccessCard(Modifier.fillMaxWidth())
            if (!state.engineAvailable) EngineNotice(state.engineProblem, Modifier.fillMaxWidth())
            arrangement.top.forEach { HomeSectionView(it, state, actions, Modifier.fillMaxWidth()) }
            Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Top) {
                arrangement.columns.forEach { column ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                        column.forEach { HomeSectionView(it, state, actions, Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun HomeSectionView(section: HomeSection, state: HomeUiState, actions: HomeActions, modifier: Modifier) {
    when (section) {
        HomeSection.ACTIVE -> state.activeWork?.let { ActiveWorkCard(it, actions.openTasks, modifier) }
        HomeSection.CONTINUE -> ContinueSection(state, actions, modifier)
        HomeSection.STORAGE -> StorageSection(
            state = state,
            onOpenFolder = actions.openFolder,
            modifier = modifier,
            onOpenAppStorage = actions.openOrGrantAppStorage,
            onRemoveAppStorage = actions.removeAppStorage,
            onOpenNetworkServer = actions.openNetworkServer,
            onRefreshNetworkServer = actions.refreshNetworkServer,
            onRemoveNetworkServer = actions.removeNetworkServer,
        )
        HomeSection.APP_STORAGE -> Unit
        HomeSection.QUICK_ACCESS -> QuickAccessSection(
            tiles = state.quickAccess,
            onOpenFolder = actions.openFolder,
            onOpenTrash = actions.openTrash,
            modifier = modifier,
            showAppStorage = state.localAppStorageEnabled,
            appProviders = state.ungrantedAppStorages,
            hasGrantedAppStorage = state.grantedAppStorages.isNotEmpty(),
            onOpenOrGrantApp = actions.openOrGrantAppStorage,
            onAddAppStorage = actions.addAppStorage,
        )
        HomeSection.BOOKMARKS -> BookmarksSection(state.bookmarks, actions, modifier)
        HomeSection.RECENT -> RecentSection(state.recents, actions, modifier)
    }
}

@Composable
private fun HomeDialogs(dialog: HomeDialog?, actions: HomeActions) {
    when (dialog) {
        is HomeDialog.ConfirmRestore -> ConfirmDialog(
            title = stringResource(R.string.home_restore_title, dialog.name),
            text = stringResource(R.string.home_restore_body),
            confirm = stringResource(R.string.home_restore_action),
            onConfirm = actions.confirmRestore,
            onDismiss = actions.dismissDialog,
            dismiss = stringResource(R.string.home_cancel),
            icon = Icons.Outlined.Restore,
        )
        is HomeDialog.RenameBookmark -> {
            val blank = stringResource(R.string.home_rename_blank)
            NameDialog(
                title = stringResource(R.string.home_rename_title),
                initial = dialog.label,
                confirm = stringResource(R.string.home_rename_confirm),
                onConfirm = actions.confirmRenameBookmark,
                onDismiss = actions.dismissDialog,
                validate = { if (it.isBlank()) blank else null },
                label = stringResource(R.string.home_rename_label),
                dismiss = stringResource(R.string.home_cancel),
                // A label is free text, so the whole of it is selected, dots and all.
                selectExtension = true,
            )
        }
        HomeDialog.ConfirmClearRecents -> ConfirmDialog(
            title = stringResource(R.string.home_recent_clear_title),
            text = stringResource(R.string.home_recent_clear_body),
            confirm = stringResource(R.string.home_recent_clear),
            onConfirm = actions.confirmClearRecents,
            onDismiss = actions.dismissDialog,
            dismiss = stringResource(R.string.home_cancel),
        )
        null -> Unit
    }
}

// Fewer columns below this, so rows don't get cramped.
private val MIN_COLUMN_WIDTH = 300.dp

// About the width a line of body text stays comfortable to read at.
private val READING_WIDTH = 720.dp
