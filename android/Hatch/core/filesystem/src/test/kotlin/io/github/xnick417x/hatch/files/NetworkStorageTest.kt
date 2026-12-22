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
}
