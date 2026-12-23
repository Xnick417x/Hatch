package io.github.xnick417x.hatch.ui.components

import android.content.Context
import io.github.xnick417x.hatch.files.RootAccess
import java.io.File

// Text files opened in the editor, newest first, with the line last shown.
object EditorRecents {
    private const val MAX = 30
    private const val RECENT = "recent"
    private const val HIGHLIGHT = "highlight"
    private const val TEXT_SIZE = "text_size"

    data class Entry(val path: String, val line: Int)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("editor", Context.MODE_PRIVATE)

    fun list(context: Context): List<Entry> = decode(prefs(context).getString(RECENT, null).orEmpty())

    fun lineOf(context: Context, path: String): Int = list(context).firstOrNull { it.path == path }?.line ?: 0

    // App-private copies (archive previews, server files) are not kept.
    fun put(context: Context, path: String, line: Int) {
        val own = context.applicationContext.dataDir.path
        val cache = context.applicationContext.externalCacheDir?.parentFile?.path
        if (path.contains('\n') || path.startsWith("$own/") || (cache != null && path.startsWith("$cache/"))) return
        save(context, listOf(Entry(path, line.coerceAtLeast(0))) + list(context).filter { it.path != path })
    }

    fun remove(context: Context, path: String) = save(context, list(context).filter { it.path != path })

    fun clear(context: Context) = save(context, emptyList())

    fun highlight(context: Context): Boolean = prefs(context).getBoolean(HIGHLIGHT, true)

    fun setHighlight(context: Context, on: Boolean) = prefs(context).edit().putBoolean(HIGHLIGHT, on).apply()

    fun textSize(context: Context): Float = prefs(context).getFloat(TEXT_SIZE, 13f)

    fun setTextSize(context: Context, size: Float) = prefs(context).edit().putFloat(TEXT_SIZE, size).apply()

    fun exists(entry: Entry): Boolean = File(entry.path).isFile || RootAccess.neededToSave(entry.path)

    private fun save(context: Context, entries: List<Entry>) {
        prefs(context).edit().putString(RECENT, encode(entries.take(MAX))).apply()
    }

    fun encode(entries: List<Entry>): String = entries.joinToString("\n") { "${it.path}\t${it.line}" }

    fun decode(raw: String): List<Entry> = raw.lineSequence().mapNotNull { row ->
        val tab = row.lastIndexOf('\t')
        if (tab <= 0) null else Entry(row.substring(0, tab), row.substring(tab + 1).toIntOrNull() ?: 0)
    }.toList()
}
