package io.github.xnick417x.hatch.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.DualPane
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.feature.archive.ArchiveScreen
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.feature.browser.AppStorageScreen
import io.github.xnick417x.hatch.feature.browser.BookmarkReturn
import io.github.xnick417x.hatch.feature.browser.BrowseStart
import io.github.xnick417x.hatch.feature.browser.BrowserOpenTarget
import io.github.xnick417x.hatch.feature.browser.BrowserScreen
import io.github.xnick417x.hatch.feature.browser.FileViewers
import io.github.xnick417x.hatch.feature.browser.LocalPropertiesSheet
import io.github.xnick417x.hatch.feature.browser.MiniPlayerBar
import io.github.xnick417x.hatch.feature.browser.NetworkScreen
import io.github.xnick417x.hatch.feature.browser.RemoteBrowserScreen
import io.github.xnick417x.hatch.feature.browser.SearchScreen
import io.github.xnick417x.hatch.feature.browser.TrashScreen
import io.github.xnick417x.hatch.feature.home.HomeScreen
import io.github.xnick417x.hatch.feature.onboarding.OnboardingScreen
import io.github.xnick417x.hatch.feature.settings.LicensesScreen
import io.github.xnick417x.hatch.feature.settings.SettingsScreen
import io.github.xnick417x.hatch.feature.tasks.OperationConflictHost
import io.github.xnick417x.hatch.feature.tasks.TaskPromptHost
import io.github.xnick417x.hatch.feature.tasks.TasksScreen
import io.github.xnick417x.hatch.feature.tasks.rememberActiveWorkCount
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.files.mimeTypeOf
import io.github.xnick417x.hatch.ui.components.WidthClass
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout
import io.github.xnick417x.hatch.ui.components.showFastSnackbar
import java.io.File
import kotlin.reflect.KClass
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

