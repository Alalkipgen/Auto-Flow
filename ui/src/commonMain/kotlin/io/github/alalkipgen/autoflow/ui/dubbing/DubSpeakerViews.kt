package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.dubbing.DubSpeakers
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.media.MediaThumbnails
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import io.github.alalkipgen.autoflow.ui.theme.AfSize
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassShapes
import io.github.alalkipgen.autoflow.ui.theme.Tone

/**
 * A Dub script line's speaker pill (P12-3a, flag `labs.speakerDub`): the speaker's name (else S1…) — Confirmed plain,
 * Suggested amber with ✨ and "· suggested", Unsure amber, none muted "Speaker". A tap opens [LinePicker]. Nothing shows
 * while [LocalDubSpeakers] is null.
 */
@Composable
internal fun SpeakerPill(row: DubScriptRow, open: OpenProject?, doc: SubtitleDoc) {
    val model = LocalDubSpeakers.current ?: return
    var picking by remember(row.id) { mutableStateOf(false) }
    val s = open?.project?.dubbing?.speakers.orEmpty().firstOrNull { it.id == row.speaker }
    val name = s?.let { DubSpeakers.label(it) } ?: row.speaker
    val conf = row.speakerConfidence
    val state = when { name != null && conf == SpeakerConfidence.SUGGESTED -> "suggested"; name != null -> "confirmed"
        conf == SpeakerConfidence.UNSURE -> "unsure"; else -> "none" }
    val text = when (state) {
        "suggested" -> tr(UiText.SPEAKER_SUGGESTED_PILL, "name" to name)
        "confirmed" -> name!!
        "unsure" -> tr(UiText.SPEAKER_UNSURE)
        else -> tr(UiText.SPEAKER)
    }
    val tone = when (state) { "suggested", "unsure" -> Tone.Warning; "confirmed" -> Tone.Info; else -> Tone.Neutral }
    val icon = when (state) { "suggested" -> AfIcons.Regular.Spark; "unsure" -> AfIcons.Regular.Info; "confirmed" -> AfIcons.Regular.User
        else -> AfIcons.Regular.UserPlus }
    Box(Modifier.testTag("dub-line-speaker-${row.id}").sizeIn(minWidth = AfSize.Touch, minHeight = AfSize.Touch).clip(GlassShapes.Pill8)
        .clickable(role = Role.Button, onClickLabel = tr(UiText.SPEAKER_WHO, "n" to row.n)) { picking = true }
        .semantics(mergeDescendants = true) { stateDescription = state }, contentAlignment = Alignment.CenterStart) {
        ToneChip(My.breakSyllables(text), tone, icon = icon)
    }
    if (picking) LinePicker(model, open, doc, row) { picking = false }
}

/**
 * Who says line #n (P12-3a): the picture when the line starts (see who talks), the line, every speaker (with their line
 * count; the line's own one marked), New speaker (split this voice off) and No speaker. A choice is the user's (confirmed)
 * and closes; Confirm keeps a suggestion as it is.
 */
@Composable
private fun LinePicker(model: DubSpeakersModel, open: OpenProject?, doc: SubtitleDoc, row: DubScriptRow, close: () -> Unit) {
    val speakers = model.speakers(open)
    val counts = remember(doc) { DubSpeakers.lineCounts(doc.cues) }
    val suggested = row.speakerConfidence == SpeakerConfidence.SUGGESTED || row.speakerConfidence == SpeakerConfidence.UNSURE
    val tag = "dub-speaker-pick"
    GlassDialog(close, AfIcons.Regular.UsersThree, AutoFlowColors.Purple, My.breakSyllables(tr(UiText.SPEAKER_WHO, "n" to row.n)),
        Modifier.testTag(tag), footer = {
            val cancel = GlassDialogAction(tr(UiText.CLOSE), close, tag = "$tag-close")
            if (suggested) GlassDialogButtons(cancel, GlassDialogAction(tr(UiText.CAST_CONFIRM), { model.confirmLine(row.id); close() }, ButtonKind.Primary,
                tag = "$tag-confirm"))
            else GlassDialogButtons(cancel)
        }) {
        LineFrame(open, row)
        AfText(My.breakSyllables(row.textMy.ifBlank { doc.cues.firstOrNull { it.id == row.id }?.text.orEmpty() }), Modifier.testTag("$tag-text"))
        speakers.forEach { s ->
            val on = s.id == row.speaker
            val label = listOfNotNull(DubSpeakers.label(s), gender(s.gender), tr(UiText.SPEAKER_LINES, "n" to (counts[s.id] ?: 0))).joinToString(" · ")
            GlassFilterChip(My.breakSyllables(label), on, { model.assign(row.id, s.id); close() }, Modifier.testTag("$tag-${s.id}"),
                leading = { ink -> AfIcon(if (on) AfIcons.Regular.Check else AfIcons.Regular.User, tint = ink, size = 16.dp) })
        }
        WrapRow {
            GlassButton(My.breakSyllables(tr(UiText.SPEAKER_NEW)), { model.newSpeakerFor(row.id); close() }, Modifier.testTag("$tag-new"),
                icon = AfIcons.Regular.UserPlus, small = true)
            GlassButton(My.breakSyllables(tr(UiText.SPEAKER_NONE)), { model.assign(row.id, null); close() }, Modifier.testTag("$tag-none"),
                icon = AfIcons.Regular.Close, small = true)
        }
    }
}

