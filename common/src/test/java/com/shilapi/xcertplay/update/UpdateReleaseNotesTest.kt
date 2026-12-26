package com.shilapi.xcertplay.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateReleaseNotesTest {
    // The shape of a DiPlay release body: a title, one paragraph, then sections with links and code.
    private val releaseBody = """
        # DiPlay 0.2.23 — notes

        Public preview for compatible head units. This update fixes **wireless** CarPlay over the car hotspot, makes `USB` voice recordings work and adds Korean. See [#936](https://github.com/shihabal3amri/DiPlay/pull/936).

        ## Highlights

        - Wireless CarPlay connects again. [#950](https://github.com/shihabal3amri/DiPlay/pull/950)
        - Music no longer plays too fast.
    """.trimIndent()

    @Test fun keepsTheFirstParagraphUnderTheTitleAsPlainText() {
        assertEquals(
            "Public preview for compatible head units. This update fixes wireless CarPlay over the car hotspot, " +
                "makes USB voice recordings work and adds Korean. See #936.",
            UpdateReleaseNotes.summary(releaseBody),
        )
    }

    @Test fun windowsLineEndingsGiveTheSameSummary() {
        assertEquals(UpdateReleaseNotes.summary(releaseBody), UpdateReleaseNotes.summary(releaseBody.replace("\n", "\r\n")))
    }

    @Test fun aTitleWithoutABlankLineUnderItIsStillSkipped() {
        assertEquals("Fixes the music lag.", UpdateReleaseNotes.summary("## DiPlay 0.2.21\nFixes the music lag.\n\n## Details\n\nMore."))
    }

    @Test fun markdownIsRemovedButTheWordsStay() {
        assertEquals(
            "Bold, italic, struck and code stay; the picture and the link keep their text. snake_case_name and 2 * 3 * 4 are untouched.",
            UpdateReleaseNotes.summary(
                "**Bold**, *italic*, ~~struck~~ and `code` stay; the ![picture](https://example.com/a.png) and the " +
                    "[link](https://example.com) keep their text.<br> snake_case_name and 2 * 3 * 4 are untouched.",
            ),
        )
    }

    @Test fun aListUnderAHeadingBecomesOneLine() {
        assertEquals(
            "First change by someone Second change",
            UpdateReleaseNotes.summary("## What's Changed\n* First change by someone\n* Second change\n\n**Full Changelog**: v1...v2"),
        )
    }

    @Test fun commentsRulesAndHeadingsAloneGiveNoSummary() {
        assertEquals("", UpdateReleaseNotes.summary(""))
        assertEquals("", UpdateReleaseNotes.summary("   \n\n"))
        assertEquals("", UpdateReleaseNotes.summary("# Title only\n\n---\n\n<!-- a template\n\nnote -->\n\n## Section"))
        assertEquals("", UpdateReleaseNotes.summary("# Title\n\n<!-- a comment that never ends\n\nText inside it."))
    }

    @Test fun aLongParagraphIsCutBetweenWordsWithAnEllipsis() {
        val summary = UpdateReleaseNotes.summary("# Title\n\n" + "word ".repeat(400))
        assertTrue(summary.length <= UpdateReleaseNotes.MAXIMUM_CHARACTERS)
        assertTrue(summary, summary.endsWith("word…"))
        assertFalse(summary.contains("  "))
    }

    @Test fun aCutNeverSplitsASurrogatePair() {
        // No spaces, so the cut lands inside the text; every character is a two-unit emoji.
        val summary = UpdateReleaseNotes.summary("\uD83D\uDE97".repeat(1_000))
        assertTrue(summary.length <= UpdateReleaseNotes.MAXIMUM_CHARACTERS)
        assertTrue(summary.endsWith("\uD83D\uDE97…"))
    }

    @Test fun onlyTheStartOfAHugeBodyIsRead() {
        val body = "# Title\n\nShort summary.\n\n" + "<!--".repeat(100_000)
        assertEquals("Short summary.", UpdateReleaseNotes.summary(body))
        // A paragraph that starts after the part that is read is not found: the work stays bounded.
        assertEquals("", UpdateReleaseNotes.summary("# Title\n\n<!--" + "x".repeat(4_000) + "-->\n\nToo far down."))
    }
}
