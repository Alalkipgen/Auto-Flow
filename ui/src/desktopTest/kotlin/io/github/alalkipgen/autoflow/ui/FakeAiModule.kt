package io.github.alalkipgen.autoflow.ui

import io.github.alalkipgen.autoflow.ai.ImageProvider
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeFiles
import io.github.alalkipgen.autoflow.ai.fake.FakeImageProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeOcrProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeWatchProvider
import io.github.alalkipgen.autoflow.ai.files.FileStore
import io.github.alalkipgen.autoflow.ai.ocr.OcrProvider
import io.github.alalkipgen.autoflow.ai.watch.WatchProvider
import org.koin.dsl.module

/**
 * Offline answers for every AI call of a wired app graph, for tests only: listed after `aiModule`, it replaces the
 * providers `aiModule` binds, so a flow runs without a key or network. The app itself has no offline mode.
 */
fun fakeAiModule(delayMs: Long = 400) = module {
    single<TextProvider> { FakeTextProvider(delayMs) }
    single<ImageProvider> { FakeImageProvider(delayMs) }
    single<TtsProvider> { FakeTtsProvider(delayMs) }
    single<TranscribeProvider> { FakeTranscribeProvider(delayMs) }
    single<WatchProvider> { FakeWatchProvider() }
    single<FileStore> { FakeFiles(now = { kotlin.time.Clock.System.now().toEpochMilliseconds() }) }
    single<OcrProvider> { FakeOcrProvider() }
}