/** The video's picture when [row] starts (the app's thumbnail cache), so the user can see who talks. */
@Composable
private fun LineFrame(open: OpenProject?, row: DubScriptRow) {
    val video = open?.project?.subtitles?.video ?: return
    if (LocalMediaThumbnails.current == null) return
    val source = remember(open.dir, video, row.startMs) {
        MediaThumbnails.Source(open.dir, video.file, VideoTranscriber.videoKey(video), video.durationMs, at = row.startMs)
    }
    val h = if (video.width > 0 && video.height > 0) (192f * video.height / video.width).coerceIn(80f, 240f) else 108f
    MediaThumb(source, AfIcons.Duotone.Film, Modifier.testTag("dub-speaker-frame"), size = DpSize(192.dp, h.dp),
        contentDescription = tr(UiText.SPEAKER_FRAME, "n" to row.n))
}

@Composable
private fun gender(g: CastGender): String? = when (g) {
    CastGender.MALE -> tr(UiText.CAST_MALE)
    CastGender.FEMALE -> tr(UiText.CAST_FEMALE)
    else -> null
}

/**
 * The Dub script's speaker row (P12-3a): Speakers (n) opens [SpeakersDialog]; "To check n" shows only the lines whose
 * speaker needs the user.
 */
@Composable
internal fun SpeakerTools(open: OpenProject?, doc: SubtitleDoc, onlyCheck: Boolean, toggle: () -> Unit) {
    val model = LocalDubSpeakers.current ?: return
    var managing by remember(open?.dir) { mutableStateOf(false) }
    val speakers = model.speakers(open)
    val check = remember(doc, speakers) { DubSpeakers.toCheck(doc.cues, speakers).size }
    WrapRow(Modifier.testTag("dub-speaker-tools")) {
        GlassButton(My.breakSyllables(tr(UiText.SPEAKERS_N, "n" to speakers.size)), { managing = true }, Modifier.testTag("dub-speakers-manage"),
            icon = AfIcons.Regular.UsersThree, small = true)
        if (check > 0 || onlyCheck) GlassFilterChip(My.breakSyllables(tr(UiText.V3_ATTENTION_COUNT, "n" to check)), onlyCheck, toggle,
            Modifier.testTag("dub-speakers-only-check"),
            leading = { ink -> AfIcon(if (onlyCheck) AfIcons.Regular.Check else AfIcons.Regular.User, tint = ink, size = 16.dp) })
    }
    if (managing) SpeakersDialog(model, open, doc) { managing = false }
}

/**
 * The dub's speakers (P12-3a): each with its state (Suggested / Confirmed + Confirm), name, gender and age chips, its
 * lines ("n lines · m to check" + Confirm m lines) and "Same person as" chips to merge it into another speaker.
 */
@Composable
private fun SpeakersDialog(model: DubSpeakersModel, open: OpenProject?, doc: SubtitleDoc, close: () -> Unit) {
    val speakers = model.speakers(open)
    val counts = remember(doc, speakers) {
        val check = DubSpeakers.toCheck(doc.cues, speakers).groupingBy { it.speaker }.eachCount()
        DubSpeakers.lineCounts(doc.cues).mapNotNull { (id, n) -> id?.let { it to (n to (check[it] ?: 0)) } }.toMap()
    }
    GlassDialog(close, AfIcons.Regular.UsersThree, AutoFlowColors.Purple, My.breakSyllables(tr(UiText.DUB_SPEAKERS)), Modifier.testTag("dub-speakers-dialog-manage"),
        footer = { GlassDialogButtons(GlassDialogAction(tr(UiText.CLOSE), close, tag = "dub-speakers-manage-close")) }) {
        AfText(My.breakSyllables(tr(UiText.SPEAKERS_HELP)), muted = true, type = AfType.Caption)
        if (speakers.isEmpty()) AfText(My.breakSyllables(tr(UiText.DUB_SPEAKERS_NONE)), Modifier.testTag("dub-speakers-empty"))
        speakers.forEachIndexed { i, s ->
            if (i > 0) GlassHairline()
            key(s.id) { SpeakerBlock(model, s, speakers, counts[s.id] ?: (0 to 0)) }
        }
    }
}

