package io.github.xnick417x.hatch.feature.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Adb
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.VerticalSplit
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.DualPane
import io.github.xnick417x.hatch.data.ThemeMode
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.ui.components.DelayedLoadingPane
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.SectionHeader
import io.github.xnick417x.hatch.ui.components.WindowLayout
import io.github.xnick417x.hatch.ui.components.notificationSettingsIntent
import io.github.xnick417x.hatch.ui.components.rememberAllFilesAccess
import io.github.xnick417x.hatch.ui.components.rememberNotificationPermission
import io.github.xnick417x.hatch.ui.components.rememberRequestAllFilesAccess
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout
import io.github.xnick417x.hatch.ui.components.webIntent
import io.github.xnick417x.hatch.ui.theme.supportsDynamicColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val READING_WIDTH_DP = 720
internal const val ANDROID_REPO_URL = "https://github.com/Xnick417x/Hatch"
internal const val WEBSITE_URL = "https://hatchapp.pages.dev"
internal const val SOURCE_URL = "https://github.com/xevrion/hatchzip"
internal const val SUPPORT_URL = "https://ko-fi.com/xnick417x"

// Permission state, read by the wrapper for testability.
@Immutable
data class PermissionState(
    val allFiles: Boolean,
    val notifications: Boolean,
    // Android 13+ shows its own prompt; else system settings.
    val canPromptNotifications: Boolean,
)

@Immutable
class SettingsActions(
    val selectCategory: (SettingsCategory) -> Unit,
    val retry: () -> Unit,
    val setThemeMode: (ThemeMode) -> Unit,
    val setDynamicColor: (Boolean) -> Unit,
    val setHatchGreen: (Boolean) -> Unit,
    val setHatchZipYellow: (Boolean) -> Unit,
    val setPureBlack: (Boolean) -> Unit,
    val setHighContrast: (Boolean) -> Unit,
    val dragKeepFree: (Long) -> Unit,
    val commitKeepFree: () -> Unit,
    val stepKeepFree: (Int) -> Unit,
    val setVerifyFirst: (Boolean) -> Unit,
    val setKeepArchive: (Boolean) -> Unit,
    val setOpenWhenDone: (Boolean) -> Unit,
    val clearExtractChoice: () -> Unit = {},
    val setDeleteSourceAfterCompress: (Boolean) -> Unit = {},
    val setDeleteSourceDuringCompress: (Boolean) -> Unit = {},
    val setCreateSeparateArchives: (Boolean) -> Unit = {},
    val setShowHidden: (Boolean) -> Unit,
    val setShowSystemFolders: (Boolean) -> Unit = {},
    val setShowThumbnails: (Boolean) -> Unit,
    val setRemoteThumbnails: (Boolean) -> Unit,
    val setFoldersFirst: (Boolean) -> Unit,
    val setDualPane: (DualPane) -> Unit,
    val setDualPaneMode: (Boolean) -> Unit = {},
    val setUseTrash: (Boolean) -> Unit,
    val setTrashDays: (Int) -> Unit,
    val setConfirmDelete: (Boolean) -> Unit,
    val setLocalAppStorage: (Boolean) -> Unit,
    val setNetworkEnabled: (Boolean) -> Unit = {},
    val setShizukuAccess: (Boolean) -> Unit = {},
    val setShowServersOnHome: (Boolean) -> Unit = {},
    val requestAllFiles: () -> Unit,
    val requestNotifications: () -> Unit,
    val openNotificationSettings: () -> Unit,
    val openAndroidRepo: () -> Unit,
    val openWebsite: () -> Unit,
    val openSource: () -> Unit,
    val openSupport: () -> Unit,
    val openLicenses: () -> Unit,
    val openOnboarding: () -> Unit,
    val openTrash: () -> Unit,
)

