@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.xnick417x.hatch.feature.browser

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.ThemeMode
import io.github.xnick417x.hatch.ui.components.songCover
import io.github.xnick417x.hatch.ui.theme.HatchZipTheme
import io.github.xnick417x.hatch.ui.theme.ThemeChoice
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Plays in the background with notification and headset controls.
class HatchAudioService : MediaSessionService() {
    private var session: MediaSession? = null
    private val idle = android.os.Handler(android.os.Looper.getMainLooper())

    // Paused a long time: stop, so the player leaves by itself.
    private val stopIdle: Runnable = Runnable {
        // Not while the player screen is open; checked again later.
        if (AudioPlayerActivity.shown > 0) {
            idle.postDelayed(stopIdleAgain, IDLE_STOP_MS)
            return@Runnable
        }
        session?.player?.takeIf { !it.isPlaying }?.run {
            stop()
            clearMediaItems()
        }
    }

    private val stopIdleAgain: Runnable = Runnable { stopIdle.run() }

    private val shutDown = Runnable {
        val player = session?.player ?: return@Runnable
        if (player.mediaItemCount > 0) return@Runnable
        NowPlaying.clear()
        session?.release()
        player.release()
        session = null
        stopSelf()
    }

    // Only playback holds the foreground; paused can be dismissed.
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        super.onUpdateNotification(session, startInForegroundRequired && session.player.isPlaying)
    }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(SKIP_MS)
            .setSeekForwardIncrementMs(SKIP_MS)
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                idle.removeCallbacks(stopIdle)
                idle.removeCallbacks(stopIdleAgain)
                if (!isPlaying) idle.postDelayed(stopIdle, IDLE_STOP_MS)
            }

            override fun onEvents(player: Player, events: Player.Events) {
                NowPlaying.update(player)
            }

            // Nothing left to play: shut down and leave quick settings.
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (timeline.isEmpty) idle.post(shutDown)
            }
        })
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, AudioPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, AlwaysNextPlayer(player)).setSessionActivity(open).build()
        NowPlaying.player = player
        setMediaNotificationProvider(DismissStopsPlayback(this, androidx.media3.session.DefaultMediaNotificationProvider(this)))
    }

    // Swiping the player away stops the music and closes it.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISMISSED) {
            session?.player?.run {
                stop()
                clearMediaItems()
            }
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    // Swiped from recents: stop if paused, keep going if playing.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        NowPlaying.clear()
        idle.removeCallbacks(stopIdle)
        idle.removeCallbacks(stopIdleAgain)
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}

// Hatch Audio Player, full screen, driving the background service.
private const val SKIP_MS = 10_000L
private const val ACTION_DISMISSED = "io.github.xnick417x.hatch.audio.DISMISSED"

// Hatch's media notification, which tells the service when it is swiped away.
private class DismissStopsPlayback(
    private val context: android.content.Context,
    private val base: androidx.media3.session.MediaNotification.Provider,
) : androidx.media3.session.MediaNotification.Provider by base {
    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: com.google.common.collect.ImmutableList<androidx.media3.session.CommandButton>,
        actionFactory: androidx.media3.session.MediaNotification.ActionFactory,
        onNotificationChangedCallback: androidx.media3.session.MediaNotification.Provider.Callback,
    ): androidx.media3.session.MediaNotification {
        val made = base.createNotification(mediaSession, mediaButtonPreferences, actionFactory, onNotificationChangedCallback)
        made.notification.deleteIntent = PendingIntent.getService(
            context,
            1,
            Intent(context, HatchAudioService::class.java).setAction(ACTION_DISMISSED),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return made
    }
}
private const val IDLE_STOP_MS = 10 * 60_000L

