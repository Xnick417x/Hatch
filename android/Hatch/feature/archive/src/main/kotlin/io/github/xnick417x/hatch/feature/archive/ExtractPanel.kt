package io.github.xnick417x.hatch.feature.archive

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.ArchiveInfo
import io.github.xnick417x.hatch.engine.ArchiveState
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.ui.components.AllFilesAccessCard
import io.github.xnick417x.hatch.ui.components.rememberFormats

// The upright phone screen the panel is laid out for, in dp.
private const val PANEL_WIDTH = 428f
private const val PANEL_HEIGHT = 932f
private const val MIN_PANEL_SCALE = 0.85f

// Smaller on a smaller phone; larger text and landscape keep their size and scroll.
internal fun panelScale(widthDp: Int, heightDp: Int, fontScale: Float): Float =
    if (fontScale > 1f || widthDp > heightDp) 1f else minOf(widthDp / PANEL_WIDTH, heightDp / PANEL_HEIGHT).coerceIn(MIN_PANEL_SCALE, 1f)

@Composable
internal fun PanelScale(content: @Composable () -> Unit) {
    val screen = LocalConfiguration.current
    val density = LocalDensity.current
    val scale = panelScale(screen.screenWidthDp, screen.screenHeightDp, density.fontScale)
    CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale), content = content)
}

// Where to, how and whether it fits, or how to continue.
@Composable
fun ExtractPanel(state: ArchiveUiState, actions: PanelActions, modifier: Modifier = Modifier, showHeader: Boolean = true) {
    val info = state.info ?: return
    // Tight gaps, so Extract stays in view without scrolling on a phone.
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (info.state) {
            ArchiveState.FRESH -> FreshPanel(state, info, actions, showHeader)
            ArchiveState.RESUME -> ResumePanel(state, info, actions)
            ArchiveState.ORPHAN -> OrphanPanel(state, actions)
        }
    }
}

@Composable
private fun ColumnScope.FreshPanel(state: ArchiveUiState, info: ArchiveInfo, actions: PanelActions, showHeader: Boolean) {
    val opts = state.options ?: return
    val a = actions.actions
    if (showHeader) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
            ArchiveHeader(info, compact = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
    PanelTitle(stringResource(R.string.archive_extract_to))
    DestinationMenu(opts, onChoose = a.setDestination, onPick = actions.pickFolder)

    // Switches right under destinations, so it fits a phone.
    Column {
        SwitchRow(
            title = stringResource(R.string.archive_keep),
            detail = when {
                info.inPlaceRefusal != null -> stringResource(R.string.archive_keep_forced, inPlaceLimit(info.inPlaceCause)?.let { stringResource(it) } ?: info.inPlaceRefusal.orEmpty())
                opts.keepArchive -> stringResource(R.string.archive_keep_on)
                else -> stringResource(R.string.archive_keep_off)
            },
            checked = opts.keepArchive,
            enabled = !opts.keepForced,
            onChange = a.setKeepArchive,
        )
        SwitchRow(
            title = stringResource(R.string.archive_verify),
            detail = stringResource(R.string.archive_verify_body),
            checked = opts.verifyFirst,
            onChange = a.setVerifyFirst,
        )
        SwitchRow(
            title = stringResource(R.string.archive_open_when_done),
            checked = opts.openWhenDone,
            onChange = a.setOpenWhenDone,
        )
    }

    VerdictCard(state.plan, state.verdict, onRetry = a.retryPlan, onOffer = a.acceptOffer)
    // The engine refuses unwritable names when it opens the archive, so these passed.
    if (info.fileCount > 0) NamesLine(info.fileCount)
    if (!state.hasAccess) AllFilesAccessCard()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow(
            title = stringResource(R.string.archive_remember),
            detail = stringResource(R.string.archive_remember_body),
            // Orange once on: from then on Extract starts without this panel.
            detailColor = if (opts.remember) Color(0xFFF57C00) else null,
            checked = opts.remember,
            onChange = a.setRemember,
        )
        // Test sits above, so Extract is the last, main button.
        TestButton(state.testResult, enabled = state.testBlock == null, onTest = a.test)
        Button(onClick = a.start, enabled = state.startBlock == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.archive_extract))
        }
        BlockReason(state.startBlock)
    }
}