@Composable
fun SettingsScreen(
    onOpenLicenses: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenTrash: () -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val viewModel: SettingsViewModel = viewModel {
        SettingsViewModel(DataGraph.get(context).settings, { readAbout(context) }, createSavedStateHandle())
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val saveFailed = stringResource(R.string.settings_save_failed)
    val shizukuNotRunning = stringResource(R.string.settings_shizuku_not_running)
    val shizukuDenied = stringResource(R.string.settings_shizuku_denied)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                SettingsEffect.SaveFailed -> snackbar.showSnackbar(saveFailed)
                SettingsEffect.ShizukuNotRunning -> snackbar.showSnackbar(shizukuNotRunning, duration = SnackbarDuration.Long)
                SettingsEffect.ShizukuDenied -> snackbar.showSnackbar(shizukuDenied, duration = SnackbarDuration.Long)
            }
        }
    }

    val noApp = stringResource(R.string.settings_no_app_for_link)
    val launch: (Intent) -> Unit = remember(context) {
        { intent ->
            try {
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                scope.launch { snackbar.showSnackbar(noApp) }
            }
        }
    }

    val allFiles = rememberAllFilesAccess()
    val requestAllFiles = rememberRequestAllFilesAccess()
    val (notificationsGranted, requestNotifications) = rememberNotificationPermission()
    // Both the permission and app notification switch count.
    var notificationsEnabled by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    // After a refusal the second tap goes to system settings.
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    val permissions = PermissionState(
        allFiles = allFiles,
        notifications = notificationsGranted && notificationsEnabled,
        canPromptNotifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !notificationsGranted && !askedNotifications,
    )

    val actions = remember(viewModel, launch, requestAllFiles, requestNotifications, onOpenLicenses, onOpenOnboarding, onOpenTrash) {
        SettingsActions(
            selectCategory = viewModel::selectCategory,
            retry = viewModel::retry,
            setThemeMode = viewModel::setThemeMode,
            setDynamicColor = viewModel::setDynamicColor,
            setHatchGreen = viewModel::setHatchGreen,
            setHatchZipYellow = viewModel::setHatchZipYellow,
            setPureBlack = viewModel::setPureBlack,
            setHighContrast = viewModel::setHighContrast,
            dragKeepFree = viewModel::dragKeepFree,
            commitKeepFree = viewModel::commitKeepFree,
            stepKeepFree = viewModel::stepKeepFree,
            setVerifyFirst = viewModel::setVerifyFirst,
            setKeepArchive = viewModel::setKeepArchive,
            setOpenWhenDone = viewModel::setOpenWhenDone,
            clearExtractChoice = viewModel::clearExtractChoice,
            setDeleteSourceAfterCompress = viewModel::setDeleteSourceAfterCompress,
            setDeleteSourceDuringCompress = viewModel::setDeleteSourceDuringCompress,
            setCreateSeparateArchives = viewModel::setCreateSeparateArchives,
            setShowHidden = viewModel::setShowHidden,
            setShowSystemFolders = viewModel::setShowSystemFolders,
            setShowThumbnails = viewModel::setShowThumbnails,
            setRemoteThumbnails = viewModel::setRemoteThumbnails,
            setFoldersFirst = viewModel::setFoldersFirst,
            setDualPane = viewModel::setDualPane,
            setDualPaneMode = viewModel::setDualPaneMode,
            setUseTrash = viewModel::setUseTrash,
            setTrashDays = viewModel::setTrashDays,
            setConfirmDelete = viewModel::setConfirmDelete,
            setLocalAppStorage = viewModel::setLocalAppStorage,
            setNetworkEnabled = viewModel::setNetworkEnabled,
            setShizukuAccess = viewModel::setShizukuAccess,
            setShowServersOnHome = viewModel::setShowServersOnHome,
            requestAllFiles = requestAllFiles,
            requestNotifications = {
                askedNotifications = true
                requestNotifications()
            },
            openNotificationSettings = { launch(notificationSettingsIntent(context.packageName)) },
            openAndroidRepo = { launch(webIntent(ANDROID_REPO_URL)) },
            openWebsite = { launch(webIntent(WEBSITE_URL)) },
            openSource = { launch(webIntent(SOURCE_URL)) },
            openSupport = { launch(webIntent(SUPPORT_URL)) },
            openLicenses = onOpenLicenses,
            openOnboarding = onOpenOnboarding,
            openTrash = onOpenTrash,
        )
    }

    SettingsContent(
        state = state,
        permissions = permissions,
        actions = actions,
        layout = rememberWindowLayout(),
        dynamicColorAvailable = supportsDynamicColor(),
        snackbar = snackbar,
        onBack = onBack,
        modifier = modifier,
    )
}

private suspend fun readAbout(context: Context): AboutInfo = withContext(Dispatchers.Default) {
    // The app builds the graph at startup, so this reuses it.
    val engine = EngineGraph.get(context)
    AboutInfo(
        appVersion = appVersion(context),
        engineVersion = engine.info.version,
        rarIncluded = engine.info.rar,
        engineAvailable = engine.loadError == null,
    )
}

