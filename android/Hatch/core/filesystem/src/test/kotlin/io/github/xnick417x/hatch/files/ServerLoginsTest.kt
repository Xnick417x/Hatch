package io.github.xnick417x.hatch.files

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// How logins are shared between browsing a server and measuring its folders.
class ServerLoginsTest {
    private val ftp = SlowFtpServer()
    private val network = NetworkRepository()
    private val server = NetworkServer(protocol = NetworkProtocol.FTP, host = "127.0.0.1", port = ftp.port, username = "me", password = "x")

    @After
    fun tearDown() = ftp.close()

    private fun list(path: String): List<RemoteFileItem> = runBlocking { network.list(server, path, true).getOrThrow() }

    private fun timed(what: String, block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return ((System.nanoTime() - start) / 1_000_000).also { println("TIMING $what: $it ms") }
    }

    @Test
    fun `opening a folder while sizes are measured needs no new sign-in`() = runBlocking {
        val dirs = list("/")
        val sizes = launch(Dispatchers.IO) { network.measureChildFolders(server, dirs, true) { _, _ -> } }
        delay(1_000)
        sizes.cancel()
        val before = ftp.logins.get()
        val ms = timed("next folder while measuring") { list("/d5") }
        assertEquals(before, ftp.logins.get())
        assertTrue("took $ms ms", ms < SlowFtpServer.LOGIN_MS)
        sizes.join()
    }

    @Test
    fun `sizes are still measured when the server allows one login`() = runBlocking {
        ftp.maxClients = 1
        val dirs = list("/").take(2)
        network.measureChildFolders(server, dirs, true) { _, _ -> }
        assertEquals(3, network.cachedFolderSummary(server.id, "/d0")?.childCount)
    }

    @Test
    fun `logins that went silent do not hold up the next folder`() = runBlocking {
        val dirs = list("/").take(1)
        // Leaves two idle logins.
        network.measureChildFolders(server, dirs, true) { _, _ -> }
        ftp.silenceOpenLogins()
        val ms = timed("folder after the connection went silent") { list("/d5") }
        assertTrue("took $ms ms", ms < 4_000)
    }

    @Test
    fun `a size cut short is not remembered`() = runBlocking {
        val dirs = list("/").take(1)
        val sizes = launch(Dispatchers.IO) { network.measureChildFolders(server, dirs, true) { _, _ -> } }
        // Stops inside the first folder, after its own listing.
        while (ftp.listed.none { it == "/d0/s0" }) delay(5)
        sizes.cancelAndJoin()
        assertNull(network.cachedFolderSummary(server.id, "/d0"))
        network.measureChildFolders(server, dirs, true) { _, _ -> }
        assertNotNull(network.cachedFolderSummary(server.id, "/d0"))
        assertEquals(3_000L, network.cachedFolderSummary(server.id, "/d0")?.bytes)
    }
}

// A tiny FTP server: slow to sign in, and able to go silent.
private class SlowFtpServer : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val clients = CopyOnWriteArrayList<Client>()
    val port: Int = socket.localPort
    val logins = AtomicInteger()
    val listed = CopyOnWriteArrayList<String>()
    @Volatile var maxClients = 10

    init {
        thread(isDaemon = true) {
            runCatching { while (true) Client(socket.accept()).also { clients += it }.start() }
        }
    }

    fun silenceOpenLogins() = clients.forEach { it.silent = true }

    override fun close() {
        socket.close()
        clients.forEach { runCatching { it.link.close() } }
    }

    private inner class Client(val link: Socket) {
        @Volatile var silent = false

        fun start() = thread(isDaemon = true) {
            runCatching { serve() }
            clients -= this
            runCatching { link.close() }
        }

        private fun serve() {
            val reader = link.getInputStream().bufferedReader()
            var data: ServerSocket? = null
            fun say(line: String) {
                link.getOutputStream().apply { write("$line\r\n".toByteArray()); flush() }
            }
            if (clients.size > maxClients) return say("421 Too many logins")
            say("220 ready")
            while (true) {
                val line = reader.readLine() ?: return
                if (silent) continue
                val arg = line.substringAfter(' ', "")
                when (line.substringBefore(' ').uppercase()) {
                    "USER" -> say("331 password")
                    "PASS" -> {
                        Thread.sleep(LOGIN_MS)
                        logins.incrementAndGet()
                        say("230 in")
                    }
                    "SYST" -> say("215 UNIX Type: L8")
                    "PASV" -> {
                        data = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                        say("227 Entering (127,0,0,1,${data.localPort / 256},${data.localPort % 256})")
                    }
                    "LIST" -> {
                        listed += arg
                        say("150 list")
                        Thread.sleep(LIST_MS)
                        data!!.accept().use { it.getOutputStream().write(entries(arg).toByteArray()) }
                        data.close()
                        say("226 done")
                    }
                    "QUIT" -> return say("221 bye")
                    "TYPE", "OPTS", "NOOP" -> say("200 ok")
                    else -> say("502 no")
                }
            }
        }
    }

    // "/" has d0..d29, each with s0..s2, each with one 1000-byte file.
    private fun entries(path: String): String = when (path.count { it == '/' } + if (path == "/") -1 else 0) {
        0 -> (0 until 30).joinToString("") { "drwxr-xr-x 1 me me 0 Jan 01 2024 d$it\r\n" }
        1 -> (0 until 3).joinToString("") { "drwxr-xr-x 1 me me 0 Jan 01 2024 s$it\r\n" }
        else -> "-rw-r--r-- 1 me me 1000 Jan 01 2024 file.txt\r\n"
    }

    companion object {
        const val LOGIN_MS = 700L
        private const val LIST_MS = 60L
    }
}
