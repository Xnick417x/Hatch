package io.github.xnick417x.hatch.files

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import java.util.Vector
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient

// Supported remote file transfer protocols.
@Serializable
enum class NetworkProtocol(val defaultPort: Int, val label: String) {
    FTP(21, "FTP"),
    FTPS(21, "FTPS (TLS)"),
    SFTP(22, "SFTP (SSH)"),
}

// SFTP key isn't the trusted one; nothing was sent.
class UntrustedHostKeyException(
    val fingerprint: String,
    val keyType: String,
    val changed: Boolean,
    // The address that answered, the key trusted before, and the certificate.
    val address: String = "",
    val previous: String = "",
    val certificate: CertificateFacts? = null,
) : java.io.IOException(Words.get(if (changed) R.string.files_net_key_changed else R.string.files_net_key_new))

// Accepts only the saved host key and records what was offered.
internal class TrustedHostKeyRepository(private val trusted: String) : HostKeyRepository {
    @Volatile var offeredFingerprint: String? = null
    @Volatile var offeredType: String? = null

    override fun check(host: String?, key: ByteArray?): Int {
        if (key == null) return HostKeyRepository.NOT_INCLUDED
        val fingerprint = sshFingerprint(key)
        offeredFingerprint = fingerprint
        offeredType = runCatching { HostKey(host ?: "", key).type }.getOrNull()
        return when {
            trusted.isEmpty() -> HostKeyRepository.NOT_INCLUDED
            trusted == fingerprint -> HostKeyRepository.OK
            else -> HostKeyRepository.CHANGED
        }
    }

    override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
    override fun remove(host: String?, type: String?) = Unit
    override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
    override fun getKnownHostsRepositoryID(): String = "hatch-trusted"
    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()

    companion object {
        // OpenSSH's format: "SHA256:" and the unpadded Base64 of the key's SHA-256.
        fun sshFingerprint(key: ByteArray): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(key)
            return "SHA256:" + java.util.Base64.getEncoder().withoutPadding().encodeToString(digest)
        }
    }
}

// Who an FTPS certificate names, who signed it, and when it ends.
class CertificateFacts(val subject: String, val issuer: String, val validUntil: Long)

// FTPS: accepts only the trusted certificate, like the SFTP check.
internal class PinnedCertificateTrustManager(private val trusted: String) : javax.net.ssl.X509TrustManager {
    @Volatile var offeredFingerprint: String? = null
    @Volatile var offeredFacts: CertificateFacts? = null

    override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw java.security.cert.CertificateException(Words.get(R.string.files_net_no_cert))
        val fingerprint = TrustedHostKeyRepository.sshFingerprint(leaf.encoded)
        offeredFingerprint = fingerprint
        offeredFacts = CertificateFacts(leaf.subjectX500Principal.name, leaf.issuerX500Principal.name, leaf.notAfter.time)
        if (trusted.isEmpty() || trusted != fingerprint) throw java.security.cert.CertificateException(Words.get(R.string.files_net_untrusted_cert))
    }

    override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) =
        throw java.security.cert.CertificateException("Not used for servers.")

    override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
}