private fun appVersion(context: Context): String? = runCatching {
    val pm = context.packageManager
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(context.packageName, 0)
    }
    info.versionName
}.getOrNull()

@Composable
fun SettingsContent(
    state: SettingsUiState,
    permissions: PermissionState,
    actions: SettingsActions,
    layout: WindowLayout,
    dynamicColorAvailable: Boolean,
    snackbar: SnackbarHostState,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    // Landscape phones hide the bar while scrolling.
    val scrollBehavior = if (layout.isShortLandscape) {
        TopAppBarDefaults.enterAlwaysScrollBehavior()
    } else {
        TopAppBarDefaults.pinnedScrollBehavior()
    }
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val body = Modifier.padding(padding).fillMaxSize()
        when {
            state.loading -> DelayedLoadingPane(body)
            state.loadFailed -> EmptyState(
                icon = Icons.Outlined.ErrorOutline,
                title = stringResource(R.string.settings_load_failed_title),
                body = stringResource(R.string.settings_load_failed_body),
                modifier = body,
                action = { Button(onClick = actions.retry) { Text(stringResource(R.string.settings_retry)) } },
            )
            layout.isCompact -> SingleColumn(state, permissions, actions, dynamicColorAvailable, body)
            else -> TwoPane(
                state, permissions, actions, dynamicColorAvailable,
                listWidth = if (layout.isExpanded) 300.dp else 240.dp,
                modifier = body,
            )
        }
    }
}

@Composable
private fun SingleColumn(
    state: SettingsUiState,
    permissions: PermissionState,
    actions: SettingsActions,
    dynamicColorAvailable: Boolean,
    modifier: Modifier,
) {
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.widthIn(max = READING_WIDTH_DP.dp).fillMaxSize(),
        ) {
            items(SettingsCategory.entries, key = { it.name }) { category ->
                Column {
                    SectionHeader(stringResource(category.title()))
                    CategoryDetail(category, state, permissions, actions, dynamicColorAvailable)
                }
            }
        }
    }
}

@Composable
private fun TwoPane(
    state: SettingsUiState,
    permissions: PermissionState,
    actions: SettingsActions,
    dynamicColorAvailable: Boolean,
    listWidth: Dp,
    modifier: Modifier,
) {
    Row(modifier) {
        LazyColumn(
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.width(listWidth).fillMaxHeight().selectableGroup(),
        ) {
            items(SettingsCategory.entries, key = { it.name }) { category ->
                CategoryItem(category, selected = category == state.category, onClick = { actions.selectCategory(category) })
            }
        }
        VerticalDivider()
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            // A fresh scroll position per category.
            key(state.category) {
                Column(
                    Modifier
                        .widthIn(max = READING_WIDTH_DP.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp),
                ) {
                    SectionHeader(stringResource(state.category.title()))
                    CategoryDetail(state.category, state, permissions, actions, dynamicColorAvailable)
                }
            }
        }
    }
}

@Composable
private fun CategoryItem(category: SettingsCategory, selected: Boolean, onClick: () -> Unit) {
    val colors = if (selected) {
        ListItemDefaults.colors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            headlineColor = MaterialTheme.colorScheme.onSecondaryContainer,
            supportingColor = MaterialTheme.colorScheme.onSecondaryContainer,
            leadingIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    } else {
        ListItemDefaults.colors()
    }
    ListItem(
        headlineContent = { Text(stringResource(category.title())) },
        supportingContent = { Text(stringResource(category.summary())) },
        leadingContent = { Icon(category.icon(), contentDescription = null) },
        colors = colors,
        modifier = Modifier
            .clip(MaterialTheme.shapes.large)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
    )
}

private fun SettingsCategory.title(): Int = when (this) {
    SettingsCategory.APPEARANCE -> R.string.settings_category_appearance
    SettingsCategory.EXTRACTION -> R.string.settings_category_extraction
    SettingsCategory.FILES -> R.string.settings_category_files
    SettingsCategory.NETWORK -> R.string.settings_category_network
    SettingsCategory.PERMISSIONS -> R.string.settings_category_permissions
    SettingsCategory.ABOUT -> R.string.settings_category_about
}

