package com.ditto.runeraid.android

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * A step-based auto size that also never breaks a word: from [max] down to [min] in [step]s, the first size whose
 * layout fits (no overflow) **and** wraps only between words. Compose's `TextAutoSize.StepBased` takes the first size
 * that fits its lines, even when a word too long for the width was split across two of them (the Fold5 cover at font
 * scale 1.3 showed Shatter Strike's "shatters" as "shatter / s", 2026-11-23). At [min] it gives up and keeps [min].
 * Swift twin: `CardRulesText` (RRNet FightViews, the longest word fits the width).
 */
class WordSafeAutoSize(private val min: TextUnit, private val max: TextUnit, private val step: TextUnit) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        var size = max.value
        while (size > min.value) {
            val layout = performLayout(constraints, text, size.sp)
            val ends = (0 until layout.lineCount).map { layout.getLineEnd(it) }
            if (!layout.hasVisualOverflow && !breaksAWord(text.text, ends)) return size.sp
            size -= step.value
        }
        return min
    }

    override fun equals(other: Any?): Boolean =
        other is WordSafeAutoSize && other.min == min && other.max == max && other.step == step

    override fun hashCode(): Int = (min.hashCode() * 31 + max.hashCode()) * 31 + step.hashCode()

    companion object {
        /**
         * True when a line ends inside a word: a line break with no space on either side of it ("shatter|s", or
         * "+4/|s"; words are what spaces separate). [lineEnds]: each line's end offset (exclusive), as
         * `TextLayoutResult.getLineEnd`.
         */
        fun breaksAWord(text: String, lineEnds: List<Int>): Boolean = lineEnds.dropLast(1).any { end ->
            end in 1 until text.length && !text[end - 1].isWhitespace() && !text[end].isWhitespace()
        }
    }
}
