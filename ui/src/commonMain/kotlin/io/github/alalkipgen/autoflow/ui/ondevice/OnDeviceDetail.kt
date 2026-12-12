package io.github.alalkipgen.autoflow.ui.ondevice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.ondevice.DeviceCheck
import io.github.alalkipgen.autoflow.core.ondevice.DeviceFit
import io.github.alalkipgen.autoflow.core.ondevice.GateScore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOffer
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.GlassFact
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import kotlin.math.roundToLong

/**
 * The Detail sheet of an on-device model (behind its card's ⓘ), plain words first and numbers second: Accuracy (per
 * language its gate measured: mistakes in 100, the bar and Gemini, ✅ / ⚠, the timing, a cloned voice's voice match
 * and the test set), Needs (download, memory, free storage, 64-bit, offline, free), This device ([check]) and Speed (the
 * runner's minutes for 10 minutes of sound, then the phone figures once measured — a model over Android's memory split
 * says it is for computers only), How we measured and the credit (Powered by its name, source and licence). Every figure
 * comes from `config/models.json`; a block with no figure is left out, except the phone line. Tagged `[tag]-detail-<id>`.
 */
@Composable
internal fun ModelDetail(m: OnDeviceModel, check: DeviceCheck?, tag: String) {
    val t = "$tag-detail-${m.id}"
    Column(Modifier.fillMaxWidth().testTag(t), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AfText(My.breakSyllables(tr(UiText.OD_DETAIL_HEAD, "name" to m.name.ifBlank { m.id })), type = AfType.RowTitle)
        val scores = m.bench.entries.sortedBy { (lang, _) -> m.languages.indexOf(lang).let { if (it < 0) Int.MAX_VALUE else it } }
        if (scores.isNotEmpty()) {
            Heading(tr(UiText.OD_DETAIL_ACCURACY))
            scores.forEach { (lang, s) -> AccuracyRow(lang, s, OnDeviceOffer.verdict(m, lang), "$t-$lang") }
            scores.map { it.value }.firstOrNull { it.test.isNotBlank() }?.let { s ->
                val test = if (s.clips != null) tr(UiText.OD_DETAIL_TEST, "test" to s.test, "clips" to s.clips.toString()) else s.test
                AfText(My.breakSyllables(test), Modifier.testTag("$t-test"), muted = true, type = AfType.Caption)
            }
        }
        Heading(tr(UiText.OD_DETAIL_NEEDS))
        val needs = listOfNotNull(tr(UiText.OD_DETAIL_DOWNLOAD, "size" to sizeText(m.bytes)),
            m.peakRamMb?.let { tr(UiText.OD_DETAIL_MEMORY, "size" to sizeText(it * 1_000_000L)) },
            tr(UiText.OD_DETAIL_STORAGE, "size" to sizeText((m.bytes * DeviceFit.SPARE_STORAGE).toLong())),
            tr(UiText.OD_DETAIL_64BIT), tr(UiText.OD_DETAIL_OFFLINE), tr(UiText.OD_DETAIL_FREE))
        AfText(My.breakSyllables(needs.joinToString(" · ")), Modifier.testTag("$t-needs"), type = AfType.Caption)
        check?.takeIf { it.fit != io.github.alalkipgen.autoflow.core.ondevice.Fit.FITS || it.device.ramBytes != null || it.device.cores != null }?.let {
            Heading(tr(UiText.OD_DETAIL_DEVICE))
            DeviceLine(it, t)
        }
        Heading(tr(UiText.OD_DETAIL_SPEED))
        m.minutesPer10Min?.let { min ->
            val voice = m.task == OnDeviceModel.TTS || m.task == OnDeviceModel.CLONE
            val text = if (min < 1) tr(if (voice) UiText.OD_DETAIL_SPEED_VOICE_FAST else UiText.OD_DETAIL_SPEED_FAST)
            else tr(if (voice) UiText.OD_DETAIL_SPEED_VOICE else UiText.OD_DETAIL_SPEED_VIDEO, "min" to min.roundToLong().toString())
            AfText(My.breakSyllables(text), Modifier.testTag("$t-speed"), type = AfType.Caption)
        }
        val desktopOnly = (m.peakRamMb ?: 0) > OnDeviceModel.ANDROID_MAX_PEAK_MB
        val phone = m.phone?.let { p ->
            listOfNotNull(p.minutesPer10Min?.let { tr(UiText.OD_DETAIL_PHONE_SPEED, "min" to it.roundToLong().coerceAtLeast(1).toString()) },
                p.peakRamMb?.let { tr(UiText.OD_DETAIL_MEMORY, "size" to sizeText(it * 1_000_000L)) })
                .takeIf { it.isNotEmpty() }?.let { tr(UiText.OD_DETAIL_PHONE, "device" to p.device.ifBlank { "?" }, "figures" to it.joinToString(" · ")) }
        }
        val phoneLine = when {
            desktopOnly -> tr(UiText.OD_DETAIL_DESKTOP_ONLY)
            phone != null -> phone
            else -> tr(UiText.OD_DETAIL_NO_PHONE)
        }
        AfText(My.breakSyllables(phoneLine), Modifier.testTag("$t-phone"), muted = true, type = AfType.Caption)
        if (m.report.isNotBlank()) AfText(My.breakSyllables(tr(UiText.OD_DETAIL_HOW, "report" to m.report)), Modifier.testTag("$t-report"),
            muted = true, type = AfType.Caption)
        if (m.source.isNotBlank()) AfText(My.breakSyllables(tr(UiText.OD_DETAIL_SOURCE, "name" to m.name.ifBlank { m.id }, "source" to m.source,
            "license" to m.license.ifBlank { "?" })), Modifier.testTag("$t-source"), muted = true, type = AfType.Caption)
    }
}