private fun SettingsCategory.summary(): Int = when (this) {
    SettingsCategory.APPEARANCE -> R.string.settings_category_appearance_summary
    SettingsCategory.EXTRACTION -> R.string.settings_category_extraction_summary
    SettingsCategory.FILES -> R.string.settings_category_files_summary
    SettingsCategory.NETWORK -> R.string.settings_category_network_summary
    SettingsCategory.PERMISSIONS -> R.string.settings_category_permissions_summary
    SettingsCategory.ABOUT -> R.string.settings_category_about_summary
}

private fun SettingsCategory.icon(): ImageVector = when (this) {
    SettingsCategory.APPEARANCE -> Icons.Outlined.Palette
    SettingsCategory.EXTRACTION -> Icons.Outlined.Unarchive
    SettingsCategory.FILES -> Icons.Outlined.Folder
    SettingsCategory.NETWORK -> Icons.Outlined.Dns
    SettingsCategory.PERMISSIONS -> Icons.Outlined.Security
    SettingsCategory.ABOUT -> Icons.Outlined.Info
}

@Composable
private fun CategoryDetail(
    category: SettingsCategory,
    state: SettingsUiState,
    permissions: PermissionState,
    actions: SettingsActions,
    dynamicColorAvailable: Boolean,
) {
    when (category) {
        SettingsCategory.APPEARANCE -> AppearanceSection(state, actions, dynamicColorAvailable)
        SettingsCategory.EXTRACTION -> ExtractionSection(state, actions)
        SettingsCategory.FILES -> FilesSection(state, actions)
        SettingsCategory.NETWORK -> NetworkSection(state, actions)
        SettingsCategory.PERMISSIONS -> PermissionsSection(permissions, actions)
        SettingsCategory.ABOUT -> AboutSection(state, actions)
    }
}

@Composable
private fun AppearanceSection(state: SettingsUiState, actions: SettingsActions, dynamicColorAvailable: Boolean) {
    val s = state.settings
    Column {
        SegmentedRow(
            title = stringResource(R.string.settings_theme),
            options = ThemeMode.entries,
            selected = s.themeMode,
            label = { stringResource(it.label()) },
            onSelect = actions.setThemeMode,
            icon = Icons.Outlined.DarkMode,
        )
        if (dynamicColorAvailable) {
            SwitchRow(
                title = stringResource(R.string.settings_dynamic_color),
                summary = stringResource(R.string.settings_dynamic_color_summary),
                checked = s.dynamicColor,
                onCheckedChange = actions.setDynamicColor,
                icon = Icons.Outlined.Wallpaper,
            )
        }
        SwitchRow(
            title = stringResource(R.string.settings_pure_black),
            summary = stringResource(R.string.settings_pure_black_summary),
            checked = s.pureBlack,
            onCheckedChange = actions.setPureBlack,
            icon = Icons.Outlined.DarkMode,
        )
        SwitchRow(
            title = stringResource(R.string.settings_high_contrast),
            summary = stringResource(R.string.settings_high_contrast_summary),
            checked = s.highContrast,
            onCheckedChange = actions.setHighContrast,
            icon = Icons.Outlined.Contrast,
        )
        SwitchRow(
            title = stringResource(R.string.settings_hatch_green),
            checked = !s.hatchZipYellow && !(s.dynamicColor && dynamicColorAvailable),
            onCheckedChange = actions.setHatchGreen,
            icon = Icons.Outlined.Palette,
        )
        SwitchRow(
            title = stringResource(R.string.settings_hatchzip_yellow),
            checked = s.hatchZipYellow,
            onCheckedChange = actions.setHatchZipYellow,
            icon = Icons.Outlined.Palette,
        )
        ChoiceRow(
            title = stringResource(R.string.settings_dual_pane),
            options = DualPane.entries,
            selected = s.dualPane,
            label = { stringResource(it.label()) },
            onSelect = actions.setDualPane,
            icon = Icons.Outlined.VerticalSplit,
        )
        SwitchRow(
            title = stringResource(R.string.settings_dual_pane_mode),
            summary = stringResource(R.string.settings_dual_pane_mode_summary),
            checked = s.dualPaneMode,
            onCheckedChange = actions.setDualPaneMode,
            icon = Icons.Outlined.VerticalSplit,
        )
    }
}

private fun ThemeMode.label(): Int = when (this) {
    ThemeMode.SYSTEM -> R.string.settings_theme_system
    ThemeMode.LIGHT -> R.string.settings_theme_light
    ThemeMode.DARK -> R.string.settings_theme_dark
}