class AudioPlayerActivity : ComponentActivity() {
    private var controller by mutableStateOf<MediaController?>(null)
    private var pending: List<MediaItem>? = null
    private var pendingIndex = 0
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Recreated: the song is already playing, so don't restart it.
        if (savedInstanceState == null) takeRequest(intent)
        val settings = DataGraph.get(this).settings.settings
        setContent {
            val s by settings.collectAsState(initial = null)
            val choice = s?.let { current ->
                ThemeChoice(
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
            } ?: ThemeChoice()
            HatchZipTheme(choice) {
                val dark = io.github.xnick417x.hatch.ui.theme.LocalResolvedTheme.current.dark
                DisposableEffect(dark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                        navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    )
                    onDispose {}
                }
                // Sets the text and icon color for the theme.
                androidx.compose.material3.Surface {
                    PlayerScreen(
                        controller = controller,
                        onCollapse = ::finish,
                        onStop = {
                            controller?.run {
                                stop()
                                clearMediaItems()
                            }
                            finish()
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeRequest(intent)
        controller?.let(::startPending)
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, HatchAudioService::class.java))
        shown++
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) return@addListener
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            startPending(c)
        }, ContextCompat.getMainExecutor(this))
    }

    // Leaving keeps playback; backing out of a paused song ends it.
    override fun onStop() {
        if (isFinishing) {
            controller?.takeIf { !it.isPlaying }?.run {
                stop()
                clearMediaItems()
            }
        }
        // Also drops a connection still being made.
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        shown--
        super.onStop()
    }

    companion object {
        // Open player screens; the service won't idle-stop under one.
        @Volatile var shown = 0
    }

    private fun startPending(c: MediaController) {
        val items = pending ?: return
        pending = null
        c.setMediaItems(items, pendingIndex, 0L)
        c.prepare()
        c.play()
    }

    // A folder's songs, or one shared song; nothing new from the notification.
    private fun takeRequest(intent: Intent?) {
        val request = MediaViewerLauncher.take(intent?.getStringExtra(MediaViewerLauncher.EXTRA_TOKEN))
        if (request != null) {
            pending = request.items.map(::mediaItemOf)
            pendingIndex = request.index
            return
        }
        val uri = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW) return
        if (uri.scheme == "file" && !isSharedStoragePath(uri.path)) return
        if (uri.scheme != "file" && uri.scheme != "content") return
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: getString(R.string.browser_audio_name)
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { name = it }
            }
        }
        if (uri.scheme == "file") {
            pending = listOf(itemFor(uri, name, uri.toString()))
            pendingIndex = 0
            return
        }
        // The read grant ends with the screen; a cache copy keeps playing.
        val app = applicationContext
        lifecycleScope.launch {
            val copy = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val dir = File(app.cacheDir, "shared_audio")
                    dir.listFiles()?.forEach { it.deleteRecursively() }
                    val out = File(File(dir, java.util.UUID.randomUUID().toString()).apply { mkdirs() }, safeFileName(name, "audio"))
                    app.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: error("unreadable")
                    out
                }.getOrNull()
            }
            pending = listOf(itemFor(copy?.let(Uri::fromFile) ?: uri, name, uri.toString()))
            pendingIndex = 0
            controller?.let(::startPending)
        }
    }

    private fun mediaItemOf(entry: MediaEntry): MediaItem {
        val uri = if (isContentSource(entry.path)) Uri.parse(entry.path) else Uri.fromFile(File(entry.path))
        return itemFor(uri, entry.name, entry.path)
    }

    // The file name stands in for the title until the song's own tags are read.
    private fun itemFor(uri: Uri, name: String, id: String): MediaItem = MediaItem.Builder()
        .setUri(uri)
        .setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(name.substringBeforeLast('.')).build())
        .build()
}

