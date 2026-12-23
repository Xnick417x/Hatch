package io.github.xnick417x.hatch.files

import android.content.pm.PackageManager
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess

enum class ShizukuAnswer { GRANTED, DENIED, NOT_RUNNING }

// Shell access lent by the Shizuku app, without root.
object ShizukuAccess {
    private const val REQUEST = 4117
    private val _ready = MutableStateFlow(false)

    // Running and allowed for Hatch; false again when Shizuku stops.
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    @Volatile
    private var asked: CompletableDeferred<Boolean>? = null

    // Called once, when the app starts.
    fun watch() {
        Shizuku.addRequestPermissionResultListener { code, result ->
            if (code == REQUEST) asked?.complete(result == PackageManager.PERMISSION_GRANTED)
            _ready.value = granted()
        }
        Shizuku.addBinderDeadListener {
            _ready.value = false
            asked?.complete(false)
        }
        Shizuku.addBinderReceivedListenerSticky { _ready.value = granted() }
    }

    // Shizuku sends no word when it is allowed or refused in its own app.
    fun check() {
        _ready.value = granted()
    }

    private fun granted(): Boolean = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    // Asks in Shizuku's own dialog unless it was already allowed.
    suspend fun request(): ShizukuAnswer {
        if (!runCatching { Shizuku.pingBinder() && !Shizuku.isPreV11() }.getOrDefault(false)) return ShizukuAnswer.NOT_RUNNING
        if (!granted()) {
            // "Don't ask again" was picked, so no dialog would come.
            if (Shizuku.shouldShowRequestPermissionRationale()) return ShizukuAnswer.DENIED
            val answer = CompletableDeferred<Boolean>()
            asked = answer
            Shizuku.requestPermission(REQUEST)
            if (!answer.await()) return ShizukuAnswer.DENIED
        }
        _ready.value = granted()
        return if (_ready.value) ShizukuAnswer.GRANTED else ShizukuAnswer.DENIED
    }

    // The library keeps this call private; its other way in fails on some phones.
    private val newProcess by lazy {
        val text = Array<String>::class.java
        Shizuku::class.java.getDeclaredMethod("newProcess", text, text, String::class.java).apply { isAccessible = true }
    }

    internal fun start(command: List<String>): Process {
        if (!granted()) throw IOException(Words.get(R.string.files_shizuku_stopped))
        try {
            return Remote(newProcess.invoke(null, command.toTypedArray(), null, null) as ShizukuRemoteProcess)
        } catch (e: ReflectiveOperationException) {
            throw IOException(Words.get(R.string.files_shizuku_stopped), e)
        }
    }

    // Java's timed wait and isAlive expect an error the remote process never gives.
    private class Remote(private val process: ShizukuRemoteProcess) : Process() {
        override fun getOutputStream(): OutputStream = process.outputStream
        override fun getInputStream(): InputStream = process.inputStream
        override fun getErrorStream(): InputStream = process.errorStream
        override fun waitFor(): Int = process.waitFor()
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = process.waitForTimeout(timeout, unit)
        override fun exitValue(): Int = process.exitValue()
        override fun isAlive(): Boolean = runCatching { process.alive() }.getOrDefault(false)
        override fun destroy() {
            runCatching { process.destroy() }
        }
    }
}