@Composable
private fun ExtractionSection(state: SettingsUiState, actions: SettingsActions) {
    val s = state.settings
    val locale = LocalConfiguration.current.locales[0]
    val keepFree = state.keepFree
    val valueText = stringResource(R.string.settings_keep_free_value, KeepFree.gigabytes(keepFree, locale))
    Column {
        if (state.engineUnavailable) {
            NoticeCard(
                icon = Icons.Outlined.ErrorOutline,
                title = stringResource(R.string.settings_engine_unavailable_title),
                body = stringResource(R.string.settings_engine_unavailable_body),
            )
        }
        SliderRow(
            title = stringResource(R.string.settings_keep_free),
            summary = stringResource(R.string.settings_keep_free_summary),
            valueText = valueText,
            position = KeepFree.toPosition(keepFree),
            positions = KeepFree.POSITIONS,
            onPositionChange = { actions.dragKeepFree(KeepFree.fromPosition(it)) },
            onPositionChangeFinished = actions.commitKeepFree,
            onDecrease = { actions.stepKeepFree(-1) },
            onIncrease = { actions.stepKeepFree(1) },
            canDecrease = KeepFree.canDecrease(keepFree),
            canIncrease = KeepFree.canIncrease(keepFree),
            decreaseDescription = stringResource(R.string.settings_keep_free_decrease),
            increaseDescription = stringResource(R.string.settings_keep_free_increase),
            icon = Icons.Outlined.Storage,
        )
        SwitchRow(
            title = stringResource(R.string.settings_verify_first),
            summary = stringResource(
                if (s.keepArchive) R.string.settings_verify_first_unused else R.string.settings_verify_first_summary,
            ),
            checked = s.verifyFirst,
            onCheckedChange = actions.setVerifyFirst,
            icon = Icons.AutoMirrored.Outlined.FactCheck,
            enabled = !s.keepArchive,
        )
        SwitchRow(
            title = stringResource(R.string.settings_open_when_done),
            checked = s.openWhenDone,
            onCheckedChange = actions.setOpenWhenDone,
            icon = Icons.Outlined.FolderOpen,
        )
        SwitchRow(
            title = stringResource(R.string.settings_keep_archive),
            summary = stringResource(R.string.settings_keep_archive_summary),
            checked = s.keepArchive,
            onCheckedChange = actions.setKeepArchive,
            icon = Icons.Outlined.Inventory2,
        )
        // Clears "Remember these choices", so archives ask again.
        val remembered = s.extractDestination
        LinkRow(
            title = stringResource(R.string.settings_extract_remembered),
            summary = when (remembered) {
                null -> stringResource(R.string.settings_extract_remembered_none)
                "HERE" -> stringResource(R.string.settings_extract_remembered_value, stringResource(R.string.settings_extract_remembered_here))
                "CUSTOM" -> stringResource(R.string.settings_extract_remembered_value, s.extractFolder.orEmpty())
                else -> stringResource(R.string.settings_extract_remembered_value, stringResource(R.string.settings_extract_remembered_new))
            },
            onClick = actions.clearExtractChoice,
            icon = Icons.Outlined.Restore,
            enabled = remembered != null,
        )
        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        SwitchRow(
            title = stringResource(R.string.settings_create_separate_archives),
            summary = stringResource(R.string.settings_create_separate_archives_summary),
            checked = s.createSeparateArchives,
            onCheckedChange = actions.setCreateSeparateArchives,
            icon = Icons.Outlined.FolderZip,
        )
        SwitchRow(
            title = stringResource(R.string.settings_delete_source_during_compress),
            summary = stringResource(R.string.settings_delete_source_during_compress_summary),
            checked = s.deleteSourceDuringCompress,
            onCheckedChange = actions.setDeleteSourceDuringCompress,
            icon = Icons.Outlined.AutoDelete,
        )
        SwitchRow(
            title = stringResource(R.string.settings_delete_source_after_compress),
            summary = stringResource(R.string.settings_delete_source_after_compress_summary),
            checked = s.deleteSourceAfterCompress,
            onCheckedChange = actions.setDeleteSourceAfterCompress,
            icon = Icons.Outlined.Delete,
        )
    }
}

