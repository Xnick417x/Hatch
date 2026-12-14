package io.github.xnick417x.hatch.feature.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xnick417x.hatch.engine.EngineGraph
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.ui.components.AllFilesAccessCard
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.LoadingPane
import io.github.xnick417x.hatch.ui.components.showFastSnackbar
import io.github.xnick417x.hatch.ui.components.SectionHeader
import io.github.xnick417x.hatch.ui.components.WidthClass
import io.github.xnick417x.hatch.ui.components.WindowLayout
import io.github.xnick417x.hatch.ui.components.rememberAllFilesAccess
import io.github.xnick417x.hatch.ui.components.rememberNotificationPermission
import io.github.xnick417x.hatch.ui.components.rememberWindowLayout
import kotlinx.coroutines.delay

// All extractions and file operations, with their actions.
@Composable
fun TasksScreen(
    onOpenFolder: (String) -> Unit,
    onOpenArchive: (String) -> Unit,
    highlightTaskId: Long? = null,
    modifier: Modifier = Modifier,
) {
    val app = LocalContext.current.applicationContext
    val vm: TasksViewModel = viewModel {
        val engine = EngineGraph.get(app)
        val files = FilesGraph.get(app)
        TasksViewModel(
            tasks = engine.tasks,
            operations = files.operations,
            files = files.files,
            engineError = engine.loadError?.let { it.message ?: it.javaClass.simpleName },
            savedState = createSavedStateHandle(),
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbars = remember { SnackbarHostState() }
    val openFolder by rememberUpdatedState(onOpenFolder)
    val openArchive by rememberUpdatedState(onOpenArchive)
    val resources = LocalResources.current
    // The task whose pause waits for a yes.
    var pausing by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(vm) {
        vm.effect.collect { effect ->
            when (effect) {
                is TasksEffect.OpenFolder -> openFolder(effect.path)
                is TasksEffect.OpenArchive -> openArchive(effect.path)
                is TasksEffect.RestoreStarted ->
                    snackbars.showFastSnackbar(resources.getString(R.string.tasks_restore_started, effect.name))
            }
        }
    }
    val (notificationsGranted, requestNotifications) = rememberNotificationPermission()
    TasksContent(
        state = state,
        hasFileAccess = rememberAllFilesAccess(),
        highlightTaskId = highlightTaskId,
        snackbars = snackbars,
        callbacks = TasksCallbacks(
            onTaskAction = { card, action ->
                val t = card.task
                when (action) {
                    TaskAction.PAUSE -> if (pauseLosesWork(t)) pausing = t.id else vm.pause(t.id)
                    TaskAction.UNQUEUE -> vm.pause(t.id)
                    TaskAction.CONTINUE, TaskAction.RETRY -> vm.resume(t.id)
                    TaskAction.KEEP_BOTH -> vm.keepCaseTwins(t.id)
                    TaskAction.RESTORE -> vm.requestRestore(t.id)
                    TaskAction.OPEN_FOLDER -> t.output?.let(vm::openFolder)
                    TaskAction.OPEN_ARCHIVE -> vm.openArchive(t.request.archive)
                    TaskAction.DISMISS -> vm.dismissTask(t.id)
                }
            },
            onOperationAction = { card, action ->
                when (action) {
                    OperationAction.CANCEL -> vm.cancelOperation(card.operation.id)
                    OperationAction.SHOW -> card.showFolder?.let(vm::openFolder)
                    OperationAction.DISMISS -> vm.dismissOperation(card.operation.id)
                }
            },
            onClearFinished = vm::clearFinished,
            onClearFinishedOperations = vm::clearFinishedOperations,
            onConfirmRestore = vm::confirmRestore,
            onCancelRestore = vm::cancelRestore,
        ),
        modifier = modifier,
        notificationsGranted = notificationsGranted,
        onRequestNotifications = requestNotifications,
    )
    // Gone quietly when the task stopped by itself while the question was open.
    pausing?.let { id -> state.tasks.firstOrNull { it.task.id == id && TaskAction.PAUSE in it.actions } }?.let { card ->
        PauseBlockDialog(
            card,
            onConfirm = {
                pausing = null
                vm.pause(card.task.id)
            },
            onDismiss = { pausing = null },
        )
    }
}

// Everything the screen can ask for, grouped.
class TasksCallbacks(
    val onTaskAction: (TaskCard, TaskAction) -> Unit,
    val onOperationAction: (OperationCard, OperationAction) -> Unit,
    val onClearFinished: () -> Unit,
    val onConfirmRestore: () -> Unit,
    val onCancelRestore: () -> Unit,
    val onClearFinishedOperations: () -> Unit = {},
)

@Composable
fun TasksContent(
    state: TasksUiState,
    hasFileAccess: Boolean,
    highlightTaskId: Long?,
    snackbars: SnackbarHostState,
    callbacks: TasksCallbacks,
    modifier: Modifier = Modifier,
    layout: WindowLayout = rememberWindowLayout(),
    notificationsGranted: Boolean = true,
    onRequestNotifications: () -> Unit = {},
) {
    // Kept here so turning the device doesn't flash a card.
    val handled = rememberSaveable { mutableStateOf<Long?>(null) }
    val highlight = Highlight(highlightTaskId, handled)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tasks_title)) },
                actions = {
                    val label = stringResource(R.string.tasks_clear_finished)
                    TooltipBox(
                        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
                        tooltip = { PlainTooltip { Text(label) } },
                        state = rememberTooltipState(),
                    ) {
                        IconButton(onClick = callbacks.onClearFinished, enabled = state.canClearFinished) {
                            Icon(Icons.Outlined.ClearAll, contentDescription = label)
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbars) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> LoadingPane(text = stringResource(R.string.tasks_loading))
                state.isEmpty && hasFileAccess && state.engineError == null && notificationsGranted -> ScrollingEmptyState()
                else -> TasksBody(state, hasFileAccess, notificationsGranted, onRequestNotifications, highlight, layout, callbacks)
            }
        }
    }
    state.confirmRestore?.let { card ->
        RestoreDialog(card, onConfirm = callbacks.onConfirmRestore, onDismiss = callbacks.onCancelRestore)
    }
}

