package io.github.alalkipgen.autoflow.ui.di

import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ai.registry.AiHost
import io.github.alalkipgen.autoflow.ai.registry.ProviderRegistry
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.AppAiHost
import io.github.alalkipgen.autoflow.ui.settings.BundledConfig
import io.github.alalkipgen.autoflow.ui.settings.BackupModel
import io.github.alalkipgen.autoflow.ui.settings.LoadedModelConfig
import io.github.alalkipgen.autoflow.ui.settings.ProviderStatusModel
import io.github.alalkipgen.autoflow.ui.settings.SettingsModel
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.settings.loadModelConfig
import io.github.alalkipgen.autoflow.ui.settings.forPlatform
import io.github.alalkipgen.autoflow.ui.export.ExportModel
import io.github.alalkipgen.autoflow.ui.handoff.FlowHandoffModel
import io.github.alalkipgen.autoflow.ui.inbox.InboxModel
import io.github.alalkipgen.autoflow.ui.inbox.SharedInbox
import io.github.alalkipgen.autoflow.ui.input.InputModel
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.references.ReferencesModel
import io.github.alalkipgen.autoflow.ui.shots.ShotsModel
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardJobs
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardModel
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardService
import org.koin.core.module.dsl.onClose
import org.koin.core.module.dsl.withOptions
import org.koin.dsl.module

/**
 * App bindings shared by desktop and Android. The app module must bind the platform: [AppDirs],
 * `core.io.FileSystem`, `SecureStorage`, `Clipboard`, `UrlOpener`, `FilePicker`, `ToolLocator` and `BundledConfig`; then load
 * `aiModule` too, which takes [AiHost] and `ModelConfig` from here. Optional: `ProjectBackup` (Settings → Backup)
 * and `AppInfo` (Settings → About).
 */
/** The prompt set (the only one) with lint's syllable rate. */
private fun org.koin.core.scope.Scope.promptsV2(): io.github.alalkipgen.autoflow.ai.prompts.PromptsV2 =
    io.github.alalkipgen.autoflow.ai.prompts.PromptsV2(
        io.github.alalkipgen.autoflow.core.config.LintConfig.parse(getOrNull<BundledConfig>()?.configJson("lint.json")).maxSyllablesPerSecond)

/** Settings → AI's run budget as it is now (read at each Start); none set (or no settings) = no cap. */
private fun org.koin.core.scope.Scope.runBudget(): io.github.alalkipgen.autoflow.core.recap.RunBudget =
    getOrNull<SettingsStore>()?.state?.value?.budget() ?: io.github.alalkipgen.autoflow.core.recap.RunBudget()

