package io.github.xnick417x.hatch.files

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

sealed interface XapkInstallState {
    data object Idle : XapkInstallState
    // Overall progress when known, so a big OBB doesn't stall a step.
    data class Preparing(val current: Int, val total: Int, val fileName: String, val fraction: Float? = null) : XapkInstallState
    data object PendingConfirmation : XapkInstallState
    data class Succeeded(val appName: String, val obbNote: String? = null) : XapkInstallState
    data class Failed(val message: String) : XapkInstallState
}

// An OBB staged under a hidden name, moved after the install.
internal data class StagedObb(val part: File, val target: File)

data class ApkInspectResult(
    val metadata: XapkPackMetadata,
    val iconPngBytes: ByteArray?,
)

object XapkInstaller {
    private val _state = MutableStateFlow<XapkInstallState>(XapkInstallState.Idle)
    val state: StateFlow<XapkInstallState> = _state.asStateFlow()

    @Volatile private var activeAppName: String = ""
    // Game data per install session, so installs can't clash.
    private class Staging(val obbs: MutableList<StagedObb> = mutableListOf(), val dirs: MutableList<File> = mutableListOf())
    private val staging = java.util.concurrent.ConcurrentHashMap<Int, Staging>()

    fun deviceProfile(context: Context): DeviceMatchProfile {
        val dpi = context.resources.displayMetrics.densityDpi
        val lang = Locale.getDefault().language.ifBlank { "en" }
        return DeviceMatchProfile(
            abis = Build.SUPPORTED_ABIS.toList(),
            densityBucket = XapkCodec.densityBucketFor(dpi),
            language = lang,
        )
    }

    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context): Boolean = runCatching {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    // Clears a finished result; a running install keeps its state.
    fun reset() {
        _state.update { if (it is XapkInstallState.Preparing || it is XapkInstallState.PendingConfirmation) it else XapkInstallState.Idle }
    }

    fun readApkMetadata(context: Context, apkFile: File): ApkInspectResult {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.path, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.path, 0)
        }
        val appInfo = info?.applicationInfo?.apply {
            sourceDir = apkFile.path
            publicSourceDir = apkFile.path
        }
        val label = appInfo?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
            ?: apkFile.nameWithoutExtension
        val pkg = info?.packageName?.takeIf { it.isNotBlank() }
            ?: "app.${apkFile.nameWithoutExtension.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), ".")}"
        val verName = info?.versionName?.takeIf { it.isNotBlank() } ?: "1.0"
        val verCode = info?.longVersionCode ?: 1L
        val minSdk = appInfo?.minSdkVersion?.takeIf { it > 0 } ?: 21
        val targetSdk = appInfo?.targetSdkVersion?.takeIf { it > 0 } ?: 35
        val iconBytes = appInfo?.let { loadIconPng(pm, it) }
        return ApkInspectResult(
            metadata = XapkPackMetadata(
                appName = label,
                packageName = pkg,
                versionName = verName,
                versionCode = verCode,
                minSdk = minSdk,
                targetSdk = targetSdk,
            ),
            iconPngBytes = iconBytes,
        )
    }

    private fun loadIconPng(pm: PackageManager, appInfo: android.content.pm.ApplicationInfo): ByteArray? = runCatching {
        val drawable = pm.getApplicationIcon(appInfo)
        val bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
            drawable.bitmap
        } else {
            val w = drawable.intrinsicWidth.coerceIn(48, 256)
            val h = drawable.intrinsicHeight.coerceIn(48, 256)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
            }
        }
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            out.toByteArray()
        }
    }.getOrNull()

    suspend fun install(
        context: Context,
        bundle: PackageBundleInfo,
        selectedApkEntries: Set<String>,
        selectedObbEntries: Set<String>,
    ) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val apksToInstall = bundle.apks.filter { it.entryPath in selectedApkEntries }
        if (apksToInstall.isEmpty()) {
            _state.value = XapkInstallState.Failed(app.getString(R.string.files_xapk_pick_one))
            return@withContext
        }
        val obbsToCopy = bundle.obbs.filter { it.entryPath in selectedObbEntries }
        activeAppName = bundle.appName
        val steps = apksToInstall.size + obbsToCopy.size

        val installer = app.packageManager.packageInstaller
        var sessionId = -1
        try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                val totalBytes = apksToInstall.sumOf { it.sizeBytes }
                if (totalBytes > 0L) setSize(totalBytes)
                bundle.packageName?.let { setAppPackageName(it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
            }
            sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            session.use { s ->
                val buf = ByteArray(256 * 1024)
                ZipFile(File(bundle.filePath)).use { zip ->
                    apksToInstall.forEachIndexed { index, apk ->
                        _state.value = XapkInstallState.Preparing(index + 1, steps, apk.fileName)
                        val zipEntry = zip.getEntry(apk.entryPath)
                            ?: throw IOException(Words.get(R.string.files_xapk_missing_apk, apk.fileName))
                        val sizeBytes = zipEntry.size.takeIf { it > 0L } ?: -1L
                        val splitName = "${index}_${apk.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
                        s.openWrite(splitName, 0, sizeBytes).use { out ->
                            zip.getInputStream(zipEntry).use { input ->
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                }
                            }
                            s.fsync(out)
                        }
                    }
                    if (obbsToCopy.isNotEmpty()) {
                        stageObbs(coroutineContext, zip, obbsToCopy, bundle.packageName, firstStep = apksToInstall.size, steps = steps, sessionId = sessionId)
                    }
                }
                _state.value = XapkInstallState.PendingConfirmation
                val callbackIntent = Intent(app, XapkInstallReceiver::class.java).apply {
                    action = ACTION_INSTALL_RESULT
                    putExtra(EXTRA_SESSION_ID, sessionId)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                val pending = PendingIntent.getBroadcast(app, sessionId, callbackIntent, flags)
                s.commit(pending.intentSender)
            }
        } catch (e: CancellationException) {
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            discardStagedObbs(sessionId)
            // Back to idle, or no install could start again.
            _state.value = XapkInstallState.Idle
            throw e
        } catch (e: Exception) {
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            discardStagedObbs(sessionId)
            _state.value = XapkInstallState.Failed(e.message ?: Words.get(R.string.files_xapk_start_failed))
        }
    }

    // Copied before commit: the receiver has only seconds afterwards.
    private fun stageObbs(job: kotlin.coroutines.CoroutineContext, zip: ZipFile, obbs: List<BundleObbEntry>, pkg: String?, firstStep: Int, steps: Int, sessionId: Int) {
        val externalRoot = Environment.getExternalStorageDirectory()
        val needed = obbs.sumOf { obb -> zip.getEntry(obb.entryPath)?.size?.coerceAtLeast(0L) ?: obb.sizeBytes }
        val free = runCatching { StatFs(externalRoot.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (needed + OBB_SPACE_MARGIN > free) {
            throw IOException(Words.get(R.string.files_xapk_obb_space, formatBytes(needed), formatBytes(free)))
        }
        val entry = Staging()
        staging[sessionId] = entry
        val staged = entry.obbs
        val created = entry.dirs
        val buf = ByteArray(256 * 1024)
        obbs.forEachIndexed { index, obb ->
            val step = firstStep + index
            val target = resolveObbTarget(externalRoot, obb, pkg)
            val dir = target.parentFile ?: throw IOException(Words.get(R.string.files_xapk_obb_path, obb.installPath))
            created += missingDirs(dir, externalRoot)
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw IOException(Words.get(R.string.files_xapk_obb_denied, dir.path.removePrefix(externalRoot.path + "/")))
            }
            val part = File(dir, ".${target.name}$OBB_PART_SUFFIX")
            staged += StagedObb(part, target)
            val entry = zip.getEntry(obb.entryPath) ?: throw IOException(Words.get(R.string.files_xapk_missing_obb, obb.fileName))
            val size = entry.size.coerceAtLeast(1L)
            var copied = 0L
            var lastShown = -1
            _state.value = XapkInstallState.Preparing(step + 1, steps, obb.fileName, step.toFloat() / steps)
            zip.getInputStream(entry).use { input ->
                FileOutputStream(part).use { out ->
                    while (true) {
                        job.ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        copied += n
                        val percent = (copied * 100 / size).toInt()
                        if (percent != lastShown) {
                            lastShown = percent
                            val fraction = (step + copied.toFloat() / size) / steps
                            _state.value = XapkInstallState.Preparing(step + 1, steps, obb.fileName, fraction.coerceAtMost(1f))
                        }
                    }
                    out.fd.sync()
                }
            }
        }
    }

    // Folders we create for dir, deepest first, for a clean cancel.
    private fun missingDirs(dir: File, root: File): List<File> {
        val missing = mutableListOf<File>()
        var cur: File? = dir
        while (cur != null && cur != root && !cur.exists()) {
            missing += cur
            cur = cur.parentFile
        }
        return missing
    }

    // Moves staged OBBs in place with a quick same-folder rename.
    private fun finishStagedObbs(context: Context, sessionId: Int): String? {
        val staged = staging.remove(sessionId)?.obbs.orEmpty()
        if (staged.isEmpty()) return null
        var failed = 0
        for (obb in staged) {
            // Replaced in one step; old data stays until the new is in place.
            val ok = runCatching {
                java.nio.file.Files.move(
                    obb.part.toPath(),
                    obb.target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
                true
            }.getOrDefault(false)
            if (!ok) {
                failed++
                runCatching { obb.part.delete() }
            }
        }
        return if (failed == 0) {
            context.getString(R.string.files_xapk_obb_copied, staged.size)
        } else {
            context.getString(R.string.files_xapk_obb_failed, failed)
        }
    }

    // Leaves no part files or empty folders after a failure.
    private fun discardStagedObbs(sessionId: Int) {
        val entry = staging.remove(sessionId) ?: return
        val staged = entry.obbs
        val created = entry.dirs
        staged.forEach { runCatching { it.part.delete() } }
        created.forEach { dir -> runCatching { if (dir.isDirectory && dir.list().isNullOrEmpty()) dir.delete() } }
    }

    private fun formatBytes(bytes: Long): String {
        val units = listOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1000 && unit < units.lastIndex) {
            value /= 1000
            unit++
        }
        return if (unit == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", value, units[unit])
    }

    internal fun onInstallResult(context: Context, intent: Intent, pendingResult: BroadcastReceiver.PendingResult? = null) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val rawMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val sessionId = intent.getIntExtra(EXTRA_SESSION_ID, -1)
        if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_PENDING_USER_ACTION) discardStagedObbs(sessionId)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                        .onFailure {
                            discardStagedObbs(sessionId)
                            _state.value = XapkInstallState.Failed(it.message ?: Words.get(R.string.files_xapk_installer_failed))
                        }
                } else {
                    discardStagedObbs(sessionId)
                    _state.value = XapkInstallState.Failed(context.getString(R.string.files_xapk_prompt_unavailable))
                }
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_SUCCESS -> {
                val appLabel = activeAppName.ifBlank { context.getString(R.string.files_xapk_app) }
                _state.value = XapkInstallState.Succeeded(appLabel, finishStagedObbs(context, sessionId))
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                _state.value = XapkInstallState.Failed(context.getString(R.string.files_xapk_cancelled))
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                _state.value = XapkInstallState.Failed(context.getString(R.string.files_xapk_conflict))
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                _state.value = XapkInstallState.Failed(context.getString(R.string.files_xapk_incompatible))
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_FAILURE_INVALID -> {
                _state.value = XapkInstallState.Failed(context.getString(R.string.files_xapk_invalid))
                pendingResult?.finish()
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                _state.value = XapkInstallState.Failed(context.getString(R.string.files_xapk_no_storage))
                pendingResult?.finish()
            }
            else -> {
                _state.value = XapkInstallState.Failed(rawMessage?.takeIf { it.isNotBlank() } ?: context.getString(R.string.files_xapk_failed_status, status))
                pendingResult?.finish()
            }
        }
        // Nothing is told when the person cancelled.
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) return
        val name = activeAppName.ifBlank { context.getString(R.string.files_xapk_app) }
        when (val end = _state.value) {
            is XapkInstallState.Succeeded -> JobNotices.tell(context.getString(R.string.files_xapk_installed, name), "")
            is XapkInstallState.Failed -> JobNotices.tell(context.getString(R.string.files_op_failed, name), end.message)
            else -> Unit
        }
    }

    private fun resolveObbTarget(externalRoot: File, obb: BundleObbEntry, pkg: String?): File {
        val clean = obb.installPath.replace('\\', '/').trimStart('/')
        val folder = pkg?.takeIf { PACKAGE_NAME.matches(it) } ?: throw IOException(Words.get(R.string.files_xapk_bad_package))
        // Only the bundle's own data folder, never another app's.
        return if (clean.startsWith("Android/obb/$folder/") && !clean.contains("..") && clean.count { it == '/' } == 3 && !clean.endsWith("/")) {
            File(externalRoot, clean)
        } else {
            val name = obb.fileName.substringAfterLast('/').takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "main.obb"
            File(externalRoot, "Android/obb/$folder/$name")
        }
    }

    private const val OBB_PART_SUFFIX = ".hatch-part"
    private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private const val OBB_SPACE_MARGIN = 64L * 1024 * 1024
    internal const val ACTION_INSTALL_RESULT = "io.github.xnick417x.hatch.action.XAPK_INSTALL_RESULT"
    private const val EXTRA_SESSION_ID = "session_id"
}

class XapkInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != XapkInstaller.ACTION_INSTALL_RESULT) return
        val pending = goAsync()
        XapkInstaller.onInstallResult(context.applicationContext, intent, pending)
    }
}
