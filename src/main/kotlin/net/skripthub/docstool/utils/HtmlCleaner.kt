package net.skripthub.docstool.utils

/**
 * Converts hard-coded HTML in strings to Markdown for Skript Hub.
 */
object HtmlCleaner {
    // Known HTML tags that can be removed.
    private const val HTML_ONLY_TAGS = "a|abbr|blockquote|caption|cite|code|dd|del|div|dl|dt|h[1-6]|hr|img|ins|kbd" +
            "|li|mark|ol|p|samp|small|span|strong|sub|sup|table|tbody|td|th|thead|tt|ul|var"

    // HTML tags that MiniMessage also uses (<b>, <i>, <em>, <u>, <br>, <pre>, <font:...>, <tr:...>). In examples these
    // are valid text formatting tags, not HTML.
    private const val SHARED_TAGS = "b|br|em|font|i|pre|s|tr|u"

    private fun tagPattern(names: String): Regex =
        // The lookahead makes the name match exactly. [^<>]* keeps a match inside a single tag, so a stray '<'
        // (e.g. "x < y") can never swallow the text up to the next tag.
        Regex("""</?(?:$names)(?=[\s>/:])[^<>]*>""", RegexOption.IGNORE_CASE)

    private val HTML_ONLY_TAG = tagPattern(HTML_ONLY_TAGS)
    private val ANY_HTML_TAG = tagPattern("$HTML_ONLY_TAGS|$SHARED_TAGS")

    private val PAIRED = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private val CODE = Regex("""<(?:code|tt)(?=[\s>])[^<>]*>(.*?)</(?:code|tt)\s*>""", PAIRED)
    private val LINK = Regex("""<a(?=[\s>])([^<>]*)>(.*?)</a\s*>""", PAIRED)
    private val ABSOLUTE_HREF = Regex("""href\s*=\s*(["'])(https?://[^"']+)\1""", RegexOption.IGNORE_CASE)
    private val BOLD = Regex("""<(?:b|strong)(?=[\s>])[^<>]*>(.*?)</(?:b|strong)\s*>""", PAIRED)
    private val ITALIC = Regex("""<(?:i|em)(?=[\s>])[^<>]*>(.*?)</(?:i|em)\s*>""", PAIRED)

    // Structural placeholders. Layout tags like <p>, <li> and <br> are first swapped for one of these, then turned into
    // line breaks at the end so the right number of line breaks are used. Doing it in two steps lets us tidy up breaks
    // that came from tags without touching the line breaks the author put in. These are invisible characters that
    // never show up in real text.
    private const val PARAGRAPH = '\u0002'   // Becomes a blank line (<p>, <ul>, <div>, ...)
    private const val LINE = '\u0003'        // Becomes a new line (between list items)
    private const val HARD_BREAK = '\u0004'  // Becomes a Markdown line break (<br>)
    // Code spans are swapped for a numbered placeholder like "\u00010\u0001" so later steps can't change what's
    // inside them. They're put back at the very end.
    private const val CODE_TOKEN = '\u0001'

    private val LIST_ITEM_START = Regex("""<li(?=[\s>/])[^<>]*>""", RegexOption.IGNORE_CASE)
    private val LIST_ITEM_END = Regex("""</li\s*>""", RegexOption.IGNORE_CASE)
    private val BREAK_TAG = tagPattern("br")
    private val BLOCK_TAG = tagPattern("blockquote|dd|div|dl|dt|h[1-6]|hr|ol|p|pre|table|tr|ul")
    private const val PLACEHOLDERS = "$PARAGRAPH$LINE$HARD_BREAK"

    // A group of structural placeholders next to each other, along with any of the author's line breaks and spaces
    // mixed in. It must contain at least one placeholder, so the author's own line breaks on their own never match.
    private val STRUCTURE_PLACEHOLDER_GROUP =
        Regex("""(?:[ \t]*(?:[$PLACEHOLDERS]|\n))*[ \t]*[$PLACEHOLDERS](?:[ \t]*(?:[$PLACEHOLDERS]|\n))*""")
    private val CODE_TOKEN_REF = Regex("""$CODE_TOKEN(\d+)$CODE_TOKEN""")

    // '<' that would start an HTML tag in Markdown. Escaped so placeholders like <what> stay visible. Skipped when the
    // author already escaped it, and for Markdown autolinks (<https://...>).
    private val TAG_LIKE_LT = Regex("""(?<!\\)<(?=/?[A-Za-z])(?!(?:https?|ftp)://|mailto:)""", RegexOption.IGNORE_CASE)

    // Code spans and fenced code content is not modified.
    private val AUTHOR_CODE = Regex("""(`+)(.+?)\1""", RegexOption.DOT_MATCHES_ALL)

    private val ENTITY = Regex("""&(?:#(\d+)|#[xX]([0-9a-fA-F]+)|([a-zA-Z]+));""")
    private val NAMED_ENTITIES = mapOf(
        "lt" to "<",
        "gt" to ">",
        "amp" to "&",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
        "ndash" to "–",
        "mdash" to "—",
    )

