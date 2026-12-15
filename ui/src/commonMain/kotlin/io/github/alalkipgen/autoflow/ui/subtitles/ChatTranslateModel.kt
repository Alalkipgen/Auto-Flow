package io.github.alalkipgen.autoflow.ui.subtitles

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ChatExport
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.subtitles.ChatTranslate
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleExport
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleTranslate
import io.github.alalkipgen.autoflow.core.subtitles.TranslatedLine
import io.github.alalkipgen.autoflow.core.dubbing.DubCast
import io.github.alalkipgen.autoflow.core.prompt.StoryFacts
import io.github.alalkipgen.autoflow.core.prompt.StoryMemory
import io.github.alalkipgen.autoflow.core.subtitles.TranslateName
import io.github.alalkipgen.autoflow.core.text.BurmesePronouns
import io.github.alalkipgen.autoflow.platform.Clipboard
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** The answer's [good] lines, waiting for Fill, and the [bad] lines that would stay as they are. */
data class ChatConfirm(val good: List<TranslatedLine>, val bad: List<ChatTranslate.Issue>)

/** [left] lines still without Burmese after Fill, sent again like [again] ("Export the lines left"). */
data class ChatTranslateUi(val dir: String? = null, val path: String? = null, val paste: String? = null,
    val confirm: ChatConfirm? = null, val notice: UiNotice? = null, val ok: Boolean = false, val left: Int = 0, val again: ChatExport? = null)

/**
 * Translate with a chat app (docs/specs/vm-work.md): Translate's lines go out as `.srt` (shared, or shown in their
 * folder on the desktop) and the project waits for the answer ([SubtitlesTool.chat], which travels in packages). The
 * answer, from a file or a paste, is checked against exactly the lines sent: a refusal names the cue and saves nothing;
 * else Fill puts the good lines into a new version, as any Translate does.
 */
