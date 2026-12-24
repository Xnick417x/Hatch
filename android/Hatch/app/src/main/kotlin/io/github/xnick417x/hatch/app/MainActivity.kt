package io.github.xnick417x.hatch.app

import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.ThemeMode
import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.ExtractionService
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.LocalFtpService
import io.github.xnick417x.hatch.ui.theme.HatchZipTheme
import io.github.xnick417x.hatch.ui.theme.ThemeChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    // Where an intent asks the app to go, consumed by the navigation.
    private val destinations = MutableSharedFlow<AppRequest>(replay = 1, extraBufferCapacity = 8)
    private val settings = MutableStateFlow<Settings?>(null)

    // Kept apart from destinations so the hint can't push out its target.
    private val defaultHint = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // Splash holds until settings load, so the first frame is right.
        splash.setKeepOnScreenCondition { settings.value == null }
        val data = DataGraph.get(this)
        lifecycleScope.launch { data.settings.settings.collect { settings.value = it } }
        if (savedInstanceState == null) handle(intent)

        setContent {
            val s by settings.collectAsStateWithLifecycle()
            val current = s ?: return@setContent
            val choice = ThemeChoice(
                dark = when (current.themeMode) {
                    ThemeMode.SYSTEM -> null
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK -> true
                },
                dynamicColor = current.dynamicColor,
                hatchZipYellow = current.hatchZipYellow,
                pureBlack = current.pureBlack,
                highContrast = if (current.highContrast) true else null,
            )
            HatchZipTheme(choice) {
                val dark = io.github.xnick417x.hatch.ui.theme.LocalResolvedTheme.current.dark
                DisposableEffect(dark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                        navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    )
                    // Android's strip has the wallpaper's tint; the shell draws its own.
                    window.isNavigationBarContrastEnforced = false
                    onDispose {}
                }
                HatchZipShell(
                    settings = current,
                    destinations = destinations,
                    appRequests = (application as HatchZipApp).requests,
                    defaultHint = defaultHint,
                    onDefaultHintClosed = { defaultHint.value = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    // A drive mounts a few seconds after Android reports it; then open it.
    private fun openUsbDrive() {
        val before = removableVolumes()
        lifecycleScope.launch {
            settings.first { it != null }
            repeat(USB_WAIT_STEPS) {
                val drive = (removableVolumes() - before).firstOrNull()
                if (drive != null) {
                    destinations.tryEmit(AppRequest.OpenFolder(drive))
                    return@launch
                }
                delay(USB_WAIT_STEP_MS)
            }
        }
    }

    private fun removableVolumes(): Set<String> =
        getSystemService(StorageManager::class.java)?.storageVolumes.orEmpty()
            .filter { it.isRemovable && !it.isPrimary && it.state == Environment.MEDIA_MOUNTED }
            .mapNotNull { it.directory?.path }
            .toSet()

    private fun handle(intent: Intent?) {
        intent ?: return
        // From Recents the old intent returns; its archive may be gone now.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.getBooleanExtra(ExtractionService.EXTRA_OPEN_TASKS, false)) {
            val id = intent.getLongExtra(ExtractionService.EXTRA_TASK, -1).takeIf { it >= 0 }
            destinations.tryEmit(AppRequest.OpenTasks(id))
            return
        }
        if (intent.getBooleanExtra(LocalFtpService.EXTRA_OPEN_NETWORK, false)) {
            destinations.tryEmit(AppRequest.OpenNetwork)
            return
        }
        intent.getStringExtra(EXTRA_OPEN_FOLDER)?.let {
            // Only shared storage: another app could name Hatch's private folder here.
            if (UriResolver.isSharedPath(it)) destinations.tryEmit(AppRequest.OpenFolder(it))
            return
        }
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            openUsbDrive()
            return
        }
        // Android only reports the sender while onNewIntent runs.
        val fromSelf = referrer?.host == packageName
        if (intent.action == DownloadManager.ACTION_VIEW_DOWNLOADS) {
            lifecycleScope.launch {
                settings.first { it != null }
                destinations.tryEmit(AppRequest.OpenFolder(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path))
                offerDefaultHint(intent, fromSelf)
            }
            return
        }
        val view = intent.action == Intent.ACTION_VIEW
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri == null) {
            // A folder type with no link: nothing to show.
            if (view && intent.type in UriResolver.FOLDER_TYPES) {
                destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_folder_failed)))
            }
            return
        }
        if (view && uri.scheme?.lowercase() in setOf("ftp", "https")) {
            val server = FilesGraph.get(this).network.openLink(uri.toString())
            destinations.tryEmit(server?.let { AppRequest.OpenServer(it.id) } ?: AppRequest.Message(getString(R.string.app_open_failed)))
            return
        }
        lifecycleScope.launch {
            var unknownType = false
            if (view) {
                // Another app asking to show a folder.
                val folder = withContext(Dispatchers.IO) { UriResolver.folderOf(this@MainActivity, uri) }
                if (folder != null) {
                    settings.first { it != null }
                    destinations.tryEmit(AppRequest.OpenFolder(folder))
                    offerDefaultHint(intent, fromSelf)
                    return@launch
                }
                // Type may be missing from the intent; a folder must not be copied.
                val type = intent.type ?: withContext(Dispatchers.IO) { runCatching { contentResolver.getType(uri) }.getOrNull() }
                if (type in UriResolver.FOLDER_TYPES) {
                    destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_folder_failed)))
                    return@launch
                }
                unknownType = type == "application/octet-stream"
            }
            // Copying a stream takes time; the provider lookup stays off main.
            val direct = withContext(Dispatchers.IO) { UriResolver.pathOf(this@MainActivity, uri) }
            // A file of unknown type is copied only when it is an archive.
            if (unknownType && direct == null && !withContext(Dispatchers.IO) { opensAsArchive(uri) }) {
                destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_failed)))
                return@launch
            }
            if (direct == null) destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_copying)))
            when (val r = UriResolver.resolve(this@MainActivity, uri)) {
                is UriResolver.Resolved.Path -> {
                    open(r.path)
                    if (view) offerDefaultHint(intent, fromSelf)
                }
                is UriResolver.Resolved.Copied -> {
                    destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_copied, r.path)))
                    open(r.path)
                    if (view) offerDefaultHint(intent, fromSelf)
                }
                is UriResolver.Resolved.Failed -> destinations.tryEmit(AppRequest.Message(getString(R.string.app_open_failed)))
            }
        }
    }

    private suspend fun open(path: String) {
        // Wait for the shell, which needs the settings to choose its start screen.
        settings.first { it != null }
        val name = path.substringAfterLast('/')
        destinations.tryEmit(
            if (Archives.canOpenAsArchive(name)) AppRequest.OpenArchive(path) else AppRequest.OpenFolder(path.substringBeforeLast('/')),
        )
    }

    // By name, or by the first bytes when the name says nothing.
    private fun opensAsArchive(uri: Uri): Boolean {
        val name = UriResolver.nameOf(this, uri)
        if (name != null && Archives.canOpenAsArchive(name)) return true
        val head = runCatching {
            contentResolver.openInputStream(uri)?.use { s ->
                val b = ByteArray(8)
                var n = 0
                while (n < b.size) {
                    val r = s.read(b, n, b.size - n)
                    if (r < 0) break
                    n += r
                }
                b.copyOf(n)
            }
        }.getOrNull() ?: return false
        val magics = listOf(
            byteArrayOf(0x50, 0x4B, 0x03, 0x04),
            byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte()),
            byteArrayOf(0x52, 0x61, 0x72, 0x21),
            byteArrayOf(0x1F, 0x8B.toByte()),
            byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A),
            byteArrayOf(0x42, 0x5A, 0x68),
            byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte()),
            byteArrayOf(0x04, 0x22, 0x4D, 0x18),
        )
        return magics.any { m -> head.size >= m.size && m.indices.all { head[it] == m[it] } }
    }

    // Explains once how to make HatchZip the default for a file kind.
    private suspend fun offerDefaultHint(intent: Intent, fromSelf: Boolean) {
        val s = settings.first { it != null } ?: return
        // Waits until onboarding is done.
        if (s.defaultAppHintShown || !s.onboardingDone) return
        if (fromSelf) return
        if (withContext(Dispatchers.IO) { opensByDefault(intent) }) return
        defaultHint.value = true
    }

    // Whether Android sends this intent straight to HatchZip.
    private fun opensByDefault(intent: Intent): Boolean = runCatching {
        val probe = Intent(intent.action).setDataAndType(intent.data, intent.type)
        val info = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.resolveActivity(probe, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
        }
        info?.activityInfo?.packageName == packageName
    }.getOrDefault(false)

    companion object {
        const val EXTRA_OPEN_FOLDER = "io.github.xnick417x.hatch.app.OPEN_FOLDER"
        private const val USB_WAIT_STEPS = 40
        private const val USB_WAIT_STEP_MS = 500L
    }
}
