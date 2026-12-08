package io.github.alalkipgen.autoflow.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import io.github.alalkipgen.autoflow.media.playback.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

actual val moviePlaybackSupported: Boolean = true
actual val moviePreviewAtOnce: Boolean = false

@Composable
actual fun MoviePlayback(path: String, request: MovieRequest, modifier: Modifier, vlcDir: String?, frameSize: androidx.compose.ui.unit.IntSize?, onFrame: ((androidx.compose.ui.graphics.ImageBitmap) -> Unit)?, onSnapshot: (MovieSnapshot) -> Unit) {
    // Finding and loading libVLC can take seconds: off the UI thread. The player opened is closed when the movie,
    // the VLC folder or muting changes or the preview goes, even when that happens while it was still opening.
    val opened by produceState<MovieOpen?>(null, path, vlcDir, request.muted) {
        value = null
        val result = withContext(NonCancellable + Dispatchers.IO) { DesktopMoviePlayer.open(path, vlcDir, request.muted) }
        try {
            value = result
            awaitCancellation()
        } finally {
            (result as? MovieOpen.Ready)?.player?.close()
            if (value === result) value = null
        }
    }
    val callback by rememberUpdatedState(onSnapshot)
    val frameCallback by rememberUpdatedState(onFrame)
    val player = (opened as? MovieOpen.Ready)?.player
    LaunchedEffect(opened) {
        when (val o = opened) {
            null -> Unit
            is MovieOpen.Unavailable -> callback(MovieSnapshot(phase = MoviePhase.FAILED, problem = o.reason))
            is MovieOpen.Ready -> while (true) {
                val snapshot = o.player.snapshot()
                callback(snapshot)
                if (snapshot.phase.stopped) break // a failed or closed player never changes again
                withContext(Dispatchers.Default) { delay(40) }
            }
        }
    }
    if (player == null) { Box(modifier); return }
    LaunchedEffect(player, request.seekRevision) { player.seek(request.sourceMs) }
    LaunchedEffect(player, request.rate, request.playing) { player.setRate(request.rate); player.setPlaying(request.playing) }
    LaunchedEffect(player, request.volume, request.playing) { player.setVolume(request.volume) } // VLC takes it once playing
    val frame by player.frames.collectAsState()
    val bitmap = remember(frame) {
        frame?.let { f ->
            org.jetbrains.skia.Image.makeRaster(ImageInfo(f.width, f.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), f.bgra, f.rowBytes).toComposeImageBitmap()
        }
    }
    LaunchedEffect(bitmap) { bitmap?.let { frameCallback?.invoke(it) } }
    Box(modifier) { bitmap?.let { Image(it, "Movie playback", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) } }
}
