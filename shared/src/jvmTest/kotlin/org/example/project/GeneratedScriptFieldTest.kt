package org.example.project

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScriptInWords
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock
import org.example.project.ui.CalendarDisplayMode
import org.example.project.ui.EditRefusals
import org.example.project.ui.LocalChangeFromRow
import org.example.project.ui.MenuControl
import org.example.project.ui.MenuControlHost
import org.example.project.ui.MenuControlItem

/**
 * The generated script as the user meets it (`docs/scheduler/scheduler_requirements.md`: *"The generated script is changed
 * only when the generator finds a new one or the user edits it"*): the field says the script in force, follows it until
 * the user writes in it, does what they wrote by its button — and, refused, turns the row above it red and keeps the text
 * as typed (`docs/general/window_row.md` § *User edit errors*).
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class GeneratedScriptFieldTest {
    private val HOUR = 3_600_000L

    /** A Tuesday at 08:00 UTC. */
    private val now = 1_765_267_200_000L

    private val clock = SchedulerReducer.clock
    private val horizon = SchedulerReducer.scheduleHorizonEndMillis
    private val breaks = SchedulerReducer.frozenScreenBreaks

    @BeforeTest
    fun seams() {
        SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = now }
        SchedulerReducer.scheduleHorizonEndMillis = { it + 20 * HOUR }
        SchedulerReducer.frozenScreenBreaks = { anchoredRecord(now) }
    }

    @AfterTest
    fun restore() {
        SchedulerReducer.clock = clock
        SchedulerReducer.scheduleHorizonEndMillis = horizon
        SchedulerReducer.frozenScreenBreaks = breaks
    }

    private fun planned(): SchedulerState {
        var s = SchedulerState.empty().copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, sleep = SleepSchedule(sleepDurationMinutes = 8 * 60))
        for ((i, title) in listOf("Read", "Write", "Walk").withIndex()) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[i], title))
        }
        return SchedulerReducer.reduce(s, SchedulerIntent.RefreshSchedule(now))
    }

    /** The field, drawn in a row whose parent row is "P", over a live account. */
    private inner class Field(initial: SchedulerState) {
        var state by mutableStateOf(initial)
        val surface = Any()
        val refusals = EditRefusals(read = { state }, dismissNotice = { dispatch(SchedulerIntent.DismissCategoryRuleError) })
        private var time = 0L

        fun dispatch(intent: SchedulerIntent) {
            state = SchedulerReducer.reduce(state, intent)
        }

        private fun host() = MenuControlHost(
            state = state, sleeping = false, onlineStatus = null, displayMode = CalendarDisplayMode.Week,
            onSetVoice = {}, onSetNotifications = {}, onLookAwayNow = {}, onSwitchTask = {}, onToggleSleepWork = {}, onPingThisTime = {},
            onOpenOnline = {}, onSetAutoSchedule = {}, onSetReminders = {}, onSetScreenBreaks = {}, onSetDisplayMode = {},
            onSetPlanTimeLimit = {}, onSetMinimumTimeWeight = {}, onSetSleepSchedule = {}, onSetSoundVolume = {},
            nowMillis = { now },
            onEditScript = { before, after, shownAt ->
                val earlier = state.editRefusal
                dispatch(SchedulerIntent.EditScript(before, after, shownAt))
                state.editRefusal.let { it == null || it === earlier }
            },
        )

        private val scene = onEdt {
            androidx.compose.ui.ImageComposeScene(700, 900, density = androidx.compose.ui.unit.Density(1f)) {
                androidx.compose.material3.MaterialTheme {
                    CompositionLocalProvider(LocalChangeFromRow provides { change -> refusals.from("A", surface, parentOf = { "P" }, change = change) }) {
                        androidx.compose.foundation.layout.Box(Modifier.width(600.dp)) { MenuControlItem(MenuControl.GeneratedScript, null, host()) }
                    }
                }
            }
        }

        fun settle() = repeat(4) { onEdt { time += 16_000_000L; scene.render(time) } }

        private fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }

        private fun textNode() = nodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }

        fun text(): String = onEdt { textNode().config[SemanticsProperties.EditableText].text }

        fun write(text: String) {
            onEdt { textNode().config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)) }
            settle()
        }

        private fun button(label: String): SemanticsNode = onEdt {
            scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
                .single { n -> n.config.getOrNull(SemanticsActions.OnClick) != null && n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }
        }

        fun enabled(label: String) = button(label).config.getOrNull(SemanticsProperties.Disabled) == null

        fun press(label: String) {
            val b = button(label)
            onEdt { b.config[SemanticsActions.OnClick].action!!.invoke() }
            settle()
        }

        fun red() = refusals.problemOf("P", surface)

        fun close() = onEdt { scene.close() }
    }

    private fun <T> field(initial: SchedulerState = planned(), body: Field.() -> T): T {
        val f = Field(initial)
        return try {
            f.settle()
            f.body()
        } finally {
            f.close()
        }
    }

    private fun SchedulerState.text() = ScriptInWords.textOf(this, now)

    /** The first line of [text] placing [title]. */
    private fun line(text: String, title: String) = text.lines().first { it.trimStart().startsWith("put \"$title\" on ") }

    @Test
    fun it_says_the_script_in_force_and_follows_it_until_the_user_writes_in_it() = field {
        assertEquals(state.text(), text())
        assertFalse(enabled("Apply"), "nothing changed yet")
        assertFalse(enabled("Discard"))

        // A new script: the field says it.
        dispatch(SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[3], "Cook"))
        dispatch(SchedulerIntent.RefreshSchedule(now))
        settle()
        assertTrue("\"Cook\"" in text(), text())
        assertEquals(state.text(), text())

        // Written in, it stays as typed while the scripts go on.
        val mine = text() + "// a note\n"
        write(mine)
        assertTrue(enabled("Apply") && enabled("Discard"))
        dispatch(SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[4], "Swim"))
        dispatch(SchedulerIntent.RefreshSchedule(now))
        settle()
        assertEquals(mine, text())
        press("Discard")
        assertEquals(state.text(), text())
        assertTrue("\"Swim\"" in text())
    }

    @Test
    fun apply_does_what_the_user_wrote_and_the_field_says_the_script_it_now_is() = field {
        val before = text()
        val taken = line(before, "Write")
        write(before.replace(taken, ""))
        press("Apply")
        assertNull(red(), "taken: no row is red")
        assertNull(state.editRefusal)
        assertEquals(GeneratedScript.By.User, state.script.by, "the script in force is the user's")
        assertFalse(taken in text(), text())
        assertEquals(state.text(), text(), "read again off the script in force")
        assertFalse(enabled("Apply"))
    }

    @Test
    fun a_refused_edit_turns_its_parent_row_red_and_keeps_the_text_as_typed() = field {
        val before = state
        val wrong = text().replace(line(text(), "Write"), "  put \"Nobody\" on (09:00, 10:00];")
        write(wrong)
        press("Apply")
        val problem = assertNotNull(red(), "P is red")
        assertEquals("Script not saved", problem.warning)
        assertTrue("Nobody" in problem.info, problem.info)
        assertEquals(wrong, text(), "displayed as the user left it")
        assertEquals(before.script, state.script)
        assertEquals(before.panels, state.panels, "nothing written")
        assertNull(state.categoryRuleError, "no notice beside the red row")
        assertTrue(enabled("Apply"), "it can be corrected and applied")
        // Corrected, it goes through, and the row is no longer red.
        write(wrong.replace("\"Nobody\"", "\"Write\""))
        press("Apply")
        assertNull(red())
        assertNull(state.editRefusal)
        assertEquals(GeneratedScript.By.User, state.script.by)
        assertEquals(state.text(), text())
    }
}
