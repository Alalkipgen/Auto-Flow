package io.github.alalkipgen.autoflow.ui.projects

import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.core.CoreError
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.ProjectCompat
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.recap.QuickRecap
import io.github.alalkipgen.autoflow.core.recap.RecapMigration
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.ProjectFolderDeletion
import io.github.alalkipgen.autoflow.platform.ProjectFolderDeletion.Refusal
import io.github.alalkipgen.autoflow.platform.ProjectFolderDeletion.Result
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.RenderPackages
import io.github.alalkipgen.autoflow.ui.pack.ConfigOnly
import io.github.alalkipgen.autoflow.ui.pack.LeftOutVideo
import io.github.alalkipgen.autoflow.ui.pack.RenderPlan
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The project the pipeline screens work on: its folder and the last saved `project.json`. */
data class OpenProject(val dir: String, val project: Project)

/** Holder shared by all screens; set by the Dashboard. */
class CurrentProject {
    private val _state = MutableStateFlow<OpenProject?>(null)
    val state: StateFlow<OpenProject?> = _state.asStateFlow()

    fun set(open: OpenProject?) {
        _state.value = open
    }
}

/** [missing] = the folder or its `project.json` is gone; the row offers "Remove from list". */
data class DashboardRow(val entry: ProjectEntry, val missing: Boolean)

data class RemovedProject(val dir: String, val id: String, val name: String)

data class DashboardUiState(val rows: List<DashboardRow>, val removed: List<RemovedProject>,
    val message: String? = null, val notice: UiNotice? = null, val newer: List<NewerProjectEntry> = emptyList())

/**
 * A Config only package waiting for its [wanted] videos before it is unpacked into [dest], or over the project at [over];
 * [problem] = why a choice was refused.
 */
data class PackageVideos(val zip: String, val dest: String, val wanted: List<LeftOutVideo>,
    val problem: UiNotice? = null, val busy: Boolean = false, val over: String? = null)

/**
 * Open package over project: the package's project is already at [target] ([name] its folder). Replace it or open the
 * package as a copy; [changed] = the project here was saved after the package was made (or the package does not say).
 */
data class PackageOver(val zip: String, val dest: String, val target: String, val name: String, val changed: Boolean,
    val wanted: List<LeftOutVideo>, val problem: UiNotice? = null,
    /** The app version that made the package (a VM's return) when it is not this one; the dialog says so. */
    val otherApp: String? = null)

/**
 * Dashboard logic (DESIGN.md): project list, New Music Video, Open folder. With a [projectsHome] (Android)
 * new projects always go there, nobody picks a folder, and project folders found there join the list on [refresh]
 * (after a lost `projects.json` or a restored backup).
 */