@Composable
private fun PlayerScreen(controller: MediaController?, onCollapse: () -> Unit, onStop: () -> Unit) {
    // State changes come as events; tick makes the screen reread.
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(controller) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                tick++
            }
        }
        controller?.addListener(listener)
        onDispose { controller?.removeListener(listener) }
    }
    var position by remember { mutableFloatStateOf(0f) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(controller) {
        while (controller != null) {
            if (seeking == null) position = controller.currentPosition.toFloat()
            delay(250)
        }
    }
    val currentTick = tick
    val meta = controller?.mediaMetadata
    val art = remember(meta?.artworkData, currentTick) {
        meta?.artworkData?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    } ?: ownerCover(controller?.currentMediaItem?.mediaId)
    val duration = controller?.duration?.takeIf { it > 0 } ?: 0L
    val playing = controller?.isPlaying == true
    val shuffle = controller?.shuffleModeEnabled == true
    val repeat = controller?.repeatMode ?: Player.REPEAT_MODE_OFF
    val speed = controller?.playbackParameters?.speed ?: 1f

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCollapse) {
                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.audio_collapse))
                }
                Text(
                    stringResource(R.string.audio_now_playing),
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onStop) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.audio_stop))
                }
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(MaterialTheme.shapes.extraLarge)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (art != null) {
                        Image(art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Outlined.MusicNote, contentDescription = null, modifier = Modifier.size(96.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(
                meta?.title?.toString().orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            val subtitle = listOfNotNull(meta?.artist?.toString(), meta?.albumTitle?.toString()).filter { it.isNotBlank() }.joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Slider(
                value = (seeking ?: position).coerceIn(0f, duration.toFloat().coerceAtLeast(1f)),
                onValueChange = { seeking = it },
                onValueChangeFinished = {
                    seeking?.let { controller?.seekTo(it.toLong()) }
                    position = seeking ?: position
                    seeking = null
                },
                valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                enabled = duration > 0,
                // Its ends are near the edges, where a swipe would go back.
                modifier = Modifier.padding(top = 16.dp).systemGestureExclusion(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatMediaDuration((seeking ?: position).toLong()), style = MaterialTheme.typography.labelSmall)
                Text(formatMediaDuration(duration), style = MaterialTheme.typography.labelSmall)
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { controller?.shuffleModeEnabled = !shuffle }) {
                    Icon(
                        Icons.Outlined.Shuffle,
                        contentDescription = stringResource(R.string.audio_shuffle),
                        tint = if (shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Previous restarts after a few seconds, else goes back.
                IconButton(onClick = { controller?.seekToPrevious() }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = stringResource(R.string.audio_previous), modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = { controller?.seekBack() }) {
                    Icon(Icons.Outlined.Replay10, contentDescription = stringResource(R.string.audio_back_10))
                }
                FilledIconButton(
                    onClick = { controller?.run { if (isPlaying) pause() else play() } },
                    modifier = Modifier.size(64.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(),
                ) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(if (playing) R.string.audio_pause else R.string.audio_play),
                        modifier = Modifier.size(40.dp),
                    )
                }
                IconButton(onClick = { controller?.seekForward() }) {
                    Icon(Icons.Outlined.Forward10, contentDescription = stringResource(R.string.audio_forward_10))
                }
                IconButton(onClick = { controller?.seekToNext() }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.SkipNext, contentDescription = stringResource(R.string.audio_next), modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = {
                    controller?.repeatMode = when (repeat) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                }) {
                    Icon(
                        if (repeat == Player.REPEAT_MODE_ONE) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat,
                        contentDescription = stringResource(R.string.audio_repeat),
                        tint = if (repeat != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(
                onClick = {
                    val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
                    val next = speeds.firstOrNull { it > speed + 0.01f } ?: speeds.first()
                    controller?.setPlaybackSpeed(next)
                },
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                val label = if (speed % 1f == 0f) speed.toInt().toString() else "%.2f".format(speed).trimEnd('0')
                Text(stringResource(R.string.audio_speed, label))
            }
        }
    }
}

// A cover kept outside the song by the app that owns it.
@Composable
private fun ownerCover(mediaId: String?): androidx.compose.ui.graphics.ImageBitmap? {
    if (mediaId == null || !isContentSource(mediaId)) return null
    val context = androidx.compose.ui.platform.LocalContext.current
    var cover by remember(mediaId) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(mediaId) {
        val file = songCover(context, Uri.parse(mediaId)) ?: return@LaunchedEffect
        cover = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
    }
    return cover
}

// What's playing, for the mini player; main thread only.
object NowPlaying {
    data class Info(val title: String, val artist: String?, val art: ByteArray?, val playing: Boolean, val mediaId: String?)

    private val _info = kotlinx.coroutines.flow.MutableStateFlow<Info?>(null)
    val info: kotlinx.coroutines.flow.StateFlow<Info?> = _info
    internal var player: Player? = null

    internal fun update(p: Player) {
        _info.value = if (p.mediaItemCount == 0) {
            null
        } else {
            Info(
                title = p.mediaMetadata.title?.toString().orEmpty(),
                artist = p.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() },
                art = p.mediaMetadata.artworkData,
                playing = p.isPlaying,
                mediaId = p.currentMediaItem?.mediaId,
            )
        }
    }

    internal fun clear() {
        player = null
        _info.value = null
    }

    // How far through the song, 0 to 1.
    fun progress(): Float {
        val p = player ?: return 0f
        val d = p.duration.takeIf { it > 0 } ?: return 0f
        return (p.currentPosition.toFloat() / d).coerceIn(0f, 1f)
    }

    fun togglePlay() {
        player?.run { if (isPlaying) pause() else play() }
    }

    fun stop() {
        player?.run {
            stop()
            clearMediaItems()
        }
    }
}

// The bar above the tabs while a song is loaded; tap opens it.
@Composable
fun MiniPlayerBar(modifier: Modifier = Modifier) {
    val info by NowPlaying.info.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.animation.AnimatedVisibility(
        visible = info != null,
        enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
        modifier = modifier,
    ) {
        val now = info ?: return@AnimatedVisibility
        var progress by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(Unit) {
            while (true) {
                progress = NowPlaying.progress()
                delay(500)
            }
        }
        val art = remember(now.art) { now.art?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } } ?: ownerCover(now.mediaId)
        // Swiping the bar away stops the music, playing or paused.
        var swipe by remember { mutableFloatStateOf(0f) }
        var barWidth by remember { mutableFloatStateOf(1f) }
        androidx.compose.material3.Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { barWidth = it.width.toFloat().coerceAtLeast(1f) }
                .offset { androidx.compose.ui.unit.IntOffset(swipe.toInt(), 0) }
                .alpha(1f - (kotlin.math.abs(swipe) / barWidth).coerceIn(0f, 0.8f))
                .draggable(
                    orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                    // Follows the finger; a fifth of the width or a flick dismisses.
                    state = androidx.compose.foundation.gestures.rememberDraggableState { delta -> swipe += delta },
                    onDragStopped = { velocity ->
                        val start = swipe
                        val dismiss = kotlin.math.abs(start) > barWidth / 5f || kotlin.math.abs(velocity) > 1_000f
                        if (dismiss) {
                            val direction = if (start != 0f) kotlin.math.sign(start) else kotlin.math.sign(velocity)
                            androidx.compose.animation.core.animate(start, direction * barWidth, animationSpec = androidx.compose.animation.core.tween(140)) { v, _ -> swipe = v }
                            NowPlaying.stop()
                            swipe = 0f
                        } else {
                            androidx.compose.animation.core.animate(start, 0f, animationSpec = androidx.compose.animation.core.tween(160)) { v, _ -> swipe = v }
                        }
                    },
                )
                .clickable {
                context.startActivity(Intent(context, AudioPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
            },
        ) {
            // Beside a tab rail the bar is lowest, so it clears the system bar.
            Column(Modifier.navigationBarsPadding()) {
                androidx.compose.material3.LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (art != null) {
                            Image(art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            Icon(Icons.Outlined.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            now.title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee(),
                        )
                        now.artist?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IconButton(onClick = { NowPlaying.togglePlay() }) {
                        Icon(
                            if (now.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(if (now.playing) R.string.audio_pause else R.string.audio_play),
                        )
                    }
                    IconButton(onClick = { NowPlaying.stop() }) {
                        Icon(Icons.Filled.Stop, contentDescription = stringResource(R.string.audio_stop))
                    }
                }
            }
        }
    }
}

// Next is always offered; past the last song it wraps.
private class AlwaysNextPlayer(player: Player) : androidx.media3.common.ForwardingPlayer(player) {
    private val extra = intArrayOf(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)

    override fun getAvailableCommands(): Player.Commands {
        val base = super.getAvailableCommands()
        return if (mediaItemCount > 0) base.buildUpon().addAll(*extra).build() else base
    }

    override fun isCommandAvailable(command: Int): Boolean =
        super.isCommandAvailable(command) || (mediaItemCount > 0 && command in extra)

    override fun seekToNext() {
        if (wrappedPlayer.hasNextMediaItem()) super.seekToNext() else if (mediaItemCount > 0) seekTo(0, 0L)
    }

    override fun seekToNextMediaItem() {
        if (wrappedPlayer.hasNextMediaItem()) super.seekToNextMediaItem() else if (mediaItemCount > 0) seekTo(0, 0L)
    }
}
