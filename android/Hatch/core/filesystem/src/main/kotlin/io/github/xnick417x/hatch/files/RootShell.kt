package io.github.xnick417x.hatch.files

import java.io.IOException
import java.io.Writer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

// What a command printed and how it ended.
internal data class RootResult(val status: Int, val output: String) {
    val ok: Boolean get() = status == 0
}

// The shell Shizuku lends. Short commands share one; long ones get their own.
internal object RootShell {
    // Starts a process; tests use a plain shell here.
    internal var starter: (List<String>) -> Process = ShizukuAccess::start

    private val lock = Any()
    private var session: Session? = null

    private val tokens = AtomicLong(1)

    // A unique object marking the end of the shell's output.
    private val EOF = String(charArrayOf('\u0000'))

    private class Session(val process: Process) {
        val lines = LinkedBlockingQueue<String>()
        val writer: Writer = process.outputStream.bufferedWriter()

        init {
            thread(isDaemon = true, name = "hatch-shizuku-shell") {
                runCatching { process.inputStream.bufferedReader().forEachLine { lines.put(it) } }
                lines.put(EOF)
            }
        }

        fun close() {
            runCatching { writer.close() }
            process.destroy()
        }
    }

    // Runs [script] in the shared shell. Throws when Shizuku stopped or timed out.
    fun call(script: String, timeoutMs: Long = 60_000): RootResult = synchronized(lock) {
        // A shell from before Shizuku restarted is dead.
        val s = session?.takeIf { it.process.isAlive } ?: open()
        try {
            send(s, script, timeoutMs)
        } catch (e: IOException) {
            s.close()
            session = null
            throw e
        }
    }

    // Closes the shared shell, for when Shizuku is turned off.
    fun stop() = synchronized(lock) {
        session?.close()
        session = null
    }

    private fun open(): Session {
        session?.close()
        session = null
        return Session(starter(listOf("sh"))).also { session = it }
    }

    private fun send(s: Session, script: String, timeoutMs: Long): RootResult {
        val token = "__hatch_end_${tokens.getAndIncrement()}_${System.nanoTime()}__"
        // A subshell, so "exit" can't end the shared shell or eat its input.
        s.writer.write("(\n$script\n) </dev/null 2>&1\nprintf '\\n%s %s\\n' '$token' \"\$?\"\n")
        s.writer.flush()
        val out = ArrayList<String>()
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val left = deadline - System.nanoTime()
            val line = if (left > 0) s.lines.poll(left, TimeUnit.NANOSECONDS) else null
            if (line == null) throw IOException(Words.get(R.string.files_shizuku_stopped))
            if (line === EOF) throw IOException(Words.get(R.string.files_shizuku_stopped))
            if (line.startsWith("$token ")) {
                if (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.size - 1)
                return RootResult(line.substringAfter(' ').trim().toIntOrNull() ?: 1, out.joinToString("\n"))
            }
            out.add(line)
        }
    }

    // Runs one simple command in its own shell; cancelling kills it.
    suspend fun exec(command: String, onWritten: ((Long) -> Unit)? = null, onLine: (String) -> Unit = {}): RootResult {
        // The pid comes first, so a cancel can kill the command itself.
        val process = launch("$command </dev/null & p=\$!; echo \$p; wait \$p")
        runCatching { process.outputStream.close() }
        val errors = StringBuilder()
        val errThread = thread(isDaemon = true, name = "hatch-shizuku-err") {
            runCatching {
                process.errorStream.bufferedReader().forEachLine { if (errors.length < 4000) errors.appendLine(it) }
            }
        }
        val pid = AtomicLong(0)
        val outThread = thread(isDaemon = true, name = "hatch-shizuku-out") {
            runCatching {
                var first = true
                process.inputStream.bufferedReader().forEachLine {
                    if (first) {
                        first = false
                        pid.set(it.trim().toLongOrNull() ?: 0)
                    } else {
                        onLine(it)
                    }
                }
            }
        }
        val ctx = currentCoroutineContext()
        var ticks = 0
        try {
            while (!process.waitFor(150, TimeUnit.MILLISECONDS)) {
                if (onWritten != null && ++ticks % 3 == 0 && pid.get() > 0) {
                    runCatching { call("cat /proc/${pid.get()}/io 2>/dev/null", timeoutMs = 5_000) }.getOrNull()?.let { writtenBytes(it.output) }?.let(onWritten)
                }
                if (!ctx.isActive) {
                    val p = pid.get()
                    if (p > 0) runCatching { call("kill -9 $p 2>/dev/null", timeoutMs = 15_000) }
                    process.destroy()
                    break
                }
            }
            outThread.join(2_000)
            errThread.join(2_000)
        } finally {
            if (process.isAlive) process.destroy()
        }
        ctx.ensureActive()
        val status = if (process.isAlive) 1 else process.exitValue()
        return RootResult(status, errors.toString().trim())
    }

    // Bytes a process has written so far, from its /proc io file.
    internal fun writtenBytes(io: String): Long? =
        io.lineSequence().firstOrNull { it.startsWith("wchar:") }?.substringAfter(':')?.trim()?.toLongOrNull()

    private fun launch(command: String): Process = starter(listOf("sh", "-c", command))

    // Starts [command] in its own shell, for reading a file out byte for byte.
    fun stream(command: String): Process {
        val process = launch(command)
        runCatching { process.outputStream.close() }
        // stderr is drained so a chatty command can't block on a full pipe.
        thread(isDaemon = true, name = "hatch-shizuku-err") {
            runCatching {
                val buf = ByteArray(4096)
                process.errorStream.use { while (it.read(buf) >= 0) Unit }
            }
        }
        return process
    }
}