@Composable
private fun NetworkSection(state: SettingsUiState, actions: SettingsActions) {
    val s = state.settings
    Column {
        SwitchRow(
            title = stringResource(R.string.settings_network),
            summary = stringResource(R.string.settings_network_summary),
            checked = s.networkEnabled,
            onCheckedChange = actions.setNetworkEnabled,
            icon = Icons.Outlined.Dns,
        )
        SwitchRow(
            title = stringResource(R.string.settings_network_home),
            summary = stringResource(R.string.settings_network_home_summary),
            checked = s.showServersOnHome,
            onCheckedChange = actions.setShowServersOnHome,
            icon = Icons.Outlined.Storage,
        )
        SwitchRow(
            title = stringResource(R.string.settings_remote_thumbnails),
            summary = stringResource(R.string.settings_remote_thumbnails_summary),
            checked = s.remoteThumbnails,
            onCheckedChange = actions.setRemoteThumbnails,
            icon = Icons.Outlined.Dns,
            enabled = s.showThumbnails,
        )
    }
}

@Composable
private fun FilesSection(state: SettingsUiState, actions: SettingsActions) {
    val s = state.settings
    Column {
        SwitchRow(
            title = stringResource(R.string.settings_show_hidden),
            summary = stringResource(R.string.settings_show_hidden_summary),
            checked = s.showHidden,
            onCheckedChange = actions.setShowHidden,
            icon = Icons.Outlined.Visibility,
        )
        SwitchRow(
            title = stringResource(R.string.settings_show_system),
            summary = stringResource(R.string.settings_show_system_summary),
            checked = s.showSystemFolders,
            onCheckedChange = actions.setShowSystemFolders,
            icon = Icons.Outlined.Memory,
        )
        SwitchRow(
            title = stringResource(R.string.settings_local_storage),
            summary = stringResource(R.string.settings_local_storage_summary),
            checked = s.localAppStorage,
            onCheckedChange = actions.setLocalAppStorage,
            icon = Icons.Outlined.FolderSpecial,
        )
        SwitchRow(
            title = stringResource(R.string.settings_show_thumbnails),
            summary = stringResource(R.string.settings_show_thumbnails_summary),
            checked = s.showThumbnails,
            onCheckedChange = actions.setShowThumbnails,
            icon = Icons.Outlined.Image,
        )
        SwitchRow(
            title = stringResource(R.string.settings_folders_first),
            summary = stringResource(R.string.settings_folders_first_summary),
            checked = s.sort.foldersFirst,
            onCheckedChange = actions.setFoldersFirst,
            icon = Icons.Outlined.SortByAlpha,
        )
        SwitchRow(
            title = stringResource(R.string.settings_shizuku),
            summary = stringResource(
                when {
                    !s.shizukuAccess -> R.string.settings_shizuku_summary
                    state.shizukuReady -> R.string.settings_shizuku_connected
                    else -> R.string.settings_shizuku_waiting
                },
            ),
            checked = s.shizukuAccess,
            onCheckedChange = actions.setShizukuAccess,
            icon = Icons.Outlined.Adb,
        )
        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        SwitchRow(
            title = stringResource(R.string.settings_use_trash),
            summary = stringResource(R.string.settings_use_trash_summary),
            checked = s.useTrash,
            onCheckedChange = actions.setUseTrash,
            icon = Icons.Outlined.Delete,
        )
        ChoiceRow(
            title = stringResource(R.string.settings_trash_days),
            options = TrashDays.optionsFor(s.trashDays),
            selected = s.trashDays.coerceIn(TrashDays.MIN, TrashDays.MAX),
            label = { pluralStringResource(R.plurals.settings_trash_days_value, it, it) },
            onSelect = actions.setTrashDays,
            icon = Icons.Outlined.History,
            enabled = s.useTrash,
        )
        // Still offered with trash off: old items may wait there.
        LinkRow(
            title = stringResource(R.string.settings_open_trash),
            onClick = actions.openTrash,
            icon = Icons.Outlined.RestoreFromTrash,
        )
        SwitchRow(
            title = stringResource(R.string.settings_confirm_delete),
            summary = stringResource(R.string.settings_confirm_delete_summary),
            checked = s.confirmDelete,
            onCheckedChange = actions.setConfirmDelete,
            icon = Icons.Outlined.ErrorOutline,
        )
    }
}

private fun DualPane.label(): Int = when (this) {
    DualPane.AUTO -> R.string.settings_dual_pane_auto
    DualPane.ON -> R.string.settings_dual_pane_on
    DualPane.OFF -> R.string.settings_dual_pane_off
}

