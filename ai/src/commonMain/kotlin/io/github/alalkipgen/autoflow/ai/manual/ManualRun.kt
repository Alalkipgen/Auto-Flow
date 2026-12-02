package io.github.alalkipgen.autoflow.ai.manual

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * C-5 (D-198): "Manual AI — copy the request, paste the answer" chosen on one confirm card. A text run started inside
 * `withContext(ManualRun.of(true))` asks the [ManualDesk] instead of the text service picked in Settings (fakes still
 * win); every other run is unchanged. Sound and picture calls (Transcribe, voices, read-back, Watch) never look at it.
 */
class ManualRun : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ManualRun> {
        /** The context for one run: [ManualRun] when [manual], else nothing. */
        fun of(manual: Boolean): CoroutineContext = if (manual) ManualRun() else EmptyCoroutineContext
    }
}
