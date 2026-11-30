package com.ditto.runeraid.net

/**
 * Pure word-break check used by both Compose `WordSafeAutoSize` and the Cocos label auto-sizer:
 * true when a line ends inside a word (a line break with no space on either side of it, e.g.
 * `"shatter|s"` or `"+4/|s"`).
 */
object WordSafeBreak {
    fun breaksAWord(text: String, lineEnds: List<Int>): Boolean = lineEnds.dropLast(1).any { end ->
        end in 1 until text.length && !text[end - 1].isWhitespace() && !text[end].isWhitespace()
    }
}
