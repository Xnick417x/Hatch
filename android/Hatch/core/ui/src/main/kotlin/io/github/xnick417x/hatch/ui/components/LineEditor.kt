package io.github.xnick417x.hatch.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.KeyboardTab
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.xnick417x.hatch.ui.R
import java.text.BreakIterator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Leads the edited line: Backspace before it joins the line above.
private const val MARK = '\u200B'

// One undo step in line mode.
class LineSnap(val lines: List<String>, val ending: String, val line: Int, val column: Int, val version: Int)

// The line-by-line editor: its lines, the one being edited and the picked ones.
class LineEditorState(text: String) {
    val doc = LineText.of(text, mutableStateListOf())
    var active by mutableIntStateOf(-1)
        private set
    var field by mutableStateOf(TextFieldValue(""))
        private set
    var picked by mutableStateOf(emptySet<Int>())
    // The current find match, shown stronger than the others.
    var mark by mutableStateOf<LineMatch?>(null)
    // A line just jumped to, shown like the edited one.
    var spot by mutableIntStateOf(-1)
    // Goes up with every change, for the counts and find.
    var edits by mutableIntStateOf(0)
        private set
    // Names the text as it is now; undo brings an older name back.
    var version by mutableIntStateOf(0)
        private set
    private var versions = 0
    val history = EditHistory<LineSnap>(weigh = { it.lines.size + 16 }, budget = 4_000_000)
    val focus = FocusRequester()

    private fun snap() = LineSnap(doc.lines.toList(), doc.ending, active, (field.selection.start - 1).coerceAtLeast(0), version)

    // Before a change; typing in one line becomes one undo step.
    private fun change(key: Any?) = history.before(key) { snap() }

    private fun changed() {
        edits++
        version = ++versions
    }

    fun activate(i: Int, column: Int, end: Int = column) {
        val line = doc.lines[i]
        active = i
        spot = -1
        field = TextFieldValue("$MARK$line", TextRange(column.coerceIn(0, line.length) + 1, end.coerceIn(0, line.length) + 1))
    }

    fun deactivate() {
        active = -1
    }

    // The cursor as line and column, or null when no line is edited.
    fun cursor(): Pair<Int, Int>? = if (active < 0) null else active to (field.selection.start - 1).coerceAtLeast(0)

    // A row that lost focus still reports its last text, so other rows are ignored.
    fun onField(row: Int, v: TextFieldValue) {
        val i = active
        if (i < 0 || row != i) return
        val old = field.text
        if (!v.text.startsWith(MARK) && v.text == old.drop(1)) {
            if (i > 0) {
                change(null)
                val column = doc.joinWithPrevious(i)
                changed()
                activate(i - 1, column)
            }
            return
        }
        val marked = v.text.startsWith(MARK)
        val body = if (marked) v.text.substring(1) else v.text
        val cursor = (v.selection.end - if (marked) 1 else 0).coerceAtLeast(0)
        if (body.contains('\n')) {
            change(null)
            val (line, column) = doc.replace(i, body, cursor)
            changed()
            activate(line, column)
            return
        }
        if (body != doc.lines[i]) {
            change(i)
            doc.lines[i] = body
            changed()
        }
        field = when {
            !marked -> TextFieldValue("$MARK$body", TextRange(cursor + 1))
            v.selection.min < 1 -> v.copy(selection = TextRange(v.selection.start.coerceAtLeast(1), v.selection.end.coerceAtLeast(1)))
            else -> v
        }
    }

    // Types text at the cursor, as the keyboard would.
    fun insert(text: String) {
        if (active < 0) return
        val f = field
        val from = f.selection.min.coerceAtLeast(1)
        val to = f.selection.max.coerceAtLeast(1)
        onField(active, TextFieldValue(f.text.substring(0, from) + text + f.text.substring(to), TextRange(from + text.length)))
    }

    // Moves the cursor one step, going on to the next or previous line.
    fun step(forward: Boolean) {
        val i = active
        if (i < 0) return
        val now = field.selection.end
        // A whole character at a time, as an emoji takes several places.
        val letters = BreakIterator.getCharacterInstance().apply { setText(field.text) }
        val at = when {
            forward -> if (now >= field.text.length) now + 1 else letters.following(now)
            else -> if (now <= 1) 0 else letters.preceding(now)
        }
        when {
            at < 1 && i > 0 -> activate(i - 1, doc.lines[i - 1].length)
            at > field.text.length && i < doc.lines.lastIndex -> activate(i + 1, 0)
            else -> field = field.copy(selection = TextRange(at.coerceIn(1, field.text.length)))
        }
    }

