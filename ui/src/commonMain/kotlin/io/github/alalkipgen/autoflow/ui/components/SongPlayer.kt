package io.github.alalkipgen.autoflow.ui.components

import androidx.compose.runtime.Composable

/** Plays the song for tap-to-sync. Read [positionMs] often (it is not Compose state). */
interface SongPlayer {
    val positionMs: Long

    /** Song length, or null until it is known. */
    val durationMs: Long?
    val playing: Boolean
    fun play()
    fun pause()
    fun seekTo(ms: Long)

    /** Playback rate with the pitch kept (a SmartFit SPEED take in the live preview); ignored where unsupported. */
    fun setSpeed(speed: Float) {}

    /** 0–1 (the music bed at its mix volume). */
    fun setVolume(volume: Float) {}
}

/** A player for the audio file at [path], released with the composition; null where audio playback is unsupported. */
@Composable
expect fun rememberSongPlayer(path: String): SongPlayer?

/**
 * A player for a short WAV clip at [path] (a voice's sample), released with the composition: the song player where
 * there is one, else the computer's own sound (Java Sound); null where nothing can play it (no sound device).
 */
@Composable
expect fun rememberClipPlayer(path: String): SongPlayer?

/** The values a [SongPlayer] passes on to its engine; null (keep the current one) when the value is not a number. */
object SongPlayerLevels {
    /** 0–1, as [SongPlayer.setVolume] takes it. */
    fun volume(volume: Float): Float? = volume.takeIf { it.isFinite() }?.coerceIn(0f, 1f)

    /** 0.5–2, as [SongPlayer.setSpeed] takes it. */
    fun speed(speed: Float): Float? = speed.takeIf { it.isFinite() }?.coerceIn(0.5f, 2f)
}
