package io.github.xnick417x.hatch.feature.browser

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.ui.components.HatchSnackbarHost
import io.github.xnick417x.hatch.ui.components.StorageDestination
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout

// The file manager: one pane, or two side by side in dual pane.
@Composable
fun BrowserScreen(
    path: String,
    onOpenArchive: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: (root: String) -> Unit,
    onExitRoot: (() -> Unit)?,
    onHome: () -> Unit,
    onPathChanged: (String) -> Unit = {},
    dualPane: Boolean = false,
    dualPaneMode: Boolean = false,
    skipMoveConfirm: Boolean = false,
    onSkipMoveConfirmChange: (Boolean) -> Unit = {},
    openTarget: BrowserOpenTarget? = null,
    modifier: Modifier = Modifier,
    openRequest: Long = 0L,
) {
    val context = LocalContext.current.applicationContext
    val deps = remember(context) { BrowserDeps.from(context) }
    val layout = rememberWindowLayout()
    val snackbar = remember { SnackbarHostState() }

    val first = paneViewModel(0, path, deps)
    val second = if (dualPane) paneViewModel(1, path, deps) else null
    var focused by rememberSaveable { mutableIntStateOf(0) }
    val activeIndex = if (second == null) 0 else focused
    val active = if (activeIndex == 1 && second != null) second else first

    // Per-pane storage source encoded with newline delimiters for rememberSaveable.
    var pane0Encoded by rememberSaveable { mutableStateOf("L") }
    var pane1Encoded by rememberSaveable { mutableStateOf("L") }
    val pane0Source = remember(pane0Encoded) { decodePaneSource(pane0Encoded) }
    val pane1Source = remember(pane1Encoded) { decodePaneSource(pane1Encoded) }

    LaunchedEffect(dualPane) {
        if (!dualPane) {
            pane0Encoded = "L"
            pane1Encoded = "L"
        }
    }

    // Kept for both panes: a request one pane took must not move the other later.
    var lastHandledRequest by rememberSaveable { mutableLongStateOf(0L) }
    // Applied before the first frame, so the new folder opens at once.
    remember(openRequest) {
        val local = openTarget as? BrowserOpenTarget.Local ?: if (openTarget == null) BrowserOpenTarget.Local(path) else null
        if (openRequest > 0L && openRequest != lastHandledRequest && local != null) {
            val pane = when {
                activeIndex == 1 && second != null -> second.takeIf { pane1Source is PaneSource.Local }
                else -> first.takeIf { pane0Source is PaneSource.Local }
            }
            pane?.openFromOutside(local.path, openRequest)
        }
        openRequest
    }

    LaunchedEffect(path, openTarget, openRequest) {
        if (openRequest > 0L) {
            if (openRequest == lastHandledRequest) return@LaunchedEffect
            lastHandledRequest = openRequest
            val target = openTarget ?: BrowserOpenTarget.Local(path)
            when (target) {
                is BrowserOpenTarget.Local -> {
                    if (activeIndex == 1 && second != null) {
                        pane1Encoded = "L"
                        second.openFromOutside(target.path, openRequest)
                    } else {
                        pane0Encoded = "L"
                        first.openFromOutside(target.path, openRequest)
                    }
                }
                is BrowserOpenTarget.AppStorage -> {
                    val encoded = encodeAppSource(target.treeUri, target.label)
                    if (activeIndex == 1 && second != null) pane1Encoded = encoded else pane0Encoded = encoded
                }
                is BrowserOpenTarget.Network -> {
                    val encoded = encodeNetworkSource(target.serverId)
                    if (activeIndex == 1 && second != null) pane1Encoded = encoded else pane0Encoded = encoded
                }
            }
        } else {
            active.openFromOutside(path, 0L)
        }
    }

    val firstState by first.state.collectAsStateWithLifecycle()
    val secondState = second?.state?.collectAsStateWithLifecycle()?.value

    val reportPath by rememberUpdatedState(onPathChanged)
    val activePath = when {
        activeIndex == 1 && secondState != null && pane1Source is PaneSource.Local -> secondState.path
        activeIndex == 0 && pane0Source is PaneSource.Local -> firstState.path
        else -> null
    }
    LaunchedEffect(activePath) { activePath?.let(reportPath) }

    val shortHeight = layout.isShortLandscape
    if (second == null || secondState == null) {
        BrowserPane(
            vm = first,
            snackbar = snackbar,
            active = true,
            other = null,
            sidePanelAllowed = layout.isExpanded,
            shortHeight = shortHeight,
            expanded = layout.isExpanded,
            insets = ScaffoldDefaults.contentWindowInsets,
            onFocus = {},
            onOpenArchive = onOpenArchive,
            onOpenSettings = onOpenSettings,
            onOpenSearch = onOpenSearch,
            onExitRoot = onExitRoot,
            onHome = onHome,
            modifier = modifier,
        )
        return
    }

    var pane0ExternalDest by remember { mutableStateOf<PaneDestination?>(null) }
    var pane1ExternalDest by remember { mutableStateOf<PaneDestination?>(null) }
    var switchingPane by remember { mutableStateOf<Int?>(null) }

    // Per-pane view mode and size in dual pane.
    val defaultDualView = remember(firstState.settings.viewMode, firstState.settings.listSize, firstState.settings.gridSize) {
        PaneViewConfig(
            viewMode = if (firstState.settings.viewMode == ViewMode.DUAL_LIST) ViewMode.LIST else firstState.settings.viewMode,
            listSize = firstState.settings.listSize,
            gridSize = firstState.settings.gridSize,
        )
    }
    var pane0ViewEncoded by rememberSaveable { mutableStateOf(encodePaneView(defaultDualView)) }
    var pane1ViewEncoded by rememberSaveable { mutableStateOf(encodePaneView(defaultDualView)) }
    val pane0View = remember(pane0ViewEncoded, defaultDualView) { decodePaneView(pane0ViewEncoded, defaultDualView) }
    val pane1View = remember(pane1ViewEncoded, defaultDualView) { decodePaneView(pane1ViewEncoded, defaultDualView) }

    val pane0LocalLabel = folderTitle(firstState).ifBlank { nameOf(firstState.path) }
    val pane1LocalLabel = folderTitle(secondState).ifBlank { nameOf(secondState.path) }

    val openInPane0: (String) -> Unit = { p ->
        pane0Encoded = "L"
        first.navigate(p)
        focused = 0
    }
    val openInPane1: (String) -> Unit = { p ->
        pane1Encoded = "L"
        second.navigate(p)
        focused = 1
    }

    val pane0Dest = when (pane0Source) {
        PaneSource.Local -> PaneDestination(
            destination = StorageDestination.Local(firstState.path),
            label = pane0LocalLabel,
            writable = firstState.writable,
            openLocal = openInPane0,
            refresh = { first.refresh(silent = true) },
        )
        else -> pane0ExternalDest?.copy(openLocal = openInPane0)
    }
    val pane1Dest = when (pane1Source) {
        PaneSource.Local -> PaneDestination(
            destination = StorageDestination.Local(secondState.path),
            label = pane1LocalLabel,
            writable = secondState.writable,
            openLocal = openInPane1,
            refresh = { second.refresh(silent = true) },
        )
        else -> pane1ExternalDest?.copy(openLocal = openInPane1)
    }

    val leftInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.Start)
    val rightInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End)

    Box(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            DualPaneSlot(
                source = pane0Source,
                vm = first,
                snackbar = snackbar,
                active = activeIndex == 0,
                other = pane1Dest,
                directDualPane = dualPaneMode,
                skipMoveConfirm = skipMoveConfirm,
                onSkipMoveConfirmChange = onSkipMoveConfirmChange,
                shortHeight = shortHeight,
                expanded = layout.isExpanded,
                insets = leftInsets,
                onFocus = { focused = 0 },
                onSwitchLocation = { switchingPane = 0 },
                onGoHome = { openInPane0(StorageAccess.internalRoot) },
                onExternalDestinationChanged = { pane0ExternalDest = it },
                viewConfig = pane0View,
                onViewConfigChange = { pane0ViewEncoded = encodePaneView(it.withoutDualList()) },
                onOpenArchive = onOpenArchive,
                onOpenSettings = onOpenSettings,
                onOpenSearch = onOpenSearch,
                onExitRoot = onExitRoot,
                onHome = onHome,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            VerticalDivider()
            DualPaneSlot(
                source = pane1Source,
                vm = second,
                snackbar = snackbar,
                active = activeIndex == 1,
                other = pane0Dest,
                directDualPane = dualPaneMode,
                skipMoveConfirm = skipMoveConfirm,
                onSkipMoveConfirmChange = onSkipMoveConfirmChange,
                shortHeight = shortHeight,
                expanded = layout.isExpanded,
                insets = rightInsets,
                onFocus = { focused = 1 },
                onSwitchLocation = { switchingPane = 1 },
                onGoHome = { openInPane1(StorageAccess.internalRoot) },
                onExternalDestinationChanged = { pane1ExternalDest = it },
                viewConfig = pane1View,
                onViewConfigChange = { pane1ViewEncoded = encodePaneView(it.withoutDualList()) },
                onOpenArchive = onOpenArchive,
                onOpenSettings = onOpenSettings,
                onOpenSearch = onOpenSearch,
                onExitRoot = onExitRoot,
                onHome = onHome,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        HatchSnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Bottom)),
        )
    }

    switchingPane?.let { paneIdx ->
        PaneLocationPickerDialog(
            onSelect = { target ->
                switchingPane = null
                focused = paneIdx
                when (target) {
                    is BrowserOpenTarget.Local -> {
                        if (paneIdx == 0) {
                            pane0Encoded = "L"
                            first.navigate(target.path)
                        } else {
                            pane1Encoded = "L"
                            second.navigate(target.path)
                        }
                    }
                    is BrowserOpenTarget.AppStorage -> {
                        val enc = encodeAppSource(target.treeUri, target.label)
                        if (paneIdx == 0) pane0Encoded = enc else pane1Encoded = enc
                    }
                    is BrowserOpenTarget.Network -> {
                        val enc = encodeNetworkSource(target.serverId)
                        if (paneIdx == 0) pane0Encoded = enc else pane1Encoded = enc
                    }
                }
            },
            onDismiss = { switchingPane = null },
        )
    }
}