    fun togglePick(i: Int) {
        picked = if (i in picked) picked - i else picked + i
    }

    fun pickAll() {
        picked = doc.lines.indices.toSet()
    }

    fun deletePicked() {
        change(null)
        doc.delete(picked)
        picked = emptySet()
        active = -1
        changed()
    }

    fun duplicatePicked() {
        change(null)
        active = -1
        picked = doc.duplicate(picked)
        changed()
    }

    fun movePicked(up: Boolean) {
        val before = snap()
        val moved = doc.move(picked, up) ?: return
        history.before(null) { before }
        active = -1
        picked = moved
        changed()
    }

    fun sortPicked() {
        change(null)
        active = -1
        doc.sort(picked)
        changed()
    }

    fun setEnding(ending: String) {
        if (doc.ending == ending) return
        change(null)
        doc.ending = ending
        changed()
    }

    // Replaces one match; returns the column after it, or null if it's gone.
    fun replaceOne(m: LineMatch, re: Regex, with: String): Int? {
        val line = doc.lines.getOrNull(m.line) ?: return null
        val (text, end) = replaceAt(line, m.start, re, with) ?: return null
        change(null)
        active = -1
        mark = null
        doc.lines[m.line] = text
        changed()
        return end
    }

    // Puts in the lines replaceInLines made from these.
    fun setReplaced(out: List<String>) {
        change(null)
        active = -1
        mark = null
        for (i in out.indices) if (out[i] !== doc.lines[i]) doc.lines[i] = out[i]
        changed()
    }

    fun undo() = restore(history.undo(snap()))

    fun redo() = restore(history.redo(snap()))

    private fun restore(s: LineSnap?) {
        s ?: return
        doc.setAll(s.lines)
        doc.ending = s.ending
        picked = emptySet()
        mark = null
        edits++
        version = s.version
        if (s.line in doc.lines.indices) activate(s.line, s.column) else active = -1
    }
}

