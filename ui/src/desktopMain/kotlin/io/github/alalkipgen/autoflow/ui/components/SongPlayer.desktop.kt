package io.github.alalkipgen.autoflow.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import java.io.File
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.FloatControl
import kotlin.math.log10

/** Desktop has no audio player yet (no VLC binding in the app); tap-to-sync says so. */
@Composable
actual fun rememberSongPlayer(path: String): SongPlayer? = null

/** A WAV clip through Java Sound, whole in memory (a voice's sample is a few hundred KB); null without a sound device. */
@Composable
actual fun rememberClipPlayer(path: String): SongPlayer? {
    val player = remember(path) { WavClipPlayer.open(path) }
    DisposableEffect(player) { onDispose { player?.release() } }
    return player
}

internal class WavClipPlayer private constructor(private val clip: Clip) : SongPlayer {
    override val positionMs: Long get() = clip.microsecondPosition / 1_000
    override val durationMs: Long? get() = (clip.microsecondLength / 1_000).takeIf { it > 0 }
    override val playing: Boolean get() = clip.isRunning
    override fun play() {
        if (clip.framePosition >= clip.frameLength) clip.framePosition = 0
        clip.start()
    }
    override fun pause() = clip.stop()
    override fun seekTo(ms: Long) { clip.microsecondPosition = ms.coerceAtLeast(0) * 1_000 }
    override fun setVolume(volume: Float) {
        val v = SongPlayerLevels.volume(volume) ?: return
        val gain = runCatching { clip.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl }.getOrNull() ?: return
        gain.value = (20 * log10(v.coerceAtLeast(0.0001f))).coerceIn(gain.minimum, gain.maximum)
    }
    fun release() = runCatching { clip.stop(); clip.close() }.let {}

    companion object {
        /** [path] as a playing-ready clip; null for a missing or unreadable file, or with no sound device. */
        fun open(path: String): WavClipPlayer? = runCatching {
            AudioSystem.getAudioInputStream(File(path)).use { stream -> AudioSystem.getClip().apply { open(stream) } }
        }.getOrNull()?.let(::WavClipPlayer)
    }
}
