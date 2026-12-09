package org.example.project

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * User 2026-12-09 (*"Fix the project. Make sure docs\general.md is fully satisfied"*, after *"I went to a window S that is
 * the search configuration of window O, looked at 'Currently on' in S, and saw Types: option even though O listed elements
 * that are not only option elements"*): **a window's rows are its configuration's answer**. Every way a caller gives a
 * Search window rows is read by a filter of its configuration — a row of its ▾ the user sees and turns off — never drawn
 * beside it under a label ("Listed from", removed). A new way to give a Search window rows fails here until it has its
 * filter.
 */
class RowSourcesAreFiltersTest {
    private val root: File by lazy { generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile } }
    private val window: String by lazy { File(root, "shared/src/commonMain/kotlin/org/example/project/ui/SearchWindow.kt").readText() }
    private val domain: String by lazy { File(root, "shared/src/commonMain/kotlin/org/example/project/scheduler/domain/SearchDomain.kt").readText() }
    private val body: String by lazy { window.substring(window.indexOf("\nfun SearchWindow(")) }

    /** The parameters of `SearchWindow`, name to type. */
    private val parameters: Map<String, String> by lazy {
        val head = body.substring(0, body.indexOf("\n) {"))
        Regex("""^    (\w+): ([^=\n]+?)(?: = .*)?,?$""", RegexOption.MULTILINE)
            .findAll(head)
            .associate { it.groupValues[1] to it.groupValues[2].trim().removeSuffix(",") }
    }

    /**
     * Each row source, and the filter whose answer its rows are. The ▾ tree's rows are the search configurations its own
     * configuration searches (types "search configuration", [org.example.project.scheduler.domain.SearchDomain.shownConfigurationNodes]).
     */
    private val filterOf = mapOf(
        "SearchOptions" to "optionsOf",
        "MenuSearchRows" to "menuOf",
        "AddedSearchRows" to "addedIn",
        "ActionSearchRows" to "actionsOf",
        "SearchPicker" to "pickable",
        "SearchTreeList" to "SearchConfiguration",
    )

    @Test
    fun every_row_source_of_a_search_window_is_a_filter_of_its_configuration() {
        val sources = parameters.values.map { it.removeSuffix("?") }.filter { Regex("""^\w*(Rows|Options|Picker|TreeList)$""").matches(it) }.toSet()
        assertEquals(filterOf.keys, sources, "a row source with no filter of its own")
        for (filter in filterOf.values) assertTrue(domain.contains(filter), "$filter is no part of the configuration")
    }

    @Test
    fun no_label_says_where_rows_come_from_beside_the_configuration() {
        assertFalse(Regex("""\bListedFrom\b""").containsMatchIn(domain + window) || "listedFromOf" in window || "withListedFrom" in window)
    }
}