// Saved FTP, FTPS, or SFTP server connection profile.
@Serializable
data class NetworkServer(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val protocol: NetworkProtocol = NetworkProtocol.SFTP,
    val host: String = "",
    val port: Int = protocol.defaultPort,
    val username: String = "",
    val password: String = "",
    val anonymous: Boolean = false,
    val privateKeyPath: String = "",
    val initialPath: String = "",
    val passiveMode: Boolean = true,
    val implicitTls: Boolean = false,
    val usedBytes: Long = -1L,
    val freeBytes: Long = -1L,
    val totalBytes: Long = -1L,
    // Trusted SFTP host key; empty until the first confirmed connect.
    val hostKey: String = "",
    // Optional home address, used whenever it answers.
    val homeHost: String = "",
    // Set when the saved password can't be decrypted; never saved.
    @Transient val passwordUnreadable: Boolean = false,
) {
    val effectivePort: Int
        get() = if (port in 1..65535) port else protocol.defaultPort

    val displayName: String
        get() = name.trim().ifEmpty { host.trim() }

    val endpointLabel: String
        get() = "${protocol.name} · ${host.trim()}:$effectivePort"

    val hasSpace: Boolean
        get() = totalBytes > 0L && freeBytes >= 0L

    val usedFraction: Float
        get() = if (totalBytes > 0L && usedBytes >= 0L) (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

// Cameras only open web links, and some refuse one with an @ in it.
internal const val SCAN_PAGE = "https://hatchapp.pages.dev/scan"

// What follows the # stays on the phone; browsers never send it.
private fun ftpLinkOf(scanned: String): String? {
    val fields = scanned.substringAfter('#', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
    val host = fields["h"]?.takeIf { h -> h.isNotEmpty() && h.all { it.isLetterOrDigit() || it in ".-:[]" } } ?: return null
    val port = fields["p"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    val login = fields["u"]?.takeIf { it.isNotEmpty() }?.let { "$it:${fields["k"].orEmpty()}@" }.orEmpty()
    return "ftp://$login$host:$port/"
}

// Reads a scanned code or ftp://user:password@host:port/folder; without a user it is anonymous.
internal fun serverFromLink(text: String): NetworkServer? {
    val link = if (text.trim().substringBefore('#').removeSuffix("/") == SCAN_PAGE) ftpLinkOf(text.trim()) ?: return null else text
    val uri = runCatching { java.net.URI(link.trim()) }.getOrNull() ?: return null
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
    if (!uri.scheme.equals("ftp", ignoreCase = true)) return null
    // A plus sign is itself here, not a space.
    fun decoded(s: String) = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrNull()
    val login = uri.rawUserInfo.orEmpty()
    val user = decoded(login.substringBefore(':')) ?: return null
    val password = decoded(login.substringAfter(':', "")) ?: return null
    // A line break here could add FTP commands of the link's own.
    if ((user + password + uri.path.orEmpty()).any { it.isISOControl() }) return null
    return NetworkServer(
        protocol = NetworkProtocol.FTP,
        host = host.removeSurrounding("[", "]"),
        port = uri.port.takeIf { it in 1..65535 } ?: NetworkProtocol.FTP.defaultPort,
        username = user,
        password = password,
        anonymous = user.isEmpty(),
        initialPath = uri.path.orEmpty().takeIf { it != "/" }.orEmpty(),
    )
}

// Single remote file or directory returned by FTP, FTPS, or SFTP.
data class RemoteFileItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val permissions: String = "",
    val isSymlink: Boolean = false,
    val kind: FileKind = FileKind.of(name, isDirectory),
)

// Remote server filesystem usage reported via SFTP statVFS or FTP AVBL.
data class RemoteSpace(
    val usedBytes: Long,
    val freeBytes: Long,
    val totalBytes: Long,
)

data class RemoteFolderSummary(
    val childCount: Int,
    val bytes: Long,
    val files: Long,
    val folders: Long,
)

// Idle server logins kept for a minute, at most two per server.
internal class IdleLogins<L : Any>(private val name: String, private val alive: (L) -> Boolean, private val closer: (L) -> Unit) {
    private class Idle<L>(val link: L, val since: Long, val network: String)

    private val idle = HashMap<String, ArrayDeque<Idle<L>>>()
    private var sweeper: java.util.Timer? = null

    // Checked outside the lock, since a check may ask the server.
    fun take(key: String): L? {
        while (true) {
            val next = pop(key) ?: return null
            val fresh = System.currentTimeMillis() - next.since < IDLE_MS && next.network == ServerAddresses.networkKey()
            if (fresh && runCatching { alive(next.link) }.getOrDefault(false)) return next.link
            close(next.link)
            // One dead login means the rest are too, so they aren't each waited for.
            if (fresh) generateSequence { pop(key) }.forEach { close(it.link) }
        }
    }

    // For background work: opens its own login while only one is idle.
    fun takeSpare(key: String, open: () -> L): L {
        if (synchronized(this) { (idle[key]?.size ?: 0) > 1 }) take(key)?.let { return it }
        // Some servers allow one login only, so the idle one is the fallback.
        return runCatching(open).getOrElse { take(key) ?: throw it }
    }

    @Synchronized
    private fun pop(key: String): Idle<L>? = idle[key]?.removeLastOrNull()

    fun give(key: String, link: L) {
        if (!keep(key, link, ServerAddresses.networkKey())) close(link)
    }

    @Synchronized
    private fun keep(key: String, link: L, network: String): Boolean {
        val links = idle.getOrPut(key) { ArrayDeque() }
        if (links.size >= PER_SERVER) return false
        links.addLast(Idle(link, System.currentTimeMillis(), network))
        if (sweeper == null) {
            sweeper = java.util.Timer(name, true).apply {
                schedule(object : java.util.TimerTask() { override fun run() = sweep() }, IDLE_MS / 2, IDLE_MS / 2)
            }
        }
        return true
    }

    // On its own thread: a dead server never answers the logout.
    fun close(link: L) {
        kotlin.concurrent.thread(isDaemon = true, name = "$name-close") { runCatching { closer(link) } }
    }

    private fun sweep() {
        expired().forEach(::close)
    }

    // Takes old logins out under the lock; they are closed after.
    @Synchronized
    private fun expired(): List<L> {
        val now = System.currentTimeMillis()
        val old = mutableListOf<L>()
        idle.values.forEach { links -> links.removeAll { (now - it.since >= IDLE_MS).also { gone -> if (gone) old += it.link } } }
        idle.values.removeAll { it.isEmpty() }
        if (idle.isEmpty()) {
            sweeper?.cancel()
            sweeper = null
        }
        return old
    }

    companion object {
        private const val IDLE_MS = 60_000L
        private const val PER_SERVER = 2

        // Any change to address, login or trusted key makes a new login.
        fun keyOf(s: NetworkServer): String = listOf(
            s.id, s.protocol, s.host.trim(), s.homeHost.trim(), s.effectivePort, s.username, s.password, s.privateKeyPath, s.hostKey,
            s.anonymous, s.passiveMode, s.implicitTls,
        ).joinToString("\u0000")
    }
}

internal class SftpLink(val session: com.jcraft.jsch.Session, val channel: ChannelSftp)

internal val sftpLogins = IdleLogins<SftpLink>(
    "sftp-idle",
    alive = { it.session.isConnected && it.channel.isConnected },
    closer = {
        runCatching { it.channel.disconnect() }
        runCatching { it.session.disconnect() }
    },
)

// How long an idle FTP login may take to answer before a new one is made.
private const val ALIVE_CHECK_MS = 2_000

// An FTP server may drop an idle login, so a NOOP checks it first.
internal val ftpLogins = IdleLogins<FTPClient>(
    "ftp-idle",
    alive = {
        val normal = it.soTimeout
        it.soTimeout = ALIVE_CHECK_MS
        it.isConnected && it.sendNoOp().also { _ -> it.soTimeout = normal }
    },
    closer = {
        runCatching { if (it.isConnected) it.logout() }
        runCatching { if (it.isConnected) it.disconnect() }
    },
)

// Pure POSIX remote path helpers for FTP and SFTP navigation.
object RemotePaths {
    fun normalize(path: String): String {
        val raw = path.trim().replace('\\', '/')
        if (raw.isEmpty() || raw == "/") return "/"
        val parts = raw.split('/').filter { it.isNotEmpty() && it != "." }
        val resolved = ArrayDeque<String>()
        for (p in parts) {
            if (p == "..") {
                if (resolved.isNotEmpty()) resolved.removeLast()
            } else {
                resolved.addLast(p)
            }
        }
        return if (resolved.isEmpty()) "/" else "/" + resolved.joinToString("/")
    }

    fun join(dir: String, name: String): String {
        val cleanName = name.trim().trim('/')
        val base = normalize(dir)
        if (cleanName.isEmpty()) return base
        return if (base == "/") "/$cleanName" else "$base/$cleanName"
    }

    fun parent(path: String): String? {
        val norm = normalize(path)
        if (norm == "/") return null
        val slash = norm.lastIndexOf('/')
        return if (slash <= 0) "/" else norm.substring(0, slash)
    }

    fun nameOf(path: String): String {
        val norm = normalize(path)
        return if (norm == "/") "/" else norm.substringAfterLast('/')
    }

    fun crumbs(path: String, rootLabel: String): List<Pair<String, String>> {
        val norm = normalize(path)
        if (norm == "/") return listOf(rootLabel to "/")
        val parts = norm.removePrefix("/").split('/').filter { it.isNotEmpty() }
        return listOf(rootLabel to "/") + parts.mapIndexed { idx, segment ->
            segment to "/" + parts.take(idx + 1).joinToString("/")
        }
    }
}

// Picks home or normal address; holds per network, ten minutes max.
internal object ServerAddresses {
    private data class Choice(val home: Boolean, val network: String, val atMs: Long)

    private val choices = ConcurrentHashMap<String, Choice>()
    private const val PROBE_MS = 800
    private const val KEEP_MS = 10 * 60_000L

    fun hostFor(server: NetworkServer): String {
        val main = server.host.trim()
        val home = server.homeHost.trim()
        if (home.isEmpty() || home.equals(main, ignoreCase = true)) return main
        val network = networkKey()
        val now = System.currentTimeMillis()
        val known = choices[server.id]?.takeIf { it.network == network && now - it.atMs < KEEP_MS }
        val useHome = known?.home ?: answers(home, server).also { choices[server.id] = Choice(it, network, now) }
        return if (useHome) home else main
    }

    // Home address failed after all; use the normal one for now.
    fun homeFailed(server: NetworkServer) {
        choices[server.id] = Choice(false, networkKey(), System.currentTimeMillis())
    }

    // Quick check that host accepts and greets like its protocol.
    private fun answers(host: String, server: NetworkServer): Boolean = runCatching {
        java.net.Socket().use { socket ->
            socket.connect(java.net.InetSocketAddress(host, server.effectivePort), PROBE_MS)
            if (server.protocol == NetworkProtocol.FTPS && server.implicitTls) return@runCatching true
            socket.soTimeout = PROBE_MS
            val greeting = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine().orEmpty()
            when (server.protocol) {
                NetworkProtocol.SFTP -> greeting.startsWith("SSH-")
                NetworkProtocol.FTP, NetworkProtocol.FTPS -> greeting.startsWith("220")
            }
        }
    }.getOrDefault(false)

    // Changes whenever the phone joins another network.
    fun networkKey(): String = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { ni -> ni.inetAddresses.toList().mapNotNull { it.hostAddress } }
            .sorted()
            .joinToString(",")
    }.getOrDefault("")
}

// FTP, FTPS and SFTP operations off the main thread.
class NetworkRepository {
    private val folderSummaryCache = ConcurrentHashMap<String, RemoteFolderSummary>()

    @Volatile
    var serversProvider: () -> List<NetworkServer> = { emptyList() }

    fun servers(): List<NetworkServer> = serversProvider()

    // Servers opened from a link, such as a scanned QR code; never saved.
    private val linked = ConcurrentHashMap<String, NetworkServer>()

    fun findServer(id: String): NetworkServer? = serversProvider().firstOrNull { it.id == id } ?: linked[id]

    fun isLinked(id: String): Boolean = linked.containsKey(id)

    // The server a scanned or ftp:// link points to; null when the link can't be used.
    fun openLink(link: String): NetworkServer? {
        val server = serverFromLink(link) ?: return null
        return linked.values.firstOrNull { it.copy(id = server.id) == server } ?: server.also { linked[it.id] = it }
    }

    fun cachedFolderSummary(serverId: String, path: String): RemoteFolderSummary? =
        folderSummaryCache["$serverId::${RemotePaths.normalize(path)}"]

    fun invalidateFolderSummaries(serverId: String? = null) {
        if (serverId == null) {
            folderSummaryCache.clear()
            return
        }
        val prefix = "$serverId::"
        folderSummaryCache.keys.removeIf { it.startsWith(prefix) }
    }

    suspend fun measureFolderStats(server: NetworkServer, dirPath: String): Result<FolderStats> =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = RemotePaths.normalize(dirPath)
                val ctx = currentCoroutineContext()
                val summary = when (server.protocol) {
                    NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                        walkRemoteFolder(
                            startPath = target,
                            showHiddenForChildCount = true,
                            maxDepth = MAX_REMOTE_STATS_DEPTH,
                            maxNodes = MAX_REMOTE_STATS_NODES,
                            deadlineNs = System.nanoTime() + MAX_REMOTE_STATS_NS,
                            isActive = { ctx.isActive },
                            listDir = { path -> listSftp(sftp, path, showHidden = true) },
                        )
                    }
                    NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                        walkRemoteFolder(
                            startPath = target,
                            showHiddenForChildCount = true,
                            maxDepth = MAX_REMOTE_STATS_DEPTH,
                            maxNodes = MAX_REMOTE_STATS_NODES,
                            deadlineNs = System.nanoTime() + MAX_REMOTE_STATS_NS,
                            isActive = { ctx.isActive },
                            listDir = { path -> listFtp(ftp, path, showHidden = true) },
                        )
                    }
                }
                if (ctx.isActive) folderSummaryCache["${server.id}::$target"] = summary
                FolderStats(files = summary.files, folders = summary.folders, bytes = summary.bytes, done = true)
            }
        }

    suspend fun measureChildFolders(
        server: NetworkServer,
        dirs: List<RemoteFileItem>,
        showHidden: Boolean,
        onUpdate: (String, RemoteFolderSummary) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val pending = dirs.filter { it.isDirectory && !it.isSymlink && cachedFolderSummary(server.id, it.path) == null }
            .take(MAX_REMOTE_ROW_FOLDERS)
        if (pending.isEmpty()) return@withContext
        val ctx = currentCoroutineContext()
        val sessionDeadline = System.nanoTime() + MAX_REMOTE_SESSION_NS
        runCatching {
            when (server.protocol) {
                NetworkProtocol.SFTP -> withSftp(server, spare = true) { sftp ->
                    for (dir in pending) {
                        // Not an exception, which would close a working login.
                        if (!ctx.isActive) break
                        if (System.nanoTime() >= sessionDeadline) break
                        val norm = RemotePaths.normalize(dir.path)
                        val dirDeadline = minOf(sessionDeadline, System.nanoTime() + MAX_REMOTE_ROW_DIR_NS)
                        val summary = walkRemoteFolder(
                            startPath = norm,
                            showHiddenForChildCount = showHidden,
                            maxDepth = MAX_REMOTE_ROW_DEPTH,
                            maxNodes = MAX_REMOTE_ROW_NODES,
                            deadlineNs = dirDeadline,
                            isActive = { ctx.isActive },
                            listDir = { path -> listSftp(sftp, path, showHidden = true) },
                        )
                        // Cut short by leaving the folder: too small to keep.
                        if (!ctx.isActive) break
                        folderSummaryCache["${server.id}::$norm"] = summary
                        onUpdate(dir.path, summary)
                    }
                }
                NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server, spare = true) { ftp ->
                    for (dir in pending) {
                        // Not an exception, which would close a working login.
                        if (!ctx.isActive) break
                        if (System.nanoTime() >= sessionDeadline) break
                        val norm = RemotePaths.normalize(dir.path)
                        val dirDeadline = minOf(sessionDeadline, System.nanoTime() + MAX_REMOTE_ROW_DIR_NS)
                        val summary = walkRemoteFolder(
                            startPath = norm,
                            showHiddenForChildCount = showHidden,
                            maxDepth = MAX_REMOTE_ROW_DEPTH,
                            maxNodes = MAX_REMOTE_ROW_NODES,
                            deadlineNs = dirDeadline,
                            isActive = { ctx.isActive },
                            listDir = { path -> listFtp(ftp, path, showHidden = true) },
                        )
                        // Cut short by leaving the folder: too small to keep.
                        if (!ctx.isActive) break
                        folderSummaryCache["${server.id}::$norm"] = summary
                        onUpdate(dir.path, summary)
                    }
                }
            }
        }
    }

    private fun walkRemoteFolder(
        startPath: String,
        showHiddenForChildCount: Boolean,
        maxDepth: Int,
        maxNodes: Int,
        deadlineNs: Long,
        isActive: () -> Boolean,
        listDir: (String) -> List<RemoteFileItem>,
    ): RemoteFolderSummary {
        val queue = ArrayDeque<Pair<String, Int>>()
        val seen = HashSet<String>()
        queue.add(startPath to 0)
        seen.add(startPath)
        var directChildren = 0
        var files = 0L
        var folders = 0L
        var bytes = 0L
        var nodes = 0
        while (queue.isNotEmpty() && nodes < maxNodes && System.nanoTime() < deadlineNs && isActive()) {
            val (dirPath, depth) = queue.removeFirst()
            val entries = runCatching { listDir(dirPath) }.getOrDefault(emptyList())
            for (entry in entries) {
                if (nodes >= maxNodes || System.nanoTime() >= deadlineNs || !isActive()) break
                nodes++
                if (depth == 0 && (showHiddenForChildCount || !entry.name.startsWith("."))) {
                    directChildren++
                }
                if (entry.isDirectory) {
                    folders++
                    val childPath = RemotePaths.normalize(entry.path)
                    if (!entry.isSymlink && depth < maxDepth && seen.add(childPath)) {
                        queue.add(childPath to (depth + 1))
                    }
                } else {
                    files++
                    if (entry.size > 0L) bytes += entry.size
                }
            }
        }
        return RemoteFolderSummary(
            childCount = directChildren,
            bytes = bytes,
            files = files,
            folders = folders,
        )
    }

    suspend fun testConnection(server: NetworkServer): Result<RemoteSpace?> = withContext(Dispatchers.IO) {
        runCatching {
            when (server.protocol) {
                NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                    val target = resolveSftpDir(sftp, server.initialPath)
                    sftp.ls(target)
                    readSftpSpace(sftp, target)
                }
                NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                    val target = resolveFtpDir(ftp, server.initialPath)
                    readFtpSpace(ftp, target)
                }
            }
        }
    }

    // Start folder, or the server's home when initialPath is blank.
    suspend fun resolveInitialPath(server: NetworkServer): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            when (server.protocol) {
                NetworkProtocol.SFTP -> withSftp(server) { sftp -> resolveSftpDir(sftp, server.initialPath) }
                NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp -> resolveFtpDir(ftp, server.initialPath) }
            }
        }
    }

    suspend fun probeSpace(server: NetworkServer): Result<RemoteSpace?> = withContext(Dispatchers.IO) {
        runCatching {
            when (server.protocol) {
                NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                    readSftpSpace(sftp, resolveSftpDir(sftp, server.initialPath))
                }
                NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                    readFtpSpace(ftp, resolveFtpDir(ftp, server.initialPath))
                }
            }
        }
    }

    suspend fun list(server: NetworkServer, dir: String, showHidden: Boolean): Result<List<RemoteFileItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = RemotePaths.normalize(dir)
                val raw = when (server.protocol) {
                    NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                        listSftp(sftp, target, showHidden)
                    }
                    NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                        listFtp(ftp, target, showHidden)
                    }
                }
                raw.sortedWith(
                    compareBy<RemoteFileItem> { !it.isDirectory }
                        .thenComparator { a, b -> NaturalOrder.compare(a.name, b.name) },
                )
            }
        }

    suspend fun createFolder(server: NetworkServer, parentDir: String, name: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clean = name.trim()
                require(clean.isNotEmpty() && clean != "." && clean != ".." && clean.none { it == '/' || it == '\r' || it == '\n' || it == '\u0000' }) { Words.get(R.string.files_invalid_folder_name) }
                val target = RemotePaths.join(parentDir, clean)
                when (server.protocol) {
                    NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                        sftp.mkdir(target)
                    }
                    NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                        if (!ftp.makeDirectory(target)) {
                            throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_folder_failed))
                        }
                    }
                }
                invalidateFolderSummaries(server.id)
                target
            }
        }

    suspend fun rename(server: NetworkServer, oldPath: String, newName: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clean = newName.trim()
                require(clean.isNotEmpty() && clean != "." && clean != ".." && clean.none { it == '/' || it == '\r' || it == '\n' || it == '\u0000' }) { Words.get(R.string.files_invalid_name) }
                val normOld = RemotePaths.normalize(oldPath)
                val parent = RemotePaths.parent(normOld) ?: "/"
                val target = RemotePaths.join(parent, clean)
                when (server.protocol) {
                    NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                        sftp.rename(normOld, target)
                    }
                    NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                        if (!ftp.rename(normOld, target)) {
                            throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_rename_item_failed))
                        }
                    }
                }
                invalidateFolderSummaries(server.id)
                target
            }
        }

    suspend fun delete(server: NetworkServer, items: List<RemoteFileItem>): Result<Int> =
        JobNotices.track(R.plurals.files_op_deleting, items.size, server.displayName) {
            runCatching {
                var count = 0
                when (server.protocol) {
                    NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                        for (item in items) {
                            deleteSftpRecursive(sftp, item.path, item.isDirectory && !item.isSymlink)
                            count++
                        }
                    }
                    NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                        for (item in items) {
                            deleteFtpRecursive(ftp, item.path, item.isDirectory && !item.isSymlink)
                            count++
                        }
                    }
                }
                invalidateFolderSummaries(server.id)
                count
            }
        }

    suspend fun downloadToLocal(
        server: NetworkServer,
        items: List<RemoteFileItem>,
        destDir: String,
        move: Boolean,
    ): Result<Int> = JobNotices.track(if (move) R.plurals.files_op_moving else R.plurals.files_op_copying, items.size, destDir) {
        runCatching {
            val destRoot = File(destDir).apply { mkdirs() }
            require(destRoot.isDirectory) { Words.get(R.string.files_net_dest_unavailable) }
            var count = 0
            when (server.protocol) {
                NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                    for (item in items) {
                        val rawOut = File(destRoot, safeRemoteName(item.name))
                        val outFile = if (rawOut.exists()) LocalOperationsRepository.uniqueName(rawOut) else rawOut
                        downloadSftpItem(sftp, item.path, item.isDirectory && !item.isSymlink, outFile)
                        if (move) deleteSftpRecursive(sftp, item.path, item.isDirectory && !item.isSymlink)
                        count++
                    }
                }
                NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                    for (item in items) {
                        val rawOut = File(destRoot, safeRemoteName(item.name))
                        val outFile = if (rawOut.exists()) LocalOperationsRepository.uniqueName(rawOut) else rawOut
                        downloadFtpItem(ftp, item.path, item.isDirectory && !item.isSymlink, outFile)
                        if (move) deleteFtpRecursive(ftp, item.path, item.isDirectory && !item.isSymlink)
                        count++
                    }
                }
            }
            invalidateFolderSummaries(server.id)
            count
        }
    }

    // A name the folder already has becomes "name (2)"; nothing there is replaced.
    suspend fun uploadLocalPaths(
        server: NetworkServer,
        destDir: String,
        localPaths: List<String>,
        move: Boolean,
    ): Result<Int> = JobNotices.track(if (move) R.plurals.files_op_moving else R.plurals.files_op_copying, localPaths.size, "${server.displayName}: $destDir") {
        runCatching {
            val remoteRoot = RemotePaths.normalize(destDir)
            var count = 0
            when (server.protocol) {
                NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                    val taken = takenNames(listSftp(sftp, remoteRoot, showHidden = true))
                    for (srcPath in localPaths) {
                        val src = File(srcPath)
                        if (!src.exists()) continue
                        val target = RemotePaths.join(remoteRoot, freeRemoteName(src.name, src.isDirectory, taken))
                        uploadSftpItem(sftp, src, target)
                        if (move && !src.deleteRecursively()) throw java.io.IOException(Words.get(R.string.files_net_uploaded_kept, src.name))
                        count++
                    }
                }
                NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                    val taken = takenNames(listFtp(ftp, remoteRoot, showHidden = true))
                    for (srcPath in localPaths) {
                        val src = File(srcPath)
                        if (!src.exists()) continue
                        val target = RemotePaths.join(remoteRoot, freeRemoteName(src.name, src.isDirectory, taken))
                        uploadFtpItem(ftp, src, target)
                        if (move && !src.deleteRecursively()) throw java.io.IOException(Words.get(R.string.files_net_uploaded_kept, src.name))
                        count++
                    }
                }
            }
            invalidateFolderSummaries(server.id)
            count
        }
    }

    suspend fun downloadToCache(server: NetworkServer, item: RemoteFileItem, cacheDir: File): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(!item.isDirectory) { Words.get(R.string.files_net_remote_folder) }
                // Kept per server file, so reopening needs no download.
                val root = File(cacheDir, "network_files")
                val key = java.security.MessageDigest.getInstance("SHA-1")
                    .digest("${server.id}|${item.path}|${item.size}|${item.lastModified}".toByteArray())
                    .joinToString("") { "%02x".format(it) }
                val dir = File(root, key).apply { mkdirs() }
                val out = File(dir, safeRemoteName(item.name))
                if (out.isFile && (item.size < 0 || out.length() == item.size)) {
                    out.setLastModified(System.currentTimeMillis())
                    return@runCatching out
                }
                if (out.exists()) out.delete()
                when (server.protocol) {
                    NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                        intoFile(out) { output -> sftp.get(item.path, output) }
                    }
                    NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                        intoFile(out) { output ->
                            if (!ftp.retrieveFile(item.path, output)) {
                                throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_download_failed))
                            }
                        }
                    }
                }
                trimFileCache(root, out)
                out
            }
        }

    // Keeps opened server files under 1 GB, oldest out first.
    private fun trimFileCache(root: File, keep: File) {
        val files = root.walkTopDown().filter { it.isFile }.toMutableList()
        var total = files.sumOf { it.length() }
        if (total <= FILE_CACHE_BYTES) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= FILE_CACHE_BYTES) break
            if (f == keep) continue
            total -= f.length()
            f.delete()
            f.parentFile?.takeIf { it.list().isNullOrEmpty() }?.delete()
        }
    }

    // The start of a remote file, such as its EXIF preview.
    internal fun readHead(server: NetworkServer, path: String, maxBytes: Int): ByteArray = when (server.protocol) {
        NetworkProtocol.SFTP -> withSftp(server) { sftp -> sftp.get(path).use { it.readNBytesCompat(maxBytes) } }
        NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server, reuse = false) { ftp ->
            // Closing early ends the transfer; the session is dropped after.
            val input = ftp.retrieveFileStream(path) ?: throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_download_failed))
            input.use { it.readNBytesCompat(maxBytes) }
        }
    }

    // Written under a temp name, then renamed: a dropped link leaves no half file.
    private inline fun intoFile(out: File, write: (java.io.OutputStream) -> Unit) {
        out.parentFile?.mkdirs()
        val part = File(out.parentFile, ".${UUID.randomUUID()}.hatch-part")
        try {
            BufferedOutputStream(FileOutputStream(part)).use(write)
            if (!part.renameTo(out)) throw java.io.IOException(Words.get(R.string.files_save_failed_named, out.name))
        } finally {
            if (part.exists()) part.delete()
        }
    }

    suspend fun uploadLocalFileOverwrite(server: NetworkServer, remotePath: String, localFile: File): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = RemotePaths.normalize(remotePath)
                // A dropped save leaves the part file, never a cut-off original.
                val part = RemotePaths.join(RemotePaths.parent(target) ?: "/", ".${RemotePaths.nameOf(target)}.hatch-part")
                when (server.protocol) {
                    NetworkProtocol.SFTP -> withSftp(server) { sftp ->
                        try {
                            uploadSftpItem(sftp, localFile, part)
                            val moved = runCatching { sftp.rename(part, target) }.isSuccess
                            if (!moved) {
                                sftp.rm(target)
                                sftp.rename(part, target)
                            }
                        } catch (e: Exception) {
                            runCatching { sftp.rm(part) }
                            throw e
                        }
                    }
                    NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(server) { ftp ->
                        try {
                            uploadFtpItem(ftp, localFile, part)
                            if (!ftp.rename(part, target) && !(ftp.deleteFile(target) && ftp.rename(part, target))) {
                                throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_save_failed_named, localFile.name))
                            }
                        } catch (e: Exception) {
                            runCatching { ftp.deleteFile(part) }
                            throw e
                        }
                    }
                }
                invalidateFolderSummaries(server.id)
            }
        }

    suspend fun transferRemoteItems(
        srcServer: NetworkServer,
        items: List<RemoteFileItem>,
        dstServer: NetworkServer,
        dstDir: String,
        move: Boolean,
        cacheDir: File,
    ): Result<Int> = JobNotices.track(if (move) R.plurals.files_op_moving else R.plurals.files_op_copying, items.size, "${dstServer.displayName}: $dstDir") {
        runCatching {
            val destNorm = RemotePaths.normalize(dstDir)
            if (move && srcServer.id == dstServer.id) {
                var moved = 0
                when (srcServer.protocol) {
                    NetworkProtocol.SFTP -> withSftp(srcServer) { sftp ->
                        val taken = takenNames(listSftp(sftp, destNorm, showHidden = true))
                        for (item in items) {
                            if (RemotePaths.join(destNorm, item.name) == RemotePaths.normalize(item.path)) continue
                            val target = RemotePaths.join(destNorm, freeRemoteName(item.name, item.isDirectory, taken))
                            sftp.rename(item.path, target)
                            moved++
                        }
                    }
                    NetworkProtocol.FTP, NetworkProtocol.FTPS -> withFtp(srcServer) { ftp ->
                        val taken = takenNames(listFtp(ftp, destNorm, showHidden = true))
                        for (item in items) {
                            if (RemotePaths.join(destNorm, item.name) == RemotePaths.normalize(item.path)) continue
                            val target = RemotePaths.join(destNorm, freeRemoteName(item.name, item.isDirectory, taken))
                            if (!ftp.rename(item.path, target)) {
                                throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_move_failed_named, item.name))
                            }
                            moved++
                        }
                    }
                }
                return@runCatching moved
            }
            val stage = File(cacheDir, "net_stage_${java.util.UUID.randomUUID()}").apply { mkdirs() }
            try {
                downloadToLocal(srcServer, items, stage.path, move = false).getOrThrow()
                val staged = stage.listFiles()?.map { it.path }.orEmpty()
                val uploaded = uploadLocalPaths(dstServer, destNorm, staged, move = false).getOrThrow()
                if (move) delete(srcServer, items).getOrThrow()
                uploaded
            } finally {
                stage.deleteRecursively()
            }
        }
    }

    suspend fun exportToAppStorage(
        server: NetworkServer,
        items: List<RemoteFileItem>,
        treeUri: String,
        parentDocId: String,
        move: Boolean,
        appStorage: AndroidAppStorageRepository,
        cacheDir: File,
    ): Result<Int> = JobNotices.track(if (move) R.plurals.files_op_moving else R.plurals.files_op_copying, items.size, null) {
        runCatching {
            val stage = File(cacheDir, "net_to_saf_${java.util.UUID.randomUUID()}").apply { mkdirs() }
            try {
                downloadToLocal(server, items, stage.path, move = false).getOrThrow()
                val staged = stage.listFiles()?.map { it.path }.orEmpty()
                val imported = appStorage.importLocalPaths(treeUri, parentDocId, staged, move = true).getOrThrow()
                if (move) delete(server, items).getOrThrow()
                imported
            } finally {
                stage.deleteRecursively()
            }
        }
    }

    suspend fun importFromAppStorage(
        server: NetworkServer,
        destDir: String,
        treeUri: String,
        items: List<SafItem>,
        move: Boolean,
        appStorage: AndroidAppStorageRepository,
        cacheDir: File,
    ): Result<Int> = JobNotices.track(if (move) R.plurals.files_op_moving else R.plurals.files_op_copying, items.size, "${server.displayName}: $destDir") {
        runCatching {
            val stage = File(cacheDir, "saf_to_net_${java.util.UUID.randomUUID()}").apply { mkdirs() }
            try {
                appStorage.exportItemsToLocal(treeUri, items, stage.path, move = false).getOrThrow()
                val staged = stage.listFiles()?.map { it.path }.orEmpty()
                val uploaded = uploadLocalPaths(server, destDir, staged, move = false).getOrThrow()
                if (move) {
                    val kept = items.count { appStorage.delete(treeUri, it.documentId).isFailure }
                    if (kept > 0) throw java.io.IOException(Words.get(R.string.files_net_uploaded_some_kept, uploaded, kept))
                }
                uploaded
            } finally {
                stage.deleteRecursively()
            }
        }
    }

    // Reuses a recent login like SFTP; [reuse] is false after a transfer cut short.
    private fun <T> withFtp(server: NetworkServer, reuse: Boolean = true, spare: Boolean = false, block: (FTPClient) -> T): T {
        val key = IdleLogins.keyOf(server)
        val client = if (spare) ftpLogins.takeSpare(key) { openFtp(server) } else ftpLogins.take(key) ?: openFtp(server)
        val result = try {
            block(client)
        } catch (e: Throwable) {
            ftpLogins.close(client)
            throw e
        }
        if (reuse) ftpLogins.give(key, client) else ftpLogins.close(client)
        return result
    }

    private fun openFtp(server: NetworkServer): FTPClient {
        val mainHost = server.host.trim()
        require(mainHost.isNotEmpty()) { Words.get(R.string.files_net_host_required) }
        val host = ServerAddresses.hostFor(server)
        val pinned = if (server.protocol == NetworkProtocol.FTPS) PinnedCertificateTrustManager(server.hostKey) else null
        val client: FTPClient = if (pinned != null) {
            FTPSClient(server.implicitTls).apply { trustManager = pinned }
        } else {
            FTPClient()
        }
        client.controlEncoding = "UTF-8"
        client.connectTimeout = CONNECT_TIMEOUT_MS
        client.defaultTimeout = IO_TIMEOUT_MS
        client.bufferSize = 64 * 1024
        client.isRemoteVerificationEnabled = false
        var at = host
        try {
            try {
                try {
                    client.connect(host, server.effectivePort)
                } catch (e: java.io.IOException) {
                    if (host == mainHost || pinned?.offeredFingerprint != null) throw e
                    ServerAddresses.homeFailed(server)
                    at = mainHost
                    client.connect(mainHost, server.effectivePort)
                }
            } catch (e: java.io.IOException) {
                // Unknown or changed certificate: ask before sending the login.
                val offered = pinned?.offeredFingerprint
                if (offered != null && offered != server.hostKey) {
                    throw UntrustedHostKeyException(
                        offered, "TLS certificate", changed = server.hostKey.isNotEmpty(),
                        address = at, previous = server.hostKey, certificate = pinned?.offeredFacts,
                    )
                }
                throw e
            }
            if (!FTPReply.isPositiveCompletion(client.replyCode)) {
                throw java.io.IOException(Words.get(R.string.files_net_refused, client.replyCode))
            }
            client.soTimeout = IO_TIMEOUT_MS
            if (client is FTPSClient) {
                client.execPBSZ(0)
                client.execPROT("P")
            }
            val user = if (server.anonymous) "anonymous" else server.username.ifBlank { "anonymous" }
            val pass = if (server.anonymous) "hatchzip@local" else server.password
            if (!client.login(user, pass)) {
                throw java.io.IOException(Words.get(R.string.files_net_auth_failed, client.replyString?.trim().orEmpty()))
            }
            client.setFileType(FTP.BINARY_FILE_TYPE)
            if (server.passiveMode) client.enterLocalPassiveMode() else client.enterLocalActiveMode()
            runCatching { client.sendCommand("OPTS", "UTF8 ON") }
            return client
        } catch (e: Throwable) {
            runCatching { if (client.isConnected) client.logout() }
            runCatching { if (client.isConnected) client.disconnect() }
            throw e
        }
    }

    // Reuses a recent login to the same server, so each folder doesn't sign in again.
    private fun <T> withSftp(server: NetworkServer, spare: Boolean = false, block: (ChannelSftp) -> T): T {
        val key = IdleLogins.keyOf(server)
        val link = if (spare) sftpLogins.takeSpare(key) { openSftp(server) } else sftpLogins.take(key) ?: openSftp(server)
        val result = try {
            block(link.channel)
        } catch (e: Throwable) {
            sftpLogins.close(link)
            throw e
        }
        sftpLogins.give(key, link)
        return result
    }

    private fun openSftp(server: NetworkServer): SftpLink {
        val mainHost = server.host.trim()
        require(mainHost.isNotEmpty()) { Words.get(R.string.files_net_host_required) }
        val host = ServerAddresses.hostFor(server)
        val jsch = JSch()
        val keyPath = server.privateKeyPath.trim()
        if (keyPath.isNotEmpty()) {
            val keyFile = File(keyPath)
            require(keyFile.isFile && keyFile.canRead()) { Words.get(R.string.files_net_key_unreadable) }
            if (server.password.isNotEmpty()) {
                jsch.addIdentity(keyFile.path, server.password)
            } else {
                jsch.addIdentity(keyFile.path)
            }
        }
        val user = server.username.trim().ifEmpty { "root" }
        val hostKeys = TrustedHostKeyRepository(server.hostKey)
        jsch.hostKeyRepository = hostKeys
        fun newSession(at: String): com.jcraft.jsch.Session = jsch.getSession(user, at, server.effectivePort).apply {
            if (keyPath.isEmpty() && server.password.isNotEmpty()) {
                setPassword(server.password)
                userInfo = PasswordUserInfo(server.password)
            }
            // Key checked before login, so a wrong server never sees passwords.
            setConfig("StrictHostKeyChecking", "yes")
            setConfig("server_host_key", HOST_KEY_TYPES)
            setConfig("PreferredAuthentications", if (keyPath.isNotEmpty()) "publickey" else "password,keyboard-interactive")
            timeout = IO_TIMEOUT_MS
            runCatching { serverAliveInterval = 30_000 }
        }
        var session = newSession(host)
        var channel: ChannelSftp? = null
        try {
            try {
                try {
                    session.connect(CONNECT_TIMEOUT_MS)
                } catch (e: JSchException) {
                    // Home address went quiet before the key: try normal once.
                    if (host == mainHost || hostKeys.offeredFingerprint != null) throw e
                    ServerAddresses.homeFailed(server)
                    session = newSession(mainHost)
                    session.connect(CONNECT_TIMEOUT_MS)
                }
            } catch (e: JSchException) {
                val offered = hostKeys.offeredFingerprint
                if (offered != null && offered != server.hostKey) {
                    throw UntrustedHostKeyException(
                        offered, hostKeys.offeredType.orEmpty(), changed = server.hostKey.isNotEmpty(),
                        address = session.host.orEmpty(), previous = server.hostKey,
                    )
                }
                val msg = e.message.orEmpty()
                if (msg.startsWith("Auth") || msg.contains("authentication failures", ignoreCase = true)) {
                    throw java.io.IOException(Words.get(R.string.files_net_wrong_login), e)
                }
                throw e
            }
            channel = session.openChannel("sftp") as ChannelSftp
            channel.connect(CONNECT_TIMEOUT_MS)
            runCatching { channel.setFilenameEncoding("UTF-8") }
            return SftpLink(session, channel)
        } catch (e: Throwable) {
            runCatching { channel?.disconnect() }
            runCatching { session.disconnect() }
            throw e
        }
    }

    private fun resolveSftpDir(sftp: ChannelSftp, path: String): String {
        if (path.isBlank()) {
            return RemotePaths.normalize(runCatching { sftp.pwd() }.getOrDefault("/"))
        }
        val norm = RemotePaths.normalize(path)
        return runCatching {
            sftp.stat(norm)
            norm
        }.getOrElse {
            RemotePaths.normalize(runCatching { sftp.pwd() }.getOrDefault("/"))
        }
    }

    private fun resolveFtpDir(ftp: FTPClient, path: String): String {
        if (path.isNotBlank()) {
            val norm = RemotePaths.normalize(path)
            if (runCatching { ftp.changeWorkingDirectory(norm) }.getOrDefault(false)) {
                return norm
            }
        }
        return RemotePaths.normalize(runCatching { ftp.printWorkingDirectory() }.getOrNull() ?: "/")
    }

    private fun readSftpSpace(sftp: ChannelSftp, path: String): RemoteSpace? = runCatching {
        val vfs = sftp.statVFS(path)
        val total = vfs.size * 1024L
        val avail = vfs.availForNonRoot * 1024L
        if (total > 0L && avail >= 0L) {
            RemoteSpace(
                usedBytes = (total - avail).coerceAtLeast(0L),
                freeBytes = avail.coerceAtMost(total),
                totalBytes = total,
            )
        } else {
            null
        }
    }.getOrNull()

    private fun readFtpSpace(ftp: FTPClient, path: String): RemoteSpace? = runCatching {
        val code = ftp.sendCommand("AVBL", path)
        if (!FTPReply.isPositiveCompletion(code)) return@runCatching null
        val reply = ftp.replyString?.trim().orEmpty()
        val match = Regex("\\b(\\d+)\\b").findAll(reply).lastOrNull()?.groupValues?.get(1)?.toLongOrNull()
            ?: return@runCatching null
        if (match > 0L) RemoteSpace(usedBytes = -1L, freeBytes = match, totalBytes = -1L) else null
    }.getOrNull()

    @Suppress("UNCHECKED_CAST")
    private fun listSftp(sftp: ChannelSftp, dir: String, showHidden: Boolean): List<RemoteFileItem> {
        val entries = sftp.ls(dir) as Vector<ChannelSftp.LsEntry>
        val out = ArrayList<RemoteFileItem>(entries.size)
        for (entry in entries) {
            val name = entry.filename ?: continue
            if (name == "." || name == "..") continue
            if (!showHidden && name.startsWith(".")) continue
            val attrs: SftpATTRS = entry.attrs ?: continue
            val fullPath = RemotePaths.join(dir, name)
            val isLink = attrs.isLink
            val isDir = if (isLink) {
                runCatching { sftp.stat(fullPath).isDir }.getOrDefault(false)
            } else {
                attrs.isDir
            }
            out.add(
                RemoteFileItem(
                    path = fullPath,
                    name = name,
                    isDirectory = isDir,
                    size = if (isDir) 0L else attrs.size.coerceAtLeast(0L),
                    lastModified = attrs.mTime.toLong() * 1000L,
                    permissions = attrs.permissionsString.orEmpty(),
                    isSymlink = isLink,
                ),
            )
        }
        return out
    }

    private fun listFtp(ftp: FTPClient, dir: String, showHidden: Boolean): List<RemoteFileItem> {
        val supportsMlsd = runCatching { ftp.hasFeature("MLSD") || ftp.hasFeature("MLST") }.getOrDefault(false)
        val mlst = if (supportsMlsd) runCatching { ftp.mlistDir(dir) }.getOrNull() else null
        val files: Array<FTPFile> = if (mlst != null && mlst.isNotEmpty()) mlst else ftp.listFiles(dir)
        val out = ArrayList<RemoteFileItem>(files.size)
        for (f in files) {
            val name = f?.name ?: continue
            if (name == "." || name == "..") continue
            if (!showHidden && name.startsWith(".")) continue
            val isLink = f.isSymbolicLink
            val isDir = f.isDirectory || (isLink && isFtpDir(ftp, RemotePaths.join(dir, name)))
            out.add(
                RemoteFileItem(
                    path = RemotePaths.join(dir, name),
                    name = name,
                    isDirectory = isDir,
                    size = if (isDir) 0L else f.size.coerceAtLeast(0L),
                    lastModified = f.timestamp?.timeInMillis ?: 0L,
                    permissions = formatFtpPermissions(f),
                    isSymlink = isLink,
                ),
            )
        }
        return out
    }

    private fun isFtpDir(ftp: FTPClient, path: String): Boolean {
        val cwd = runCatching { ftp.printWorkingDirectory() }.getOrNull() ?: "/"
        val ok = runCatching { ftp.changeWorkingDirectory(path) }.getOrDefault(false)
        if (ok) runCatching { ftp.changeWorkingDirectory(cwd) }
        return ok
    }

    private fun formatFtpPermissions(f: FTPFile): String {
        val sb = StringBuilder(10)
        sb.append(if (f.isDirectory) 'd' else if (f.isSymbolicLink) 'l' else '-')
        val access = intArrayOf(FTPFile.USER_ACCESS, FTPFile.GROUP_ACCESS, FTPFile.WORLD_ACCESS)
        for (a in access) {
            sb.append(if (f.hasPermission(a, FTPFile.READ_PERMISSION)) 'r' else '-')
            sb.append(if (f.hasPermission(a, FTPFile.WRITE_PERMISSION)) 'w' else '-')
            sb.append(if (f.hasPermission(a, FTPFile.EXECUTE_PERMISSION)) 'x' else '-')
        }
        return sb.toString()
    }

    private fun deleteSftpRecursive(sftp: ChannelSftp, path: String, isDir: Boolean) {
        if (!isDir) {
            sftp.rm(path)
            return
        }
        val children = listSftp(sftp, path, showHidden = true)
        for (child in children) {
            deleteSftpRecursive(sftp, child.path, child.isDirectory && !child.isSymlink)
        }
        sftp.rmdir(path)
    }

    private fun deleteFtpRecursive(ftp: FTPClient, path: String, isDir: Boolean) {
        if (!isDir) {
            if (!ftp.deleteFile(path)) {
                throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_delete_failed_named, path))
            }
            return
        }
        val children = listFtp(ftp, path, showHidden = true)
        for (child in children) {
            deleteFtpRecursive(ftp, child.path, child.isDirectory && !child.isSymlink)
        }
        if (!ftp.removeDirectory(path)) {
            throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_remove_folder_failed_named, path))
        }
    }

    private fun downloadSftpItem(sftp: ChannelSftp, remotePath: String, isDir: Boolean, outFile: File) {
        if (!isDir) {
            intoFile(outFile) { out -> sftp.get(remotePath, out) }
            return
        }
        outFile.mkdirs()
        for (child in listSftp(sftp, remotePath, showHidden = true)) {
            downloadSftpItem(sftp, child.path, child.isDirectory && !child.isSymlink, File(outFile, safeRemoteName(child.name)))
        }
    }

    private fun downloadFtpItem(ftp: FTPClient, remotePath: String, isDir: Boolean, outFile: File) {
        if (!isDir) {
            intoFile(outFile) { out ->
                if (!ftp.retrieveFile(remotePath, out)) {
                    throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_download_failed_named, outFile.name))
                }
            }
            return
        }
        outFile.mkdirs()
        for (child in listFtp(ftp, remotePath, showHidden = true)) {
            downloadFtpItem(ftp, child.path, child.isDirectory && !child.isSymlink, File(outFile, safeRemoteName(child.name)))
        }
    }

    private fun uploadSftpItem(sftp: ChannelSftp, src: File, remotePath: String) {
        if (src.isDirectory) {
            // Only an existing folder may refuse mkdir.
            runCatching { sftp.mkdir(remotePath) }.onFailure { e ->
                if (!runCatching { sftp.stat(remotePath).isDir }.getOrDefault(false)) throw e
            }
            src.listFiles()?.forEach { child ->
                uploadSftpItem(sftp, child, RemotePaths.join(remotePath, child.name))
            }
            return
        }
        BufferedInputStream(FileInputStream(src)).use { input ->
            sftp.put(input, remotePath, ChannelSftp.OVERWRITE)
        }
    }

    private fun uploadFtpItem(ftp: FTPClient, src: File, remotePath: String) {
        if (src.isDirectory) {
            // Only an existing folder may refuse mkdir.
            if (!ftp.makeDirectory(remotePath) && !isFtpDir(ftp, remotePath)) {
                throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_create_failed_named, src.name))
            }
            src.listFiles()?.forEach { child ->
                uploadFtpItem(ftp, child, RemotePaths.join(remotePath, child.name))
            }
            return
        }
        BufferedInputStream(FileInputStream(src)).use { input ->
            if (!ftp.storeFile(remotePath, input)) {
                throw java.io.IOException(ftp.replyString?.trim() ?: Words.get(R.string.files_upload_failed_named, src.name))
            }
        }
    }

    // Answers each SFTP prompt once, so wrong passwords don't lock out.
    private class PasswordUserInfo(private val secret: String) : UserInfo, UIKeyboardInteractive {
        private var passwordTries = 0
        private var keyboardTries = 0
        override fun getPassphrase(): String? = null
        override fun getPassword(): String = secret
        override fun promptPassword(message: String?): Boolean = passwordTries++ == 0
        override fun promptPassphrase(message: String?): Boolean = false
        override fun promptYesNo(message: String?): Boolean = false
        override fun showMessage(message: String?) = Unit
        override fun promptKeyboardInteractive(
            destination: String?,
            name: String?,
            instruction: String?,
            prompt: Array<out String>?,
            echo: BooleanArray?,
        ): Array<String>? = if (keyboardTries++ == 0) Array(prompt?.size ?: 0) { secret } else null
    }

    private companion object {
        // Ed25519 last: a server trusted by another key must not seem changed.
        const val HOST_KEY_TYPES =
            "ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256,ssh-ed25519"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val FILE_CACHE_BYTES = 1024L * 1024 * 1024
        const val IO_TIMEOUT_MS = 30_000
        const val MAX_REMOTE_STATS_DEPTH = 16
        const val MAX_REMOTE_STATS_NODES = 10_000
        const val MAX_REMOTE_STATS_NS = 15_000_000_000L
        const val MAX_REMOTE_ROW_FOLDERS = 50
        const val MAX_REMOTE_ROW_DEPTH = 3
        const val MAX_REMOTE_ROW_NODES = 2_000
        const val MAX_REMOTE_ROW_DIR_NS = 1_500_000_000L
        const val MAX_REMOTE_SESSION_NS = 12_000_000_000L
    }
}

