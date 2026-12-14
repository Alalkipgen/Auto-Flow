package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc

/**
 * Package for VM: where a VM run of a Dubbing package starts (`run` in its `render.json`); it goes on from there until
 * a gate stops it (docs/specs/vm-work.md).
 */
enum class VmStage {
    TRANSCRIBE, SPEAK, RENDER;

    companion object {
        /**
         * [TRANSCRIBE] while the project has no lines, [SPEAK] once the script is approved and a line has no current
         * take, [RENDER] when every line has one. Null when the VM has nothing to do: no video, a video over the limit
         * ([maxSourceMs]), or lines still waiting for translation or approval on the phone.
         */
        fun next(durationMs: Long?, maxSourceMs: Long, tool: DubbingTool?, doc: SubtitleDoc?, lexicon: Lexicon): VmStage? =
            when (DubRules.canSpeak(durationMs, maxSourceMs, tool, doc)) {
                DubBlock.NO_LINES -> TRANSCRIBE
                null -> if (DubRules.toSpeak(tool, doc!!, lexicon).isEmpty()) RENDER else SPEAK
                else -> null
            }

        /** The stage named [name] (`render.json`), or null for none or a name this app does not know. */
        fun of(name: String?): VmStage? = entries.firstOrNull { it.name == name }
    }
}