@Composable
private fun ColumnScope.ResumePanel(state: ArchiveUiState, info: ArchiveInfo, actions: PanelActions) {
    val formats = rememberFormats()
    val a = actions.actions
    StatusCard(
        icon = Icons.Outlined.PauseCircle,
        title = stringResource(R.string.archive_resume_title),
        container = MaterialTheme.colorScheme.tertiaryContainer,
        content = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Text(stringResource(R.string.archive_resume_left, formats.size(info.remainingSize), formats.size(info.totalSize)))
        Text(stringResource(R.string.archive_resume_going, pretty(info.output)))
        Text(stringResource(if (info.keepsArchive) R.string.archive_resume_kept else R.string.archive_resume_in_place))
    }
    VerdictCard(state.plan, state.verdict, onRetry = a.retryPlan, onOffer = a.acceptOffer)
    if (!state.hasAccess) AllFilesAccessCard()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A kept archive was never changed, so there is nothing to restore.
        if (!info.keepsArchive) {
            OutlinedButton(onClick = actions.restore, enabled = state.testBlock == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.archive_restore))
            }
        }
        // Restore sits above, so Continue is the last, main button, like Extract.
        Button(onClick = a.start, enabled = state.startBlock == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.archive_continue))
        }
        BlockReason(state.startBlock)
    }
}

@Composable
private fun ColumnScope.OrphanPanel(state: ArchiveUiState, actions: PanelActions) {
    StatusCard(
        icon = Icons.Outlined.TaskAlt,
        title = stringResource(R.string.archive_orphan_title),
        container = MaterialTheme.colorScheme.secondaryContainer,
        content = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(stringResource(R.string.archive_orphan_body))
    }
    if (!state.hasAccess) AllFilesAccessCard()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = actions.actions.start, enabled = state.startBlock == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.archive_finish))
        }
        BlockReason(state.startBlock)
    }
}

@Composable
private fun VerdictCard(
    plan: PlanState,
    verdict: SpaceVerdict?,
    onRetry: () -> Unit,
    onOffer: (ModeOffer) -> Unit,
) {
    val formats = rememberFormats()
    // While checking, the last numbers stay up, so the sheet doesn't jump in size.
    var last by remember { mutableStateOf<SpaceVerdict?>(null) }
    if (verdict != null && !plan.loading) last = verdict
    val shown = if (plan.loading) last else verdict
    when {
        plan.loading && shown == null -> StatusCard(
            icon = null,
            title = stringResource(R.string.archive_plan_checking),
            container = MaterialTheme.colorScheme.surfaceContainerHigh,
            content = MaterialTheme.colorScheme.onSurface,
            progress = true,
        ) {
            SpaceDetails(null)
            // Holds the room the keep-free line takes once the numbers are in.
            Text("")
        }
        plan.error != null -> StatusCard(
            icon = Icons.Outlined.WarningAmber,
            title = stringResource(R.string.archive_plan_error),
            container = MaterialTheme.colorScheme.surfaceContainerHigh,
            content = MaterialTheme.colorScheme.onSurface,
        ) {
            Text(stringResource(R.string.archive_plan_error_body, plan.error).trim())
            TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.archive_plan_retry)) }
        }
        shown != null -> StatusCard(
            icon = if (shown.fits) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            title = stringResource(
                when {
                    plan.loading -> R.string.archive_plan_checking
                    shown.fits -> R.string.archive_plan_fits
                    else -> R.string.archive_plan_no_fit
                },
            ),
            container = if (shown.fits) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
            content = if (shown.fits) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
            progress = plan.loading,
        ) {
            SpaceDetails(shown)
            if (shown.keepFree > 0) Text(stringResource(R.string.archive_plan_keep_free, formats.size(shown.keepFree)))
            shown.notes.forEach { note -> NoteText(note, shown.fits) }
            shown.offer?.takeIf { !plan.loading }?.let { offer ->
                OutlinedButton(onClick = { onOffer(offer) }, modifier = Modifier.align(Alignment.End)) {
                    Text(
                        stringResource(
                            when (offer) {
                                ModeOffer.KEEP_ARCHIVE -> R.string.archive_offer_keep
                                ModeOffer.IN_PLACE -> R.string.archive_offer_in_place
                            },
                        ),
                    )
                }
            }
        }
    }
}

// Bar, the three figures and free when done; dashes until the first check ends.
@Composable
private fun SpaceDetails(verdict: SpaceVerdict?) {
    val formats = rememberFormats()
    val dash = "–"
    if (verdict != null) SpaceBar(verdict) else SpaceBarEmpty()
    Row(Modifier.fillMaxWidth()) {
        SpaceFigure(stringResource(R.string.archive_space_free_now), verdict?.let { formats.size(it.free) } ?: dash, Modifier.weight(1f))
        SpaceFigure(stringResource(R.string.archive_space_in_place), verdict?.let { formats.size(it.inPlaceNeeds) } ?: dash, Modifier.weight(1f))
        SpaceFigure(stringResource(R.string.archive_space_if_kept), verdict?.let { formats.size(it.normalNeeds) } ?: dash, Modifier.weight(1f))
    }
    Text(stringResource(R.string.archive_plan_free_after, verdict?.let { formats.size(it.freeAfter) } ?: dash))
}