class DashboardModel(
    private val fs: FileSystem,
    private val store: ProjectStore,
    private val index: ProjectIndex,
    private val settings: SettingsStore,
    private val picker: FilePicker,
    private val current: CurrentProject,
    val projectsHome: String? = null,
    private val modelConfig: ModelConfig? = null,
    private val deletion: ProjectFolderDeletion? = null,
    private val ai: AiJobRunner? = null,
    private val renders: RenderQueue? = null,
    private val foregroundBusy: (String) -> Boolean = { false },
    private val packages: io.github.alalkipgen.autoflow.platform.RenderPackages? = null,
    private val library: io.github.alalkipgen.autoflow.core.library.LibraryStore? = null,
    /** A new Dubbing project's original sound — Remove the original voices where the device offers it. */
    private val newDubOriginal: () -> io.github.alalkipgen.autoflow.core.model.DubOriginal = { io.github.alalkipgen.autoflow.core.model.DubOriginal() },
    /** A video's length (ffprobe): Open package checks a Config only package's videos by size and length. */
    private val videoLength: suspend (String) -> Long? = { null },
    /** Rewraps an owner's original `.ts` chosen for a Config only package, as import did. */
    private val rewrap: MovieRewrap? = null,
    /** This app's version: a package made by another version says so before Replace. */
    private val app: String = "",
) {
    private val _state = MutableStateFlow(snapshot(index.problem))
    val state: StateFlow<DashboardUiState> = _state.asStateFlow()
    private val _packageVideos = MutableStateFlow<PackageVideos?>(null)
    /** Open package of a Config only package that waits for its videos; null otherwise. */
    val packageVideos: StateFlow<PackageVideos?> = _packageVideos.asStateFlow()
    private val _packageOver = MutableStateFlow<PackageOver?>(null)
    /** Open package of a project that is already here, waiting for Replace or Open as copy; null otherwise. */
    val packageOver: StateFlow<PackageOver?> = _packageOver.asStateFlow()

    /** Where new projects go by default: the projects home, else the last folder used. */
    val lastParent: String? get() = projectsHome ?: settings.state.value.projectsDir

    /** Creates `<parent>/<name>.autoflow` with the default ratio / clip length from Settings, then opens it. */
    fun createMusicVideo(parent: String, name: String): Boolean = create(parent, name, Mode.MUSIC_VIDEO)

    /**
     * New Movie Recap: like [createMusicVideo], but only with the rights tick, which is
     * kept in `recap.rightsConfirmed`.
     */
    /**
     * Creates a Movie Recap project pre-wired for the Quick Recap wizard.
     * Uses [lastParent] so the user is not prompted for a folder.
     * Returns false with a message if no parent is known.
     * [watch] (opt-in, no flag): the recap starts in Watch Mode with no beats yet (`recap.watch`
     * without a ledger), so the same gates hold — ✨ Watch the video asks first, and no script, voice or render runs
     * until the user approves the beats ([io.github.alalkipgen.autoflow.core.workflow.WorkflowRules.canUseLedger]).
     */
    fun createQuickRecap(targetMs: Long, style: RecapStyle, watch: Boolean = false): Boolean {
        val parent = lastParent ?: return fail(UiText.PROJECT_PARENT_REQUIRED)
        val name = freeName(parent, "Quick Recap")
        return create(parent, name, Mode.MOVIE_RECAP) { project ->
            val quickJson = CoreJson.encodeToJsonElement(QuickRecap.serializer(), QuickRecap(targetMs = targetMs, style = style))
            project.copy(
                recap = RecapV2(
                    rightsConfirmed = true,
                    // A new project uses Recommended fit for every block without a saved choice.
                    fitDefaults = io.github.alalkipgen.autoflow.core.recap.FitDefaults.RECOMMENDED,
                    // The chosen length is the recap's own target (what the Scenes header, the fit check
                    // and the target chips read), not only a copy inside the Quick Recap state.
                    targetMs = targetMs,
                    quick = quickJson,
                    watch = if (watch) io.github.alalkipgen.autoflow.core.watch.RecapWatch() else null,
                )
            )
        }
    }

    /** [base], or "[base] 2", "[base] 3"… when that project folder is already taken. */
    private fun freeName(parent: String, base: String): String {
        var name = base
        var n = 2
        while (fs.exists(joinPath(parent.trimEnd('/'), projectFolderName(name)))) name = "$base ${n++}"
        return name
    }

    /** New Subtitles project: automatic free name, no naming dialog or settings form; then opens it. */
    fun createSubtitles(parent: String, name: String): Boolean = create(parent, freeName(parent, name), Mode.SUBTITLES)

    /** New Dubbing project: a Subtitles-shaped project with an empty `project.dubbing`; then opens it. */
    fun createDubbing(parent: String, name: String): Boolean =
        create(parent, freeName(parent, name), Mode.DUBBING) { it.copy(dubbing = io.github.alalkipgen.autoflow.core.model.DubbingTool(original = newDubOriginal())) }

    /** New Voice & Audio project at its first real step: automatic free name, the task's state; then opens it. */
    fun createVoice(parent: String, name: String, voice: io.github.alalkipgen.autoflow.core.model.VoiceTool): Boolean =
        create(parent, freeName(parent, name), Mode.VOICE_AUDIO) { it.copy(voice = voice) }

    fun createMovieRecap(parent: String, name: String, rightsConfirmed: Boolean): Boolean {
        if (!rightsConfirmed) return fail(UiText.PROJECT_RIGHTS_REQUIRED)
        return create(parent, name, Mode.MOVIE_RECAP) {
            it.copy(recap = RecapV2(rightsConfirmed = true, fitDefaults = io.github.alalkipgen.autoflow.core.recap.FitDefaults.RECOMMENDED))
        }
    }

    private fun create(parent: String, name: String, mode: Mode, init: (Project) -> Project = { it }): Boolean {
        if (name.isBlank()) return fail(UiText.PROJECT_NAME_REQUIRED)
        if (parent.isBlank()) return fail(UiText.PROJECT_DEST_REQUIRED)
        val dir = joinPath(parent.trimEnd('/'), projectFolderName(name))
        val defaults = settings.state.value
        val created = store.create(dir, name, mode, ProjectSettings(ratio = defaults.defaultRatio, clipMs = defaults.defaultClipMs))
        val project = when (created) {
            is CoreResult.Ok -> init(created.value).let { p -> if (p == created.value) created else store.save(dir, p) }
            is CoreResult.Err -> created
        }
        return when (project) {
            is CoreResult.Ok -> {
                if (projectsHome == null) settings.update { it.copy(projectsDir = parent) }
                opened(dir, project.value)
            }
            is CoreResult.Err -> fail(project.error.notice())
        }
    }

    suspend fun pickParent(): String? = when (val r = picker.pickFolder(UiText.PROJECT_SAVE_FOLDER.text(UiLanguage.fromCode(settings.state.value.uiLanguage)), lastParent)) {
        is PlatformResult.Ok -> r.value
        is PlatformResult.Failed -> null.also { fail(r.reason) }
        is PlatformResult.Unsupported -> null.also { fail(r.reason) }
    }

    /** "Open folder": any project folder, also ones not in the list yet. */
    suspend fun openFolder(): Boolean = when (val r = picker.pickFolder(UiText.PROJECT_OPEN_FOLDER.text(UiLanguage.fromCode(settings.state.value.uiLanguage)), lastParent)) {
        is PlatformResult.Ok -> r.value?.let(::open) ?: false
        is PlatformResult.Failed -> fail(r.reason)
        is PlatformResult.Unsupported -> fail(r.reason)
    }

    val opensPackages: Boolean get() = packages != null

    /**
     * "Open package": a render package (or any backup zip) is unpacked into the projects home — on the
     * desktop the last projects folder, else a folder the user picks — never over an existing folder; its pronunciation
     * fixes missing from the Library are added ([RenderPlan.mergeLexicon]); then
     * the first project opens and any others are listed. A Config only package first asks for its videos ([packageVideos],
     * then [choosePackageVideos]); nothing is unpacked before they are found. A render package whose project is already
     * listed asks first ([packageOver]): Replace or Open as copy.
     */
    suspend fun openPackage(): Boolean {
        val p = packages ?: return false
        val language = UiLanguage.fromCode(settings.state.value.uiLanguage)
        val zip = when (val r = picker.pickFiles(UiText.PACKAGE_PICKER.text(language), extensions = setOf("zip"))) {
            is PlatformResult.Ok -> r.value.firstOrNull() ?: return false
            is PlatformResult.Failed -> return fail(r.reason)
            is PlatformResult.Unsupported -> return fail(r.reason)
        }
        val dest = lastParent ?: pickParent() ?: return false
        val plan = (p.read(zip, RenderPlan.FILE) as? PlatformResult.Ok)?.value?.let { RenderPlan.decode(it) }
        val wanted = plan?.leftOut.orEmpty()
        // A newer app's project format cannot be read here: refused before anything is unpacked.
        if (newerFormat(p, zip)) return fail(UiNotice(UiText.PACKAGE_NEWER, "app" to (plan?.app?.ifEmpty { null } ?: "?")))
        // A render package holds one project; when that project is here, ask before anything is unpacked.
        here(p, zip, plan)?.let { (dir, project) ->
            val other = plan?.app?.takeIf { app.isNotEmpty() && it.isNotEmpty() && it != app }
            _packageOver.value = PackageOver(zip, dest, dir, dir.trimEnd('/').substringAfterLast('/'), ConfigOnly.changed(project, plan), wanted,
                otherApp = other)
            return false
        }
        if (wanted.isNotEmpty()) {
            _packageVideos.value = PackageVideos(zip, dest, wanted)
            return false
        }
        return unpackAndOpen(p, zip, dest, emptyList())
    }

    /** Picks the files for [packageVideos], checks each by size and length, then unpacks the package with them. */
    suspend fun choosePackageVideos(): Boolean {
        val ask = _packageVideos.value?.takeIf { !it.busy } ?: return false
        val p = packages ?: return false
        val language = UiLanguage.fromCode(settings.state.value.uiLanguage)
        val files = when (val r = picker.pickFiles(UiText.PACKAGE_VIDEOS_PICKER.text(language), ProjectSession.MOVIE_EXTENSIONS, multiple = ask.wanted.size > 1)) {
            is PlatformResult.Ok -> r.value.ifEmpty { return false }
            is PlatformResult.Failed -> { _packageVideos.value = ask.copy(problem = UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason)); return false }
            is PlatformResult.Unsupported -> { _packageVideos.value = ask.copy(problem = UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason)); return false }
        }
        _packageVideos.value = ask.copy(busy = true, problem = null)
        val match = try {
            ConfigOnly.match(ask.wanted, files, fs, videoLength)
        } catch (e: kotlinx.coroutines.CancellationException) {
            _packageVideos.value = ask
            throw e
        } catch (e: Exception) {
            _packageVideos.value = ask.copy(problem = UiNotice(UiText.RESULT_DETAIL, "detail" to (e.message ?: e::class.simpleName.orEmpty())))
            return false
        }
        if (match !is ConfigOnly.Match.Ok) {
            _packageVideos.value = ask.copy(problem = ConfigOnly.notice(match))
            return false
        }
        _packageVideos.value = null
        return ask.over?.let { replaceAndOpen(p, ask.zip, it, match.files) } ?: unpackAndOpen(p, ask.zip, ask.dest, match.files)
    }

    fun cancelPackageVideos() {
        if (_packageVideos.value?.busy != true) _packageVideos.value = null
    }

    /** The package's `project.json` is in a format newer than this app reads ([Project.SCHEMA_VERSION]). */
    private suspend fun newerFormat(p: RenderPackages, zip: String): Boolean {
        val bytes = (p.read(zip, ProjectStore.PROJECT_FILE) as? PlatformResult.Ok)?.value ?: return false
        val version = runCatching { CoreJson.parseToJsonElement(bytes.decodeToString()).jsonObject["schemaVersion"]?.jsonPrimitive?.content?.toInt() }.getOrNull()
        return version != null && version > Project.SCHEMA_VERSION
    }

    /** The listed project folder holding the package's project (same id), with that project; null when none is here. */
    private suspend fun here(p: RenderPackages, zip: String, plan: RenderPlan?): Pair<String, Project>? {
        if (plan == null) return null
        val id = plan.packedFrom?.projectId ?: (p.read(zip, ProjectStore.PROJECT_FILE) as? PlatformResult.Ok)?.value?.let { bytes ->
            runCatching { CoreJson.parseToJsonElement(bytes.decodeToString()).jsonObject["id"]?.jsonPrimitive?.content }.getOrNull()
        } ?: return null
        for (e in index.entries.value) {
            val project = (store.open(e.path) as? CoreResult.Ok)?.value ?: continue
            if (project.id == id) return e.path to project
        }
        return null
    }

    /** Open as copy (the default when the project here [PackageOver.changed]): today's `Name (restored)` copy. */
    suspend fun openPackageAsCopy(): Boolean {
        val o = _packageOver.value ?: return false
        val p = packages ?: return false
        _packageOver.value = null
        if (o.wanted.isNotEmpty()) {
            _packageVideos.value = PackageVideos(o.zip, o.dest, o.wanted)
            return false
        }
        return unpackAndOpen(p, o.zip, o.dest, emptyList())
    }

    /**
     * Replace: the package goes over the project here ([RenderPackages.unpackOver]). Refused while a job of that project
     * runs. Asks only for the left-out videos the project does not hold already, so its video is never copied twice.
     */
    suspend fun replaceWithPackage(): Boolean {
        val o = _packageOver.value ?: return false
        val p = packages ?: return false
        if (busy(o.target)) {
            _packageOver.value = o.copy(problem = UiNotice(UiText.PACKAGE_OVER_BUSY, "name" to o.name))
            return false
        }
        _packageOver.value = null
        val wanted = ConfigOnly.notHeld(o.wanted, o.target, fs)
        if (wanted.isNotEmpty()) {
            _packageVideos.value = PackageVideos(o.zip, o.dest, wanted, over = o.target)
            return false
        }
        return replaceAndOpen(p, o.zip, o.target, emptyList())
    }

    fun cancelPackageOver() {
        _packageOver.value = null
    }

    private suspend fun busy(dir: String): Boolean {
        val key = index.canonical(dir)
        val rendering = try { renders?.hasPendingProject(key, index::canonical) == true }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { true } // not known to be free: treat as busy
        return rendering || ai?.hasPendingProject(key, index::canonical) == true || foregroundBusy(key)
    }

    private suspend fun replaceAndOpen(p: RenderPackages, zip: String, target: String, videos: List<Pair<LeftOutVideo, String>>): Boolean {
        // Videos first: a failure leaves the project as it was, with at most an extra file.
        ConfigOnly.copyIn(fs, target, videos, rewrap)?.let { return fail(it) }
        when (val r = p.unpackOver(zip, target)) {
            is PlatformResult.Ok -> Unit
            is PlatformResult.Failed -> return fail(r.reason)
            is PlatformResult.Unsupported -> return fail(r.reason)
        }
        RenderPlan.read(fs, target)?.let { plan -> library?.let { RenderPlan.mergeLexicon(it, plan.lexicon) } }
        if (!open(target)) return false
        val notice = UiNotice(UiText.PACKAGE_REPLACED, "name" to target.trimEnd('/').substringAfterLast('/'))
        _state.value = snapshot(notice.text(UiLanguage.ENGLISH)).copy(notice = notice)
        return true
    }

    private suspend fun unpackAndOpen(p: RenderPackages, zip: String, dest: String,
        videos: List<Pair<LeftOutVideo, String>>): Boolean {
        val restored = when (val r = p.unpack(zip, dest)) {
            is PlatformResult.Ok -> r.value
            is PlatformResult.Failed -> return fail(r.reason)
            is PlatformResult.Unsupported -> return fail(r.reason)
        }
        val dirs = restored.map { joinPath(dest, it.folder) }
        val first = dirs.firstOrNull() ?: return fail(UiText.PACKAGE_NO_PROJECT)
        ConfigOnly.copyIn(fs, first, videos, rewrap)?.let { return fail(it) }
        for (dir in dirs.drop(1)) (store.open(dir) as? CoreResult.Ok)?.value?.let { index.record(dir, it, opened = false) }
        io.github.alalkipgen.autoflow.ui.pack.RenderPlan.read(fs, first)?.let { plan ->
            library?.let { io.github.alalkipgen.autoflow.ui.pack.RenderPlan.mergeLexicon(it, plan.lexicon) }
        }
        if (!open(first)) return false
        val notice = UiNotice(UiText.PACKAGE_OPENED, "name" to restored.joinToString(", ") { it.folder })
        _state.value = snapshot(notice.text(UiLanguage.ENGLISH)).copy(notice = notice)
        return true
    }

    /**
     * Opens [dir]. A v1 project is migrated first ([RecapMigration.migrateFolder]: checked, backed up, then written);
     * one that cannot be migrated without losing work stays untouched and is not opened. When
     * `project.json` is missing or unreadable, a [RecapMigration.BACKUP_FILE] is validated (and migrated when v1)
     * before it replaces anything; the damaged file is kept.
     */
    fun open(dir: String): Boolean {
        val burmeseTtsModel = modelConfig?.tts?.chainFor("my")?.firstOrNull()
        try {
            // Under the folder lock: no save of another window can land between the check and the write.
            fs.withFolderLock(dir) { RecapMigration.migrateFolder(fs, dir, burmeseTtsModel) }
        } catch (e: Exception) {
            // A MigrationException's message says what would be lost; any other error names itself.
            return fail(UiNotice(UiText.PROJECT_MIGRATE_FAILED, "detail" to (e.message ?: e::class.simpleName)))
        }
        val firstTry = store.open(dir)
        if (firstTry is CoreResult.Ok) return opened(dir, firstTry.value)
        // A newer app's project is not damaged: never replace it from an older backup.
        if (newerProject(dir)) return fail(UiText.NEEDS_NEWER_APP)
        val backup = "file" to RecapMigration.BACKUP_FILE
        val problem = (firstTry as CoreResult.Err).error.notice()
        val recovery = try {
            fs.withFolderLock(dir) { RecapMigration.recoverFromBackup(fs, dir, burmeseTtsModel) }
        } catch (e: Exception) {
            val reason = UiNotice(UiText.PROJECT_BACKUP_READ_FAILED, backup, "detail" to (e.message ?: e::class.simpleName))
            return fail(UiNotice(UiText.PROJECT_BACKUP_FAILED, "problem" to problem, "reason" to reason))
        }
        return when (recovery) {
            is RecapMigration.Recovery.Recovered -> when (val reopened = store.open(dir)) {
                is CoreResult.Ok -> opened(dir, reopened.value).also {
                    done(recovery.kept?.let { UiNotice(UiText.PROJECT_OPENED_FROM_BACKUP_KEPT, backup, "kept" to it) }
                        ?: UiNotice(UiText.PROJECT_OPENED_FROM_BACKUP, backup))
                }
                is CoreResult.Err -> fail(UiNotice(UiText.PROJECT_BACKUP_DID_NOT_HELP, "problem" to problem, backup, "detail" to reopened.error.notice()))
            }
            // The reason comes from the core migration (English, names the file).
            is RecapMigration.Recovery.Failed -> fail(UiNotice(UiText.PROJECT_BACKUP_FAILED, "problem" to problem, "reason" to recovery.reason))
            RecapMigration.Recovery.NoBackup -> fail(problem)
        }
    }

    /** Android has no arbitrary folder picker. Offer only explicitly hidden, existing managed folders. */
    private fun removedManagedProjects(): List<RemovedProject> {
        val home = projectsHome ?: return emptyList()
        val managed = index.canonical(home).trimEnd('/')
        return index.removedPaths().sorted().mapNotNull { dir ->
            if (dir.substringBeforeLast('/') != managed) return@mapNotNull null
            (store.open(dir) as? CoreResult.Ok)?.value?.let { RemovedProject(dir, it.id, it.name) }
        }
    }

    internal fun restoreRemoved(removed: RemovedProject): UiText? {
        val project = (store.open(removed.dir) as? CoreResult.Ok)?.value
        if (!index.isRemoved(removed.dir) || project == null || removed.id != project.id) return UiText.PROJECT_DELETE_CHANGED
        val restored = index.record(removed.dir, project)
        done((restored as? PlatformResult.Failed)?.reason)
        return if (restored is PlatformResult.Failed) UiText.PROJECT_RESTORE_FAILED else null
    }

    fun remove(dir: String) {
        val r = index.remove(dir)
        done((r as? PlatformResult.Failed)?.reason)
    }

    internal fun inspectDeletion(removed: RemovedProject): Result {
        val root = projectsHome ?: return Result.Refused(Refusal.UNSUPPORTED)
        if (!index.isRemoved(removed.dir)) return Result.Refused(Refusal.CHANGED)
        val result = deletion?.inspect(root, removed.dir) ?: return Result.Refused(Refusal.UNSUPPORTED)
        if (result is Result.Ready && result.target.projectId != removed.id) return Result.Refused(Refusal.CHANGED)
        return result
    }

    internal suspend fun deleteProject(target: ProjectFolderDeletion.Target): UiText? {
        val root = projectsHome ?: return UiText.PROJECT_DELETE_UNSUPPORTED
        val guard = deletion ?: return UiText.PROJECT_DELETE_UNSUPPORTED
        val key = index.canonical(target.folder)
        fun busy() = ai?.hasPendingProject(key, index::canonical) == true || foregroundBusy(key)
        val renderPending = try { renders?.hasPendingProject(key, index::canonical) == true }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { return UiText.PROJECT_DELETE_CHECK_FAILED } // not known to be busy: say the check failed
        if (!index.isRemoved(target.folder)) return UiText.PROJECT_DELETE_CHANGED
        if (renderPending || busy()) return UiText.PROJECT_DELETE_BUSY
        return when (val result = guard.delete(root, target, ::busy)) {
            is Result.Deleted -> {
                if (current.state.value?.let { it.project.id == target.projectId && index.canonical(it.dir) == key } == true) current.set(null)
                val written = index.markDeleted(target.folder, target.projectId)
                val kept = result.backupsAt?.let { UiNotice(UiText.PROJECT_DELETE_BACKUPS_KEPT, "folder" to it) }
                val problem = (written as? PlatformResult.Failed)?.reason
                if (problem != null || kept == null) done(problem)
                else _state.value = snapshot(kept.text(UiLanguage.ENGLISH)).copy(notice = kept)
                if (written is PlatformResult.Failed) UiText.PROJECT_DELETE_INDEX_ERROR else null
            }
            is Result.Refused -> result.reason.label()
            is Result.Ready -> UiText.PROJECT_DELETE_FAILED
        }
    }

    /** Re-checks which folders still exist (e.g. after a USB drive comes back) and lists new ones in [projectsHome]. */
    fun refresh() = done(adoptHomeProjects())

    /** Adds the `<home>/<name>.autoflow` folders with a readable `project.json` that the list does not have yet. */
    private fun adoptHomeProjects(): String? {
        val home = projectsHome ?: return null
        val known = index.entries.value.map { it.path }.toSet()
        val names = try {
            fs.list(home)
        } catch (e: Exception) {
            return null
        }
        for (name in names) {
            val dir = joinPath(home, name)
            if (!name.endsWith(".autoflow") || index.isRemoved(dir)) continue
            // Refresh an already-listed recap's shape if older index versions copied only the fallback ratio.
            val existing = index.entries.value.firstOrNull { dir in known && it.path == dir }
            val project = (store.open(dir) as? CoreResult.Ok)?.value ?: continue
            if (existing != null && existing.ratio == (project.recap?.visual?.outputRatio ?: project.settings.ratio)) continue
            (index.record(dir, project, opened = false) as? PlatformResult.Failed)?.let { return it.reason }
        }
        return null
    }

    private fun newerProject(dir: String): Boolean = try {
        ProjectCompat.madeByNewerApp(fs.read(joinPath(dir, ProjectStore.PROJECT_FILE)))
    } catch (e: Exception) {
        false
    }

    private fun opened(dir: String, loaded: Project): Boolean {
        if (!loaded.mode.openableHere()) {
            (index.record(dir, loaded, opened = false) as? PlatformResult.Failed)?.let { return fail(it.reason) }
            return fail(UiText.NEEDS_NEWER_APP)
        }
        val project = withRelativeBackground(dir, loaded)
        current.set(OpenProject(dir, project))
        done((index.record(dir, project) as? PlatformResult.Failed)?.reason)
        return true
    }

    /**
     * A recap background image that an older version saved as a full path into this folder's `library/` becomes
     * `library/<name>` again (written once), so the preview and the render find it, also after the folder moved.
     */
    private fun withRelativeBackground(dir: String, project: Project): Project {
        val old = project.recap?.visual?.backgroundImageFile
        val fixed = io.github.alalkipgen.autoflow.core.recap.RecapVisuals.projectRelativeBackground(old) { fs.exists(joinPath(dir, it)) }
            ?: return project
        val change = { p: Project ->
            p.recap?.takeIf { it.visual.backgroundImageFile == old }
                ?.let { r -> p.copy(recap = r.copy(visual = r.visual.copy(backgroundImageFile = fixed))) } ?: p
        }
        return (store.update(dir, change) as? CoreResult.Ok)?.value ?: change(project)
    }

    /**
     * Opens [dir] for a job of the project [identity]: false, saying so, when another project is in that folder now
     * (moved or replaced). A folder that reads is checked before it is opened, so the other project is not opened.
     */
    fun openFor(dir: String, identity: String): Boolean {
        val now = current.state.value
        if (now?.dir == dir && now.project.id == identity) return true
        val there = if (now?.dir == dir) now.project.id else (store.open(dir) as? CoreResult.Ok)?.value?.id
        if (there != null && there != identity) return fail(UiText.JOB_PROJECT_REPLACED)
        if (!open(dir)) return false
        return current.state.value?.project?.id == identity || fail(UiText.JOB_PROJECT_REPLACED)
    }

    private fun fail(key: UiText): Boolean = fail(UiNotice(key))

    /** [DashboardUiState.message] keeps the English text (logs, tests); the screen shows [notice] in the UI language. */
    private fun fail(notice: UiNotice): Boolean {
        done(notice)
        return false
    }

    private fun done(notice: UiNotice) {
        _state.value = snapshot(notice.text(UiLanguage.ENGLISH)).copy(notice = notice)
    }

    private fun fail(message: String): Boolean {
        done(message)
        return false
    }

    private fun done(message: String?) {
        _state.value = snapshot(message)
    }

    private fun snapshot(message: String?) = DashboardUiState(
        rows = index.entries.value.map { DashboardRow(it, missing = !exists(joinPath(it.path, ProjectStore.PROJECT_FILE))) },
        removed = removedManagedProjects(),
        newer = index.newerEntries(),
        message = message,
        notice = message?.let { UiNotice(UiText.RESULT_DETAIL, "detail" to it) },
    )

    private fun exists(path: String): Boolean = try {
        fs.exists(path)
    } catch (e: Exception) {
        false
    }

    private fun CoreError.notice(): UiNotice = when (this) {
        is CoreError.NotFound -> UiNotice(UiText.PROJECT_MISSING_HERE)
        is CoreError.AlreadyExists -> UiNotice(UiText.PROJECT_FOLDER_TAKEN, "path" to path)
        is CoreError.Corrupt -> if (backupAvailable) UiNotice(UiText.PROJECT_DAMAGED_WITH_BACKUP, "detail" to message)
            else UiNotice(UiText.RESULT_DETAIL, "detail" to message)
        else -> UiNotice(UiText.RESULT_DETAIL, "detail" to message)
    }
}


internal fun Refusal.label(): UiText = when (this) {
    Refusal.UNSUPPORTED -> UiText.PROJECT_DELETE_UNSUPPORTED
    Refusal.KEEP_BACKUPS_FAILED -> UiText.PROJECT_DELETE_BACKUP_FAILED
    Refusal.CHANGED -> UiText.PROJECT_DELETE_CHANGED
    Refusal.BUSY -> UiText.PROJECT_DELETE_BUSY
    Refusal.IO -> UiText.PROJECT_DELETE_FAILED
}
