package io.github.xnick417x.hatch.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.hatch.files.RootAccess
import io.github.xnick417x.hatch.ui.R
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GoToLineDialog(count: Int, onGo: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val n = text.toIntOrNull()
    val ok = n != null && n in 1..count
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_large_text_go_to_line)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(9) },
                    label = { Text(stringResource(R.string.ui_large_text_line_range, count)) },
                    singleLine = true,
                    isError = text.isNotEmpty() && !ok,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (ok) onGo(n!! - 1) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    TextButton(onClick = { onGo(0) }) { Text(stringResource(R.string.ui_editor_start)) }
                    TextButton(onClick = { onGo(count - 1) }) { Text(stringResource(R.string.ui_editor_end)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onGo(n!! - 1) }, enabled = ok) { Text(stringResource(R.string.ui_large_text_go)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } },
    )
}

// Picks a folder and name; asks before replacing a file.
@Composable
fun SaveAsDialog(folder: String, name: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var dir by remember { mutableStateOf(folder) }
    var fileName by remember { mutableStateOf(name) }
    var picking by remember { mutableStateOf(false) }
    var askReplace by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Folders of other apps can only be looked at through Shizuku.
    val folderThere by produceState(true, dir) {
        value = withContext(Dispatchers.IO) { File(dir).isDirectory || (RootAccess.reaches(dir) && RootAccess.isDirectory(dir)) }
    }
    val problem = when {
        fileName.isBlank() -> stringResource(R.string.ui_name_empty)
        fileName.contains('/') -> stringResource(R.string.ui_name_slash)
        !folderThere -> stringResource(R.string.ui_editor_no_folder)
        else -> null
    }
    fun save() {
        val target = File(dir, fileName.trim()).path
        if (checking) return
        checking = true
        scope.launch {
            // No answer from Shizuku counts as taken, so nothing is replaced unasked.
            val taken = withContext(Dispatchers.IO) { File(target).exists() || (RootAccess.reaches(target) && RootAccess.lookup(target).fold({ it != null }, { true })) }
            checking = false
            if (taken) askReplace = target else onSave(target)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_editor_save_as)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ui_editor_folder), style = MaterialTheme.typography.labelMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(dir, maxLines = 2, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { picking = true }) { Text(stringResource(R.string.ui_editor_change)) }
                }
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text(stringResource(R.string.ui_name)) },
                    singleLine = true,
                    isError = problem != null && fileName.isNotEmpty(),
                    supportingText = problem?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (problem == null) save() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = ::save, enabled = problem == null) { Text(stringResource(R.string.ui_editor_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } },
    )
    if (picking) {
        FolderPickerDialog(
            title = stringResource(R.string.ui_editor_save_as),
            startPath = dir,
            confirmLabel = stringResource(R.string.ui_editor_choose),
            onPick = {
                dir = it
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
    askReplace?.let { target ->
        AlertDialog(
            onDismissRequest = { askReplace = null },
            text = { Text(stringResource(R.string.ui_editor_exists, File(target).name)) },
            confirmButton = {
                TextButton(onClick = {
                    askReplace = null
                    onSave(target)
                }) { Text(stringResource(R.string.ui_editor_replace_file)) }
            },
            dismissButton = { TextButton(onClick = { askReplace = null }) { Text(stringResource(R.string.ui_cancel)) } },
        )
    }
}

// Facts about the text as it is now, saved or not.
data class DocFacts(
    val lines: Int,
    val chars: Long,
    val words: Long,
    val longest: Int,
    val bytes: Long,
    val crlf: Int,
    val lf: Int,
)

fun docFacts(lines: List<String>, ending: String): DocFacts {
    var chars = 0L
    var words = 0L
    var longest = 0
    var bytes = 0L
    var crlf = 0
    var lf = 0
    for (line in lines) {
        chars += line.length
        longest = maxOf(longest, line.length)
        bytes += utf8Length(line)
        var inWord = false
        for (c in line) {
            val letter = !c.isWhitespace()
            if (letter && !inWord) words++
            inWord = letter
        }
        // A stray CR at a line's end is a CR LF break in a mixed file.
        if (ending == "\n" && line.endsWith('\r')) crlf++
    }
    val breaks = (lines.size - 1).coerceAtLeast(0)
    if (ending == "\r\n") crlf = breaks else lf = breaks - crlf
    chars += breaks.toLong() * ending.length
    bytes += breaks.toLong() * ending.length
    return DocFacts(lines.size, chars, words, longest, bytes, crlf, lf)
}

private fun utf8Length(s: String): Long {
    var n = 0L
    var i = 0
    while (i < s.length) {
        val c = s[i]
        n += when {
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                i++
                4
            }
            else -> 3
        }
        i++
    }
    return n
}

@Composable
fun DocInfoDialog(name: String, path: String?, facts: DocFacts, encoding: String, onDismiss: () -> Unit) {
    val formats = rememberFormats()
    val count = remember { java.text.NumberFormat.getIntegerInstance() }
    val file = path?.let { File(it) }?.takeIf { it.isFile }
    val rows = buildList {
        add(stringResource(R.string.ui_name) to name)
        if (path != null) add(stringResource(R.string.ui_editor_info_location) to (File(path).parent ?: path))
        add(stringResource(R.string.ui_editor_info_size) to formats.shortSize(facts.bytes))
        add(stringResource(R.string.ui_editor_info_lines) to count.format(facts.lines))
        add(stringResource(R.string.ui_editor_info_chars) to count.format(facts.chars))
        add(stringResource(R.string.ui_editor_info_words) to count.format(facts.words))
        add(stringResource(R.string.ui_editor_info_longest) to count.format(facts.longest))
        val breaks = when {
            facts.crlf > 0 && facts.lf > 0 -> stringResource(R.string.ui_editor_info_mixed)
            facts.crlf > 0 -> "CR LF (Windows)"
            facts.lf > 0 -> "LF (Unix)"
            else -> stringResource(R.string.ui_editor_info_none)
        }
        add(stringResource(R.string.ui_editor_info_breaks) to breaks)
        add(stringResource(R.string.ui_editor_info_encoding) to encoding)
        if (file != null) {
            val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(file.lastModified()))
            add(stringResource(R.string.ui_editor_info_modified) to date)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_editor_doc_info)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEach { (label, value) ->
                    Column {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_large_text_ok)) } },
    )
}