@Composable
private fun PermissionsSection(permissions: PermissionState, actions: SettingsActions) {
    Column {
        StatusRow(
            title = stringResource(R.string.settings_all_files),
            summary = stringResource(R.string.settings_all_files_summary),
            status = stringResource(if (permissions.allFiles) R.string.settings_allowed else R.string.settings_not_allowed),
            granted = permissions.allFiles,
            icon = Icons.Outlined.FolderSpecial,
            action = if (permissions.allFiles) {
                null
            } else {
                { FilledTonalButton(onClick = actions.requestAllFiles) { Text(stringResource(R.string.settings_allow)) } }
            },
        )
        StatusRow(
            title = stringResource(R.string.settings_notifications),
            summary = stringResource(R.string.settings_notifications_summary),
            status = stringResource(if (permissions.notifications) R.string.settings_allowed else R.string.settings_not_allowed),
            granted = permissions.notifications,
            icon = Icons.Outlined.Notifications,
            action = when {
                permissions.notifications -> {
                    { TextButton(onClick = actions.openNotificationSettings) { Text(stringResource(R.string.settings_notifications_manage)) } }
                }
                permissions.canPromptNotifications -> {
                    { FilledTonalButton(onClick = actions.requestNotifications) { Text(stringResource(R.string.settings_allow)) } }
                }
                else -> {
                    { FilledTonalButton(onClick = actions.openNotificationSettings) { Text(stringResource(R.string.settings_open_system_settings)) } }
                }
            },
        )
    }
}

@Composable
private fun AboutSection(state: SettingsUiState, actions: SettingsActions) {
    val about = state.about
    val loading = stringResource(R.string.settings_loading)
    Column {
        InfoRow(
            title = stringResource(R.string.settings_about_identity),
            value = stringResource(R.string.settings_about_identity_body),
            icon = Icons.Outlined.Info,
        )
        InfoRow(
            title = stringResource(R.string.settings_app_version),
            value = when {
                about == null -> loading
                else -> about.appVersion ?: stringResource(R.string.settings_unknown)
            },
            icon = Icons.Outlined.Info,
        )
        InfoRow(
            title = stringResource(R.string.settings_engine_version),
            value = when {
                about == null -> loading
                !about.engineAvailable -> stringResource(R.string.settings_engine_not_loaded)
                else -> about.engineVersion
            },
            icon = Icons.Outlined.Memory,
        )
        LinkRow(
            title = stringResource(R.string.settings_website),
            summary = WEBSITE_URL,
            onClick = actions.openWebsite,
            icon = Icons.Outlined.Public,
            external = true,
        )
        LinkRow(
            title = stringResource(R.string.settings_android_repo),
            summary = ANDROID_REPO_URL,
            onClick = actions.openAndroidRepo,
            icon = Icons.Outlined.Code,
            external = true,
        )
        LinkRow(
            title = stringResource(R.string.settings_source_code),
            summary = SOURCE_URL,
            onClick = actions.openSource,
            icon = Icons.Outlined.Code,
            external = true,
        )
        LinkRow(
            title = stringResource(R.string.settings_support),
            summary = SUPPORT_URL,
            onClick = actions.openSupport,
            icon = Icons.Outlined.LocalCafe,
            external = true,
        )
        // Without the engine it can't be known, so the row hides.
        if (about != null && about.engineAvailable) {
            InfoRow(
                title = stringResource(R.string.settings_rar_support),
                value = stringResource(if (about.rarIncluded) R.string.settings_rar_extract_create else R.string.settings_rar5_extract_create),
                icon = Icons.Outlined.Inventory2,
                note = stringResource(if (about.rarIncluded) R.string.settings_rar_openrar_note else R.string.settings_rar_openrar_note_foss),
            )
        }
        InfoRow(
            title = stringResource(R.string.settings_privacy),
            value = stringResource(R.string.settings_privacy_body),
            icon = Icons.Outlined.PrivacyTip,
        )
        LinkRow(
            title = stringResource(R.string.settings_licenses),
            summary = stringResource(R.string.settings_licenses_summary),
            onClick = actions.openLicenses,
            icon = Icons.Outlined.Gavel,
        )
        LinkRow(
            title = stringResource(R.string.settings_show_intro),
            onClick = actions.openOnboarding,
            icon = Icons.Outlined.Replay,
        )
    }
}