// At most [max] bytes; null if there was more, whatever a header said.
fun java.io.InputStream.readCapped(max: Int): ByteArray? = readNBytesCompat(max + 1).takeIf { it.size <= max }

internal fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream(minOf(max, 64 * 1024))
    val buf = ByteArray(16 * 1024)
    while (out.size() < max) {
        val n = read(buf, 0, minOf(buf.size, max - out.size()))
        if (n <= 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

// A server name with a slash or ".." would land outside the folder.
internal fun safeRemoteName(name: String): String {
    if (name.isEmpty() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it == '\u0000' || it == '\r' || it == '\n' }) {
        throw java.io.IOException(Words.get(R.string.files_net_unsafe_name, name))
    }
    return name
}

private fun takenNames(items: List<RemoteFileItem>): MutableSet<String> =
    items.mapTo(HashSet()) { it.name.lowercase(java.util.Locale.ROOT) }

// A name not in [taken], ignoring case; it is added there for the next item.
internal fun freeRemoteName(name: String, isDirectory: Boolean, taken: MutableSet<String>): String {
    val dot = if (isDirectory) -1 else name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val ext = name.substring(stem.length)
    var free = name
    var n = 2
    while (!taken.add(free.lowercase(java.util.Locale.ROOT))) free = "$stem (${n++})$ext"
    return free
}