@Composable
private fun DualPaneSlot(
    source: PaneSource,
    vm: BrowserViewModel,
    snackbar: SnackbarHostState,
    active: Boolean,
    other: PaneDestination?,
    directDualPane: Boolean,
    skipMoveConfirm: Boolean,
    onSkipMoveConfirmChange: (Boolean) -> Unit,
    shortHeight: Boolean,
    expanded: Boolean,
    insets: WindowInsets,
    onFocus: () -> Unit,
    onSwitchLocation: () -> Unit,
    onGoHome: () -> Unit,
    onExternalDestinationChanged: (PaneDestination?) -> Unit,
    viewConfig: PaneViewConfig,
    onViewConfigChange: (PaneViewConfig) -> Unit,
    onOpenArchive: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onExitRoot: (() -> Unit)?,
    onHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (source) {
        PaneSource.Local -> BrowserPane(
            vm = vm,
            snackbar = snackbar,
            active = active,
            other = other,
            sidePanelAllowed = false,
            shortHeight = shortHeight,
            expanded = expanded,
            insets = insets,
            onFocus = onFocus,
            onOpenArchive = onOpenArchive,
            onOpenSettings = onOpenSettings,
            onOpenSearch = onOpenSearch,
            onExitRoot = onExitRoot,
            onHome = onHome,
            directDualPane = directDualPane,
            skipMoveConfirm = skipMoveConfirm,
            onSkipMoveConfirmChange = onSkipMoveConfirmChange,
            onSwitchLocation = onSwitchLocation,
            showSnackbarHost = false,
            viewConfig = viewConfig,
            onViewConfigChange = onViewConfigChange,
            modifier = modifier,
        )
        is PaneSource.AppStorage -> AppStoragePane(
            treeUri = source.treeUri,
            label = source.label,
            onBack = onSwitchLocation,
            onGoHome = onGoHome,
            embeddedDualPane = true,
            active = active,
            insets = insets,
            externalSnackbar = snackbar,
            other = other,
            directDualPane = directDualPane,
            skipMoveConfirm = skipMoveConfirm,
            onSkipMoveConfirmChange = onSkipMoveConfirmChange,
            onFocus = onFocus,
            onSwitchLocation = onSwitchLocation,
            onDestinationChanged = onExternalDestinationChanged,
            viewConfig = viewConfig,
            onViewConfigChange = onViewConfigChange,
            modifier = modifier,
        )
        is PaneSource.Network -> RemoteBrowserPane(
            serverId = source.serverId,
            onBack = onSwitchLocation,
            onGoHome = onGoHome,
            embeddedDualPane = true,
            active = active,
            insets = insets,
            externalSnackbar = snackbar,
            other = other,
            directDualPane = directDualPane,
            skipMoveConfirm = skipMoveConfirm,
            onSkipMoveConfirmChange = onSkipMoveConfirmChange,
            onFocus = onFocus,
            onSwitchLocation = onSwitchLocation,
            onDestinationChanged = onExternalDestinationChanged,
            viewConfig = viewConfig,
            onViewConfigChange = onViewConfigChange,
            modifier = modifier,
        )
    }
}

