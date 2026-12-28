package org.example.project.general

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.InARow
import org.example.project.onEdt
import org.example.project.scheduler.domain.ContextDefault
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.ArrowSearches
import org.example.project.ui.ConfigurationTreeWindow
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalArrowRoot
import org.example.project.ui.LocalArrowSearches
import org.example.project.ui.LocalContextDefaults
import org.example.project.ui.LocalTransientMenuHost
import org.example.project.ui.LocalWindowFrameHost
import org.example.project.ui.OptionSearchMenu
import org.example.project.ui.SearchOptions
import org.example.project.ui.TransientMenuHost
import org.example.project.ui.WindowFrameHost
import org.example.project.ui.transientMenuDismissRoot

/**
 * **`docs/general/window_row.md`'s rules of search configurations, each gated** (user 2026-12-18: *"every rule in docs\general.md has a
 * structural or automated enforcement gate"*):
 *
 * - § row attributes: *"Whether expanded result rows show their task sub-trees or linked element children is itself a
 *   setting in that window's search configuration, shared by every caller and sections"* — the setting stands in the
 *   configuration of EVERY context a window appears in (a caller's, a section's, a menu's), none leaving it out;
 * - § row attributes: *"two search configuration rows with the same id in two different search windows can have a
 *   different state"*, and the state of the row in the configuration window of A defines A's configuration alone;
 * - § caller: *"When a caller supplies its text as the pop-up's search query, the search bar remains editable and edits
 *   to it update that text."*;
 * - § caller: *"The caller defines the search configuration of the window it summons. The user can change it."*
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class GeneralMdConfigurationRulesTest {

    private fun leaves(nodes: List<SearchDomain.ConfigurationNode>): List<SearchDomain.Setting> = nodes.flatMap { n ->
        when (n) {
            is SearchDomain.ConfigurationLeaf -> listOf(n.setting)
            is SearchDomain.ConfigurationCategory -> leaves(n.children)
            else -> emptyList()
        }
    }

    @Test
    fun the_children_setting_is_in_the_configuration_of_every_context_a_window_appears_in() {
        val contexts = ContextDomain.CONTEXTS
        assertTrue(contexts.size > 20, "the contexts looked at: ${contexts.size}")
        val missing = contexts.filter { c ->
            SearchDomain.Setting.ShowExpandedChildren !in leaves(SearchDomain.configurationTree(ContextDomain.configOf(emptyList(), c.id)))
        }.map { it.id }
        assertEquals(emptyList(), missing, "contexts whose configuration has no \"Expanded rows show their children under them, shifted right\"")
    }

    // --- Scenes ---

    private class Scene(content: @Composable () -> Unit) {
        val menus = TransientMenuHost()
        val scene = onEdt {
            ImageComposeScene(1400, 900, density = Density(1f)) {
                MaterialTheme {
                    CompositionLocalProvider(LocalTransientMenuHost provides menus, LocalWindowFrameHost provides WindowFrameHost()) {
                        Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus)) { InARow { content() } }
                    }
                }
            }
        }
        private var time = 0L
        fun frames(n: Int = 10) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun close() = onEdt { scene.close() }
    }

    private fun SemanticsNode.text(): String? = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

    @Test
    fun a_configuration_row_has_its_own_state_in_each_window_and_sets_that_window_alone() {
        val state = SchedulerState.empty()
        val label = SearchDomain.Setting.ShowExpandedChildren.label
        val inside = HashMap<String, Map<String, String>>()
        val registry = ArrowSearches(read = { inside[it].orEmpty() }, write = { root, all -> inside[root] = all })
        for (owner in listOf("A", "B")) registry.set(owner, ArrowSearches.ARROW, SearchDomain.CONFIGURATION_SEARCH.copy(query = label))
        var a by mutableStateOf(SearchDomain.Config(showExpandedChildren = true))
        var b by mutableStateOf(SearchDomain.Config(showExpandedChildren = false))
        val openers = org.example.project.ui.SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {})
        val handlers = org.example.project.ui.AddedActionHandlers(
            onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
            onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
            onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
        )
        val embedded: @Composable (org.example.project.ui.EmbeddedSearchRequest, Modifier) -> Unit = { request, modifier ->
            org.example.project.ui.SearchWindow(
                state = state, openers = openers, onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                actionHandlers = handlers, onIntent = {}, onDismiss = request.onDismiss, config = request.config,
                onConfigChange = request.onConfigChange, openedConfig = request.openedConfig,
                splits = request.splits, onSplitsChange = request.onSplitsChange, treeList = request.treeList,
                embedded = true, modifier = modifier,
            )
        }
        val s = Scene {
            Row(Modifier.fillMaxSize()) {
                for ((owner, get, set) in listOf(Triple("A", { a }, { c: SearchDomain.Config -> a = c }), Triple("B", { b }, { c: SearchDomain.Config -> b = c }))) {
                    Box(Modifier.width(700.dp).fillMaxHeight()) {
                        CompositionLocalProvider(org.example.project.ui.LocalEmbeddedSearch provides embedded, LocalArrowSearches provides registry, LocalArrowOwner provides owner, LocalArrowRoot provides owner) {
                            ConfigurationTreeWindow(
                                state = state, config = get(), openedConfig = null, onConfigChange = set,
                                nowMillis = { 0L }, windows = emptyList(), claudeLogs = org.example.project.claudelogs.ClaudeLogCatalog.EMPTY,
                                onPickOnCalendar = {}, windowId = "ConfigSearch of $owner", onDismiss = {},
                            )
                        }
                    }
                }
            }
        }
        try {
            s.frames()
            fun toggleIn(left: Boolean): SemanticsNode? {
                val all = s.nodes()
                val row = all.filter { it.text() == label && (it.boundsInWindow.center.x < 700f) == left }.minByOrNull { it.boundsInWindow.top } ?: return null
                return all.filter { it.config.getOrNull(SemanticsProperties.ToggleableState) != null && (it.boundsInWindow.center.x < 700f) == left }
                    .minByOrNull { kotlin.math.abs(it.boundsInWindow.center.y - row.boundsInWindow.center.y) }
                    ?.takeIf { kotlin.math.abs(it.boundsInWindow.center.y - row.boundsInWindow.center.y) < 40f }
            }
            val inA = assertNotNull(toggleIn(true), "the row \"$label\" and its switch in A's configuration window: ${s.nodes().mapNotNull { it.text() }.take(40)}")
            val inB = assertNotNull(toggleIn(false), "the same row in B's configuration window")
            assertEquals(androidx.compose.ui.state.ToggleableState.On, inA.config[SemanticsProperties.ToggleableState], "A's row: A's state")
            assertEquals(androidx.compose.ui.state.ToggleableState.Off, inB.config[SemanticsProperties.ToggleableState], "B's row, the same id: B's state")
            onEdt { inA.config[SemanticsActions.OnClick].action?.invoke() }
            s.frames()
            assertFalse(a.showExpandedChildren, "A's row set A's configuration")
            assertFalse(b.showExpandedChildren, "B's configuration untouched")
            assertEquals(androidx.compose.ui.state.ToggleableState.Off, toggleIn(false)?.config?.get(SemanticsProperties.ToggleableState), "B's row unchanged")
        } finally {
            s.close()
        }
    }

    @Test
    fun a_callers_text_is_its_pop_ups_query_and_edits_to_it_update_that_text() {
        var text by mutableStateOf("ban")
        val s = Scene {
            OptionSearchMenu(
                name = "synced query test",
                open = true,
                onDismiss = {},
                options = SearchOptions(listOf("a" to "apple", "b" to "banana"), checked = null, onClick = {}),
                syncedQuery = text,
                onSyncedQueryChange = { text = it },
                focusable = false,
            )
        }
        try {
            s.frames()
            val bar = assertNotNull(s.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "ban" }, "the bar holds the caller's text")
            assertTrue(bar.config.contains(SemanticsActions.SetText), "the bar stays editable")
            assertTrue(s.nodes().any { it.text() == "banana" } && s.nodes().none { it.text() == "apple" }, "the rows are the query's")
            onEdt { bar.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("app")) }
            s.frames()
            assertEquals("app", text, "an edit of the bar updates the caller's text")
            assertTrue(s.nodes().any { it.text() == "apple" } && s.nodes().none { it.text() == "banana" }, "and the rows follow")
            text = "b"
            s.frames()
            assertTrue(s.nodes().any { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "b" }, "the caller's text, changed, is the bar's again")
        } finally {
            s.close()
        }
    }

    @Test
    fun the_caller_defines_the_configuration_of_the_window_it_summons_and_the_user_changes_it() {
        // Two callers, each naming its context: the account stores for one a configuration with no search bar row.
        val noBar = ContextDefault(ContextDomain.DROP_DOWN_PREFIX + "period drawing", SearchDomain.OPTION_SEARCH.copy(pinned = emptyList()).encode())
        var caller by mutableStateOf("period drawing")
        val s = Scene {
            CompositionLocalProvider(LocalContextDefaults provides listOf(noBar)) {
                androidx.compose.runtime.key(caller) {
                    OptionSearchMenu(
                        name = caller,
                        open = true,
                        onDismiss = {},
                        options = SearchOptions(listOf("a" to "apple", "b" to "banana"), checked = null, onClick = {}),
                        focusable = false,
                    )
                }
            }
        }
        try {
            s.frames()
            fun bars() = s.nodes().filter { it.config.contains(SemanticsProperties.EditableText) }
            assertTrue(bars().isEmpty(), "the caller whose context has no bar row summons a window without one")
            caller = "picked timers"
            s.frames()
            val bar = assertNotNull(bars().firstOrNull(), "another caller, its context's own: a bar row")
            // The user changes it: what the window shows is its configuration as they set it, from the caller's.
            onEdt { bar.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("ban")) }
            s.frames()
            assertTrue(s.nodes().any { it.text() == "banana" } && s.nodes().none { it.text() == "apple" }, "the user's change is the window's")
        } finally {
            s.close()
        }
    }
}