private data class TopLevel(
    val route: Any,
    val routeClass: KClass<*>,
    val label: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

private val topLevels = listOf(
    TopLevel(HomeRoute, HomeRoute::class, R.string.app_nav_home, Icons.Outlined.Home, Icons.Filled.Home),
    TopLevel(BrowseRoute(), BrowseRoute::class, R.string.app_nav_files, Icons.Outlined.Folder, Icons.Filled.Folder),
    TopLevel(TasksRoute(), TasksRoute::class, R.string.app_nav_tasks, Icons.Outlined.TaskAlt, Icons.Filled.TaskAlt),
)

private val networkTopLevel = TopLevel(NetworkRoute, NetworkRoute::class, R.string.app_nav_network, Icons.Outlined.Dns, Icons.Filled.Dns)

// Screens where the navigation bar would only take room on a phone.
private val fullScreen = setOf(
    OnboardingRoute::class,
    ArchiveRoute::class,
    SearchRoute::class,
    SettingsRoute::class,
    LicensesRoute::class,
    TrashRoute::class,
)

@Composable
fun HatchZipShell(
    settings: Settings,
    destinations: SharedFlow<AppRequest>,
    appRequests: SharedFlow<AppRequest>,
    defaultHint: StateFlow<Boolean> = MutableStateFlow(false),
    onDefaultHintClosed: () -> Unit = {},
) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val layout = rememberWindowLayout()
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val activeWork = rememberActiveWorkCount()
    val start: Any = remember { if (settings.onboardingDone) HomeRoute else OnboardingRoute }
    // One browser under Files; numbered so a folder can open twice.
    var browseTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var browseOpenKind by rememberSaveable { mutableStateOf("L") }
    var browseOpenValue by rememberSaveable { mutableStateOf<String?>(null) }
    var browseOpenLabel by rememberSaveable { mutableStateOf("") }
    var browseRequest by rememberSaveable { mutableLongStateOf(0L) }
    // The server left via another tab; Network reopens it.
    var resumeServer by rememberSaveable { mutableStateOf<String?>(null) }
    // A file opened from a Home bookmark returns to Home when closed.
    DisposableEffect(nav) {
        BookmarkReturn.goHome = {
            while (nav.currentDestination?.let { d -> d.hasRoute(RemoteFolderRoute::class) || d.hasRoute(AppFolderRoute::class) } == true) {
                if (!nav.popBackStack()) break
            }
            nav.navigateTopLevel(HomeRoute)
        }
        onDispose { BookmarkReturn.goHome = null }
    }
    // Resets the move confirmation when Dual Pane Mode turns off.
    var skipDualPaneMoveConfirm by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settings.dualPaneMode) {
        if (!settings.dualPaneMode) skipDualPaneMoveConfirm = false
    }
    // The task to point at, kept out of the route so it survives.
    var highlight by rememberSaveable { mutableStateOf<Long?>(null) }
    val openTasks: (Long?) -> Unit = { id ->
        highlight = id
        nav.navigateTopLevel(TasksRoute())
    }
    val openFolder: (String) -> Unit = { path ->
        browseTarget = path
        browseOpenKind = "L"
        browseOpenValue = path
        browseOpenLabel = ""
        browseRequest += 1
        nav.navigateTopLevel(BrowseRoute())
        // The tab may come back with an archive open on top of the browser.
        nav.popBackStack<BrowseRoute>(inclusive = false)
    }
    val openAppStorageInPane: (String, String) -> Unit = { uri, label ->
        browseOpenKind = "A"
        browseOpenValue = uri
        browseOpenLabel = label
        browseRequest += 1
        nav.navigateTopLevel(BrowseRoute())
        nav.popBackStack<BrowseRoute>(inclusive = false)
    }
    val openNetworkInPane: (String) -> Unit = { serverId ->
        browseOpenKind = "N"
        browseOpenValue = serverId
        browseOpenLabel = ""
        browseRequest += 1
        nav.navigateTopLevel(BrowseRoute())
        nav.popBackStack<BrowseRoute>(inclusive = false)
    }

    val dualPane by rememberUpdatedState(settings.dualPaneMode)
    val openServer: (String) -> Unit = { serverId ->
        if (dualPane) {
            openNetworkInPane(serverId)
        } else {
            // Close an open server first, so Back leads to the server list.
            while (nav.currentDestination?.let { d -> d.hasRoute(RemoteFolderRoute::class) || d.hasRoute(AppFolderRoute::class) } == true) {
                if (!nav.popBackStack()) break
            }
            resumeServer = null
            nav.navigateTopLevel(NetworkRoute)
            nav.navigate(RemoteFolderRoute(serverId))
        }
    }

    LaunchedEffect(destinations, appRequests) {
        merge(destinations, appRequests).collect { r ->
            when (r) {
                is AppRequest.OpenFolder -> openFolder(r.path)
                is AppRequest.OpenArchive -> nav.navigate(ArchiveRoute(r.path)) { launchSingleTop = true }
                is AppRequest.OpenTasks -> openTasks(r.highlight)
                is AppRequest.OpenNetwork -> nav.navigateTopLevel(NetworkRoute)
                is AppRequest.OpenServer -> openServer(r.id)
                // Shown on the side: waiting for a snackbar here would hold up navigation.
                is AppRequest.Message -> launch {
                    snackbar.showFastSnackbar(r.text)
                }
            }
        }
    }

    val onPhoneDetail = layout.width == WidthClass.COMPACT && fullScreen.any { c -> destination?.hierarchy?.any { it.hasRoute(c) } == true }
    val onboarding = destination?.hierarchy?.any { it.hasRoute(OnboardingRoute::class) } == true
    val updateShown = rememberUpdateShown(ask = destination != null && !onboarding)
    val suiteType = when {
        onboarding || onPhoneDetail -> NavigationSuiteType.None
        layout.width == WidthClass.EXPANDED -> NavigationSuiteType.NavigationRail
        layout.width != WidthClass.COMPACT -> NavigationSuiteType.NavigationRail
        else -> NavigationSuiteType.NavigationBar
    }

    val visibleTopLevels = remember(settings.networkEnabled) {
        if (settings.networkEnabled) {
            listOf(topLevels[0], topLevels[1], networkTopLevel, topLevels[2])
        } else {
            topLevels
        }
    }

    NavigationSuiteScaffold(
        layoutType = suiteType,
        navigationSuiteItems = {
            visibleTopLevels.forEach { top ->
                // Server folders belong to Network, App Storage folders to Home.
                val inServer = top.routeClass == NetworkRoute::class && destination?.hierarchy?.any { it.hasRoute(RemoteFolderRoute::class) } == true
                val inAppStorage = top.routeClass == HomeRoute::class && destination?.hierarchy?.any { it.hasRoute(AppFolderRoute::class) } == true
                val selected = inServer || inAppStorage || destination?.hierarchy?.any { it.hasRoute(top.routeClass) } == true
                item(
                    selected = selected,
                    onClick = {
                        val leftServer = nav.currentBackStackEntry
                            ?.takeIf { it.destination.hasRoute(RemoteFolderRoute::class) }
                            ?.toRoute<RemoteFolderRoute>()?.serverId
                        // Close these folders first, or the tab's state brings them back.
                        while (nav.currentDestination?.let { d -> d.hasRoute(RemoteFolderRoute::class) || d.hasRoute(AppFolderRoute::class) } == true) {
                            if (!nav.popBackStack()) break
                        }
                        val toNetwork = top.routeClass == NetworkRoute::class
                        nav.navigateTopLevel(top.route)
                        when {
                            // Tapping Network inside a server goes to the server list.
                            toNetwork && leftServer != null -> resumeServer = null
                            toNetwork -> resumeServer?.let {
                                resumeServer = null
                                nav.navigate(RemoteFolderRoute(it))
                            }
                            leftServer != null -> resumeServer = leftServer
                        }
                    },
                    icon = {
                        if (top.routeClass == TasksRoute::class && activeWork > 0) {
                            BadgedBox(badge = { Badge { Text(activeWork.toString()) } }) {
                                Icon(if (selected) top.selectedIcon else top.icon, contentDescription = null)
                            }
                        } else {
                            Icon(if (selected) top.selectedIcon else top.icon, contentDescription = null)
                        }
                    },
                    label = { Text(stringResource(top.label)) },
                )
            }
        },
    ) {
        // The bar pads itself for system bars; screens must not again.
        val consumed = when (suiteType) {
            NavigationSuiteType.NavigationBar -> WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
            NavigationSuiteType.NavigationRail, NavigationSuiteType.NavigationDrawer ->
                WindowInsets.safeDrawing.only(WindowInsetsSides.Start)
            else -> WindowInsets(0)
        }
        val openTarget = when (browseOpenKind) {
            "A" -> browseOpenValue?.let { BrowserOpenTarget.AppStorage(it, browseOpenLabel) }
            "N" -> browseOpenValue?.let { BrowserOpenTarget.Network(it) }
            else -> browseTarget?.let { BrowserOpenTarget.Local(it) }
        }
        Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().consumeWindowInsets(consumed)) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AppNavHost(
                nav = nav,
                start = start,
                settings = settings,
                width = layout.width,
                target = BrowseTarget(browseTarget, openTarget, browseRequest),
                skipDualPaneMoveConfirm = skipDualPaneMoveConfirm,
                onSkipDualPaneMoveConfirmChange = { skipDualPaneMoveConfirm = it },
                openFolder = openFolder,
                openAppStorageInPane = openAppStorageInPane,
                openNetworkInPane = openNetworkInPane,
                openTasks = openTasks,
                highlight = highlight,
                updateShown = updateShown,
            )
            BookmarkCover()
            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing),
            )
        }
        // Above the tabs while a song is loaded.
        MiniPlayerBar()
        }
        // The tab bar already reaches behind the buttons.
        if (suiteType != NavigationSuiteType.NavigationBar) NavigationButtonsStrip(Modifier.align(Alignment.BottomCenter))
        }
    }
    val hint by defaultHint.collectAsStateWithLifecycle()
    if (hint) DefaultAppHint(onDismiss = onDefaultHintClosed)
    // Questions from running work, wherever the person is.
    TaskPromptHost()
    OperationConflictHost()
}