private fun encodePaneView(v: PaneViewConfig): String = "${v.viewMode.name}|${v.listSize}|${v.gridSize}"

private fun decodePaneView(encoded: String, fallback: PaneViewConfig): PaneViewConfig {
    val parts = encoded.split("|")
    if (parts.size != 3) return fallback.withoutDualList()
    val mode = ViewMode.entries.firstOrNull { it.name == parts[0] } ?: fallback.viewMode
    val listSize = parts[1].toIntOrNull()?.coerceIn(0, 3) ?: fallback.listSize
    val gridSize = parts[2].toIntOrNull()?.coerceIn(0, 3) ?: fallback.gridSize
    return PaneViewConfig(mode, listSize, gridSize).withoutDualList()
}

private sealed interface PaneSource {
    data object Local : PaneSource
    data class AppStorage(val treeUri: String, val label: String) : PaneSource
    data class Network(val serverId: String) : PaneSource
}

private fun encodeAppSource(treeUri: String, label: String): String = "A\n$treeUri\n$label"

private fun encodeNetworkSource(serverId: String): String = "N\n$serverId"

private fun decodePaneSource(encoded: String): PaneSource {
    val parts = encoded.split("\n")
    return when (parts.firstOrNull()) {
        "A" -> if (parts.size >= 3) PaneSource.AppStorage(parts[1], parts[2]) else PaneSource.Local
        "N" -> if (parts.size >= 2 && parts[1].isNotBlank()) PaneSource.Network(parts[1]) else PaneSource.Local
        else -> PaneSource.Local
    }
}

@Composable
private fun paneViewModel(id: Int, path: String, deps: BrowserDeps): BrowserViewModel =
    viewModel(key = "browser-pane-$id") { BrowserViewModel(createSavedStateHandle(), path, deps) }
