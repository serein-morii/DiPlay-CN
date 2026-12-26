package com.shilapi.xcertplay.update

/**
 * The few lines About shows for a release. A release body is tens of kilobytes of English Markdown,
 * so only its first paragraph under the title is kept, as plain text with a length limit. The same
 * short text is all [UpdateAvailability] stores.
 */
internal object UpdateReleaseNotes {
    internal const val MAXIMUM_CHARACTERS = 600
    // The title and the first paragraph are at the top. Reading no further bounds the work on any body.
    private const val SCANNED_CHARACTERS = 4_000

    // A comment the scanned part cuts off is dropped to its end.
    private val COMMENT = Regex("<!--[\\s\\S]*?(?:-->|\\z)")
    private val BLANK_LINE = Regex("\\n[ \\t]*\\n")
    private val RULE = Regex("[-=*_ ]{3,}")
    private val LINE_MARKER = Regex("^(?:[-*+>]|\\d{1,3}[.)])\\s+")
    private val IMAGE_OR_LINK = Regex("!?\\[([^\\]]*)\\]\\([^)]*\\)")
    private val HTML_TAG = Regex("</?[A-Za-z][^>]*>")
    private val CODE = Regex("`+([^`]*)`+")
    private val STRONG = Regex("(\\*\\*|__|~~)(.+?)\\1")
    private val EMPHASIS = Regex("(?<![\\w*])\\*(?=\\S)(.+?)(?<=\\S)\\*(?![\\w*])")
    private val WHITESPACE = Regex("\\s+")

    /** The first paragraph of [body] that is not a heading, without Markdown, or "" when there is none. */
    internal fun summary(body: String): String {
        val head = body.take(SCANNED_CHARACTERS).withoutSplitPair().replace("\r\n", "\n").replace('\r', '\n')
        val text = COMMENT.replace(head, "")
            .split(BLANK_LINE)
            .asSequence()
            .map(::plainText)
            .firstOrNull { it.isNotEmpty() } ?: return ""
        if (text.length <= MAXIMUM_CHARACTERS) return text
        // One character is kept for the ellipsis. Cut between words where there is one.
        var cut = text.substring(0, MAXIMUM_CHARACTERS - 1)
        val wordEnd = cut.lastIndexOf(' ')
        if (wordEnd > MAXIMUM_CHARACTERS / 2) cut = cut.substring(0, wordEnd)
        return cut.withoutSplitPair().trimEnd(' ', ',', ';', ':') + "…"
    }

    /** A cut can land between the two halves of an emoji or a rare character; the first half goes too. */
    private fun String.withoutSplitPair() = if (isNotEmpty() && last().isHighSurrogate()) dropLast(1) else this

    private fun plainText(block: String): String {
        val lines = block.lines().map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") && !RULE.matches(it) }
            .map { LINE_MARKER.replace(it, "") }
        var text = lines.joinToString(" ")
        text = IMAGE_OR_LINK.replace(text, "\$1")
        text = HTML_TAG.replace(text, "")
        text = CODE.replace(text, "\$1")
        text = STRONG.replace(text, "\$2")
        text = EMPHASIS.replace(text, "\$1")
        return WHITESPACE.replace(text, " ").trim()
    }
}