@Composable
private fun SpeakerBlock(model: DubSpeakersModel, s: DubSpeaker, all: List<DubSpeaker>, lines: Pair<Int, Int>) {
    var name by remember(s.id, s.nameMy) { mutableStateOf(s.nameMy) }
    val tag = "dub-speaker-${s.id}"
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WrapRow {
            GlassPill(s.id)
            ToneChip(My.breakSyllables(tr(if (s.confirmed) UiText.CAST_CONFIRMED else UiText.CAST_SUGGESTED)), if (s.confirmed) Tone.Success else Tone.Warning,
                Modifier.testTag("$tag-state").semantics { stateDescription = if (s.confirmed) "confirmed" else "suggested" },
                if (s.confirmed) AfIcons.Regular.Check else AfIcons.Regular.Spark)
            if (!s.confirmed) GlassButton(My.breakSyllables(tr(UiText.CAST_CONFIRM)), { model.confirmSpeaker(s.id) }, Modifier.testTag("$tag-confirm"),
                kind = ButtonKind.Primary, icon = AfIcons.Regular.Check, small = true)
        }
        if (s.voiceEn.isNotBlank()) GlassFact(AfIcons.Regular.Microphone, s.voiceEn, caption = true, colour = AutoFlowColors.Muted)
        AfTextField(name, { name = it }, tr(UiText.CHARACTER_NAME_HINT), Modifier.fillMaxWidth().testTag("$tag-name"), mono = false, glass = true)
        if (name.trim() != s.nameMy) GlassButton(My.breakSyllables(tr(UiText.SAVE)), { model.rename(s.id, name) }, Modifier.testTag("$tag-save"),
            icon = AfIcons.Regular.Check, small = true)
        AfText(My.breakSyllables(tr(UiText.CAST_GENDER)), muted = true, type = AfType.Caption)
        WrapRow(Modifier.testTag("$tag-gender")) {
            listOf(CastGender.UNKNOWN to UiText.CAST_NOT_SAID, CastGender.MALE to UiText.CAST_MALE, CastGender.FEMALE to UiText.CAST_FEMALE).forEach { (g, label) ->
                Chip(tr(label), s.gender == g, "$tag-gender-${g.name.lowercase()}") { model.setGender(s.id, g) }
            }
        }
        AfText(My.breakSyllables(tr(UiText.CAST_AGE)), muted = true, type = AfType.Caption)
        WrapRow(Modifier.testTag("$tag-age")) {
            listOf(CastAge.UNKNOWN to UiText.CAST_NOT_SAID, CastAge.CHILD to UiText.CAST_CHILD, CastAge.ADULT to UiText.CAST_ADULT,
                CastAge.ELDER to UiText.CAST_ELDER).forEach { (a, label) -> Chip(tr(label), s.ageGroup == a, "$tag-age-${a.name.lowercase()}") { model.setAge(s.id, a) } }
        }
        val (n, check) = lines
        WrapRow {
            AfText(My.breakSyllables(tr(UiText.SPEAKER_FACTS, "n" to n, "m" to check)), Modifier.testTag("$tag-lines"), muted = true)
            if (check > 0) GlassButton(My.breakSyllables(tr(UiText.SPEAKER_CONFIRM_LINES, "n" to check)), { model.confirmLines(s.id) },
                Modifier.testTag("$tag-confirm-lines"), icon = AfIcons.Regular.CheckCircle, small = true)
        }
        val others = all.filter { it.id != s.id }
        if (others.isNotEmpty()) {
            AfText(My.breakSyllables(tr(UiText.SPEAKER_MERGE)), muted = true, type = AfType.Caption)
            WrapRow(Modifier.testTag("$tag-merge")) {
                others.forEach { o ->
                    GlassFilterChip(My.breakSyllables(DubSpeakers.label(o)), false, { model.merge(s.id, o.id) }, Modifier.testTag("$tag-merge-${o.id}"),
                        leading = { ink -> AfIcon(AfIcons.Regular.ArrowsMerge, tint = ink, size = 16.dp) })
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, tag: String, onClick: () -> Unit) =
    GlassFilterChip(My.breakSyllables(text), selected, onClick, Modifier.testTag(tag),
        leading = if (selected) ({ ink -> AfIcon(AfIcons.Regular.Check, tint = ink, size = 16.dp) }) else null)
