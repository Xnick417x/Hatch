package io.github.xnick417x.hatch.feature.onboarding

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.ui.components.notificationSettingsIntent
import io.github.xnick417x.hatch.ui.components.rememberAllFilesAccess
import io.github.xnick417x.hatch.ui.components.rememberNotificationPermission
import io.github.xnick417x.hatch.ui.components.rememberRequestAllFilesAccess
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// First-run intro; Start and Skip both mark it seen.
@Composable
fun OnboardingScreen(onDone: () -> Unit, modifier: Modifier = Modifier) {
    val app = LocalContext.current.applicationContext
    val viewModel: OnboardingViewModel = viewModel {
        val engine = EngineGraph.get(app)
        OnboardingViewModel(
            settings = DataGraph.get(app).settings,
            engineAvailable = engine.loadError == null,
            sdkInt = Build.VERSION.SDK_INT,
            savedState = createSavedStateHandle(),
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()

    val latestOnDone by rememberUpdatedState(onDone)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                OnboardingEffect.Done -> latestOnDone()
            }
        }
    }

    val storageGranted = rememberAllFilesAccess()
    val requestStorage = rememberRequestAllFilesAccess()
    val (notificationsGranted, requestNotifications) = rememberNotificationPermission()
    var requests by remember { mutableIntStateOf(0) }
    val notificationsBlocked = rememberNotificationsBlocked(notificationsGranted, state.notificationsAsked, requests)

    OnboardingContent(
        state = state,
        access = AccessUi(
            storageGranted = storageGranted,
            notificationsGranted = notificationsGranted,
            notificationsBlocked = notificationsBlocked,
        ),
        onAllowStorage = requestStorage,
        onDeferStorage = viewModel::deferStorage,
        onAllowNotifications = {
            viewModel.notificationsRequested()
            requests++
            requestNotifications()
        },
        onOpenNotificationSettings = { openNotificationSettings(app) },
        onFinish = viewModel::finish,
        modifier = modifier,
    )
}

// Judged only in front, so no wrong text flashes.
@Composable
private fun rememberNotificationsBlocked(granted: Boolean, asked: Boolean, requests: Int): Boolean {
    if (Build.VERSION.SDK_INT < NOTIFICATION_PERMISSION_SDK) return false
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var blocked by remember { mutableStateOf(false) }
    // The first request always shows the dialog.
    val askedBefore = remember { asked }
    fun judge() {
        val context = activity ?: return
        val nowGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val rationale = ActivityCompat.shouldShowRequestPermissionRationale(context, Manifest.permission.POST_NOTIFICATIONS)
        blocked = notificationsBlocked(nowGranted, asked, rationale)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { judge() }
    // Refused for good shows nothing; look again shortly after.
    LaunchedEffect(requests) {
        if (requests == 0 || (requests == 1 && !askedBefore)) return@LaunchedEffect
        delay(REQUEST_SETTLE_MS)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) judge()
    }
    return blocked && !granted
}

private fun openNotificationSettings(context: Context) {
    try {
        context.startActivity(notificationSettingsIntent(context.packageName))
    } catch (_: ActivityNotFoundException) {
        // Some trimmed-down builds of Android have no such page; nothing else to offer.
    }
}

// The introduction without any Android plumbing, for previews and tests.
@Composable
internal fun OnboardingContent(
    state: OnboardingUiState,
    access: AccessUi,
    onAllowStorage: () -> Unit,
    onDeferStorage: () -> Unit,
    onAllowNotifications: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pages = state.pages
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    val layout = rememberWindowLayout()
    // A short landscape window is never compact in width, so it lands here too.
    val style = PageStyle(sideBySide = !layout.isCompact, short = layout.isShortLandscape)

    val current = pages[pagerState.currentPage.coerceIn(0, pages.lastIndex)]
    val isLast = pagerState.currentPage >= pages.lastIndex
    val canGoOn = canAdvance(current, access.storageGranted, state.storageDeferred)
    // The settled page decides swiping, so drags don't strand.
    val settled = pages[pagerState.settledPage.coerceIn(0, pages.lastIndex)]
    val swipeable = canAdvance(settled, access.storageGranted, state.storageDeferred)

    fun goTo(index: Int) {
        scope.launch { pagerState.animateScrollToPage(index.coerceIn(0, pages.lastIndex)) }
    }

    // Back steps through pages; on the first it leaves.
    BackHandler(enabled = pagerState.currentPage > 0) { goTo(pagerState.currentPage - 1) }

    val actions = remember(onAllowStorage, onDeferStorage, onAllowNotifications, onOpenNotificationSettings) {
        PageActions(onAllowStorage, onDeferStorage, onAllowNotifications, onOpenNotificationSettings)
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {},
                expandedHeight = if (style.short) SHORT_BAR_HEIGHT else TopAppBarDefaults.TopAppBarExpandedHeight,
                actions = {
                    if (!isLast) {
                        TextButton(onClick = onFinish, enabled = !state.finishing) {
                            Text(stringResource(R.string.onboarding_skip))
                        }
                    }
                },
            )
        },
        bottomBar = {
            Controls(
                index = pagerState.currentPage,
                count = pages.size,
                isLast = isLast,
                nextEnabled = canGoOn && !state.finishing,
                onBack = { goTo(pagerState.currentPage - 1) },
                onNext = { if (isLast) onFinish() else goTo(pagerState.currentPage + 1) },
            )
        },
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = swipeable,
            key = { pages[it] },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) { index ->
            OnboardingPageBody(
                page = pages[index],
                state = state,
                access = access,
                style = style,
                actions = actions,
            )
        }
    }
}

// Back, dots and Next; not a BottomAppBar, which clips text.
@Composable
private fun Controls(
    index: Int,
    count: Int,
    isLast: Boolean,
    nextEnabled: Boolean,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
            contentAlignment = Alignment.Center,
        ) {
            // Big text gives the buttons the full width; dots move down.
            val stacked = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
            Column(
                Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (stacked) PageDots(index = index, count = count, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (index > 0) {
                            TextButton(onClick = onBack) { Text(stringResource(R.string.onboarding_back)) }
                        }
                    }
                    if (!stacked) PageDots(index = index, count = count, modifier = Modifier.padding(horizontal = 12.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        val label = stringResource(if (isLast) R.string.onboarding_start else R.string.onboarding_next)
                        Button(onClick = onNext, enabled = nextEnabled) { Text(label) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PageDots(index: Int, count: Int, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.onboarding_page_position, index + 1, count)
    Row(
        modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            val selected = i == index
            val width by animateDpAsState(if (selected) 24.dp else 8.dp, label = "dot")
            val color by animateColorAsState(
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                label = "dotColor",
            )
            Box(Modifier.height(8.dp).width(width).clip(CircleShape).background(color))
        }
    }
}

private val SHORT_BAR_HEIGHT = 48.dp
private const val REQUEST_SETTLE_MS = 800L
private const val LARGE_FONT_SCALE = 1.3f
