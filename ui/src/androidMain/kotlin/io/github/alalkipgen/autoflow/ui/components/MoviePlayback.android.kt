package io.github.alalkipgen.autoflow.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.TextureView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.alalkipgen.autoflow.media.playback.*
import kotlinx.coroutines.delay

actual val moviePlaybackSupported: Boolean = true
actual val moviePreviewAtOnce: Boolean = true

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext !== this) baseContext.activity() else null
    else -> null
}

/** Same existing ExoPlayer/TextureView engine. Source intervals, speed, pause and seek now follow the output clock. */
@Composable
actual fun MoviePlayback(path: String, request: MovieRequest, modifier: Modifier, vlcDir: String?, frameSize: androidx.compose.ui.unit.IntSize?, onFrame: ((androidx.compose.ui.graphics.ImageBitmap) -> Unit)?, onSnapshot: (MovieSnapshot) -> Unit) {
    val activity = LocalContext.current.activity()
    val callback by rememberUpdatedState(onSnapshot)
    val frameCallback by rememberUpdatedState(onFrame)
    val player = remember(path, activity, request.muted) { activity?.let { AndroidMoviePlayer(it, path, request.muted) } }
    var texture by remember(player) { mutableStateOf<TextureView?>(null) }
    DisposableEffect(player) { onDispose { player?.close() } }
    LaunchedEffect(player) {
        if (player == null) callback(MovieSnapshot(phase = MoviePhase.FAILED, problem = "Android playback needs an Activity. Still / Exact frame remain available."))
        else {
            val copies = PreviewFrameCopy()
            while (true) {
                val snapshot = player.snapshot()
                callback(snapshot)
                if (snapshot.phase.stopped) break // a failed or closed player never changes again
                // TextureView is the SAME ExoPlayer surface. Copy a bounded source-aspect frame on the UI thread, only
                // when a new frame arrived; immutable bitmap processing happens in the common painter.
                // Why on the UI thread: TextureView.getBitmap must be called there. The cost is bounded: at most one
                // copy per 40 ms tick, only for a new frame, at most 640 px on the long side. An off-thread copy
                // (PixelCopy) is left for when a profile on a device shows jank from it.
                val view = texture
                if (view != null) {
                    val fw = frameSize?.width?.coerceAtLeast(1) ?: view.width.coerceAtLeast(1)
                    val fh = frameSize?.height?.coerceAtLeast(1) ?: view.height.coerceAtLeast(1)
                    val factor = minOf(1f, 640f / maxOf(fw, fh))
                    val w = (fw * factor).toInt().coerceAtLeast(1)
                    val h = (fh * factor).toInt().coerceAtLeast(1)
                    val stamp = runCatching { view.surfaceTexture?.timestamp }.getOrNull()
                    val playing = snapshot.phase == MoviePhase.PLAYING
                    if (copies.shouldCopy(frameCallback != null, view.isAvailable, stamp, w, h, playing, snapshot.positionMs)) {
                        view.getBitmap(w, h)?.let { frameCallback?.invoke(it.asImageBitmap()) }
                    }
                }
                delay(40)
            }
        }
    }
    LaunchedEffect(player, request.seekRevision) { player?.seek(request.sourceMs) }
    LaunchedEffect(player, request.rate, request.playing) { player?.setRate(request.rate); player?.setPlaying(request.playing) }
    LaunchedEffect(player, request.volume) { player?.setVolume(request.volume) }
    key(player) { AndroidView(factory = { ctx -> TextureView(ctx).also { texture = it; player?.attach(it) } }, modifier = modifier) }
}
