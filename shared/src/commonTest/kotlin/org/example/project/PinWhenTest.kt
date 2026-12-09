package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.SearchDomain.PinWhen
import org.example.project.scheduler.model.TaskId

/**
 * User 2026-12-09: *"there should be an action to define if an action row should be pinned by default when the added
 * elements list check a condition, and unpinned when not. For example, by default, when the added elements list is empty
 * and the user clicks on an md row in the search result section, the action section has the text row pinned"*
 * ([SearchDomain.Config.pinWhen], [SearchDomain.withConditionalPins]).
 */
class PinWhenTest {
    private val md = SearchDomain.ItemResult(Kind.Md, "m1", "note", "")
    private val md2 = SearchDomain.ItemResult(Kind.Md, "m2", "other", "")
    private val task = SearchDomain.TaskResult(TaskId("a"), "a", emptyList(), inTaskTree = true)
    private val textPin = SearchDomain.actionPin(AddedAction.MdText)

    @Test
    fun an_md_row_clicked_alone_pins_its_text_and_the_pin_opens_the_text_row() {
        val config = SearchDomain.pageDefaultConfig("")
        assertEquals(SearchDomain.DEFAULT_PIN_WHEN, config.pinWhen, "on by default")
        assertTrue(SearchDomain.Setting.PinWhen in SearchDomain.activeSettings(config), "said in \"Currently on\"")
        val pinned = SearchDomain.withConditionalPins(config, listOf(md))
        assertEquals(textPin, pinned.pinnedActionRow)
        // The pin stands for a row the section lists: "Text" of that md element, opened.
        val added = listOf(md)
        val groups = SearchDomain.shownActionGroups(
            SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added),
            added,
            pinned,
        )
        val opened = assertNotNull(SearchDomain.withPinnedActionRowOpen(pinned, groups))
        val row = SearchDomain.actionListRows(groups, opened).single { it.id == SearchDomain.pinnedRowOf(opened, groups) }
        assertEquals(AddedAction.MdText, row.action)
        assertTrue(row.open)
    }

    @Test
    fun the_pin_goes_once_the_condition_no_longer_holds_and_a_hand_pin_stays() {
        val config = SearchDomain.withConditionalPins(SearchDomain.pageDefaultConfig(""), listOf(md))
        assertNull(SearchDomain.withConditionalPins(config, emptyList()).pinnedActionRow, "nothing added")
        assertNull(SearchDomain.withConditionalPins(config, listOf(md, md2)).pinnedActionRow, "two md elements: not one")
        assertNull(SearchDomain.withConditionalPins(config, listOf(md, task)).pinnedActionRow, "not every one an md element")
        val byHand = config.copy(pinnedActionRow = "kind/Task")
        assertEquals(byHand, SearchDomain.withConditionalPins(byHand, listOf(task)), "a pin no rule set is left alone")
        val none = config.copy(pinWhen = emptyList())
        assertEquals(none, SearchDomain.withConditionalPins(none, emptyList()), "no rule: nothing moves")
    }

    @Test
    fun any_count_and_the_first_rule_that_holds_wins() {
        val rules = listOf(PinWhen(AddedAction.MdDelete, Kind.Md, null), PinWhen(AddedAction.MdText, Kind.Md, 1))
        val config = SearchDomain.Config(pinWhen = rules)
        assertEquals(SearchDomain.actionPin(AddedAction.MdDelete), SearchDomain.withConditionalPins(config, listOf(md)).pinnedActionRow)
        assertEquals(SearchDomain.actionPin(AddedAction.MdDelete), SearchDomain.withConditionalPins(config, listOf(md, md2)).pinnedActionRow)
    }

    @Test
    fun stored_rules_round_trip_and_an_older_payload_gets_the_default() {
        val rules = listOf(PinWhen(AddedAction.MdDelete, Kind.Md, null), PinWhen(AddedAction.MdText, Kind.Md, 2))
        val config = SearchDomain.Config(pinWhen = rules)
        assertEquals(rules, assertNotNull(SearchDomain.Config.decode(config.encode())).pinWhen)
        val none = SearchDomain.Config(pinWhen = emptyList())
        assertEquals(emptyList(), assertNotNull(SearchDomain.Config.decode(none.encode())).pinWhen, "none stays none")
        val older = SearchDomain.Config().encode().replace(Regex(""","?"pinWhen":\[[^\]]*\],?""")) { m ->
            if (m.value.startsWith(",") && m.value.endsWith(",")) "," else ""
        }
        assertTrue("pinWhen" !in older)
        assertEquals(SearchDomain.DEFAULT_PIN_WHEN, assertNotNull(SearchDomain.Config.decode(older)).pinWhen)
        val unknown = config.encode().replace("\"MdDelete\"", "\"Gone\"")
        assertEquals(listOf(PinWhen(AddedAction.MdText, Kind.Md, 2)), assertNotNull(SearchDomain.Config.decode(unknown)).pinWhen)
    }
}