// Brief emphasis on the card a notification pointed at, then back to normal.
@Composable
private fun rememberHighlight(
    highlight: Highlight,
    state: TasksUiState,
    scrollTo: suspend (index: Int) -> Unit,
    indexOf: (Long) -> Int,
): Long? {
    var handled by highlight.handled
    val highlightTaskId = highlight.taskId
    var showing by remember { mutableStateOf<Long?>(null) }
    val loaded = !state.loading
    LaunchedEffect(highlightTaskId, loaded) {
        val id = highlightTaskId ?: return@LaunchedEffect
        if (!loaded || handled == id) return@LaunchedEffect
        val index = indexOf(id)
        handled = id
        if (index < 0) return@LaunchedEffect
        scrollTo(index)
        showing = id
        delay(HIGHLIGHT_MILLIS)
        showing = null
    }
    return showing
}

private const val HIGHLIGHT_MILLIS = 2_000L

// The card to point at, and the last one already pointed at.
private class Highlight(val taskId: Long?, val handled: MutableState<Long?>)

// Cards never grow wider than this, so lines stay readable on a big screen.
private val ReadingWidth = 720.dp

@Composable
private fun TasksBody(
    state: TasksUiState,
    hasFileAccess: Boolean,
    notificationsGranted: Boolean,
    onRequestNotifications: () -> Unit,
    highlight: Highlight,
    layout: WindowLayout,
    callbacks: TasksCallbacks,
) {
    if (layout.width == WidthClass.EXPANDED) {
        ExpandedBody(state, hasFileAccess, notificationsGranted, onRequestNotifications, highlight, callbacks)
    } else {
        StackedBody(state, hasFileAccess, notificationsGranted, onRequestNotifications, highlight, layout, callbacks)
    }
}

// One column on a phone, two when wide enough.
@Composable
private fun StackedBody(
    state: TasksUiState,
    hasFileAccess: Boolean,
    notificationsGranted: Boolean,
    onRequestNotifications: () -> Unit,
    highlight: Highlight,
    layout: WindowLayout,
    callbacks: TasksCallbacks,
) {
    val grid: LazyStaggeredGridState = rememberLazyStaggeredGridState()
    val headerCount = (if (hasFileAccess) 0 else 1) + (if (notificationsGranted) 0 else 1) + (if (state.engineError != null) 1 else 0)
    val highlighted = rememberHighlight(
        highlight = highlight,
        state = state,
        scrollTo = { grid.animateScrollToItem(it) },
        // The extractions header sits before the first card.
        indexOf = { id -> state.tasks.indexOfFirst { it.task.id == id }.let { if (it < 0) -1 else headerCount + 1 + it } },
    )
    val maxWidth = if (layout.width == WidthClass.COMPACT) ReadingWidth else ReadingWidth * 2
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyVerticalStaggeredGrid(
            columns = if (layout.width == WidthClass.COMPACT) StaggeredGridCells.Fixed(1) else StaggeredGridCells.Adaptive(280.dp),
            state = grid,
            modifier = Modifier.widthIn(max = maxWidth).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalItemSpacing = 12.dp,
        ) {
            if (!hasFileAccess) {
                item(key = "access", span = StaggeredGridItemSpan.FullLine) { AllFilesAccessCard() }
            }
            if (!notificationsGranted) {
                item(key = "notifications", span = StaggeredGridItemSpan.FullLine) { NotificationAccessCard(onRequestNotifications) }
            }
            state.engineError?.let { error ->
                item(key = "engine", span = StaggeredGridItemSpan.FullLine) { EngineUnavailableCard(error) }
            }
            item(key = "h-tasks", span = StaggeredGridItemSpan.FullLine) {
                SectionHeader(stringResource(R.string.tasks_section_extractions))
            }
            if (state.tasks.isEmpty()) {
                item(key = "none-tasks", span = StaggeredGridItemSpan.FullLine) { NoneText(stringResource(R.string.tasks_none_extractions)) }
            }
            items(state.tasks, key = { "t${it.task.id}" }, contentType = { "task" }) { card ->
                TaskCardView(
                    card = card,
                    highlighted = highlighted == card.task.id,
                    onAction = { callbacks.onTaskAction(card, it) },
                )
            }
            item(key = "h-ops", span = StaggeredGridItemSpan.FullLine) {
                OperationsSectionHeader(state.canClearFinishedOperations, callbacks.onClearFinishedOperations)
            }
            if (state.operations.isEmpty()) {
                item(key = "none-ops", span = StaggeredGridItemSpan.FullLine) { NoneText(stringResource(R.string.tasks_none_operations)) }
            }
            items(state.operations, key = { "o${it.operation.id}" }, contentType = { "operation" }) { card ->
                OperationCardView(card = card, onAction = { callbacks.onOperationAction(card, it) })
            }
        }
    }
}