@Composable
private fun SpaceBarEmpty() {
    LinearProgressIndicator(
        progress = { 0f },
        modifier = Modifier.fillMaxWidth().height(10.dp),
        color = LocalContentColor.current,
        trackColor = LocalContentColor.current.copy(alpha = 0.2f),
        drawStopIndicator = {},
    )
}

// The reason in the user's language; null shows the engine's English one.
@StringRes
internal fun inPlaceLimit(cause: String?): Int? = when (cause) {
    "parts" -> R.string.archive_limit_parts
    "hardLink" -> R.string.archive_limit_hard_link
    "rar" -> R.string.archive_limit_rar
    "tar" -> R.string.archive_limit_tar
    "rpm" -> R.string.archive_limit_rpm
    "disk" -> R.string.archive_limit_disk
    "zipIndex" -> R.string.archive_limit_zip_index
    "zip" -> R.string.archive_limit_zip
    "stream" -> R.string.archive_limit_stream
    else -> null
}

@Composable
private fun NoteText(note: SpaceNote, fits: Boolean) {
    val text = when (note) {
        SpaceNote.OtherVolume -> stringResource(R.string.archive_note_other_volume)
        SpaceNote.KeptWhole -> stringResource(R.string.archive_note_kept_whole)
        SpaceNote.Estimated -> stringResource(R.string.archive_note_estimated)
        is SpaceNote.FileBound -> {
            val size = rememberFormats().size(note.size)
            val base = if (note.parts > 1) {
                stringResource(R.string.archive_note_file_bound_parts, size, note.parts)
            } else {
                stringResource(R.string.archive_note_file_bound, size)
            }
            base + " " + stringResource(if (note.suggestKeep) R.string.archive_note_solid_keep else R.string.archive_note_solid_more)
        }
        is SpaceNote.SolidBlock -> {
            val base = stringResource(R.string.archive_note_solid)
            when {
                fits -> base
                note.suggestKeep -> base + " " + stringResource(R.string.archive_note_solid_keep)
                else -> base + " " + stringResource(R.string.archive_note_solid_more)
            }
        }
        is SpaceNote.Refusal -> note.text
        is SpaceNote.FilesInTheWay ->
            pluralStringResource(R.plurals.archive_note_existing, note.count.toPluralCount(), note.count)
    }
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun StatusCard(
    icon: ImageVector?,
    title: String,
    container: Color,
    content: Color,
    progress: Boolean = false,
    body: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (progress) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                } else if (icon != null) {
                    Icon(icon, contentDescription = null)
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = if (progress || icon != null) 12.dp else 0.dp),
                )
            }
            if (body != null) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.bodySmall,
                ) { body() }
            }
        }
    }
}

