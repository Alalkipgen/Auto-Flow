package io.github.alalkipgen.autoflow.ui.components

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The phone Edit / Preview toggle: offered while a narrow pane shows it; an extra withdraw never hides a later offer. */
class ProjectPreviewPageTest {
    @Test fun anExtraWithdrawDoesNotHideTheNextOffer() {
        val page = ProjectPreviewPage()
        page.withdraw()
        page.withdraw()
        assertFalse(page.available)
        page.offer()
        assertTrue(page.available, "one offer after two extra withdraws still shows the toggle")
        page.shown = true
        page.withdraw()
        assertFalse(page.available)
        assertFalse(page.shown, "the last withdraw goes back to Edit")
    }
}
