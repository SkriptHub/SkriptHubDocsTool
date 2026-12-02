package net.skripthub.docstool.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class HtmlCleanerTest {

    private fun lines(vararg lines: String) = HtmlCleaner.cleanTextLines(arrayOf(*lines)).toList()

    // Inline formatting becomes Markdown

    @Test
    fun codeBecomesCodeSpan() {
        assertEquals("the remainder of the division `d/m`, where",
            HtmlCleaner.cleanText("the remainder of the division <code>d/m</code>, where"))
        assertEquals("use `loop-value`", HtmlCleaner.cleanText("use <tt>loop-value</tt>"))
    }

    @Test
    fun codeSpanContentIsLiteral() {
        // Markdown doesn't decode entities or render tags inside code spans, so that happens here.
        assertEquals("`x < y`", HtmlCleaner.cleanText("<code>x &lt; y</code>"))
        assertEquals("`sin(arg)/cos(arg)`.",
            HtmlCleaner.cleanText("<code><a href='#sin'>sin</a>(arg)/<a href='#cos'>cos</a>(arg)</code>."))
        assertEquals("`multi line`", HtmlCleaner.cleanText("<code>multi\nline</code>"))
    }

    @Test
    fun codeSpanWithBackticksUsesLongerFence() {
        assertEquals("``a ` b``", HtmlCleaner.cleanText("<code>a ` b</code>"))
    }

    @Test
    fun boldAndItalic() {
        assertEquals("a **bold** and *italic* word", HtmlCleaner.cleanText("a <b>bold</b> and <i>italic</i> word"))
        assertEquals("**loud** *quiet*", HtmlCleaner.cleanText("<STRONG>loud</Strong> <em>quiet</em>"))
        assertEquals("***both***", HtmlCleaner.cleanText("<b><i>both</i></b>"))
    }

    @Test
    fun emphasisKeepsSpacesOutsideDelimiters() {
        assertEquals("a **bold** word", HtmlCleaner.cleanText("a<b> bold </b>word"))
    }

    @Test
    fun relativeLinksKeepTheirText() {
        assertEquals("This is basically the sine shifted by 90°",
            HtmlCleaner.cleanText("This is basically the <a href='#sin'>sine</a> shifted by 90°"))
    }

    @Test
    fun absoluteLinksBecomeMarkdownLinks() {
        assertEquals("see [the wiki](https://example.com/wiki)",
            HtmlCleaner.cleanText("see <a href=\"https://example.com/wiki\">the wiki</a>"))
    }

    @Test
    fun strayTagsAreRemoved() {
        assertEquals("dangling", HtmlCleaner.cleanText("dangling</a>"))
        assertEquals("text", HtmlCleaner.cleanText("<span class='x'>text</span>"))
    }

    // Block structure becomes Markdown

    @Test
    fun brBecomesHardLineBreak() {
        assertEquals("Line one  \nLine two  \nLine three",
            HtmlCleaner.cleanText("Line one<br>Line two<br/>Line three<br />"))
    }

    @Test
    fun brAtTheEndOfLinesBecomesHardBreaksAndKeepsIndentation() {
        // ExprRecursiveSize
        assertEquals(listOf(
            "{list::*} Structure  ",
            "  ├──── {list::1}: 1  ",
            "  └──── {list::3}: 6",
            "",
            "Where using"
        ), lines(
            "{list::*} Structure<br>",
            "  ├──── {list::1}: 1<br>",
            "  └──── {list::3}: 6",
            "",
            "Where using"
        ))
    }

    @Test
    fun listsAreSeparatedByBlankLines() {
        assertEquals("Options:\n\n- one\n- two\n\nAfter", HtmlCleaner.cleanText("Options:<ul><li>one</li><li>two</li></ul>After"))
    }

    @Test
    fun listOnSeparateLinesGetsBlankLinesAround() {
        // ExprArmorSlot: without the blank line after the list, Markdown would join "Saddle..." to the last item.
        assertEquals(listOf(
            "Body armor is a special slot that can only be used for:",
            "",
            "- Horses: Horse armour",
            "- Happy Ghasts: Harness",
            "",
            "Saddle is a special slot."
        ), lines(
            "Body armor is a special slot that can only be used for:",
            "<ul>",
            "<li>Horses: Horse armour</li>",
            "<li>Happy Ghasts: Harness</li>",
            "</ul>",
            "Saddle is a special slot."
        ))
    }

    @Test
    fun listNextToAuthorBlankLineDoesNotDoubleUp() {
        // EvtBlock "Block Drop"
        assertEquals(listOf(
            "Called when a block broken by a player drops something.",
            "",
            "- event-player: The player that broke the block",
            "- event-block: The block after being broken",
            "",
            "If the breaking of the block leads to others being broken"
        ), lines(
            "Called when a block broken by a player drops something.",
            "<ul>",
            "<li>event-player: The player that broke the block</li>",
            "<li>event-block: The block after being broken</li>",
            "</ul>",
            "",
            "If the breaking of the block leads to others being broken"
        ))
    }

    @Test
    fun listAtTheEndLeavesNoTrailingLines() {
        // ExprFurnaceTime
        assertEquals(listOf("Can be changed.", "", "- cook time", "- burn time"),
            lines("Can be changed.", "<ul>", "<li>cook time</li>", "<li>burn time</li>", "</ul>"))
    }

    @Test
    fun paragraphTagsBecomeBlankLines() {
        assertEquals("First.\n\nSecond.", HtmlCleaner.cleanText("First.<p>Second."))
        assertEquals("First.\n\nSecond.", HtmlCleaner.cleanText("<p>First.</p><p>Second.</p>"))
    }

    // Text that is not HTML

    @Test
    fun keepsComparisons() {
        // The old pattern matched from the first '<' and removed "b and " here.
        assertEquals("true if a < b and `x` is set", HtmlCleaner.cleanText("true if a < b and <code>x</code> is set"))
        assertEquals("if victim's health <= 3:", HtmlCleaner.cleanText("if victim's health <= 3:"))
    }

    @Test
    fun escapesPlaceholdersSoMarkdownShowsThem() {
        // SecLoop: marked would treat <what> as an HTML tag and hide it.
        assertEquals("accessed with ‘loop-\\<what>’, e.g. `send \"hello\" to loop-player`.",
            HtmlCleaner.cleanText("accessed with ‘loop-<what>’, e.g. <code>send \"hello\" to loop-player</code>."))
        assertEquals("use \\<italic> or \\<red>", HtmlCleaner.cleanText("use <italic> or <red>"))
        assertEquals("a <%color%> b", HtmlCleaner.cleanText("a <%color%> b"))
    }

    // Markdown the author already wrote (most addons write their descriptions in Markdown)

    @Test
    fun authorCodeSpansAreLeftAlone() {
        val text = "use `<number>` or `<br>` and ``a ` b``"
        assertEquals(text, HtmlCleaner.cleanText(text))
    }

    @Test
    fun authorFencedCodeBlocksAreLeftAlone() {
        val text = "Example:\n```\nsend \"<b>hi</b>\" to <player>\n```"
        assertEquals(text, HtmlCleaner.cleanText(text))
    }

    @Test
    fun authorEscapesAreNotDoubled() {
        assertEquals("the \\<player> argument", HtmlCleaner.cleanText("the \\<player> argument"))
    }

    @Test
    fun autolinksAreLeftAlone() {
        assertEquals("see <https://skripthub.net> or <mailto:a@b.c>",
            HtmlCleaner.cleanText("see <https://skripthub.net> or <mailto:a@b.c>"))
    }

    @Test
    fun authorMarkdownIsUnchanged() {
        val text = "**Bold**, *italic*, [link](https://skripthub.net) and\n\n- a list\n- of items"
        assertEquals(text, HtmlCleaner.cleanText(text))
    }

    @Test
    fun htmlAndAuthorMarkdownMixed() {
        assertEquals("`<code>` stays, `this` converts", HtmlCleaner.cleanText("`<code>` stays, <code>this</code> converts"))
    }

    @Test
    fun leavesEntitiesForMarkedToRender() {
        val text = "&lt;none&gt; &amp; &quot;quoted&quot; &amp;lt; &notarealentity;"
        assertEquals(text, HtmlCleaner.cleanText(text))
    }

    @Test
    fun leavesPlainTextUnchanged() {
        assertEquals("2.2-dev23", HtmlCleaner.cleanText("2.2-dev23"))
    }

    // The author's own whitespace must survive (regressions found comparing real /gendocs output)

    @Test
    fun keepsAuthorParagraphBreaks() {
        // EffScriptFile: plain text with a blank line and no HTML
        val text = "Enables, disables, unloads, or reloads a script.\n\nDisabling a script unloads it."
        assertEquals(text, HtmlCleaner.cleanText(text))
    }

    @Test
    fun keepsAuthorLeadingLineBreak() {
        // EffBreakNaturally
        val text = "\nYou can add a tool, which will spawn items based on how that tool would break the block "
        assertEquals(text, HtmlCleaner.cleanText(text))
    }

    @Test
    fun keepsTrailingSpacesBetweenLines() {
        // resource_pack_request_response: lines that rely on a trailing space when joined
        assertEquals("sent via the ", HtmlCleaner.cleanText("sent via the "))
    }

    @Test
    fun linesWithoutHtmlAreReturnedAsIs() {
        val original = arrayOf("one\n\ntwo", "", "three ")
        assertEquals(original.toList(), HtmlCleaner.cleanTextLines(original).toList())
    }

    @Test
    fun tagBreakNextToAuthorNewlineDoesNotDoubleUp() {
        assertEquals("first  \nsecond", HtmlCleaner.cleanText("first<br>\nsecond"))
        assertEquals("first\n\nsecond", HtmlCleaner.cleanText("first\n\n<p>second"))
    }

    // Examples (Skript code)

    @Test
    fun examplesKeepMiniMessageFormatting() {
        val example = "send \"<b>Bold</b> <i>italic</i> <u>under</u><br><font:uniform>font</font> <red>red<reset>\""
        assertEquals(example, HtmlCleaner.cleanSampleCode(example))
    }

    @Test
    fun examplesKeepPlaceholderTags() {
        val example = "message \"You're holding a <%color of tool%>%color of tool%<reset> wool block\""
        assertEquals(example, HtmlCleaner.cleanSampleCode(example))
    }

    @Test
    fun examplesKeepIndentation() {
        assertEquals("\tif victim's health <= 3:", HtmlCleaner.cleanSampleCode("\tif victim's health <= 3:"))
        assertEquals("    send \"hi\"   ", HtmlCleaner.cleanSampleCode("    send \"hi\"   "))
    }

    @Test
    fun examplesStripHtmlOnlyTagsAndDecodeEntities() {
        assertEquals("set {_l} to {_volume}^(1/3) # x < y",
            HtmlCleaner.cleanSampleCode("<code>set {_l} to {_volume}^(1/3)</code> # x &lt; y"))
    }
}