// Keeps Back and Home readable over a list; nothing with gesture navigation.
@Composable
private fun NavigationButtonsStrip(modifier: Modifier) {
    Spacer(
        modifier
            .fillMaxWidth()
            .windowInsetsBottomHeight(WindowInsets.tappableElement)
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.8f)),
    )
}

// Hides the bookmarked file's folder until the file shows.
@Composable
private fun BookmarkCover() {
    val covering = BookmarkReturn.covering
    LaunchedEffect(covering) {
        if (covering) {
            delay(15_000)
            BookmarkReturn.giveUp()
        }
    }
    AnimatedVisibility(
        visible = covering,
        enter = fadeIn(tween(90, easing = FastOutLinearInEasing)),
        exit = fadeOut(tween(210, delayMillis = 90, easing = LinearOutSlowInEasing)),
    ) {
        var showSpinner by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(400)
            showSpinner = true
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
            contentAlignment = Alignment.Center,
        ) {
            if (showSpinner && !BookmarkReturn.leaving) CircularProgressIndicator()
        }
    }
}

// Where the browser was last asked to go, and which request that was.
private data class BrowseTarget(val path: String?, val openTarget: BrowserOpenTarget?, val request: Long)

@Composable
private fun AppNavHost(
    nav: NavHostController,
    start: Any,
    settings: Settings,
    width: WidthClass,
    target: BrowseTarget,
    skipDualPaneMoveConfirm: Boolean,
    onSkipDualPaneMoveConfirmChange: (Boolean) -> Unit,
    openFolder: (String) -> Unit,
    openAppStorageInPane: (String, String) -> Unit,
    openNetworkInPane: (String) -> Unit,
    openTasks: (Long?) -> Unit,
    highlight: Long?,
    updateShown: MutableState<Boolean>,
) {
    val context = LocalContext.current
    val data = remember(context) { DataGraph.get(context) }
    val scope = rememberCoroutineScope()
    // Closes the server or App Storage folder first, or its tab would reopen it.
    val goToStorage: () -> Unit = {
        nav.popBackStack()
        openFolder(StorageAccess.internalRoot)
    }

    NavHost(
        nav,
        startDestination = start,
        enterTransition = { screenEnter() },
        exitTransition = { screenExit() },
        popEnterTransition = { screenEnter() },
        popExitTransition = { screenExit() },
    ) {
        composable<OnboardingRoute> {
            OnboardingScreen(onDone = {
                if (nav.previousBackStackEntry != null) {
                    nav.popBackStack()
                } else {
                    nav.navigate(HomeRoute) { popUpTo(OnboardingRoute) { inclusive = true } }
                }
            })
        }
        composable<HomeRoute> {
            var propertiesPath by rememberSaveable { mutableStateOf<String?>(null) }
            HomeScreen(
                onOpenFolder = openFolder,
                onOpenArchive = { nav.navigate(ArchiveRoute(it)) },
                onOpenTasks = { openTasks(null) },
                onOpenTrash = { nav.navigate(TrashRoute) },
                bannerShown = updateShown.value,
                banner = { UpdateBanner(updateShown) },
                onOpenSearch = { nav.navigate(SearchRoute(StorageAccess.internalRoot)) },
                onOpenSettings = { nav.navigate(SettingsRoute) { launchSingleTop = true } },
                onOpenAppStorage = { uri, label ->
                    if (settings.dualPaneMode) {
                        openAppStorageInPane(uri, label)
                    } else {
                        nav.navigate(AppFolderRoute(uri, label))
                    }
                },
                onOpenNetworkServer = { serverId ->
                    if (settings.dualPaneMode) {
                        openNetworkInPane(serverId)
                    } else {
                        nav.navigate(RemoteFolderRoute(serverId))
                    }
                },
                onOpenServerFolder = { serverId, path, isFile ->
                    if (isFile) BrowseStart.remoteFile(serverId, path, returnHome = true) else BrowseStart.remote(serverId, path)
                    if (settings.dualPaneMode) {
                        openNetworkInPane(serverId)
                    } else {
                        nav.navigate(RemoteFolderRoute(serverId))
                    }
                },
                onOpenAppStorageFolder = { uri, label, trail, isFile ->
                    // Bookmarked files open in the viewer; apps go via their folder.
                    val file = trail.lastOrNull()
                    val opened = isFile && file != null && FileViewers.openDocument(context, uri, file.first, file.second)
                    if (!opened) {
                        if (isFile) BrowseStart.appStorageFile(uri, trail, returnHome = true) else BrowseStart.appStorage(uri, trail)
                        if (settings.dualPaneMode) {
                            openAppStorageInPane(uri, label)
                        } else {
                            nav.navigate(AppFolderRoute(uri, label))
                        }
                    }
                },
                onOpenLocalFile = { path ->
                    scope.launch {
                        // A renamed archive opens as one, as it does in its folder.
                        val engine = EngineGraph.get(context)
                        val unknown = mimeTypeOf(path.substringAfterLast('/')) == "application/octet-stream"
                        if (unknown && engine.loadError == null && engine.archives.holdsArchive(path)) {
                            nav.navigate(ArchiveRoute(path))
                            return@launch
                        }
                        // Opened over Home in the viewers; apps need their installer.
                        if (!FileViewers.openLocal(context, path)) {
                            BrowseStart.localFile(path, returnHome = true)
                            openFolder(path.substringBeforeLast('/'))
                        }
                    }
                },
                onRevealLocal = { path ->
                    BrowseStart.revealLocal(path)
                    openFolder(path.substringBeforeLast('/'))
                },
                onProperties = { propertiesPath = it },
            )
            propertiesPath?.let { LocalPropertiesSheet(it) { propertiesPath = null } }
        }
        composable<BrowseRoute> { back ->
            val route = back.toRoute<BrowseRoute>()
            val initial = remember(route.path) {
                route.path ?: settings.lastFolder?.takeIf { File(it).isDirectory } ?: StorageAccess.internalRoot
            }
            val path = target.path ?: initial
            val dual = settings.dualPaneMode || when (settings.dualPane) {
                DualPane.ON -> width != WidthClass.COMPACT
                DualPane.OFF -> false
                DualPane.AUTO -> width == WidthClass.EXPANDED
            }
            // On a wide screen an archive opens beside the folder it is in.
            var sideArchive by rememberSaveable { mutableStateOf<String?>(null) }
            val sidePane = width == WidthClass.EXPANDED
            Row(Modifier.fillMaxSize()) {
                BrowserScreen(
                    path = path,
                    openRequest = target.request,
                    openTarget = target.openTarget,
                    onOpenArchive = { path -> if (sidePane) sideArchive = path else nav.navigate(ArchiveRoute(path)) },
                    onOpenSettings = { nav.navigate(SettingsRoute) { launchSingleTop = true } },
                    onOpenSearch = { root -> nav.navigate(SearchRoute(root)) },
                    onExitRoot = if (nav.previousBackStackEntry != null) ({ nav.popBackStack() }) else null,
                    onHome = { nav.navigateTopLevel(HomeRoute) },
                    onPathChanged = { p -> scope.launch { data.settings.update { it.copy(lastFolder = p) } } },
                    dualPane = dual && sideArchive == null,
                    dualPaneMode = settings.dualPaneMode,
                    skipMoveConfirm = skipDualPaneMoveConfirm,
                    onSkipMoveConfirmChange = onSkipDualPaneMoveConfirmChange,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                AnimatedVisibility(
                    visible = sidePane && sideArchive != null,
                    enter = slideInHorizontally { it },
                    exit = slideOutHorizontally { it },
                ) {
                    Row {
                        VerticalDivider()
                        sideArchive?.let { path ->
                            ArchiveScreen(
                                path = path,
                                onClose = { sideArchive = null },
                                onOpenFolder = { folder ->
                                    sideArchive = null
                                    openFolder(folder)
                                },
                                onOpenTask = { id ->
                                    sideArchive = null
                                    openTasks(id)
                                },
                                embedded = true,
                                modifier = Modifier.width(440.dp).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        }
        composable<ArchiveRoute> { back ->
            val route = back.toRoute<ArchiveRoute>()
            ArchiveScreen(
                path = route.path,
                onClose = { if (!nav.popBackStack()) nav.navigateTopLevel(HomeRoute) },
                onOpenFolder = openFolder,
                onOpenTask = { id ->
                    // The archive is gone or busy; the tab shows the folder instead.
                    nav.popBackStack()
                    openTasks(id)
                },
            )
        }
        composable<TasksRoute> { back ->
            val route = back.toRoute<TasksRoute>()
            TasksScreen(
                onOpenFolder = openFolder,
                onOpenArchive = { nav.navigate(ArchiveRoute(it)) },
                highlightTaskId = highlight ?: route.highlight,
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                onOpenLicenses = { nav.navigate(LicensesRoute) },
                onOpenOnboarding = { nav.navigate(OnboardingRoute) },
                onOpenTrash = { nav.navigate(TrashRoute) },
                onBack = { nav.popBackStack() },
            )
        }
        composable<LicensesRoute> { LicensesScreen(onBack = { nav.popBackStack() }) }
        composable<SearchRoute> { back ->
            val route = back.toRoute<SearchRoute>()
            SearchScreen(
                root = route.root,
                onOpenFolder = openFolder,
                onOpenArchive = { nav.navigate(ArchiveRoute(it)) },
                onBack = { nav.popBackStack() },
            )
        }
        composable<TrashRoute> { TrashScreen(onBack = { nav.popBackStack() }) }
        composable<AppFolderRoute> { back ->
            val route = back.toRoute<AppFolderRoute>()
            AppStorageScreen(
                treeUri = route.treeUri,
                label = route.label,
                onBack = { nav.popBackStack() },
                onGoHome = goToStorage,
            )
        }
        composable<NetworkRoute> {
            NetworkScreen(
                onOpenServer = { serverId ->
                    if (settings.dualPaneMode) {
                        openNetworkInPane(serverId)
                    } else {
                        nav.navigate(RemoteFolderRoute(serverId))
                    }
                },
            )
        }
        composable<RemoteFolderRoute> { back ->
            val route = back.toRoute<RemoteFolderRoute>()
            RemoteBrowserScreen(
                serverId = route.serverId,
                onBack = { nav.popBackStack() },
                onGoHome = goToStorage,
            )
        }
    }
}

// How to make HatchZip the default; Android has no role for it.
@Composable
private fun DefaultAppHint(onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Counted once on screen, so it never comes back.
    LaunchedEffect(Unit) { DataGraph.get(context).settings.update { it.copy(defaultAppHintShown = true) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
        title = { Text(stringResource(R.string.app_default_hint_title)) },
        text = { Text(stringResource(R.string.app_default_hint_body)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.app_default_hint_ok)) } },
    )
}

private val ScreenEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

// A quick fade-through for every tab and screen change.
private fun screenEnter(): EnterTransition =
    fadeIn(tween(210, delayMillis = 90, easing = LinearOutSlowInEasing)) +
        scaleIn(tween(300, delayMillis = 90, easing = ScreenEasing), initialScale = 0.96f)

private fun screenExit(): ExitTransition = fadeOut(tween(90, easing = FastOutLinearInEasing))

// Top-level destinations keep their own back stacks, as the bottom bar's tabs.
private fun NavHostController.navigateTopLevel(route: Any) {
    val home = runCatching { getBackStackEntry<HomeRoute>() }.isSuccess
    navigate(route) {
        if (home) {
            popUpTo<HomeRoute> { saveState = true }
        } else {
            popUpTo(graph.findStartDestination().id) { saveState = true }
        }
        launchSingleTop = true
        restoreState = true
    }
}
