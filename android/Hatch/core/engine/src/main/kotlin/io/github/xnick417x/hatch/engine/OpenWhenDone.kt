package io.github.xnick417x.hatch.engine

import java.util.concurrent.ConcurrentHashMap

// Per-archive "Open folder when done"; else Settings decides.
object OpenWhenDone {
    private val choices = ConcurrentHashMap<String, Boolean>()

    fun set(archive: String, open: Boolean) {
        choices[archive] = open
    }

    fun take(archive: String, default: Boolean): Boolean = choices.remove(archive) ?: default

    fun forget(archive: String) {
        choices.remove(archive)
    }
}
