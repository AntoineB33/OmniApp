package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ContextDomain

/**
 * User 2026-12-05: *"the actions section A of the window W doesn't have the same background right-click menu (since it has
 * the bg menu of W plus the one of A), the difference comes from the set associated to the context of the bg menu of A."*
 */
class SectionBackgroundMenuContextTest {
    @Test
    fun a_sections_background_menu_is_its_own_context_the_windows_and_the_sections_entries() {
        val window = ContextDomain.configOf(emptyList(), ContextDomain.menuContextId("SearchPartsMenu", rightClick = true)).entries
        val section = ContextDomain.configOf(emptyList(), ContextDomain.menuContextId(ContextDomain.SECTION_BACKGROUND_MENU, rightClick = true)).entries
        assertTrue(window.none { it.startsWith("section ") }, "the window's background lists the window's entries: $window")
        assertEquals(window, section.take(window.size), "a section's lists the window's first")
        assertTrue("section the actions" in section && "section 2 the actions" in section, "then the sections' own")
    }
}
