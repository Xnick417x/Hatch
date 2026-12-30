package io.github.xnick417x.hatch.feature.archive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.xnick417x.hatch.engine.ArchiveInfo
import io.github.xnick417x.hatch.engine.ErrorKind
import io.github.xnick417x.hatch.engine.englishBelow
import io.github.xnick417x.hatch.engine.errorText
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.engine.stepText
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.ui.components.AllFilesAccessCard
import io.github.xnick417x.hatch.ui.components.rememberFormats

@Composable
fun OpeningPane(status: ArchiveStatus.Opening) {
    val formats = rememberFormats()
    val fraction = status.fraction
    CenteredScroll {
        Column(
            Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (fraction != null) CircularProgressIndicator(progress = { fraction }) else CircularProgressIndicator()
            Text(
                if (fraction != null) stringResource(R.string.archive_reading, formats.percent(fraction)) else stringResource(R.string.archive_opening),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// Behind the password dialog: waiting, so no spinner.
@Composable
fun LockedPane() {
    MessagePane {
        Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.archive_password_title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

// Asks for the password; it stays in memory only.
@Composable
fun PasswordDialog(
    name: String,
    wrong: Boolean,
    password: String,
    onChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onCancel,
        // A stray outside tap shouldn't close it; Cancel and back do.
        properties = DialogProperties(dismissOnClickOutside = false),
        icon = { Icon(Icons.Outlined.Lock, contentDescription = null) },
        title = { Text(stringResource(R.string.archive_password_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.archive_password_body, name))
                OutlinedTextField(
                    value = password,
                    onValueChange = onChange,
                    label = { Text(stringResource(R.string.archive_password_label)) },
                    singleLine = true,
                    isError = wrong,
                    supportingText = if (wrong) ({ Text(stringResource(R.string.archive_password_wrong)) }) else null,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onDone = { if (password.isNotEmpty()) onSubmit() }),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = stringResource(if (visible) R.string.archive_password_hide else R.string.archive_password_show),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onSubmit, enabled = password.isNotEmpty()) { Text(stringResource(R.string.archive_password_open)) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.archive_cancel)) } },
    )
}

@Composable
fun FailedPane(status: ArchiveStatus.Failed, hasAccess: Boolean, onRetry: () -> Unit, onRecover: (() -> Unit)? = null) {
    MessagePane {
        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.archive_failed_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        val said = errorText(LocalContext.current, status.detail)
        if (said != null) Text(said, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        val english = if (said == null) status.message.takeIf { it.isNotBlank() } else englishBelow(status.message, said)
        if (english != null) {
            Text(
                english,
                style = if (said == null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                color = if (said == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        val help = when {
            status.needsRarBuild -> R.string.archive_failed_old_rar
            said != null -> null
            status.kind == ErrorKind.UNSUPPORTED -> R.string.archive_failed_unsupported
            status.kind == ErrorKind.DAMAGED -> R.string.archive_failed_damaged
            else -> null
        }
        if (help != null) {
            Text(
                stringResource(help),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (!hasAccess) AllFilesAccessCard()
        if (onRecover != null) {
            Text(
                stringResource(R.string.archive_recover_help),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onRecover, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.archive_recover)) }
            OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.archive_retry)) }
        } else {
            Button(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.archive_retry)) }
        }
    }
}

@Composable
fun UnavailablePane(status: ArchiveStatus.Unavailable) {
    MessagePane {
        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.archive_unavailable_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(stringResource(R.string.archive_unavailable_body), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (!status.reason.isNullOrBlank()) {
            Text(
                stringResource(R.string.archive_unavailable_detail, status.reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// A running task's progress replaces the extract controls.
@Composable
fun TaskPane(
    info: ArchiveInfo?,
    task: TaskState,
    onPause: () -> Unit,
    onOpenTask: () -> Unit,
    compactHeader: Boolean,
) {
    val formats = rememberFormats()
    ReadingColumn {
        if (info != null) {
            ArchiveHeader(info, compact = compactHeader)
            HorizontalDivider()
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(phaseLabel(task)), style = MaterialTheme.typography.titleMedium)
                val fraction = task.fraction
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val (done, total) = if (task.phase == io.github.xnick417x.hatch.engine.TaskPhase.CHECKING && task.readTotal > 0) {
                    task.readDone to task.readTotal
                } else {
                    task.bytesDone to task.bytesTotal
                }
                if (total > 0) {
                    Text(
                        stringResource(R.string.archive_busy_progress, formats.size(done), formats.size(total)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                val step = task.step
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (step != null) {
                        Text(stringResource(stepText(step)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (task.speed > 0) {
                        Text(formats.speed(task.speed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    task.etaSeconds?.takeIf { step == null }?.let { eta ->
                        Text(
                            stringResource(R.string.archive_busy_eta, formats.duration(eta)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    stringResource(R.string.archive_busy_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = onPause, enabled = canPause(task), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.archive_pause))
                    }
                    Button(onClick = onOpenTask, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.archive_open_task))
                    }
                }
            }
        }
    }
}

@Composable
fun DonePane(
    info: ArchiveInfo?,
    status: ArchiveStatus.Extracted,
    onOpenFolder: (String) -> Unit,
    onClose: () -> Unit,
    compactHeader: Boolean,
) {
    ReadingColumn {
        if (info != null) {
            ArchiveHeader(info, compact = compactHeader)
            HorizontalDivider()
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.TaskAlt, contentDescription = null)
                Text(stringResource(R.string.archive_done_title), style = MaterialTheme.typography.titleMedium)
                val output = status.output
                if (output != null) {
                    Text(
                        stringResource(
                            R.string.archive_done_body,
                            displayPath(output, StorageAccess.internalRoot, stringResource(R.string.archive_internal_storage)),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 4,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                if (status.keptArchive) Text(stringResource(R.string.archive_done_kept), style = MaterialTheme.typography.bodyMedium)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.archive_close)) }
                    if (output != null) {
                        Button(onClick = { onOpenFolder(output) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.archive_open_folder))
                        }
                    }
                }
            }
        }
    }
}

// Centred scrolling text, so nothing is cut off.
@Composable
private fun MessagePane(content: @Composable ColumnScope.() -> Unit) {
    CenteredScroll {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

// A single column no wider than reads well, centred on wide screens.
@Composable
private fun ReadingColumn(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

// Centred while it fits, scrolling once it doesn't.
@Composable
private fun CenteredScroll(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = height),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) { content() }
    }
}