// Recent text files; tapping one opens it in the editor.
@Composable
fun RecentFilesDialog(current: String?, onOpen: (EditorRecents.Entry) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf(EditorRecents.list(context).filter { it.path != current }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_editor_recent)) },
        text = {
            if (entries.isEmpty()) {
                Text(stringResource(R.string.ui_editor_recent_empty))
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(entries, key = { it.path }) { entry ->
                        val gone = !EditorRecents.exists(entry)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !gone) { onOpen(entry) }.padding(vertical = 6.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    File(entry.path).name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (gone) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.MiddleEllipsis,
                                )
                                Text(
                                    if (gone) stringResource(R.string.ui_editor_not_found) else (File(entry.path).parent ?: "/"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.MiddleEllipsis,
                                )
                            }
                            IconButton(onClick = {
                                EditorRecents.remove(context, entry.path)
                                entries = entries - entry
                            }) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.ui_editor_recent_remove))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_close)) } },
        dismissButton = {
            if (entries.isNotEmpty()) {
                TextButton(onClick = {
                    EditorRecents.clear(context)
                    entries = emptyList()
                }) { Text(stringResource(R.string.ui_editor_recent_clear)) }
            }
        },
    )
}

// Reopen reads the file in the chosen encoding; Convert saves the text in it.
@Composable
fun EncodingDialog(
    current: java.nio.charset.Charset,
    canConvert: Boolean,
    onReopen: (java.nio.charset.Charset) -> Unit,
    onConvert: (java.nio.charset.Charset) -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_editor_info_encoding)) },
        text = {
            Column {
                Text(
                    stringResource(if (canConvert) R.string.ui_editor_encoding_note else R.string.ui_editor_encoding_note_reopen),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(editorCharsets, key = { it.name() }) { cs ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { picked = cs },
                        ) {
                            RadioButton(selected = cs == picked, onClick = { picked = cs })
                            Text(cs.displayName(), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (canConvert) {
                    TextButton(onClick = { onConvert(picked) }, enabled = picked != current) { Text(stringResource(R.string.ui_editor_convert)) }
                }
                TextButton(onClick = { onReopen(picked) }) { Text(stringResource(R.string.ui_editor_reopen)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } },
    )
}

@Composable
fun TextSizeDialog(size: Float, onSize: (Float) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_editor_text_size)) },
        text = {
            Column {
                Text(
                    "Aa 123 { }",
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    fontSize = size.sp,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Slider(value = size, onValueChange = { onSize(it.roundToInt().toFloat()) }, valueRange = 8f..28f, steps = 19)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_large_text_ok)) } },
        dismissButton = { TextButton(onClick = { onSize(13f) }) { Text(stringResource(R.string.ui_editor_reset)) } },
    )
}