    /**
     * Converts the HTML in a string to Markdown.
     *
     * - `<code>`/`<tt>` become code spans, `<b>`/`<strong>` bold, `<i>`/`<em>` italic.
     * - Links keep their text, as a Markdown link when the target is an absolute URL.
     * - `<br>` becomes a hard line break, `<li>` a "- " list item, and `<p>`, `<ul>`, `<ol>`, ... paragraph breaks.
     * - Remaining '<' that would read as an HTML tag (placeholders such as `<what>`) are escaped.
     * - Entities are left for marked to render, except inside code spans, where Markdown shows them literally.
     */
    fun cleanText(text: String): String {
        val codeSpans = mutableListOf<String>()
        val converted = text
            .replace(AUTHOR_CODE) { match ->
                codeSpans.add(match.value)
                "$CODE_TOKEN${codeSpans.size - 1}$CODE_TOKEN"
            }
            .replace(CODE) { match ->
                codeSpans.add(codeSpan(match.groupValues[1]))
                "$CODE_TOKEN${codeSpans.size - 1}$CODE_TOKEN"
            }
            .replace(LINK) { match -> link(match.groupValues[1], match.groupValues[2]) }
            .replace(BOLD) { match -> emphasis(match.groupValues[1], "**") }
            .replace(ITALIC) { match -> emphasis(match.groupValues[1], "*") }
            .replace(LIST_ITEM_START) { "$LINE- " }
            .replace(LIST_ITEM_END) { LINE.toString() }
            .replace(BREAK_TAG) { HARD_BREAK.toString() }
            .replace(BLOCK_TAG) { PARAGRAPH.toString() }
            .replace(ANY_HTML_TAG) { "" }
            .replace(TAG_LIKE_LT) { "\\<" }

        return resolveStructure(converted)
            .replace(CODE_TOKEN_REF) { match -> codeSpans[match.groupValues[1].toInt()] }
    }

    /**
     * Converts multiline line groups of text like descriptions to Markdown.
     * Lines are converted together, because lists and paragraphs span lines (e.g. a "<ul>" line followed by "<li>"
     * lines).
     */
    fun cleanTextLines(lines: Array<String>): Array<String> {
        val joined = lines.joinToString("\n")
        val cleaned = cleanText(joined)
        if (cleaned == joined) {
            return lines
        }
        return cleaned.split("\n").toTypedArray()
    }

    /**
     * Cleans example code. Only tags that can't be Skript/MiniMessage formatting are removed. Entities are decoded,
     * since examples are shown as code.
     */
    fun cleanSampleCode(example: String): String {
        return decodeEntities(example.replace(HTML_ONLY_TAG, ""))
    }

    private fun resolveStructure(text: String): String {
        // Each group will resolve to a single line break pattern.
        return text.replace(STRUCTURE_PLACEHOLDER_GROUP) { match ->
            // A break at the very start or end of the text has nothing to separate.
            if (match.range.first == 0 || match.range.last == text.length - 1) {
                return@replace ""
            }
            val group = match.value
            val newlines = group.count { it == '\n' }
            when {
                PARAGRAPH in group || newlines >= 2 -> "\n\n"
                LINE in group -> "\n"
                else -> "  \n" // Just a <br>. Two trailing spaces is Markdown's line break.
            }
        }
    }

    private fun codeSpan(content: String): String {
        // Code spans show their content literally, so tags are removed and entities decoded here.
        val code = decodeEntities(ANY_HTML_TAG.replace(content, ""))
            .replace(Regex("""\s*\n\s*"""), " ")
        if (code.isBlank()) {
            return code
        }
        val longestBacktickRun = Regex("`+").findAll(code).maxOfOrNull { it.value.length } ?: 0
        val fence = "`".repeat(longestBacktickRun + 1)
        val padding = if (code.startsWith("`") || code.endsWith("`")) " " else ""
        return "$fence$padding$code$padding$fence"
    }

    private fun link(attributes: String, text: String): String {
        // Filter out relative links (e.g. "#sin") that would only work on Skript's own documentation site.
        val url = ABSOLUTE_HREF.find(attributes)?.groupValues?.get(2)
        if (url == null || text.isBlank()) {
            return text
        }
        return "[$text]($url)"
    }

    private fun emphasis(content: String, delimiter: String): String {
        // Markdown emphasis can't start or end with whitespace, so keep the spaces outside the delimiters.
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            return content
        }
        val leading = content.takeWhile { it.isWhitespace() }
        val trailing = content.takeLastWhile { it.isWhitespace() }
        return "$leading$delimiter$trimmed$delimiter$trailing"
    }

    private fun decodeEntities(text: String): String {
        // Decoded in a single pass, so an escaped entity such as "&amp;lt;" becomes the text "&lt;" rather than "<".
        return text.replace(ENTITY) { match ->
            val (decimal, hex, name) = match.destructured
            val decoded = when {
                decimal.isNotEmpty() -> codePointToString(decimal.toIntOrNull())
                hex.isNotEmpty() -> codePointToString(hex.toIntOrNull(16))
                else -> NAMED_ENTITIES[name.lowercase()]
            }
            // Unknown entities are left as written
            decoded ?: match.value
        }
    }

    private fun codePointToString(codePoint: Int?): String? {
        if (codePoint == null || codePoint == 0 || !Character.isValidCodePoint(codePoint))
            return null
        return String(Character.toChars(codePoint))
    }
}
