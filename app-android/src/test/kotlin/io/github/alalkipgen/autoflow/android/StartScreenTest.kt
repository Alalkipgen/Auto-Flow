package io.github.alalkipgen.autoflow.android

import kotlin.test.Test
import kotlin.test.assertEquals

/** The launch screen is chosen from the saved crash report and whether the app's wiring started, never by injecting first. */
class StartScreenTest {
    @Test fun aWiredAppWithNoReportOpens() {
        assertEquals(StartScreen.App, StartScreen.of(pending = null, wired = true))
    }

    @Test fun aReportFromLastTimeIsShownAndCanBeDismissed() {
        assertEquals(StartScreen.Crash("trace", canDismiss = true), StartScreen.of(pending = "trace", wired = true))
    }

    @Test fun aFailedWiringShowsItsReportAndStays() {
        assertEquals(StartScreen.Crash("wiring trace", canDismiss = false), StartScreen.of(pending = "wiring trace", wired = false))
    }

    @Test fun aFailedWiringWithoutAReportStillShowsTheCrashScreen() {
        assertEquals(StartScreen.Crash(null, canDismiss = false), StartScreen.of(pending = null, wired = false))
    }
}