class ChatTranslateModel(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val share: FileShare?,
    private val picker: FilePicker?,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val uiLanguage: () -> UiLanguage = { UiLanguage.ENGLISH },
    private val clipboard: Clipboard? = null,
    /** `config/pronouns.json`, for who speaks to whom in a Dubbing project's instructions. */
    private val pronouns: BurmesePronouns = BurmesePronouns(),
    /** Lint's syllables a second, for a dub line's room. */
    private val syllablesPerSecond: Double = 4.0,
) {
    private val versions = SubtitleVersions(session, fs, clock)
    private val _state = MutableStateFlow(ChatTranslateUi())
    val state: StateFlow<ChatTranslateUi> = _state.asStateFlow()
    val sharesFiles: Boolean get() = share?.sharesFiles ?: false
    val opened: StateFlow<OpenProject?> get() = session.state

    /** The export of [project] waiting for its answer, if any. */
    fun waiting(project: Project?): ChatExport? = project?.subtitles?.chat

    /**
     * "Chat app (.srt)": writes the lines Translate would send (a long film: its first [ChatTranslate.PART_LINES]), keeps
     * what went out in the project with the card's [style] and [names], then shares it.
     */
    fun export(replaceEdited: Boolean, style: String = "", names: List<TranslateName> = emptyList()) {
        val open = session.open ?: return
        val current = open.project.subtitles?.current ?: return
        val doc = versions.read(open.dir, current) ?: return say(open.dir, UiNotice(UiText.CANNOT_READ_FILE))
        val all = ChatTranslate.lines(doc, replaceEdited)
        if (all.isEmpty()) return say(open.dir, UiNotice(UiText.SUB_TRANSLATE_NOTHING))
        val chat = ChatExport(current, replaceEdited, toMs = ChatTranslate.partEnd(all), style = style,
            names = names.map { TranslateName(it.from.trim(), it.my.trim()) }.filter { it.from.isNotEmpty() && it.my.isNotEmpty() })
        val path = write(open, chat, doc) ?: return
        when (val r = session.update(open.dir, open.project.id) { it.copy(subtitles = (it.subtitles ?: SubtitlesTool()).copy(chat = chat)) }) {
            is CoreResult.Err -> return say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to r.error.message))
            is CoreResult.Ok -> _state.value = ChatTranslateUi(open.dir, path = path)
        }
        if (sharesFiles) share()
    }

    /** Export the lines left (or the next part) after Fill, as the last export went out. */
    fun exportLeft() { _state.value.again?.let { export(it.replaceEdited, it.style, it.names) } }

    /** The lines in the file and all Translate would send with its settings (more = a long film's part). */
    fun counts(dir: String, chat: ChatExport): Pair<Int, Int>? = versions.read(dir, chat.version)?.let {
        ChatTranslate.lines(it, chat.replaceEdited, chat.fromMs, chat.toMs).size to ChatTranslate.lines(it, chat.replaceEdited).size
    }

    /**
     * Copy instructions: the rule pack for the lines sent (style, names, a Dubbing project's story memory and who
     * speaks to whom, the length rule); [withLines] adds the `.srt` text for chat apps that take no files.
     */
    fun copyInstructions(withLines: Boolean) {
        val open = session.open ?: return
        val chat = open.project.subtitles?.chat ?: return
        val doc = versions.read(open.dir, chat.version) ?: return say(open.dir, UiNotice(UiText.CANNOT_READ_FILE))
        val sent = ChatTranslate.lines(doc, chat.replaceEdited, chat.fromMs, chat.toMs)
        val p = open.project
        val dub = p.dubbing
        val brief = ChatTranslate.Brief(chat.style, chat.names,
            memory = dub?.let { StoryMemory.facts(p.characters, withNames = true) } ?: StoryFacts(),
            cast = dub?.speakers?.takeIf { it.isNotEmpty() }?.let { DubCast.of(doc, it, p.characters, pronouns) },
            syllablesPerSecond = syllablesPerSecond.takeIf { dub != null })
        val text = ChatTranslate.instructions(doc, sent, brief) + if (withLines) "\n" + ChatTranslate.srt(sent) else ""
        val copied = clipboard?.copyText(text) is PlatformResult.Ok
        _state.value = ChatTranslateUi(open.dir, path = _state.value.path.takeIf { _state.value.dir == open.dir },
            notice = UiNotice(if (copied) UiText.CHAT_COPIED else UiText.COPY_FAILED_FIELD, "field" to UiText.CHAT_INSTRUCTIONS.text(uiLanguage())),
            ok = copied)
    }

    /** Shares the exported file again (written again when it is gone). */
    fun share() {
        val open = session.open ?: return
        val chat = open.project.subtitles?.chat ?: return
        val path = write(open, chat) ?: return
        result(open.dir, share?.share(path, SubtitleExport.SRT_MIME, UiText.CHAT_SHARE_TITLE.text(uiLanguage())) ?: PlatformResult.Unsupported(path))
    }

    /** The desktop: shows the exported file in its folder. */
    fun openFolder() {
        val open = session.open ?: return
        val chat = open.project.subtitles?.chat ?: return
        val path = write(open, chat) ?: return
        result(open.dir, share?.openFolder(path.substringBeforeLast('/')) ?: PlatformResult.Unsupported(path))
    }

    /** Import file: picks the chat app's answer (`.srt` or `.txt`) and checks it. */
    fun pickFile(): Job? {
        val open = session.open ?: return null
        val p = picker ?: return say(open.dir, UiNotice(UiText.CHOOSE_FILES_UNAVAILABLE)).let { null }
        return scope.launch {
            val from = when (val r = p.pickFiles(UiText.CHAT_PICK.text(uiLanguage()), setOf("srt", "txt"))) {
                is PlatformResult.Ok -> r.value.firstOrNull() ?: return@launch
                is PlatformResult.Failed -> return@launch say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
                is PlatformResult.Unsupported -> return@launch say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
            }
            val bytes = withContext(Dispatchers.Default) { session.readFile(from) } ?: return@launch say(open.dir, UiNotice(UiText.CANNOT_READ_FILE))
            check(open.dir, bytes.decodeToString())
        }
    }

    /** Paste the answer: opens (or with null closes) the paste box. */
    fun paste(text: String?) { _state.value = ChatTranslateUi(session.open?.dir, path = _state.value.path, paste = text) }

    /** Check on the paste box. */
    fun checkPaste() { val dir = _state.value.dir ?: return; _state.value.paste?.let { check(dir, it) } }

    /** Checks [text] against the lines sent: refused = a notice naming the cue, nothing saved; else the Fill confirm. */
    fun check(dir: String, text: String) {
        val open = session.open?.takeIf { it.dir == dir } ?: return
        val chat = open.project.subtitles?.chat ?: return
        val doc = versions.read(dir, chat.version) ?: return say(dir, UiNotice(UiText.CANNOT_READ_FILE))
        val sent = ChatTranslate.lines(doc, chat.replaceEdited, chat.fromMs, chat.toMs)
        when (val c = ChatTranslate.check(sent, ChatTranslate.parse(text))) {
            is ChatTranslate.Check.Refused -> say(dir, refused(c.issue))
            // No line can be used: refused like a broken file, naming the first line.
            is ChatTranslate.Check.Ok -> if (c.good.isEmpty()) say(dir, refused(c.bad.first()))
                else _state.value = ChatTranslateUi(dir, confirm = ChatConfirm(c.good, c.bad))
        }
    }

    /** Back on the Fill confirm: nothing is saved and the project still waits. */
    fun back() { _state.value = ChatTranslateUi(_state.value.dir) }

    /** Fill: the good lines join the current version as one new version (lines whose original changed are skipped). */
    fun fill() {
        val dir = _state.value.dir ?: return
        val c = _state.value.confirm ?: return
        val open = session.open?.takeIf { it.dir == dir } ?: return
        val chat = open.project.subtitles?.chat
        val current = open.project.subtitles?.current?.let { versions.read(dir, it) } ?: return say(dir, UiNotice(UiText.CANNOT_READ_FILE))
        val (doc, n) = SubtitleTranslate.apply(current, c.good)
        if (n == 0) return say(dir, UiNotice(UiText.CHAT_CHANGED))
        when (val r = versions.save(dir, doc.copy(source = SubtitleDoc.SOURCE_EDIT)) { it.copy(subtitles = it.subtitles?.copy(chat = null)) }) {
            is CoreResult.Ok -> _state.value = ChatTranslateUi(dir, notice = UiNotice(UiText.SUB_TRANSLATE_DONE, "n" to n), ok = true,
                left = chat?.let { ChatTranslate.lines(r.value.second, it.replaceEdited).size } ?: 0, again = chat)
            is CoreResult.Err -> say(dir, UiNotice(UiText.RESULT_DETAIL, "detail" to r.error.message))
        }
    }

    /** Cancel: the project stops waiting; the subtitles do not change. */
    fun cancel() {
        val open = session.open ?: return
        session.update(open.dir, open.project.id) { it.copy(subtitles = it.subtitles?.copy(chat = null)) }
        say(open.dir, UiNotice(UiText.SUB_TRANSLATE_CANCELLED))
    }

    /** The exported file, always written again from the version it came from (the same lines give the same file). */
    private fun write(open: OpenProject, chat: ChatExport, known: SubtitleDoc? = null): String? {
        val doc = known ?: versions.read(open.dir, chat.version) ?: return say(open.dir, UiNotice(UiText.CANNOT_READ_FILE)).let { null }
        val dir = joinPath(open.dir, SubtitleExport.EXPORTS_DIR)
        val path = joinPath(dir, ChatTranslate.fileName(open.project.name, chat.version.value, chat.replaceEdited))
        return try {
            fs.createDirectories(dir)
            fs.writeDurably("$path.part", ChatTranslate.srt(ChatTranslate.lines(doc, chat.replaceEdited, chat.fromMs, chat.toMs)).encodeToByteArray())
            fs.atomicMove("$path.part", path)
            path
        } catch (e: Exception) {
            say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to (e.message ?: "")))
            null
        }
    }

    private fun result(dir: String, r: PlatformResult<Unit>) = when (r) {
        is PlatformResult.Ok -> Unit
        is PlatformResult.Failed -> say(dir, UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
        is PlatformResult.Unsupported -> say(dir, UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
    }

    private fun say(dir: String, notice: UiNotice) { _state.value = ChatTranslateUi(dir, path = _state.value.path.takeIf { _state.value.dir == dir }, notice = notice) }

    companion object {
        /** The refusal notice: what is wrong, at which cue; nothing was saved. */
        fun refused(issue: ChatTranslate.Issue): UiNotice = UiNotice(UiText.CHAT_REFUSED, "detail" to issue(issue))

        /** One problem of the answer, at its cue. */
        fun issue(issue: ChatTranslate.Issue): UiNotice = UiNotice(when (issue.problem) {
            ChatTranslate.Problem.NO_CUES -> UiText.CHAT_NO_CUES
            ChatTranslate.Problem.COUNT -> UiText.CHAT_COUNT
            ChatTranslate.Problem.NUMBER -> UiText.CHAT_NUMBER
            ChatTranslate.Problem.TIME -> UiText.CHAT_TIME
            ChatTranslate.Problem.EMPTY -> UiText.CHAT_EMPTY
            ChatTranslate.Problem.TOO_LONG -> UiText.CHAT_TOO_LONG
            ChatTranslate.Problem.OTHER_SCRIPT -> UiText.CHAT_OTHER_SCRIPT
            ChatTranslate.Problem.ZAWGYI -> UiText.CHAT_ZAWGYI
            ChatTranslate.Problem.NOT_BURMESE -> UiText.CHAT_NOT_BURMESE
        }, "cue" to issue.cue, "expected" to issue.expected, "got" to issue.got)
    }
}
