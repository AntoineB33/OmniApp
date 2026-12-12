package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.engine.RingKind
import org.example.project.scheduler.engine.SpokenMessages
import org.example.project.scheduler.platform.GlobalShortcut

/**
 * PRD §11/§15, user spec 2026-09-26: a notification's voice is its own short sentence — what just happened or
 * what to do — never the written text read out; and the written "task to do now" carries the task's path, its
 * start dropped when it runs long.
 */
class SpokenMessagesTest {

    @Test
    fun a_chord_says_what_the_press_does_now_never_the_chord() {
        assertEquals("Ping", SpokenMessages.shortcutReceipt(GlobalShortcut.ToggleAway, notificationsOnBefore = true))
        assertEquals("Notifications off", SpokenMessages.shortcutReceipt(GlobalShortcut.ToggleNotifications, true))
        assertEquals(SpokenMessages.SILENT, SpokenMessages.shortcutReceipt(GlobalShortcut.LookAwayNow, true))
        GlobalShortcut.entries.forEach { shortcut ->
            val spoken = SpokenMessages.shortcutReceipt(shortcut, notificationsOnBefore = true)
            assertTrue("Ctrl" !in spoken && "Shift" !in spoken && "Alt" !in spoken, "$shortcut says its chord: $spoken")
        }
    }

    @Test
    fun a_chords_written_receipt_names_its_action() {
        for (shortcut in listOf(GlobalShortcut.ToggleAway, GlobalShortcut.SwitchTask)) {
            assertEquals(shortcut.action, org.example.project.scheduler.engine.shortcutReceiptAction(shortcut))
        }
        assertEquals("Ping this time", GlobalShortcut.ToggleAway.action)
    }

    @Test
    fun the_other_phrases_name_what_is_happening() {
        assertEquals("Current task: Write the report", SpokenMessages.currentTask("Write the report"))
        assertEquals("Break: 5-min pose", SpokenMessages.screenBreak("5-min pose", null))
        assertEquals(
            "Break: 5-min pose, then the hour before bed",
            SpokenMessages.screenBreak("5-min pose", SchedulerDomain.ScreenBreakFollowOn.BeforeBed),
        )
        assertEquals("Alarm", SpokenMessages.ring(RingKind.Alarm, "  "))
        assertEquals("Alarm: Wake up", SpokenMessages.ring(RingKind.Alarm, "Wake up"))
        assertEquals("Time's up: Tea", SpokenMessages.ring(RingKind.Timer, "Tea"))
        assertEquals("Reminder: Water the plants", SpokenMessages.ring(RingKind.Reminder, "Water the plants"))
    }
}