// One row naming the chosen destination; tapping it lists the three.
@Composable
private fun DestinationMenu(opts: ExtractOptions, onChoose: (Destination) -> Unit, onPick: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val custom = opts.customFolder
    val here = if (opts.hereAvailable) {
        Triple(Destination.HERE, stringResource(R.string.archive_dest_here), stringResource(R.string.archive_dest_here_loose, pretty(opts.hereOutput)))
    } else {
        null
    }
    val choices = listOfNotNull(
        here,
        Triple(
            Destination.NEW_FOLDER,
            stringResource(R.string.archive_dest_new, opts.newFolder.substringAfterLast('/')),
            pretty(opts.newFolder),
        ),
        Triple(
            Destination.CUSTOM,
            stringResource(R.string.archive_dest_choose),
            custom?.let { pretty(it) } ?: stringResource(R.string.archive_dest_choose_hint),
        ),
    )
    val chosen = choices.firstOrNull { it.first == opts.destination } ?: choices.first()
    var rowWidth by remember { mutableIntStateOf(0) }
    Box {
        OutlinedCard(onClick = { open = true }, modifier = Modifier.fillMaxWidth().onSizeChanged { rowWidth = it.width }) {
            Row(Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(chosen.second, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                    Text(
                        chosen.third,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                if (opts.destination == Destination.CUSTOM && custom != null) {
                    TextButton(onClick = onPick) { Text(stringResource(R.string.archive_dest_change)) }
                }
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        val panelDensity = LocalDensity.current
        // The menu is its own window, which goes back to the phone's own density.
        val menuWidth = (rowWidth / LocalContext.current.resources.displayMetrics.density).dp
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.width(menuWidth)) {
            choices.forEach { (dest, title, detail) ->
                DropdownMenuItem(
                    text = {
                        CompositionLocalProvider(LocalDensity provides panelDensity) {
                            Column {
                                Text(title, style = MaterialTheme.typography.bodyLarge)
                                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    leadingIcon = { RadioButton(selected = dest == opts.destination, onClick = null) },
                    onClick = {
                        open = false
                        if (dest == Destination.CUSTOM && custom == null) onPick() else onChoose(dest)
                    },
                )
            }
        }
    }
}

// What the run needs against what is free; full when it doesn't fit.
@Composable
private fun SpaceBar(verdict: SpaceVerdict) {
    val share = if (verdict.free <= 0) 1f else (verdict.needed.toFloat() / verdict.free).coerceIn(0.02f, 1f)
    LinearProgressIndicator(
        progress = { if (verdict.fits) share else 1f },
        modifier = Modifier.fillMaxWidth().height(10.dp),
        color = LocalContentColor.current,
        trackColor = LocalContentColor.current.copy(alpha = 0.2f),
        drawStopIndicator = {},
    )
}

@Composable
private fun SpaceFigure(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = LocalContentColor.current.copy(alpha = 0.8f))
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

// Every name in the archive can be created where it is going.
@Composable
private fun NamesLine(count: Long) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text(
                pluralStringResource(R.plurals.archive_names_ok, count.toPluralCount(), count),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun PanelTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    detail: String? = null,
    detailColor: Color? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = detailColor ?: MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

// Test turns green on a pass and shows why on a failure.
@Composable
private fun TestButton(result: TestResult?, enabled: Boolean, onTest: () -> Unit) {
    val wide = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    when (result) {
        TestResult.Passed -> {
            val green = Color(0xFF2E7D32)
            Button(
                onClick = {},
                enabled = false,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(disabledContainerColor = green, disabledContentColor = Color.White),
                modifier = wide,
            ) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null)
                Text(stringResource(R.string.archive_test_passed), modifier = Modifier.padding(start = 8.dp))
            }
        }
        is TestResult.Failed -> {
            OutlinedButton(
                onClick = onTest,
                enabled = enabled,
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                modifier = wide,
            ) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null)
                Text(stringResource(R.string.archive_test_failed), modifier = Modifier.padding(start = 8.dp))
            }
            Text(
                result.message ?: stringResource(R.string.archive_test_failed_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        null -> OutlinedButton(onClick = onTest, enabled = enabled, modifier = wide) {
            Text(stringResource(R.string.archive_test))
        }
    }
}

@Composable
private fun BlockReason(block: StartBlock?) {
    // The verdict card already says why it doesn't fit.
    if (block == null || block == StartBlock.NO_SPACE || block == StartBlock.REFUSED || block == StartBlock.PLANNING) return
    Text(
        stringResource(block.message()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// Phone layout: short verdict and the panel button.
@Composable
fun SummaryBar(state: ArchiveUiState, onOpen: () -> Unit) {
    val formats = rememberFormats()
    val info = state.info ?: return
    val verdict = state.verdict
    val (text, button) = when (info.state) {
        ArchiveState.FRESH -> {
            val line = when {
                state.plan.loading -> stringResource(R.string.archive_summary_checking)
                verdict == null -> stringResource(R.string.archive_summary_unknown)
                verdict.fits -> stringResource(R.string.archive_summary_fits, formats.size(verdict.needed))
                else -> stringResource(R.string.archive_summary_no_fit)
            }
            line to stringResource(R.string.archive_extract)
        }
        ArchiveState.RESUME ->
            stringResource(R.string.archive_summary_resume, formats.size(info.remainingSize)) to stringResource(R.string.archive_continue)
        ArchiveState.ORPHAN -> stringResource(R.string.archive_summary_orphan) to stringResource(R.string.archive_finish)
    }
    val bad = info.state != ArchiveState.ORPHAN && verdict != null && !verdict.fits && !state.plan.loading
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                // BottomAppBar's insets, already used by the shell's bar.
                .windowInsetsPadding(BottomAppBarDefaults.windowInsets)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            Button(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp)) { Text(button) }
        }
    }
}

@Composable
private fun pretty(path: String): String =
    displayPath(path, StorageAccess.internalRoot, stringResource(R.string.archive_internal_storage))
