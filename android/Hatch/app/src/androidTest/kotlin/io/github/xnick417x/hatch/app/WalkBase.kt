package io.github.xnick417x.hatch.app

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import io.github.xnick417x.hatch.data.DataStoreSettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import java.io.ByteArrayOutputStream
import java.io.File

// What the emulator walks share: setup, taps, and reading the screen.
abstract class WalkBase {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val context = instrumentation.targetContext
    protected val pkg: String = context.packageName
    protected val device: UiDevice = UiDevice.getInstance(instrumentation)

    protected fun prepare() {
        shell("appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
        shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")
        runBlocking {
            DataStoreSettingsRepository(context).update {
                it.copy(onboardingDone = true, defaultAppHintShown = true)
            }
        }
        waitForSharedStorage()
    }

    protected fun openArchive(archive: File, type: String) {
        shell(
            "am start -W -a android.intent.action.VIEW -t $type " +
                "-d file://${archive.path} -n $pkg/io.github.xnick417x.hatch.app.MainActivity",
        )
    }

    // Extract, Extract here, then the panel's own Extract once it is shown and ready.
    protected fun extractHere() {
        tap("Extract")
        // The destination row opens a menu; its Extract here is the lower one.
        tap("Extract here")
        Thread.sleep(1_000)
        if (device.hasObject(By.text("Extract to…"))) {
            runCatching { device.findObjects(By.text("Extract here")).maxBy { it.visibleBounds.bottom }.click() }
            Thread.sleep(1_000)
        }
        val until = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < until) {
            runCatching { panel()?.scroll(Direction.DOWN, 1f) }
            val button = device.findObjects(By.text("Extract")).maxByOrNull { it.visibleBounds.bottom }
            // The screen can redraw between finding the button and tapping it.
            val tapped = runCatching { button != null && button.isEnabled && button.visibleBounds.height() > 0 && button.click() == Unit }
            if (tapped.getOrDefault(false)) {
                // The panel closes once the run starts; otherwise the tap was too early.
                if (device.wait(Until.gone(By.text("Extract here")), 5_000)) return
            }
            Thread.sleep(1_000)
        }
        fail("The panel's Extract never started a run. On screen: ${screenTexts()}")
    }

    // Taps the lowest Continue until the archive is gone, then waits for it.
    protected fun continueUntilGone(archive: File, millis: Long) {
        val until = System.currentTimeMillis() + millis
        while (archive.exists() && System.currentTimeMillis() < until) {
            runCatching { device.findObjects(By.text("Continue")).maxByOrNull { it.visibleBounds.bottom }?.click() }
            Thread.sleep(3_000)
        }
        if (archive.exists()) fail("The archive is still there. On screen: ${screenTexts()}")
    }

    protected fun waitUntilGone(file: File, millis: Long): Boolean {
        val until = System.currentTimeMillis() + millis
        while (file.exists() && System.currentTimeMillis() < until) Thread.sleep(250)
        return !file.exists()
    }

    protected fun tap(text: String) {
        val found: UiObject2? = find(text) ?: scrollTo(text)
        if (found == null) fail("\"$text\" never showed up. On screen: ${screenTexts()}")
        found!!.click()
    }

    // Waits for text, pressing Wait if another app's "isn't responding" covers it.
    private fun find(text: String): UiObject2? {
        val until = System.currentTimeMillis() + TIMEOUT
        while (System.currentTimeMillis() < until) {
            if (device.hasObject(By.textContains("isn't responding"))) device.findObject(By.text("Wait"))?.click()
            device.wait(Until.findObject(By.text(text)), 2_000)?.let { return it }
        }
        return null
    }

    // Scrolls the panel down when the text is below the visible area.
    protected fun scrollTo(text: String): UiObject2? {
        device.wait(Until.findObject(By.text(text)), 5_000)?.let { return it }
        val list = panel() ?: device.findObject(By.scrollable(true)) ?: return null
        return list.scrollUntil(Direction.DOWN, Until.findObject(By.text(text)))
    }

    // The Extract sheet's own scrolling column, not the archive's list behind it.
    private fun panel(): UiObject2? = device.findObject(By.scrollable(true).hasDescendant(By.text("Keep the archive")))

    protected fun screenTexts(): String {
        val dump = ByteArrayOutputStream().also { device.dumpWindowHierarchy(it) }.toString()
        return Regex("""text="([^"]+)"""").findAll(dump).map { it.groupValues[1] }.joinToString(" | ")
    }

    protected fun shell(command: String): String = device.executeShellCommand(command)

    // MediaProvider refuses new files for a while after the emulator boots.
    private fun waitForSharedStorage() {
        val probe = File("/storage/emulated/0/Download/.hatch-walk-ready")
        val until = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < until) {
            if (runCatching { probe.writeText("ready"); probe.delete() }.isSuccess) return
            Thread.sleep(2_000)
        }
        throw AssertionError("Shared storage never became writable")
    }

    protected companion object {
        const val TIMEOUT = 30_000L
    }
}
