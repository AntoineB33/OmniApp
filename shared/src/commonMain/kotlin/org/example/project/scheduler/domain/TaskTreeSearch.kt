package org.example.project.scheduler.domain

/**
 * Text matching for the Search window's bars: where a query hits inside a text, under the bar's toggles
 * (match case, whole word, regular expression).
 */
object TaskTreeSearch {

    /**
     * The toggles on a search bar. [regex] is user rule 2026-11-06 ("Use regular expression"): the query is then a regular expression, an invalid one matching nothing.
     */
    data class Options(
        val matchCase: Boolean = false,
        val wholeWord: Boolean = false,
        val regex: Boolean = false,
    )

    /**
     * The non-overlapping ranges of [query] in [title], left to right. A range rejected by
     * [Options.wholeWord] does not consume the text it overlapped — the scan resumes one character in, so
     * "cat" still matches the second word of "concat cat".
     */
    fun ranges(title: String, query: String, options: Options): List<IntRange> {
        if (options.regex) return regexRanges(title, query, options)
        if (query.isEmpty() || title.length < query.length) return emptyList()
        val result = mutableListOf<IntRange>()
        var from = 0
        while (from <= title.length - query.length) {
            val at = title.indexOf(query, from, ignoreCase = !options.matchCase)
            if (at < 0) break
            val end = at + query.length
            if (!options.wholeWord || isWholeWord(title, at, end)) {
                result += at until end
                from = end
            } else {
                from = at + 1
            }
        }
        return result
    }

    /** [ranges] for a regular expression: each non-empty match, left to right, the whole-word rule applied as for text. */
    private fun regexRanges(title: String, pattern: String, options: Options): List<IntRange> {
        if (pattern.isEmpty() || title.isEmpty()) return emptyList()
        val regex =
            runCatching { Regex(pattern, if (options.matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)) }.getOrNull()
                ?: return emptyList()
        return regex.findAll(title)
            .filter { it.range.last >= it.range.first }
            .filter { !options.wholeWord || isWholeWord(title, it.range.first, it.range.last + 1) }
            .map { it.range }
            .toList()
    }

    /** Whether [pattern] is a regular expression this platform reads. */
    fun isValidRegex(pattern: String): Boolean = runCatching { Regex(pattern) }.isSuccess

    private fun isWholeWord(title: String, start: Int, end: Int): Boolean {
        val before = if (start == 0) null else title[start - 1]
        val after = if (end >= title.length) null else title[end]
        return !before.isWordChar() && !after.isWordChar()
    }

    private fun Char?.isWordChar(): Boolean = this != null && (isLetterOrDigit() || this == '_')
}