@Composable
fun LineEditorPane(
    state: LineEditorState,
    editable: Boolean,
    wrap: Boolean,
    textStyle: TextStyle,
    listState: LazyListState,
    hScroll: ScrollState,
    syntax: Syntax?,
    found: Map<Int, List<IntRange>>,
    modifier: Modifier = Modifier,
) {
    val lines = state.doc.lines
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val styles = rememberSyntaxStyles()
    val foundStyle = SpanStyle(background = colors.secondaryContainer)
    val currentStyle = SpanStyle(background = colors.tertiaryContainer, color = colors.onTertiaryContainer)
    val digit = remember(textStyle) { measurer.measure("0", textStyle).size.width }
    val digits = lines.size.toString().length
    val gutter = with(density) { (digit * digits).toDp() } + 16.dp
    val gutterStyle = textStyle.copy(color = colors.onSurfaceVariant, textAlign = TextAlign.End)
    val widest = remember(state.edits, lines.size) { lines.maxOfOrNull { it.length } ?: 0 }
    // The widest Compose allows; unwrapped longer lines are cut off.
    val width = with(density) { (digit * (widest + 2)).coerceAtMost(200_000).toDp() } + gutter + 8.dp
    val listModifier = if (wrap) Modifier.fillMaxSize() else Modifier.width(width).fillMaxHeight()
    // Block comments and the like, worked out off the main thread after typing stops.
    val starts by produceState(IntArray(0), syntax, state.edits) {
        val sx = syntax
        if (sx == null || !sx.carries) {
            value = IntArray(0)
            return@produceState
        }
        delay(150)
        val copy = state.doc.lines.toList()
        value = withContext(Dispatchers.Default) { sx.states(copy) }
    }
    LaunchedEffect(state.active) {
        if (state.active >= 0) runCatching { state.focus.requestFocus() }
    }
    // An empty line is drawn as a space, so it is as tall as the others.
    fun styled(i: Int, text: String): AnnotatedString {
        if (text.isEmpty()) return AnnotatedString(" ")
        val spans = syntax?.line(text, starts.getOrElse(i) { LineState.NONE })?.first.orEmpty()
        val current = state.mark?.takeIf { it.line == i && it.end > it.start }?.let { it.start until it.end }
        return styledLine(text, spans, styles, found[i].orEmpty().take(500), foundStyle, current, currentStyle)
    }
    Box(modifier) {
        Box(if (wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(hScroll)) {
            LazyColumn(state = listState, modifier = listModifier) {
                items(lines.size) { i ->
                    val picked = i in state.picked
                    val current = i == state.active
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .background(
                                when {
                                    picked -> colors.primaryContainer
                                    current || i == state.spot -> colors.surfaceContainerHigh
                                    else -> colors.surface
                                },
                            ),
                    ) {
                        Text(
                            text = (i + 1).toString(),
                            style = gutterStyle,
                            modifier = Modifier
                                .zIndex(1f)
                                .graphicsLayer { if (!wrap) translationX = hScroll.value.toFloat() }
                                .width(gutter)
                                .fillMaxHeight()
                                .background(colors.surfaceContainer)
                                .padding(end = 8.dp)
                                .pointerInput(i) { detectTapGestures(onTap = { state.togglePick(i) }) },
                        )
                        val rowModifier = Modifier.weight(1f).padding(start = 8.dp)
                        if (current && state.picked.isEmpty()) {
                            val start = starts.getOrElse(i) { LineState.NONE }
                            val look = remember(syntax, start, found[i], state.mark, styles) {
                                VisualTransformation { t ->
                                    // The mark is not drawn: a fallback font for it makes the line taller.
                                    val shown = styled(i, t.text.drop(1))
                                    val mapping = object : OffsetMapping {
                                        override fun originalToTransformed(offset: Int) = (offset - 1).coerceIn(0, shown.length)
                                        override fun transformedToOriginal(offset: Int) = minOf(offset + 1, t.text.length)
                                    }
                                    TransformedText(shown, mapping)
                                }
                            }
                            BasicTextField(
                                value = state.field,
                                onValueChange = { if (editable) state.onField(i, it) },
                                readOnly = !editable,
                                textStyle = textStyle,
                                cursorBrush = SolidColor(colors.primary),
                                visualTransformation = look,
                                modifier = rowModifier.focusRequester(state.focus),
                            )
                        } else {
                            var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                            val text = lines[i]
                            val start = starts.getOrElse(i) { LineState.NONE }
                            val shown = remember(text, start, syntax, found[i], state.mark, styles) { styled(i, text) }
                            Text(
                                text = shown,
                                style = textStyle,
                                softWrap = wrap,
                                onTextLayout = { layout = it },
                                modifier = rowModifier
                                    .align(Alignment.Top)
                                    .pointerInput(i, state.picked.isEmpty()) {
                                        detectTapGestures(
                                            onTap = { pos ->
                                                if (state.picked.isNotEmpty()) {
                                                    state.togglePick(i)
                                                } else {
                                                    state.activate(i, layout?.getOffsetForPosition(pos) ?: lines[i].length)
                                                }
                                            },
                                            onLongPress = { state.togglePick(i) },
                                        )
                                    },
                            )
                        }
                    }
                }
            }
        }
        LazyListFastScrollbar(listState, Modifier.align(Alignment.TopEnd))
    }
}

private val symbols = listOf("{", "}", "(", ")", "[", "]", "<", ">", "\"", "'", ";", ":", "=", "+", "-", "*", "/", "\\", "|", "&", "!", "?", "#", "$", "%", "_", ",", ".", "@", "^", "~", "`")

// Keys the phone keyboard hides, for editing code.
@Composable
fun SymbolBar(state: LineEditorState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { state.step(forward = false) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.ui_editor_cursor_left))
        }
        IconButton(onClick = { state.step(forward = true) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.ui_editor_cursor_right))
        }
        IconButton(onClick = { state.insert("\t") }) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardTab, contentDescription = stringResource(R.string.ui_editor_tab))
        }
        symbols.forEach { symbol ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(width = 40.dp, height = 44.dp).clickable { state.insert(symbol) },
            ) {
                Text(symbol, fontFamily = FontFamily.Monospace, fontSize = 18.sp, color = colors.onSurface)
            }
        }
    }
}
