package io.github.xnick417x.hatch.files

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NetworkStorageTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun remotePathsNormalizeAndJoin() {
        assertEquals("/", RemotePaths.normalize(""))
        assertEquals("/", RemotePaths.normalize("///"))
        assertEquals("/a/b", RemotePaths.normalize("/a//b/"))
        assertEquals("/a/c", RemotePaths.normalize("/a/b/../c"))
        assertEquals("/", RemotePaths.normalize("/../../.."))
        assertEquals("/docs/readme.txt", RemotePaths.join("/docs", "readme.txt"))
        assertEquals("/readme.txt", RemotePaths.join("/", "readme.txt"))
        assertNull(RemotePaths.parent("/"))
        assertEquals("/", RemotePaths.parent("/docs"))
        assertEquals("/docs", RemotePaths.parent("/docs/sub"))
        assertEquals(
            listOf("NAS" to "/", "media" to "/media", "movies" to "/media/movies"),
            RemotePaths.crumbs("/media/movies", "NAS"),
        )
    }

    @Test
    fun serverSerializationAndProperties() {
        val srv = NetworkServer(
            id = "srv-1",
            name = "Home NAS",
            protocol = NetworkProtocol.SFTP,
            host = "192.168.1.10",
            port = 2222,
            username = "nick",
            usedBytes = 500L,
            freeBytes = 500L,
            totalBytes = 1000L,
        )
        val encoded = Json.encodeToString(NetworkServer.serializer(), srv)
        val decoded = Json.decodeFromString(NetworkServer.serializer(), encoded)
        assertEquals(srv, decoded)
        assertEquals(2222, decoded.effectivePort)
        assertEquals(0.5f, decoded.usedFraction, 0.001f)
        assertTrue(decoded.hasSpace)
        assertEquals("SFTP · 192.168.1.10:2222", decoded.endpointLabel)
    }

    @Test
    fun localFtpServerJailsPathsStrictly() {
        val root = temp.newFolder("ftp_root")
        val inside = LocalFtpServer.resolveJailedFile(root, "/sub/file.txt")
        assertNotNull(inside)
        assertTrue(inside!!.path.startsWith(root.canonicalPath))
        val escaped = LocalFtpServer.resolveJailedFile(root, "/../../etc/passwd")
        assertNotNull(escaped)
        assertEquals(File(root.canonicalFile, "etc/passwd"), escaped)
        val parsedPort = LocalFtpServer.parsePortArg("192,168,1,5,8,73")
        assertNotNull(parsedPort)
        assertEquals("192.168.1.5", parsedPort!!.hostString)
        assertEquals(2121, parsedPort.port)
        assertNull(LocalFtpServer.parsePortArg("999,1,2,3,4,5"))
    }

    @Test
    fun localFtpServerServesOnlyLanInterfaces() {
        val wifi = InetAddress.getByName("192.168.1.20")
        val hotspot = InetAddress.getByName("10.42.0.1")
        val ethernet = InetAddress.getByName("172.16.5.9")
        val candidates = listOf(
            "rmnet_data0" to InetAddress.getByName("10.1.2.3"),
            "ccmni1" to InetAddress.getByName("192.168.200.2"),
            "v4-rmnet_data0" to InetAddress.getByName("192.0.0.4"),
            "tun0" to InetAddress.getByName("10.8.0.2"),
            "wlan0" to InetAddress.getByName("100.70.1.2"),
            "wlan0" to InetAddress.getByName("8.8.4.4"),
            "wlan0" to InetAddress.getByName("fe80::1"),
            "eth0" to ethernet,
            "swlan0" to hotspot,
            "wlan0" to wifi,
        )
        assertEquals(listOf("10.42.0.1", "192.168.1.20", "172.16.5.9"), LocalFtpServer.pickLanAddresses(candidates))
        assertTrue(LocalFtpServer.pickLanAddresses(candidates.take(4)).isEmpty())
        assertFalse(LocalFtpServer.isLanInterface("rmnet_data0"))
        assertTrue(LocalFtpServer.isLanInterface("ap0"))
    }

    @Test
    fun localFtpServerStopsOnlyAfterTheChosenIdleTime() {
        assertEquals(2, LocalFtpConfig().idleMinutes)
        assertFalse(LocalFtpServer.idleTooLong(2, 119_999))
        assertTrue(LocalFtpServer.idleTooLong(2, 120_000))
        assertFalse(LocalFtpServer.idleTooLong(24 * 60, 23 * 60 * 60_000L))
        assertTrue(LocalFtpServer.idleTooLong(24 * 60, 24 * 60 * 60_000L))
        assertFalse("0 is Never", LocalFtpServer.idleTooLong(0, Long.MAX_VALUE))
    }

    @Test
    fun localFtpServerRefusesToStartWithoutLan() {
        val root = temp.newFolder("ftp_nolan")
        var lastError: String? = null
        val server = LocalFtpServer(
            LocalFtpConfig(port = 2121, rootPath = root.path),
            onStatus = { lastError = it.error },
            lanAddresses = { emptyList() },
        )
        assertTrue(server.start().isFailure)
        assertEquals(LocalFtpServer.NO_NETWORK_MESSAGE, lastError)
    }

    @Test
    fun localFtpServerRoundTripsWithNetworkRepository() = runBlocking {
        val root = temp.newFolder("ftp_live")
        val seed = File(root, "hello.txt").apply { writeText("hatchzip-network") }
        val freePort = ServerSocket(0).use { it.localPort }
        val server = LocalFtpServer(
            LocalFtpConfig(port = freePort, anonymous = true, rootPath = root.path, readOnly = false),
            onStatus = {},
            lanAddresses = { listOf("127.0.0.1") },
        )
        val started = server.start()
        assertTrue("FTP server failed to start: ${started.exceptionOrNull()}", started.isSuccess)
        try {
            val repo = NetworkRepository()
            val profile = NetworkServer(
                id = "local-test",
                name = "Loopback",
                protocol = NetworkProtocol.FTP,
                host = "127.0.0.1",
                port = freePort,
                anonymous = true,
                passiveMode = true,
            )

            val listed = repo.list(profile, "/", showHidden = true).getOrThrow()
            assertEquals(1, listed.size)
            assertEquals("hello.txt", listed[0].name)
            assertEquals(seed.length(), listed[0].size)

            repo.createFolder(profile, "/", "uploads").getOrThrow()
            assertTrue(File(root, "uploads").isDirectory)

            val localUpload = temp.newFile("note.txt").apply { writeText("uploaded-body") }
            repo.uploadLocalPaths(profile, "/uploads", listOf(localUpload.path), move = false).getOrThrow()
            assertEquals("uploaded-body", File(root, "uploads/note.txt").readText())

            // The same names again: both are kept, files and folders alike.
            localUpload.writeText("second")
            val folder = temp.newFolder("game.v1").also { File(it, "a.txt").writeText("one") }
            repeat(2) { repo.uploadLocalPaths(profile, "/uploads", listOf(folder.path), move = false).getOrThrow() }
            repo.uploadLocalPaths(profile, "/uploads", listOf(localUpload.path), move = false).getOrThrow()
            assertEquals("uploaded-body", File(root, "uploads/note.txt").readText())
            assertEquals("second", File(root, "uploads/note (2).txt").readText())
            assertEquals("one", File(root, "uploads/game.v1 (2)/a.txt").readText())

            // A move on the server keeps both too.
            File(root, "note.txt").writeText("moved")
            val moving = repo.list(profile, "/", showHidden = true).getOrThrow().filter { it.name == "note.txt" }
            repo.transferRemoteItems(profile, moving, profile, "/uploads", move = true, cacheDir = temp.newFolder("stage")).getOrThrow()
            assertEquals("uploaded-body", File(root, "uploads/note.txt").readText())
            assertEquals("moved", File(root, "uploads/note (3).txt").readText())

            // Saving an edited file still replaces it.
            repo.uploadLocalFileOverwrite(profile, "/uploads/note.txt", localUpload).getOrThrow()
            assertEquals("second", File(root, "uploads/note.txt").readText())

            val downloadDir = temp.newFolder("downloads")
            repo.downloadToLocal(profile, listOf(listed[0]), downloadDir.path, move = false).getOrThrow()
            assertEquals("hatchzip-network", File(downloadDir, "hello.txt").readText())

            repo.rename(profile, "/hello.txt", "renamed.txt").getOrThrow()
            assertTrue(File(root, "renamed.txt").isFile)
            assertFalse(seed.exists())

            val updated = repo.list(profile, "/", showHidden = true).getOrThrow()
            val renamedItem = updated.first { it.name == "renamed.txt" }
            repo.delete(profile, listOf(renamedItem)).getOrThrow()
            assertFalse(File(root, "renamed.txt").exists())
        } finally {
            server.stop()
        }
    }

    @Test
    fun `each start has its own QR login and the last one stops working`() = runBlocking {
        val root = temp.newFolder("ftp_qr")
        java.io.File(root, "hello.txt").writeText("hi")
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val config = LocalFtpConfig(port = port, anonymous = false, username = "my phone", password = "saved-secret", rootPath = root.path)
        fun start(): Pair<LocalFtpServer, String> {
            val server = LocalFtpServer(config, lanAddresses = { listOf("127.0.0.1") }) {}
            return server to server.start().getOrThrow().scanUrl!!
        }
        fun loginOf(link: String) = serverFromLink(link)!!
        val (first, firstUri) = start()
        try {
            assertFalse(firstUri.contains("saved-secret"))
            assertEquals(listOf("hello.txt"), NetworkRepository().list(loginOf(firstUri), "/", true).getOrThrow().map { it.name })
            assertTrue(NetworkRepository().list(loginOf(firstUri).copy(password = "saved-secret"), "/", true).isSuccess)
        } finally {
            first.stop()
        }
        val (second, secondUri) = start()
        try {
            assertFalse(firstUri == secondUri)
            assertTrue(NetworkRepository().list(loginOf(firstUri), "/", true).isFailure)
        } finally {
            second.stop()
        }
    }

    @Test
    fun `the server starts again on its port right after Stop`() {
        val root = temp.newFolder("ftp_again")
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val config = LocalFtpConfig(port = port, anonymous = true, rootPath = root.path)
        // A busy machine, where the waiting thread is slow to let go.
        val busy = java.util.concurrent.atomic.AtomicBoolean(true)
        repeat(Runtime.getRuntime().availableProcessors() * 2) { kotlin.concurrent.thread(isDaemon = true) { while (busy.get()) Unit } }
        val failed = try {
            (1..200).count {
                val server = LocalFtpServer(config, lanAddresses = { listOf("127.0.0.1") }) {}
                val started = server.start()
                // Long enough for it to wait for a client.
                Thread.sleep(3)
                server.stop()
                started.isFailure
            }
        } finally {
            busy.set(false)
        }
        assertEquals(0, failed)
    }

    @Test
    fun `a scanned QR link opens the server without saving it`() = runBlocking {
        val root = temp.newFolder("ftp_link")
        java.io.File(root, "hello.txt").writeText("hi")
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val config = LocalFtpConfig(port = port, anonymous = false, username = "my+phone é", password = "saved-secret", rootPath = root.path)
        val server = LocalFtpServer(config, lanAddresses = { listOf("127.0.0.1") }) {}
        try {
            val link = server.start().getOrThrow().scanUrl!!
            val network = NetworkRepository()
            val opened = network.openLink(link)!!
            assertEquals("my+phone é", opened.username)
            assertEquals(listOf("hello.txt"), network.list(opened, "/", true).getOrThrow().map { it.name })
            assertEquals(opened, network.findServer(opened.id))
            assertEquals("the same code again is the same server", opened.id, network.openLink(link)!!.id)
            assertTrue(network.isLinked(opened.id))
            assertTrue(network.servers().isEmpty())
        } finally {
            server.stop()
        }
    }

    @Test
    fun `ftp links are read strictly`() {
        val open = serverFromLink("ftp://192.168.1.5:2121/")!!
        assertTrue(open.anonymous)
        assertEquals(2121, open.port)
        assertEquals("", open.initialPath)
        assertEquals(21, serverFromLink("FTP://host/Music/a%20b")!!.port)
        assertEquals("/Music/a b", serverFromLink("FTP://host/Music/a%20b")!!.initialPath)
        val scanned = serverFromLink("$SCAN_PAGE#h=192.168.1.5&p=2121&u=my%20phone&k=Ab%2612")!!
        assertEquals(listOf("192.168.1.5", 2121, "my phone", "Ab&12", false), scanned.run { listOf(host, port, username, password, anonymous) })
        assertTrue(serverFromLink("$SCAN_PAGE#h=192.168.1.5&p=2121")!!.anonymous)
        listOf("", "#", "#h=1.2.3.4", "#h=&p=21", "#h=a@b&p=21", "#h=a/b&p=21", "#h=a&p=0", "#h=a&p=21&u=x%0D%0ADELE&k=y").forEach {
            assertEquals(it, null, serverFromLink(SCAN_PAGE + it))
        }
        listOf("https://hatchapp.pages.dev/other#h=a&p=21", "https://example.com/scan#h=a&p=21", "http://host/", "ftp:///x", "ftp://", "nonsense", "ftp://a%0D%0ADELE%20x:p@host/", "ftp://a:p%0A@host/", "ftp://host/a%0D%0Ab").forEach {
            assertEquals(it, null, serverFromLink(it))
        }
    }
}
