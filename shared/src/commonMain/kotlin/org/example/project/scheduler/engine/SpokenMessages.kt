package org.example.project.scheduler.engine

import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.platform.GlobalShortcut

/** What a chord's WRITTEN receipt says it did: the shortcut's action. */
internal fun shortcutReceiptAction(shortcut: GlobalShortcut): String = shortcut.action

/**
 * PRD §11/§15: **what a notification SAYS**, where that is not what it shows.
 *
 * A notification is written to be read at leisure — a chord, a task's path, a list of step deadlines — and
 * heard once, in passing, while the user is doing something else. So the spoken half is its own short sentence
 * saying what just happened or what to do ("Ping", "Current task: Write the report"), never the written text
 * read out. Every phrase the engine speaks for a notification is built here, so they are asked of one place and
 * pinned by `SpokenMessagesTest`. [SILENT] is the one answer that says nothing: the notification whose
 * consequence speaks for itself right after it.
 */
internal object SpokenMessages {
    /** Say nothing for this notification (it is still posted and recorded). */
    const val SILENT: String = ""

    /**
     * The receipt of a system-wide chord, spoken as what the press does NOW — not the chord, which the user has
     * just struck and does not need read back. [notificationsOnBefore] is the state the press
     * is about to flip (the receipt is raised before the action runs).
     */
    fun shortcutReceipt(shortcut: GlobalShortcut, notificationsOnBefore: Boolean): String =
        when (shortcut) {
            GlobalShortcut.ToggleAway -> "Ping"
            // The look-away that follows speaks its own cue at once; a receipt before it would say it twice.
            GlobalShortcut.LookAwayNow -> SILENT
            GlobalShortcut.SwitchTask -> "Switching task"
            // Never posted: the picker opening at the pointer is the press's receipt (announceShortcutReceived).
            GlobalShortcut.PickTask -> SILENT
            // Switching ON: the receipt is muted anyway, and the "Notifications on" notice says it from the far
            // side of the flip.
            GlobalShortcut.ToggleNotifications -> if (notificationsOnBefore) "Notifications off" else SILENT
        }

    /** The task to do now — its title alone; the written notification carries its path and step deadlines. */
    fun currentTask(title: String): String = "Current task: $title"

    /** A screen break whose wording no recording fixes (a rest pose): its name, and what it runs out into. */
    fun screenBreak(title: String, followOn: SchedulerDomain.ScreenBreakFollowOn?, blinks: Boolean = false): String =
        "Break: $title" +
            when (followOn) {
                SchedulerDomain.ScreenBreakFollowOn.UserPeriod -> ", then a no-screen period"
                SchedulerDomain.ScreenBreakFollowOn.BeforeBed -> ", then the hour before bed"
                null -> ""
            } + if (blinks) ". " + org.example.project.scheduler.domain.BlinkSet.PROMPT + "." else ""

    /** The set of guided blinks was heard to its end ([org.example.project.scheduler.domain.BlinkSet]). */
    const val BLINKS_DONE: String = "Blinks done. Keep resting your eyes."

    /** A set at the start of a rest that is no break. */
    const val BLINKS: String = "Your eyes rest now. " + org.example.project.scheduler.domain.BlinkSet.PROMPT + "."

    /** A ring: what rings, and its name when it has one. */
    fun ring(kind: RingKind, label: String): String {
        val name = label.trim()
        return when (kind) {
            RingKind.Alarm -> if (name.isEmpty()) "Alarm" else "Alarm: $name"
            RingKind.Timer -> if (name.isEmpty()) "Time's up" else "Time's up: $name"
            RingKind.Reminder -> if (name.isEmpty()) "Reminder" else "Reminder: $name"
        }
    }

    const val WIND_DOWN: String = "Time to wind down. Bedtime in one hour."

    /** User rule 2026-10-15: a period [leadMillis] ahead — "No screen before bed in 20 minutes." */
    fun periodNotice(title: String, leadMillis: Long): String = title.trim().ifEmpty { "A period" } + " in " + spokenLength(leadMillis) + "."

    /** A length as it is said: "1 minute", "20 minutes", "1 hour 30 minutes", "30 seconds". */
    fun spokenLength(millis: Long): String {
        val seconds = millis / 1_000L
        fun unit(n: Long, word: String) = "$n $word" + if (n == 1L) "" else "s"
        val parts = buildList {
            if (seconds >= 3_600L) add(unit(seconds / 3_600L, "hour"))
            if (seconds % 3_600L >= 60L) add(unit(seconds % 3_600L / 60L, "minute"))
            if (seconds % 60L > 0L || seconds == 0L) add(unit(seconds % 60L, "second"))
        }
        return parts.joinToString(" ")
    }

    const val NOTIFICATIONS_ON: String = "Notifications on"
}
