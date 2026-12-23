package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.files.FileKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionsTest {
    private fun actions(vararg items: io.github.xnick417x.hatch.files.FileItem, busy: Set<String> = emptySet(), writable: Boolean = true, engine: Boolean = true, dual: Boolean = false) =
        availableActions(items.toList(), busy, writable, engine, dual).associate { it.action to it.enabled }

    @Test
    fun archivesOfferOpeningAndExtracting() {
        val a = actions(file("/x/a.zip", kind = FileKind.ARCHIVE))
        assertEquals(true, a[ItemAction.OPEN_ARCHIVE])
        assertEquals(true, a[ItemAction.EXTRACT_HERE])
        assertEquals(true, a[ItemAction.EXTRACT_TO_FOLDER])
        assertEquals(true, a[ItemAction.EXTRACT_TO])
        assertFalse(ItemAction.OPEN_AS_ARCHIVE in a)
    }

    @Test
    fun zipBasedFormatsCanBeOpenedAsArchives() {
        val a = actions(file("/x/app.apk", kind = FileKind.APK))
        assertEquals(true, a[ItemAction.OPEN_AS_ARCHIVE])
        assertEquals(true, a[ItemAction.PACK_XAPK])
        assertFalse(ItemAction.INSPECT_XAPK in a)
        assertFalse(ItemAction.EXTRACT_HERE in a)
        assertFalse(ItemAction.EXTRACT_TO_FOLDER in a)

        val xapk = actions(file("/x/game.xapk", kind = FileKind.APK))
        assertEquals(true, xapk[ItemAction.INSPECT_XAPK])
        assertEquals(true, xapk[ItemAction.OPEN_AS_ARCHIVE])
        assertFalse(ItemAction.PACK_XAPK in xapk)

        val apkWithObb = actions(file("/x/base.apk", kind = FileKind.APK), file("/x/main.1.obb"))
        assertEquals(true, apkWithObb[ItemAction.PACK_XAPK])
    }

    @Test
    fun extractNeedsEveryItemToBeAnArchive() {
        val a = actions(file("/x/a.zip", kind = FileKind.ARCHIVE), file("/x/b.txt"))
        assertFalse(ItemAction.EXTRACT_HERE in a)
        assertFalse(ItemAction.EXTRACT_TO_FOLDER in a)
        assertFalse(ItemAction.RENAME in a)
    }

    @Test
    fun withoutTheEngineArchiveActionsAreOff() {
        val a = actions(file("/x/a.zip", kind = FileKind.ARCHIVE), engine = false)
        assertEquals(false, a[ItemAction.OPEN_ARCHIVE])
        assertEquals(false, a[ItemAction.EXTRACT_HERE])
        assertEquals(false, a[ItemAction.EXTRACT_TO_FOLDER])
    }

    @Test
    fun busyItemsAreLockedAndReadOnlyOnesCanOnlyBeCopied() {
        val busy = actions(file("/x/a.zip", kind = FileKind.ARCHIVE), busy = setOf("/x/a.zip"), dual = true)
        listOf(
            ItemAction.COPY, ItemAction.CUT, ItemAction.DELETE, ItemAction.RENAME, ItemAction.COPY_TO, ItemAction.MOVE_TO,
            ItemAction.COPY_TO_OTHER_PANE, ItemAction.MOVE_TO_OTHER_PANE, ItemAction.COMPRESS,
        ).forEach { assertEquals(it.name, false, busy[it]) }
        val readOnly = actions(file("/x/a.txt"), writable = false)
        assertEquals(false, readOnly[ItemAction.DELETE])
        assertEquals(false, readOnly[ItemAction.COMPRESS])
        assertEquals(true, readOnly[ItemAction.COPY_TO])
    }

    @Test
    fun foldersCanBeBookmarkedButNotShared() {
        val a = actions(folder("/x/f"), dual = true)
        assertTrue(ItemAction.BOOKMARK in a)
        assertTrue(ItemAction.OPEN_IN_OTHER_PANE in a)
        assertTrue(ItemAction.COPY_TO_OTHER_PANE in a)
        assertFalse(ItemAction.SHARE in a)
        assertFalse(ItemAction.OPEN_WITH in a)
        assertFalse(ItemAction.EDIT_TEXT in a)
        assertFalse(ItemAction.VIEW_HTML in a)
        val direct = availableActions(listOf(folder("/x/f")), emptySet(), writable = true, engineAvailable = true, dualPane = true, directDualPane = true)
            .associate { it.action to it.enabled }
        assertTrue(ItemAction.COPY in direct)
        assertTrue(ItemAction.CUT in direct)
        assertTrue(ItemAction.OPEN_IN_OTHER_PANE in direct)
        assertFalse(ItemAction.COPY_TO_OTHER_PANE in direct)
        assertFalse(ItemAction.MOVE_TO_OTHER_PANE in direct)
    }

    @Test
    fun shizukuFoldersKeepFileAndArchiveActions() {
        val a = availableActions(listOf(file("/storage/emulated/0/Android/data/com.a/a.zip", kind = FileKind.ARCHIVE)), emptySet(), writable = true, engineAvailable = true, dualPane = false, viaShizuku = true)
            .associate { it.action to it.enabled }
        assertEquals(true, a[ItemAction.CUT])
        assertEquals(true, a[ItemAction.DELETE])
        assertEquals(true, a[ItemAction.RENAME])
        assertEquals(true, a[ItemAction.EXTRACT_HERE])
        assertEquals(true, a[ItemAction.EXTRACT_TO_FOLDER])
        assertEquals(true, a[ItemAction.COMPRESS])
    }

    @Test
    fun htmlAndTextFilesExposeBuiltInEditorAndViewer() {
        val html = actions(file("/x/index.html"))
        assertEquals(true, html[ItemAction.VIEW_HTML])
        assertEquals(true, html[ItemAction.EDIT_TEXT])
        assertEquals(true, actions(file("/x/config.ini"))[ItemAction.EDIT_TEXT])
        assertEquals(true, actions(file("/x/hosts"))[ItemAction.EDIT_TEXT])
        assertFalse(ItemAction.EDIT_TEXT in actions(file("/x/photo.png", kind = FileKind.IMAGE)))
        assertFalse(ItemAction.EDIT_TEXT in actions(file("/x/app.apk", kind = FileKind.APK)))
        assertFalse(ItemAction.EDIT_TEXT in actions(file("/x/a.zip", kind = FileKind.ARCHIVE)))
        assertTrue(isHtmlFile("index.html"))
        assertTrue(isHtmlFile("guide.HTM"))
        assertTrue(isEditableTextFile("config.ini"))
        assertTrue(isEditableTextFile(".bashrc"))
        assertFalse(isEditableTextFile("photo.png"))
        assertEquals(listOf(0, 8), findMatches("foo bar FOO", "foo"))
    }
}
