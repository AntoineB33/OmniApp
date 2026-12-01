package org.example.project

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ContextDefault
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-01: *"By default, there is a category called something like check box list, associated with several contexts
 * in the app. This category defines that every context associated to it set to on the search configuration element that
 * makes the right-click select the check box and deselect every other"* — then, the page selector left out, *"From my last
 * prompt"*. **Every drop-down of the code whose options have check boxes is given "check box list"**, read off the code
 * here so a new one cannot be missed; and an account given the category by an earlier build gets the ones it lacks.
 */
class CheckBoxListTest {
    private val sources = File("src/commonMain/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    /** The drop-downs the code draws with check boxes, by name, each with where it is drawn. */
    private fun checkBoxDropDownsOfTheCode(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val boxed = Regex("""\b(?:CheckBoxDropDown|KindsDropDown|ElementsDropDown)\(\s*"([^"]+)"""")
        val dynamic = Regex("""\b(?:CheckBoxDropDown|KindsDropDown|ElementsDropDown)\(\s*setting\.name(?:\s*\+\s*"([^"]*)")?\s*[,)]""")
        val settingBranch = Regex("""SearchDomain\.Setting\.(\w+)\s*->""")
        val menu = Regex("""\bOptionSearchMenu\(\s*"([^"]+)"""")
        for (file in sources) {
            val text = file.readText()
            boxed.findAll(text).forEach { out[it.groupValues[1]] = file.name }
            // An option menu with boxes: its options say `checked =` something other than null (not `choiceOptions`).
            menu.findAll(text).forEach { m ->
                val call = text.substring(m.range.first, minOf(text.length, m.range.first + 900))
                val checked = Regex("""checked\s*=\s*([^,\n]+)""").find(call)?.groupValues?.get(1)?.trim()
                if (checked != null && checked != "null" && "choiceOptions(" !in call.substringBefore("checked")) out[m.groupValues[1]] = file.name
            }
            // A configuration's own drop-down, named by it: the branch of `when (setting)` it is drawn in.
            val lines = text.lines()
            var branch: String? = null
            for (line in lines) {
                settingBranch.find(line)?.let { branch = it.groupValues[1] }
                dynamic.find(line)?.let { m -> branch?.let { out[it + m.groupValues[1]] = file.name } }
            }
        }
        return out
    }

    @Test
    fun every_check_box_drop_down_of_the_code_is_given_check_box_list() {
        val code = checkBoxDropDownsOfTheCode()
        // The ones the user named, and the reading itself: the page selector, a task's categories, the types.
        assertTrue("PageNavButton" in code && "TaskCategoryCell" in code && "Types" in code && "AddedIn windows" in code, code.toString())
        assertEquals(emptyList(), code.keys.filter { it !in ContextDomain.CHECK_BOX_DROP_DOWNS }.map { "${it} (${code[it]})" })
        assertEquals(emptyList(), ContextDomain.CHECK_BOX_DROP_DOWNS.filter { it !in code }, "named but drawn with no check box")
        // Each is a context of its own, so the category reaches it alone.
        assertEquals(emptyList(), ContextDomain.CHECK_BOX_DROP_DOWNS.filter { ContextDomain.context(ContextDomain.DROP_DOWN_PREFIX + it) == null })
    }

    @Test
    fun the_page_selector_checks_alone_at_a_right_click() {
        val state = ContextDomain.withAppCategories(SchedulerState.empty())
        assertTrue(ContextDomain.configOf(state, "drop-down:PageNavButton").rightClickChecksAlone)
        assertTrue(ContextDomain.configOf(state, "drop-down:TaskCategoryCell").rightClickChecksAlone)
        // A list of choices with no box is not one.
        assertTrue(!ContextDomain.configOf(state, "drop-down:row parts").rightClickChecksAlone)
        assertTrue(!ContextDomain.configOf(state, "drop-down:AlertSoundDropdown").rightClickChecksAlone)
    }

    /** An account the first build of 2026-12-01 gave the category: the drop-downs it missed are given, its mistake taken off. */
    @Test
    fun an_account_given_the_category_before_gets_the_ones_it_lacks_once() {
        val id = CategoryId(ContextDomain.CHECK_BOX_LIST_CATEGORY)
        val parent = ElementTree.categoryKey(id)
        fun link(context: String) = ElementLink(ElementTree.linkId(parent, ContextDomain.keyOf(context)), parent, ContextDomain.keyOf(context))
        val before = SchedulerState.empty().copy(
            categories = listOf(Category(id = id, title = "check box list")),
            contextDefaults = ContextDomain.withCategorySettings(emptyList(), id.value, SearchDomain.Config(rightClickChecksAlone = true)),
            elementLinks = listOf(link("drop-down:Types"), link("drop-down:row parts")),
        )
        val after = ContextDomain.withAppCategories(before)
        val given = ElementTree.childrenOf(after, parent).map { it.substringAfter('/') }.toSet()
        assertEquals(ContextDomain.CHECK_BOX_DROP_DOWNS.map { ContextDomain.DROP_DOWN_PREFIX + it }.toSet(), given)
        assertTrue(ContextDomain.withAppCategories(after) === after, "once")
        // The user takes the page selector off: it is not given again at the next load.
        val off = after.copy(elementLinks = after.elementLinks.filterNot { it.child == ContextDomain.keyOf("drop-down:PageNavButton") })
        assertTrue(ContextDomain.withAppCategories(off) === off)
        assertTrue(!ContextDomain.configOf(off, "drop-down:PageNavButton").rightClickChecksAlone)
        // A deleted category is not put back.
        val deleted = after.copy(categories = emptyList())
        assertTrue(ContextDomain.withAppCategories(deleted) === deleted)
        // The row of what was given is no context: no window reads it, none lists it.
        assertTrue(ContextDomain.context(ContextDomain.appGivenId(id.value)) == null)
        assertTrue(after.contextDefaults.any { it == after.contextDefaults.single { r -> r.id == ContextDomain.appGivenId(id.value) } })
        assertTrue(ContextDefault(ContextDomain.appGivenId(id.value), "").id.startsWith("app-given:"))
    }
}