@Composable
private fun Heading(text: String) = AfText(My.breakSyllables(text), muted = true, type = AfType.Micro)

/** "ZH ✅ about 7 in 100 characters wrong (bar 10.9 · Gemini 7.9)", its gate bar, the timing, and ⚠'s warning. */
@Composable
private fun AccuracyRow(lang: String, s: GateScore, verdict: String?, tag: String) {
    val below = verdict == OnDeviceOffer.BELOW
    val n = s.error.roundToLong()
    val count = if (n < 1) tr(UiText.OD_DETAIL_UNDER_ONE) else n.toString()
    val phrase = if (s.metric == MISSED_LINES) tr(UiText.OD_DETAIL_MISSED, "n" to count)
    else tr(UiText.OD_DETAIL_WRONG, "n" to count, "unit" to tr(unit(s.metric)))
    val refs = listOfNotNull(tr(UiText.OD_DETAIL_BAR, "bar" to s.bar.toString()), s.gemini?.let { tr(UiText.OD_DETAIL_GEMINI, "gemini" to it.toString()) })
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        GlassFact(if (below) AfIcons.Fill.Warn else AfIcons.Fill.CheckCircle, My.breakSyllables("${lang.uppercase()} $phrase (${refs.joinToString(" · ")})"),
            iconColour = if (below) AutoFlowColors.Amber else AutoFlowColors.Green, caption = true, textModifier = Modifier.testTag(tag))
        GateBar(s, below, Modifier.testTag("$tag-bar"))
        if (s.timed != null && s.lines != null) {
            val timing = tr(UiText.OD_DETAIL_TIMING, "timed" to s.timed.toString(), "lines" to s.lines.toString()) +
                (s.geminiTimed?.let { " " + tr(UiText.OD_DETAIL_TIMING_GEMINI, "timed" to it.toString(), "lines" to s.lines.toString()) } ?: "")
            AfText(My.breakSyllables(timing), Modifier.testTag("$tag-timing"), muted = true, type = AfType.Caption)
        }
        if (s.match != null && s.matchBar != null) {
            AfText(My.breakSyllables(tr(UiText.OD_DETAIL_MATCH, "match" to s.match.toString(), "bar" to s.matchBar.toString())), Modifier.testTag("$tag-match"),
                muted = true, type = AfType.Caption)
        }
        if (below) AfText(My.breakSyllables(tr(UiText.OD_DETAIL_MAY_BE_WRONG)), Modifier.testTag("$tag-warn"), color = AutoFlowColors.Amber,
            type = AfType.Caption)
        val why = whyBelow(s).map { tr(it) }
        if (below && why.isNotEmpty()) AfText(My.breakSyllables(tr(UiText.OD_DETAIL_WHY, "reasons" to why.joinToString(" · "))),
            Modifier.testTag("$tag-why"), muted = true, type = AfType.Caption)
    }
}

/** The measured error as a bar, the allowed error as a line across it and Gemini's as a dot, on one scale. */
@Composable
private fun GateBar(s: GateScore, below: Boolean, modifier: Modifier = Modifier) {
    val top = maxOf(s.error, s.bar, s.gemini ?: 0.0, 0.1) * 1.25
    fun frac(v: Double) = (v / top).toFloat().coerceIn(0f, 1f)
    Box(modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(AutoFlowColors.Muted.copy(alpha = .15f))) {
        Box(Modifier.fillMaxWidth(frac(s.error)).fillMaxHeight().background((if (below) AutoFlowColors.Amber else AutoFlowColors.Green).copy(alpha = .75f)))
        Box(Modifier.fillMaxWidth(frac(s.bar)).fillMaxHeight()) {
            Box(Modifier.align(Alignment.CenterEnd).width(2.dp).fillMaxHeight().background(AutoFlowColors.Text))
        }
        s.gemini?.let { g ->
            Box(Modifier.fillMaxWidth(frac(g).coerceAtLeast(.04f)).fillMaxHeight()) {
                Box(Modifier.align(Alignment.CenterEnd).size(8.dp).clip(CircleShape).background(AutoFlowColors.Info))
            }
        }
    }
}

private const val MISSED_LINES = "missed lines"

/** Why a ⚠ choice is below: more mistakes than the bar, line timing less exact, or both; none when neither shows in the score. */
internal fun whyBelow(s: GateScore): List<UiText> = listOfNotNull(UiText.OD_DETAIL_WHY_WORDS.takeIf { s.overBar },
    UiText.OD_DETAIL_WHY_TIMING.takeIf { s.timingLoose })

private fun unit(metric: String): UiText = when (metric) {
    "WER" -> UiText.OD_UNIT_WORDS
    "SER" -> UiText.OD_UNIT_SYLLABLES
    else -> UiText.OD_UNIT_CHARACTERS
}
