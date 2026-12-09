package io.github.alalkipgen.autoflow.ui.components

import io.github.alalkipgen.autoflow.ui.i18n.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.GlassShapes

/**
 * Play / Stop icon button (48 dp, label = description + tooltip) for one audio file; the player exists only while it
 * plays (none on desktop: [rememberSongPlayer] is null).
 */
@Composable
fun AudioPlayButton(path: String, playing: Boolean, onToggle: () -> Unit, glass: Boolean = false,
    glassIcon: androidx.compose.ui.graphics.vector.ImageVector = AfIcons.Fill.Volume,
    /** Glass while playing (Voice & Audio parts, `pause` Fill on [playingTone] = the cyan button); default: Stop. */
    playingIcon: androidx.compose.ui.graphics.vector.ImageVector = AfIcons.Fill.Square,
    playingTone: androidx.compose.ui.graphics.Color? = null) {
    if (!playing) {
        // Glass (Movie Recap block cards): a 40 dp speaker, so it is not taken for the picture's Play;
        // the take rows of a block pass [glassIcon] = play.
        if (glass) GlassIconButton(glassIcon, tr(UiText.AUDIO_PLAY), onToggle, size = GlassShapes.IconButtonHeader)
        else AfIconButton(AfIcons.Fill.Play, tr(UiText.AUDIO_PLAY), onToggle)
        return
    }
    val player = rememberSongPlayer(path)
    if (player == null) {
        AfText(tr(UiText.PLAYBACK_UNAVAILABLE), muted = true, size = 12.sp)
        LaunchedEffect(path) { kotlinx.coroutines.delay(2_000); onToggle() }
        return
    }
    LaunchedEffect(player) {
        playToEnd(player)
        onToggle()
    }
    if (glass) GlassIconButton(playingIcon, tr(UiText.AUDIO_STOP), { player.pause(); onToggle() }, size = GlassShapes.IconButtonHeader,
        selected = playingTone == null, tone = playingTone)
    else AfIconButton(AfIcons.Fill.Square, tr(UiText.AUDIO_STOP), { player.pause(); onToggle() }, selected = true)
}

/**
 * Plays [player] from the start and returns when it has stopped. A slow start (a big file, a busy disk) is waited for,
 * up to [startMs], before "not playing" is taken as the end.
 */
internal suspend fun playToEnd(player: SongPlayer, startMs: Long = 5_000) {
    player.seekTo(0)
    player.play()
    kotlinx.coroutines.withTimeoutOrNull(startMs) { while (!player.playing && player.positionMs <= 0) kotlinx.coroutines.delay(50) }
    while (player.playing) kotlinx.coroutines.delay(200)
}