// Extractions and file operations side by side, each scrolling on its own.
@Composable
private fun ExpandedBody(
    state: TasksUiState,
    hasFileAccess: Boolean,
    notificationsGranted: Boolean,
    onRequestNotifications: () -> Unit,
    highlight: Highlight,
    callbacks: TasksCallbacks,
) {
    val taskList: LazyListState = rememberLazyListState()
    val headerCount = (if (hasFileAccess) 0 else 1) + (if (notificationsGranted) 0 else 1) + (if (state.engineError != null) 1 else 0)
    val highlighted = rememberHighlight(
        highlight = highlight,
        state = state,
        scrollTo = { taskList.animateScrollToItem(it) },
        indexOf = { id -> state.tasks.indexOfFirst { it.task.id == id }.let { if (it < 0) -1 else headerCount + 1 + it } },
    )
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Row(
            Modifier.widthIn(max = ReadingWidth * 2).fillMaxSize().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LazyColumn(
                state = taskList,
                modifier = Modifier.weight(1f).fillMaxSize(),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!hasFileAccess) item(key = "access") { AllFilesAccessCard() }
                if (!notificationsGranted) item(key = "notifications") { NotificationAccessCard(onRequestNotifications) }
                state.engineError?.let { error -> item(key = "engine") { EngineUnavailableCard(error) } }
                item(key = "h-tasks") { SectionHeader(stringResource(R.string.tasks_section_extractions)) }
                if (state.tasks.isEmpty()) item(key = "none-tasks") { NoneText(stringResource(R.string.tasks_none_extractions)) }
                items(state.tasks, key = { "t${it.task.id}" }, contentType = { "task" }) { card ->
                    TaskCardView(
                        card = card,
                        highlighted = highlighted == card.task.id,
                        onAction = { callbacks.onTaskAction(card, it) },
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxSize(),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "h-ops") { OperationsSectionHeader(state.canClearFinishedOperations, callbacks.onClearFinishedOperations) }
                if (state.operations.isEmpty()) item(key = "none-ops") { NoneText(stringResource(R.string.tasks_none_operations)) }
                items(state.operations, key = { "o${it.operation.id}" }, contentType = { "operation" }) { card ->
                    OperationCardView(card = card, onAction = { callbacks.onOperationAction(card, it) })
                }
            }
        }
    }
}

// Centred when it fits, scrollable at big font sizes.
@Composable
private fun ScrollingEmptyState() {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            EmptyState(
                icon = Icons.Outlined.TaskAlt,
                title = stringResource(R.string.tasks_empty_title),
                body = stringResource(R.string.tasks_empty_body),
                modifier = Modifier.heightIn(min = height),
            )
        }
    }
}

@Composable
private fun OperationsSectionHeader(canDismissAll: Boolean, onDismissAll: () -> Unit) {
    SectionHeader(
        stringResource(R.string.tasks_section_operations),
        action = if (canDismissAll) {
            {
                TextButton(onClick = onDismissAll) {
                    Text(stringResource(R.string.tasks_ops_dismiss_all))
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun NoneText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun NotificationAccessCard(onAllow: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.NotificationsActive, contentDescription = null)
                Text(stringResource(R.string.tasks_notifications_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(stringResource(R.string.tasks_notifications_body), style = MaterialTheme.typography.bodyMedium)
            FilledTonalButton(onClick = onAllow) {
                Text(stringResource(R.string.tasks_notifications_allow))
            }
        }
    }
}

@Composable
private fun EngineUnavailableCard(error: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null)
                Text(stringResource(R.string.tasks_engine_unavailable_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(stringResource(R.string.tasks_engine_unavailable_body), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.tasks_engine_unavailable_details, error), style = MaterialTheme.typography.bodySmall)
        }
    }
}
