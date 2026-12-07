package io.github.alalkipgen.autoflow.ui

import java.io.File
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

/**
 * The screenshot folder [dir] (from its `AUTOFLOW_*_SHOTS_DIR` variable), or the test stops as **skipped** — never as
 * passed — when it is not set. The screenshot suites run in the nightly / manual Shots workflow.
 */
@OptIn(ExperimentalContracts::class)
internal fun assumeShots(dir: File?): File {
    contract { returns() implies (dir != null) }
    org.junit.Assume.assumeTrue("No screenshot folder set (AUTOFLOW_*_SHOTS_DIR): skipped", dir != null)
    return dir!!
}