val uiModule = module {
    // Every model scope below ends when the graph closes.
    single { UiScopes() } withOptions {
        onClose { it?.close() }
    }
    single {
        getOrNull<io.github.alalkipgen.autoflow.platform.SecureStorage>()?.let { io.github.alalkipgen.autoflow.ui.settings.removeRetiredSecrets(it) }
        SettingsStore(get(), get<AppDirs>().settings)
    }
    single { io.github.alalkipgen.autoflow.ui.settings.BuiltInFonts(get(), getOrNull<AppDirs>()?.let { joinPath(it.root, io.github.alalkipgen.autoflow.ui.settings.BuiltInFonts.DIR) }, get()) }
    single { UsageCounter(get(), get<AppDirs>().usage) }
    // Voice pace: each voice's measured syllables per second (Recap scripts, lint and clip matching).
    single { io.github.alalkipgen.autoflow.core.recap.VoicePaceStore(get(), get<AppDirs>().voicePace) }
    single { io.github.alalkipgen.autoflow.ai.retry.GeminiMarksStore(get(), get<AppDirs>().geminiMarks) }
    single { io.github.alalkipgen.autoflow.ai.recap.ScriptPace(get(), get<AppDirs>().scriptPace) }
    // Plot from Wikipedia: Find plot under the Story summary, two plain GETs to English Wikipedia named by the app's User-Agent.
    single { io.github.alalkipgen.autoflow.ai.meta.WikiPlot(io.github.alalkipgen.autoflow.ai.meta.KtorWikiGet(
        getOrNull<io.github.alalkipgen.autoflow.ui.settings.AppInfo>()?.version?.takeIf { it.isNotBlank() }
            ?.let { "AutoFlow/$it (https://github.com/Alalkipgen/Auto-Flow)" } ?: io.github.alalkipgen.autoflow.ai.meta.WikiPlot.USER_AGENT)) }
    // The repo's models.json, checked at most once a day by App; fetched only where the app module binds WebGet.
    single {
        io.github.alalkipgen.autoflow.ui.settings.RemoteModels(get(), get<AppDirs>().root, get(), getOrNull<io.github.alalkipgen.autoflow.ai.config.WebGet>(),
            getOrNull<io.github.alalkipgen.autoflow.ui.settings.AppInfo>()?.version.orEmpty(), { kotlin.time.Clock.System.now().toEpochMilliseconds() })
    }
    // The Download Page's latest.json, at most once a day; Home shows a newer version.
    single {
        io.github.alalkipgen.autoflow.ui.settings.UpdateCheck(get(), get<AppDirs>().root, get(), getOrNull<io.github.alalkipgen.autoflow.ai.config.WebGet>(),
            getOrNull<io.github.alalkipgen.autoflow.ui.settings.AppInfo>()?.version.orEmpty(), { kotlin.time.Clock.System.now().toEpochMilliseconds() })
    }
    single { loadModelConfig(get(), get<SettingsStore>().state.value.modelsConfigPath, get<io.github.alalkipgen.autoflow.ui.settings.RemoteModels>().lastGood(), get())
        .forPlatform(io.github.alalkipgen.autoflow.ui.ondevice.OnDeviceMaxPeakMb, io.github.alalkipgen.autoflow.ui.ondevice.OnDeviceOs,
            io.github.alalkipgen.autoflow.ui.ondevice.OnDevicePhoneClone) }
    single { get<LoadedModelConfig>().config }
    single<AiHost> {
        val edge = io.github.alalkipgen.autoflow.ui.voice.EdgeMp3Decoder(get(),
            getOrNull<AppDirs>()?.let { joinPath(it.root, io.github.alalkipgen.autoflow.ui.voice.EdgeMp3Decoder.DIR) }, { getOrNull<MediaTools>() })
        val koin = getKoin()
        AppAiHost(get(), get(), get(), get(), edge::wav) { id -> koin.getOrNull<io.github.alalkipgen.autoflow.ui.ondevice.VoicesOnDevice>()?.voice(id) }
    }
    single { ProviderStatusModel(get(), get()) }
    single { ProjectStore(get()) }
    single { ProjectIndex(get(), get<AppDirs>().projectsIndex) }
    single { CurrentProject() }
    factory {
        val index = get<ProjectIndex>()
        val recap = { getOrNull<io.github.alalkipgen.autoflow.ui.recap.RecapModel>() }
        val current = get<CurrentProject>()
        val storyboard = { getOrNull<StoryboardJobs>()?.state?.value }
        DashboardModel(get(), get(), index, get(), get(), current, get<AppDirs>().projectsHome, modelConfig = getOrNull(),
            deletion = getOrNull(), ai = getOrNull(), renders = getOrNull(), foregroundBusy = { key ->
                recap()?.foregroundVoiceRuns?.value?.any { index.canonical(it.dir) == key } == true ||
                    recap()?.state?.value?.let { it.projectDir != null && index.canonical(it.projectDir) == key && (it.busy || it.recording != null) } == true ||
                    (storyboard()?.takeIf { it.running != null }?.let { job ->
                        (job.gemini?.dir ?: current.state.value?.dir)?.let(index::canonical) == key
                    } == true)
            }, packages = getOrNull(), library = get(), app = getOrNull<io.github.alalkipgen.autoflow.ui.settings.AppInfo>()?.version.orEmpty(),
            // Remove the original voices is a new dub's default where on-device voice removal is offered.
            newDubOriginal = {
                if (getOrNull<io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals>()?.models.isNullOrEmpty()) io.github.alalkipgen.autoflow.core.model.DubOriginal()
                else io.github.alalkipgen.autoflow.core.model.DubOriginal(io.github.alalkipgen.autoflow.core.model.DubOriginal.REMOVE, 1.0)
            }, videoLength = { getOrNull<MediaTools>()?.videoDurationMs(it) },
            rewrap = getOrNull<MediaTools>()?.let { io.github.alalkipgen.autoflow.ui.projects.MovieRewrap.with(it) })
    }
    single { BackupModel(getOrNull(), get(), get(), get<UiScopes>().main(), filePicker = getOrNull(), appDirs = getOrNull(),
        language = { io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) }) }
    single { ProjectSession(get(), get(), get(), get(), rewrap = io.github.alalkipgen.autoflow.ui.projects.MovieRewrap.with(get())) }
    single { StoryboardService(get(), get()) }
    single { StoryboardJobs(get(), get<UiScopes>().main()) }
    single { MediaTools(get(), get(), getOrNull()) }
    // Link import: on where the platform binds a link lookup and a downloader; the dialog answers video picks.
    single {
        val config = get<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()
        val import = getOrNull<io.github.alalkipgen.autoflow.core.link.LinkLookup>()?.let { lookup ->
            getOrNull<io.github.alalkipgen.autoflow.core.link.LinkFiles>()?.let { files ->
                io.github.alalkipgen.autoflow.ui.link.LinkImport(lookup, files, get(), getOrNull(),
                    joinPath(get<AppDirs>().root, io.github.alalkipgen.autoflow.ui.link.LinkImport.DIR), config::linkSite)
            }
        }
        io.github.alalkipgen.autoflow.ui.link.LinkDialogHost(import, get<UiScopes>().main(),
            language = { io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.fromCode(getOrNull<SettingsStore>()?.state?.value?.uiLanguage) })
    }
    // The Lexicon speech uses — the library's entries + numbers as words while the open project has it on.
    single { io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon(get<io.github.alalkipgen.autoflow.core.library.LibraryStore>().lexicon, get(),
        io.github.alalkipgen.autoflow.core.text.NumberSpeech(io.github.alalkipgen.autoflow.core.config.SpeechConfig.parse(getOrNull<BundledConfig>()?.configJson("speech.json")).numbers)) }
    // Burmese lint pills; word lists from config/lint.json.
    single { io.github.alalkipgen.autoflow.ui.quality.LintChecks(io.github.alalkipgen.autoflow.core.text.BurmeseLint(
        io.github.alalkipgen.autoflow.core.config.LintConfig.parse(getOrNull<BundledConfig>()?.configJson("lint.json")),
        io.github.alalkipgen.autoflow.core.text.NumberSpeech(io.github.alalkipgen.autoflow.core.config.SpeechConfig.parse(getOrNull<BundledConfig>()?.configJson("speech.json")).numbers),
        // L11 pronoun pairs (dub lines with speakers) from config/pronouns.json.
        io.github.alalkipgen.autoflow.core.config.PronounConfig.parse(getOrNull<BundledConfig>()?.configJson("pronouns.json"))),
        get<io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon>().lexicon,
        // ✨ Fix flagged lines (one ID-locked request, suggestions applied per line).
        io.github.alalkipgen.autoflow.ui.quality.LintFixes(getOrNull<io.github.alalkipgen.autoflow.ai.lint.LintFixer>(), get<UiScopes>().main(),
            getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates())) }
    // ✨ Suggest pronunciations: the starter list first, then one approved request.
    single { io.github.alalkipgen.autoflow.ui.quality.LexiconSuggestions(get(), getOrNull<io.github.alalkipgen.autoflow.ai.lexicon.LexiconSuggester>(),
        io.github.alalkipgen.autoflow.core.config.LexiconStarter.parse(getOrNull<BundledConfig>()?.configJson("lexicon-starter.json")), get<UiScopes>().main(),
        getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates()) }
    // The timing strip's sound levels.
    single { io.github.alalkipgen.autoflow.ui.quality.TimingStrips(get(), getOrNull<MediaTools>(), joinPath(get<AppDirs>().root, "cache/timing-strip")) }
    // AudioCheck pills; thresholds from config/audio-check.json.
    single { io.github.alalkipgen.autoflow.ui.quality.AudioChecks(get(), getOrNull<MediaTools>(),
        io.github.alalkipgen.autoflow.core.config.AudioCheckConfig.parse(getOrNull<BundledConfig>()?.configJson("audio-check.json")), get<UiScopes>().background()) }
    single {
        val koin = getKoin()
        io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel(get(), get(), get(), picker = getOrNull(), scope = get<UiScopes>().main(),
            probe = io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel.probeWith(get()),
            extract = io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel.extractWith(get()),
            uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) },
            dubbingConfig = get<io.github.alalkipgen.autoflow.core.config.ToolsConfig>().dubbing,
            budget = { koin.getOrNull<SettingsStore>()?.state?.value?.budget() ?: io.github.alalkipgen.autoflow.core.recap.RunBudget() },
            rates = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(),
            voiceRate = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.voiceRate)
    }
    // ✨ Read back (every run asks first) with the transcription provider and the cost rates.
    single { io.github.alalkipgen.autoflow.ui.quality.ReadBacks(get(), getOrNull<io.github.alalkipgen.autoflow.ai.TranscribeProvider>(),
        get<io.github.alalkipgen.autoflow.core.config.ToolsConfig>().readBack,
        getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(), get<UiScopes>().background(),
        getOrNull<io.github.alalkipgen.autoflow.ui.ondevice.SpeechOnDevice>()?.let { io.github.alalkipgen.autoflow.ui.quality.DeviceReadBack(it, getOrNull(), get()) }) }
    // config/tools.json: tool project tunables; the defaults when the app does not ship the file.
    single { io.github.alalkipgen.autoflow.core.config.ToolsConfig.parse(get<BundledConfig>().toolsJson()) }
    single { io.github.alalkipgen.autoflow.ui.subtitles.SubtitleEditorModel(get(), get(), get<UiScopes>().main(), config = get()) }
    single { val koin = getKoin(); io.github.alalkipgen.autoflow.ui.dubbing.DubScriptModel(get(), get(), config = get(),
        budget = { koin.getOrNull<SettingsStore>()?.state?.value?.budget() ?: io.github.alalkipgen.autoflow.core.recap.RunBudget() },
        rates = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(),
        voiceRate = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.voiceRate) }
    single { io.github.alalkipgen.autoflow.ui.subtitles.SubtitleExportModel(get(), get(), getOrNull(), get<UiScopes>().main()) }
    single { io.github.alalkipgen.autoflow.ui.subtitles.ChatTranslateModel(get(), get(), getOrNull(), getOrNull(), get<UiScopes>().main(),
        uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) }, clipboard = getOrNull(),
        pronouns = get<io.github.alalkipgen.autoflow.ui.quality.LintChecks>().pronouns, syllablesPerSecond = promptsV2().maxSyllablesPerSecond) }
    single { io.github.alalkipgen.autoflow.ui.media.MediaTasks(getOrNull(), get<UiScopes>().main()) }
    single { io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber(get(), get(), getOrNull(), getOrNull(), config = get(),
        speech = getOrNull()) }
    // Read burned-in subtitles — ffmpeg cuts the sheets, the OCR provider reads them; or the device (Chinese).
    single { io.github.alalkipgen.autoflow.ui.subtitles.VideoOcr(get(), get(), getOrNull(), getOrNull<io.github.alalkipgen.autoflow.ai.ocr.OcrProvider>(),
        onDevice = getOrNull()) }
    single { io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateJob(get(), get(), getOrNull(), config = get(), promptsV2 = { promptsV2() },
        pronouns = get<io.github.alalkipgen.autoflow.ui.quality.LintChecks>().pronouns) }
    // The Elder tone (Edge voices), made with ffmpeg after TTS in Voice & Audio and Dubbing.
    single { io.github.alalkipgen.autoflow.ui.voice.ElderStyle(get(), io.github.alalkipgen.autoflow.ui.voice.VoiceCleanModel.ffmpegWith(get())) }
    single { io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakJob(get(), get(), getOrNull(), config = get(),
        lexicon = { get<io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon>().current() },
        edgeRpm = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.tts?.edge?.rpm ?: io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig().rpm,
        elder = getOrNull()) }
    single { io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakJob(get(), get(), getOrNull(), config = get(),
        lexicon = { get<io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon>().current() },
        edgeRpm = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.tts?.edge?.rpm ?: io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig().rpm,
        elder = getOrNull()) }
    single { io.github.alalkipgen.autoflow.ui.dubbing.DubShortenModel(getOrNull(), get<UiScopes>().main()) }
    // ✨ Find speakers (every run asks first) with the transcription provider, ffmpeg and the cost rates.
    single { io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakerJob(get(), get(), getOrNull<io.github.alalkipgen.autoflow.ai.TranscribeProvider>(),
        getOrNull<MediaTools>(), getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates()) }
    // Watch Mode's beat ledger (opt-in): the Gemini File API and watch requests, ffmpeg for the proxy, cost rates.
    single { io.github.alalkipgen.autoflow.ui.recap.WatchLedgerJob(get(), get(), getOrNull<io.github.alalkipgen.autoflow.ai.watch.WatchProvider>(),
        getOrNull<io.github.alalkipgen.autoflow.ai.files.FileStore>(), getOrNull<MediaTools>(), get<io.github.alalkipgen.autoflow.core.config.ToolsConfig>().watch,
        getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.watch ?: io.github.alalkipgen.autoflow.ai.config.WatchModels(),
        getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(),
        keys = getOrNull<io.github.alalkipgen.autoflow.ai.retry.GeminiKeys>()) }
    // The Story step's Beats card (opt-in); a change re-reads the Recap screen.
    single { val koin = getKoin(); io.github.alalkipgen.autoflow.ui.recap.WatchBeatsModel(get(), getOrNull(), getOrNull(), get<UiScopes>().main(),
        changed = { koin.getOrNull<io.github.alalkipgen.autoflow.ui.recap.RecapModel>()?.refresh() },
        // The budget per run of Settings → AI, read when the dialog opens.
        budget = { koin.getOrNull<SettingsStore>()?.state?.value?.budget() ?: io.github.alalkipgen.autoflow.core.recap.RunBudget() },
        // Shorts ideas → Copy times.
        clipboard = { koin.getOrNull<io.github.alalkipgen.autoflow.platform.Clipboard>()?.copyText(it) is io.github.alalkipgen.autoflow.platform.PlatformResult.Ok },
        // Shorts ideas → Save clip, on the media task queue.
        tasks = getOrNull(),
        // Little speech heard on the device suggests Watch — only with a VAD model already downloaded.
        speech = io.github.alalkipgen.autoflow.ui.recap.SpeechShareCheck(
            getOrNull<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles>()?.let { get<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore>() },
            { get<io.github.alalkipgen.autoflow.ui.settings.LoadedModelConfig>().config.onDevice },
            getOrNull<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines>(), getOrNull<MediaTools>(), get())) }
    // ✨ Check lines (every run asks first; answers saved per line in the project's .cache).
    single { io.github.alalkipgen.autoflow.ui.dubbing.DubAuditModel(get(), getOrNull(), get<UiScopes>().main(),
        getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(),
        get<io.github.alalkipgen.autoflow.ui.quality.LintChecks>().pronouns,
        io.github.alalkipgen.autoflow.core.config.LintConfig.parse(getOrNull<BundledConfig>()?.configJson("lint.json")).maxSyllablesPerSecond) }
    single { io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakersModel(get(), getOrNull(), getOrNull(), get<UiScopes>().main(), fs = get(), script = get(), library = getOrNull(), budget = { runBudget() }) }
    single { io.github.alalkipgen.autoflow.ui.dubbing.DubExportModel(get(), get(), get(), get<UiScopes>().main(), frames = getOrNull(), config = get(),
        share = getOrNull(), lexicon = { get<io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon>().current() },
        uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) }, library = getOrNull(), picker = getOrNull(),
        removals = getOrNull()) }
    single { io.github.alalkipgen.autoflow.ui.dubbing.DubVoiceModel(get(), getOrNull(), getOrNull(), get<UiScopes>().main(), config = get(),
        lexicon = { get<io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon>().current() },
        models = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.tts?.chainFor("my").orEmpty(),
        edgeVoices = io.github.alalkipgen.autoflow.ui.voice.EdgeVoices.offeredWith(getOrNull()),
        removals = getOrNull(), rates = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(), budget = { runBudget() }) }
    single { io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakModel(get(), getOrNull(), getOrNull(), get<UiScopes>().main(),
        rates = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(), budget = { runBudget() }) }
    single { io.github.alalkipgen.autoflow.ui.voice.VoiceExportModel(get(), get(), get(), get(), getOrNull(), get<UiScopes>().main()) }
    single {
        io.github.alalkipgen.autoflow.ui.voice.VoiceCleanModel(get(), get(), get(), getOrNull(), get(), get(), get(), get<UiScopes>().main(),
            probe = io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel.probeWith(get()),
            ffmpeg = io.github.alalkipgen.autoflow.ui.voice.VoiceCleanModel.ffmpegWith(get()),
            uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) },
            denoise = { get<io.github.alalkipgen.autoflow.ui.voice.DenoiseModel>().path })
    }
    // RNNoise's model, copied once into <app dir>/denoise/ when Speech (RNNoise) is first offered.
    single { io.github.alalkipgen.autoflow.ui.voice.DenoiseModel(get(), getOrNull<AppDirs>()?.let { joinPath(it.root, io.github.alalkipgen.autoflow.ui.voice.DenoiseModel.DIR) },
        getOrNull()) }
    single {
        io.github.alalkipgen.autoflow.ui.voice.VideoSoundModel(get(), get(), get(), getOrNull(), get(), get(), get(), get<UiScopes>().main(),
            probe = io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel.probeWith(get()),
            uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) })
    }
    // Voice & Audio → Separate voices and music, on the device.
    single {
        io.github.alalkipgen.autoflow.ui.voice.VoiceSplitModel(get(), get(), get(), getOrNull(), get(), get(),
            getOrNull<io.github.alalkipgen.autoflow.platform.FileShare>(), get<UiScopes>().main(),
            probe = io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel.probeWith(get()),
            uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) })
    }
    single { io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranscribeModel(get(), getOrNull(), getOrNull(), getOrNull(), get(), get<UiScopes>().main(),
        rates = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(),
        speech = getOrNull(), budget = { runBudget() }) }
    single { io.github.alalkipgen.autoflow.ui.subtitles.SubtitleOcrModel(get(), getOrNull(), getOrNull(), getOrNull(), get<UiScopes>().main(),
        rates = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(),
        onDevice = getOrNull(), budget = { runBudget() }) }
    single { io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateModel(get(), get(), getOrNull(), get(), get<UiScopes>().main(),
        rates = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.cost ?: io.github.alalkipgen.autoflow.ai.usage.CostRates(), budget = { runBudget() },
        chat = true) }
    // Quick Subtitles / Quick Dub drive the same step models.
    single { io.github.alalkipgen.autoflow.ui.quick.ProjectOpenRequests() }
    single {
        val settings = get<SettingsStore>()
        io.github.alalkipgen.autoflow.ui.quick.QuickRunModel(get(), getOrNull(), getOrNull(), getOrNull(), getOrNull(), getOrNull(), get<UiScopes>().main(),
            getOrNull(), { io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.fromCode(settings.state.value.uiLanguage) })
    }
    single { io.github.alalkipgen.autoflow.ui.voice.VoiceAudioModel(get(), get(), get(), get<UiScopes>().main(), library = getOrNull(),
        speech = { get<io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon>().current() },
        models = getOrNull<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()?.tts?.chainFor("my").orEmpty(),
        edgeVoices = io.github.alalkipgen.autoflow.ui.voice.EdgeVoices.offeredWith(getOrNull())) }
    single { io.github.alalkipgen.autoflow.ui.subtitles.SubtitleBurnModel(get(), get(), get(), frames = getOrNull(), media = getOrNull(), config = get(), share = getOrNull()) }
    // Export → Shorts in Movie Recap, Subtitles and Dubbing.
    single { io.github.alalkipgen.autoflow.ui.export.ShortsModel(get(), get(), getOrNull(), frames = getOrNull(), config = get()) }
    factory { InputModel(get(), get(), picker = getOrNull(), media = get(), transcribe = getOrNull(), uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) }) }
    factory { StoryboardModel(get(), get(), get(), media = get()) }
    factory { ShotsModel(get()) }
    factory { ReferencesModel(session = get(), clipboard = get(), urlOpener = get(), filePicker = get(), uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) }) }
    factory { InboxModel(session = get(), fs = get()) }
    single { SharedInbox(get(), get(), joinPath(get<AppDirs>().projectsHome ?: get<AppDirs>().root, SharedInbox.DIR_NAME)) }
    factory {
        val cfg = get<io.github.alalkipgen.autoflow.ai.config.ModelConfig>()
        FlowHandoffModel(
            session = get(),
            clipboard = get(),
            urlOpener = get(),
            filePicker = get(),
            flowUrl = cfg.flow.url,
            uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) },
            creditHintFast = cfg.flow.creditsHint["fast"] ?: 20,
            creditHintQuality = cfg.flow.creditsHint["quality"] ?: 100,
            fs = get(),
            fileShare = getOrNull(),
            media = get(),
        )
    }
    // Movie Recap: a single, so copying / finding scenes keeps going off-screen.
    // Exact frames: one recap job + still renderer shared by the Recap Style preview and Export.
    single { io.github.alalkipgen.autoflow.ui.export.RecapFrames(get(), get(), get(), media = getOrNull(), builtInFonts = getOrNull(), lexicon = get<io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon>().lexicon, previewCacheDir = joinPath(get<AppDirs>().root, "cache/export-preview"), smartFit = get<io.github.alalkipgen.autoflow.core.config.ToolsConfig>().smartFit, subtitles = get<io.github.alalkipgen.autoflow.core.config.ToolsConfig>().subtitles) }
    single { io.github.alalkipgen.autoflow.ui.recap.RecapModel(get(), get(), get(), picker = getOrNull(), scope = get<UiScopes>().main(), generator = getOrNull(), tts = getOrNull(), recorder = getOrNull(), library = getOrNull(), frames = getOrNull(), jobs = getOrNull(), lexicons = get<io.github.alalkipgen.autoflow.ui.quality.SpeechLexicon>().lexicon, modelConfig = get(), transcriber = getOrNull(), usage = getOrNull(), uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) }, thumbnailCacheDir = joinPath(get<AppDirs>().root, "cache/scene-thumbnails-v1"), smartFit = get<io.github.alalkipgen.autoflow.core.config.ToolsConfig>().smartFit, subtitles = get<io.github.alalkipgen.autoflow.core.config.ToolsConfig>().subtitles, promptsV2 = { promptsV2() }, outliner = getOrNull(), removals = getOrNull(), budget = { runBudget() }, speech = getOrNull(), shortener = getOrNull(), wiki = getOrNull(), voicePace = getOrNull()) }
    single { io.github.alalkipgen.autoflow.ui.memory.StoryMemoryModel(get()) }
    // Render packages; the app modules bind RenderPackages (JvmRenderPackages on desktop and Android).
    single { io.github.alalkipgen.autoflow.ui.pack.RenderPackageModel(get(), get(), getOrNull(), getOrNull(),
        lexicon = { get<io.github.alalkipgen.autoflow.core.library.LibraryStore>().lexicon.value }, share = getOrNull(), scope = get<UiScopes>().main(),
        app = getOrNull<io.github.alalkipgen.autoflow.ui.settings.AppInfo>()?.version.orEmpty(),
        length = { getOrNull<MediaTools>()?.videoDurationMs(it) },
        packageSound = getOrNull<MediaTools>()?.let { m -> { video, out, lead -> m.packageSound(video, out, lead) } }) }
    single { io.github.alalkipgen.autoflow.ui.export.MvCaptionsModel(get(), getOrNull(), get<UiScopes>().main(), config = get()) }
    single { ExportModel(get(), get(), get(), queue = getOrNull(), share = getOrNull(), battery = getOrNull(), scope = get<UiScopes>().main(), clipboard = getOrNull(), builtInFonts = getOrNull(), frames = getOrNull(), config = get(),
        library = getOrNull(), picker = getOrNull(), uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) },
        // Lint, AudioCheck and read-back in the pre-flight.
        quality = io.github.alalkipgen.autoflow.ui.export.PreflightQuality(get(),
            lint = { getOrNull<io.github.alalkipgen.autoflow.ui.quality.LintChecks>() },
            audio = { getOrNull<io.github.alalkipgen.autoflow.ui.quality.AudioChecks>() },
            readBack = { getOrNull<io.github.alalkipgen.autoflow.ui.quality.ReadBacks>() }),
        // Recap → Remove the movie's voices.
        removals = getOrNull(), voicePace = getOrNull()) }
    single { io.github.alalkipgen.autoflow.ui.jobs.RenderHistory(get(), get<AppDirs>().root) }
    // DESIGN.md: row thumbnails, app cache only; they wait while an export runs.
    single { io.github.alalkipgen.autoflow.ui.media.MediaThumbnails(get(), get(), joinPath(get<AppDirs>().root, "cache/media-thumbnails-v1"),
        busy = { getOrNull<ExportModel>()?.state?.value?.busy == true }) }
    // Library
    single { io.github.alalkipgen.autoflow.core.library.LibraryStore(get(), get<AppDirs>().library) }
    single { io.github.alalkipgen.autoflow.ui.library.LibraryModel(get(), get(), get<UiScopes>().main(), fs = get(),
        edgeVoices = io.github.alalkipgen.autoflow.ui.voice.EdgeVoices.offeredWith(getOrNull())) }
    // On-device model files in <app folder>/models; the app modules bind ModelFiles.
    single { io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore(get(), get<AppDirs>().models, get()) }
    // On-device voice removal — its three models on demand, a free-memory check, the queue task.
    single { io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals(
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles>()?.let { get<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore>() },
        { get<io.github.alalkipgen.autoflow.ui.settings.LoadedModelConfig>().config.onDevice },
        getOrNull<io.github.alalkipgen.autoflow.media.render.MemoryReader>(), get<UiScopes>().main()) }
    // On-device speech (Chinese) and burned-in subtitles (Chinese) — models on request.
    single { io.github.alalkipgen.autoflow.ui.ondevice.SpeechOnDevice(
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles>()?.let { get<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore>() },
        { get<io.github.alalkipgen.autoflow.ui.settings.LoadedModelConfig>().config.onDevice },
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines>(), get<UiScopes>().main(),
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.DeviceReader>()) }
    single { io.github.alalkipgen.autoflow.ui.ondevice.OcrOnDevice(
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles>()?.let { get<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore>() },
        { get<io.github.alalkipgen.autoflow.ui.settings.LoadedModelConfig>().config.onDevice },
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines>(), get<UiScopes>().main(),
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.DeviceReader>()) }
    // Burmese voices on this device (Nara Mini) — one voice downloaded at a time, from the voice pickers.
    single { io.github.alalkipgen.autoflow.ui.ondevice.VoicesOnDevice(
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles>()?.let { get<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore>() },
        { get<io.github.alalkipgen.autoflow.ui.settings.LoadedModelConfig>().config.onDevice },
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines>(), get<UiScopes>().main(),
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.DeviceReader>()) }
    // My voice: the cloned voice's reference clip, chosen after the consent line and kept on this device only.
    single { io.github.alalkipgen.autoflow.ui.ondevice.MyVoice(
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles>()?.let { get<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore>() },
        get(), getOrNull(), { getOrNull<MediaTools>() }, get<UiScopes>().main(),
        uiLanguage = { UiLanguage.fromCode(get<SettingsStore>().state.value.uiLanguage) }) }
    // Settings → Models → On-device models: size and Remove per model; the cards that use one read their files again.
    single { io.github.alalkipgen.autoflow.ui.ondevice.OnDeviceModelsManager(
        getOrNull<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles>()?.let { get<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore>() },
        { get<io.github.alalkipgen.autoflow.ui.settings.LoadedModelConfig>().config.onDevice }) {
        getOrNull<io.github.alalkipgen.autoflow.ui.ondevice.SpeechOnDevice>()?.refresh()
        getOrNull<io.github.alalkipgen.autoflow.ui.ondevice.OcrOnDevice>()?.refresh()
        getOrNull<io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals>()?.refresh()
        getOrNull<io.github.alalkipgen.autoflow.ui.ondevice.VoicesOnDevice>()?.refresh()
    } }
    // Settings → Diagnostics → Check everything; one report per app session.
    single {
        val registry = get<ProviderRegistry>()
        val dirs = get<AppDirs>()
        val settings = get<SettingsStore>()
        io.github.alalkipgen.autoflow.ui.settings.CheckEverything(get(), get(), get(),
            { listOfNotNull(dirs.root, dirs.projectsHome ?: settings.state.value.projectsDir) }, get(),
            { slot -> registry.testGeminiKey(slot) }, registry::testEdgeVoice,
            geminiTts = { registry.testGeminiTts() },
            onDevice = getOrNull<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles>()?.let { get() })
    }
    // Settings → Diagnostics → Diagnostic report (no keys).
    single {
        val registry = get<ProviderRegistry>()
        io.github.alalkipgen.autoflow.ui.settings.DiagnosticReport(get(), get(), get(), get(), get<AppDirs>().root, get(),
            getOrNull(), getOrNull(), getOrNull(), { getOrNull<io.github.alalkipgen.autoflow.core.recap.AiJobRunner>()?.jobs?.value.orEmpty() }, { registry.retired.ids.value },
            getOrNull(), getOrNull())
    }
    factory {
        val registry = get<ProviderRegistry>()
        val dirs = getOrNull<AppDirs>()
        val fs = get<FileSystem>()
        SettingsModel(
            get(), get(), get(), get(), get(), get(), get(), get(), testKeyCall = { slot -> registry.testGeminiKey(slot) }, ffmpegRunner = getOrNull(),
            testTtsCall = { registry.testGeminiTts() },
            saveTtsSample = { bytes ->
                dirs?.let { d ->
                    runCatching { joinPath(d.root, "tts-test.wav").also { fs.createDirectories(d.root); fs.writeDurably(it, bytes) } }.getOrNull()
                }
            },
            builtInFonts = getOrNull(),
            checkEverything = getOrNull(),
            diagnosticReport = getOrNull(),
            geminiKeys = registry.geminiKeys,
            keptFiles = dirs?.let { io.github.alalkipgen.autoflow.ui.settings.SettingsFiles(fs, it.root) },
        )
    }
}
