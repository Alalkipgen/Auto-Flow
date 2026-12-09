package io.github.alalkipgen.autoflow.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

/** ▶ on a take: a player that starts late is waited for; a stop ends it; one that never starts gives up. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayToEndTest {
    /** Plays from [startsAt] until [endsAt] (test time, ms); [endsAt] null = never starts. */
    private class Late(val scope: TestScope, val startsAt: Long, val endsAt: Long?) : SongPlayer {
        var plays = 0
        override val positionMs: Long get() = if (playing) scope.currentTime - startsAt else 0
        override val durationMs: Long? = null
        override val playing: Boolean get() = endsAt != null && scope.currentTime in startsAt until endsAt
        override fun play() { plays++ }
        override fun pause() {}
        override fun seekTo(ms: Long) {}
    }

    @Test fun aSlowStartIsWaitedForAndTheEndEndsIt() = runTest {
        val p = Late(this, startsAt = 800, endsAt = 3_000)
        playToEnd(p)
        assertTrue(currentTime >= 3_000, "it ran until the take ended, not until the first check at $currentTime ms")
        assertEquals(1, p.plays)
    }

    @Test fun aPlayerThatNeverStartsGivesUp() = runTest {
        playToEnd(Late(this, startsAt = 0, endsAt = null), startMs = 5_000)
        assertTrue(currentTime in 5_000..5_500, "gave up after the start wait: $currentTime ms")
    }
}
