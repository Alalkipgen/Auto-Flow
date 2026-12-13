package io.github.alalkipgen.autoflow.ai.registry

import io.github.alalkipgen.autoflow.ai.ImageProvider
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.recap.RpmPacers
import org.koin.core.module.dsl.onClose
import org.koin.core.module.dsl.withOptions
import org.koin.dsl.module

/**
 * Koin bindings for :ai. The host modules must provide [AiHost] and the parsed
 * [io.github.alalkipgen.autoflow.ai.config.ModelConfig]; a [UsageCounter] and a Gemini marks store are optional.
 */
val aiModule = module {
    single {
        ProviderRegistry(host = get(), config = get(), usage = getOrNull<UsageCounter>(),
            marks = getOrNull<io.github.alalkipgen.autoflow.ai.retry.GeminiMarksStore>()).also { r ->
            // Gemini keys: each key has its own request pacer.
            RpmPacers.keySlot = { r.geminiKeys.current() }
        }
    } withOptions {
        onClose { it?.close() }
    }
    single { get<ProviderRegistry>().geminiKeys }
    single<TextProvider> { get<ProviderRegistry>().text }
    single<ImageProvider> { get<ProviderRegistry>().image }
    single<TtsProvider> { get<ProviderRegistry>().tts }
    single<TranscribeProvider> { get<ProviderRegistry>().transcribe }
    // The copy-and-paste desk the Manual AI dialog shows.
    single { get<ProviderRegistry>().manualDesk }
    // Watch Mode (opt-in) — Gemini File API and the beat ledger's watch requests.
    single<io.github.alalkipgen.autoflow.ai.watch.WatchProvider> { get<ProviderRegistry>().watch }
    single<io.github.alalkipgen.autoflow.ai.files.FileStore> { get<ProviderRegistry>().files }
    // Read burned-in subtitles (no flag; Gemini for every language but Chinese on the device) — one sheet picture per request.
    single<io.github.alalkipgen.autoflow.ai.ocr.OcrProvider> { get<ProviderRegistry>().ocr }
    single { StoryboardGenerator(get()) }
    single {
        io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator(get(),
            get<io.github.alalkipgen.autoflow.ai.config.ModelConfig>().text.recapScript,
            getOrNull<io.github.alalkipgen.autoflow.ai.recap.ScriptPace>() ?: io.github.alalkipgen.autoflow.ai.recap.ScriptPace())
    }
    // Watch Mode's story outline over the approved beats (one text request).
    single { io.github.alalkipgen.autoflow.ai.watch.StoryOutlinePass(get()) }
    single { io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator(get()) }
    single { io.github.alalkipgen.autoflow.ai.dubbing.DubShortener(get()) }
    single { io.github.alalkipgen.autoflow.ai.lint.LintFixer(get()) }
    single { io.github.alalkipgen.autoflow.ai.recap.RecapShortener(get()) }
    // ✨ Check lines — the dub auditor (meaning, pronouns, Latin, length; suggestions only).
    single { io.github.alalkipgen.autoflow.ai.dubbing.DubAuditor(get()) }
    single { io.github.alalkipgen.autoflow.ai.lexicon.LexiconSuggester(get()) }
}
