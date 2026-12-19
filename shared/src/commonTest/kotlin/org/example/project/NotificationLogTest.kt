package org.example.project

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.ScreenBreak
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.platform.VoiceCue
import org.example.project.scheduler.platform.VoiceUtterance
import org.example.project.scheduler.state.NotificationLogEntry
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The History Manager's local-only Notifications column: recording appends (a rolling tail capped at
 * [SchedulerState.MAX_NOTIFICATION_LOG], keeping the most RECENT that many), the log round-trips through the codec,
 * an old payload written before the field existed still decodes, and the log is a per-device diagnostic that
 * never affects the sync fingerprint and is carried across a remote pull.
 */
class NotificationLogTest {
    @Test
    fun the_end_of_a_screen_break_is_logged_not_only_spoken() {
        // The reported anomaly: "I don't see resume your work in the history notification." The look-away's
        // START posted a notification (so the column listed it) while its END only played a voice cue, which
        // writes the Diagnostics timeline and nothing else — so every break in the column began and none of
        // them ever finished. Both halves now come from the one funnel — every notification the app posts
        // is also said aloud — and the spoken half is gated on the app's voice switch alone.
        val spoken = mutableListOf<VoiceUtterance>()
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine = SchedulerEngine(
            vm = vm,
            clock = object : AppClock { override fun nowMillis(): Long = 7_000L },
            scope = CoroutineScope(Dispatchers.Unconfined),
            screenActive = { true },
            speak = { spoken.add(it) },
        )

        engine.announceResumeWork()
        // The entry remembers the recording it was spoken with, so the History window replays THAT.
        assertEquals(
            NotificationLogEntry(7_000L, "Screen break over", "Resume your work", VoiceCue.ResumeWork),
            vm.state.value.notificationLog.single(),
        )
        // Spoken off the BUNDLED recording rather than re-synthesized from the notification's text: this
        // is one of the two phrases PRD §15 fixes word for word.
        assertEquals(listOf(VoiceUtterance.of(VoiceCue.ResumeWork)), spoken)
        assertEquals(spoken.single(), vm.state.value.notificationLog.single().utterance, "the replay is what was said")

        // Voice off: still posted and still logged, just not said.
        vm.dispatch(SchedulerIntent.SetNotificationVoice(enabled = false))
        engine.announceResumeWork()
        assertEquals(2, vm.state.value.notificationLog.size)
        assertEquals(listOf(VoiceUtterance.of(VoiceCue.ResumeWork)), spoken)
    }

    /**
     * User spec 2026-09-26: a notification may SAY something else than it shows ("Ping" for the chord's
     * receipt), so the entry keeps that sentence — the History window replays what was said, not the text —
     * across a save and a reload; an entry written before the field reads its text out, as it was spoken then.
     */
    @Test
    fun the_log_replays_a_notifications_own_sentence_and_keeps_it_across_a_reload() {
        val spoken = mutableListOf<VoiceUtterance>()
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine = SchedulerEngine(
            vm = vm,
            clock = object : AppClock { override fun nowMillis(): Long = 7_000L },
            scope = CoroutineScope(Dispatchers.Unconfined),
            screenActive = { true },
            speak = { spoken.add(it) },
        )
        engine.announceShortcutReceived(org.example.project.scheduler.platform.GlobalShortcut.ToggleAway)
        val entry = vm.state.value.notificationLog.single()
        assertEquals("Ping", entry.spoken)
        assertEquals(spoken.single(), entry.utterance, "the replay is what was said")

        val reloaded = org.example.project.scheduler.persistence.SchedulerStateCodec.decode(
            org.example.project.scheduler.persistence.SchedulerStateCodec.encode(vm.state.value),
        )!!
        assertEquals(entry, reloaded.notificationLog.single())

        val old = NotificationLogEntry(1L, "Task to do now", "Write the report")
        assertEquals(VoiceUtterance.forNotification("Task to do now", "Write the report"), old.utterance)
        assertEquals(null, old.copy(spoken = "").utterance, "a silent one replays nothing")
    }

    /**
     * PRD §15, end to end through the engine's cue sweep: the 20 s look-away posts a notification when it
     * BEGINS and another when it ENDS. The two halves are wired differently (the start comes off a
     * [SchedulerDomain.CueKind.LookAwayStart] crossing, the end off the resume armed in `pendingEnds`), so
     * the pure-function test above is not enough — this drives the real loop across both boundaries.
     */
    @Test
    fun a_20s_look_away_notifies_at_its_start_and_at_its_end() = runTest {
        val start = 5L * 24 * 60 * 60 * 1_000
        val scheduler = testScheduler
        val clock = object : AppClock {
            override fun nowMillis(): Long = start + scheduler.currentTime
        }
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        // A fresh account holds one task, its first tree's (user rule 2026-11-16): its own "Task to do now" is not
        // what this drives.
        fun breakLog() = vm.state.value.notificationLog.filter { it.title != "Task to do now" }
        val lookAway = ScreenBreak(
            title = "look 20 feet away",
            intervalMillis = 20 * 60_000L,
            durationMillis = 20_000L,
        )
        // The last 20 s break ended nineteen minutes before the start: the rules count the next one from it
        // (default_scheduler_rules.md places none without one).
        val history = anchoredRecord(start - 19 * 60_000L, listOf(lookAway))
        val engine = SchedulerEngine(
            vm = vm,
            clock = clock,
            scope = backgroundScope,
            screenActive = { true },
            speak = {},
            frozenBreakStore = object : org.example.project.scheduler.persistence.FrozenScreenBreakStore {
                override fun loadFrozenScreenBreaks() = history
                override fun saveFrozenScreenBreaks(
                    added: List<org.example.project.scheduler.domain.BankedBreak>,
                    untilMillis: Long,
                    lineMillis: Long,
                    pruneBeforeMillis: Long,
                    removed: List<org.example.project.scheduler.domain.BankedBreak>,
                    machine: org.example.project.scheduler.domain.BreakMachine.State?,
                ) {}
            },
        )
        vm.dispatch(SchedulerIntent.SetScreenBreaks(listOf(lookAway)))
        // No sleep window: a night is a rest stretch and would bar the first break for hours, putting the
        // instant to cross far outside the sweep's freshness budget. The rule itself is tested in
        // [DynamicPeriodsTest]; what this drives is the engine's two boundaries.
        vm.dispatch(SchedulerIntent.SetSleepSchedule(SleepSchedule(sleepDurationMinutes = 0), todayEpochDay = 5L))
        engine.start()
        runCurrent()
        assertTrue(breakLog().isEmpty(), "nothing is announced before the break is due")
        // The instant to cross is the break's DUE — where the recurrence bars put it. It is not where the
        // period ends up sitting: the engine runs in `t_p` mode 1 here (`screenActive = { true }`, no pause),
        // and mode 1 pushes a period the line has swept onto the line, so the drawn period has no crossable
        // start at all. The due is the fixed instant, and it is what the sweep keys on.
        val firstStart =
            SchedulerDomain.screenBreakOccurrencesBetween(
                vm.state.value.screenBreaks, start, start + 24 * 60 * 60_000L, nowMillis = start, frozen = history,
            ).minOfOrNull { it.startEpochMillis }
        assertNotNull(firstStart)
        assertTrue(firstStart > start, "the first break must be ahead of the line for the sweep to cross it")
        // Advanced in seconds rather than in one leap: the sweep judges a crossing by its REAL age, and a
        // single 200-second jump would read as slept-through and be swallowed by design.
        repeat(((firstStart - start) / 1000 + 2).toInt()) {
            advanceTimeBy(1000)
            runCurrent()
        }
        assertEquals(
            listOf("look 20 feet away"),
            breakLog().map { it.message },
            "the break's start posts a notification",
        )
        assertEquals(VoiceCue.LookAway, breakLog().single().cue, "logged with its recording")

        advanceTimeBy(20_001) // cross the break's end
        runCurrent()
        assertEquals(
            listOf("look 20 feet away", "Resume your work"),
            breakLog().map { it.message },
            "the break's end posts one too",
        )
    }

    @Test
    fun record_notification_appends_an_entry() {
        val state = SchedulerState.empty()
        val next = SchedulerReducer.reduce(state, SchedulerIntent.RecordNotification("Screen break", "Look away", 1_000))
        assertEquals(1, next.notificationLog.size)
        assertEquals(NotificationLogEntry(1_000, "Screen break", "Look away"), next.notificationLog.single())
    }

    @Test
    fun keeps_only_the_most_recent_max_entries() {
        // The reported anomaly (2026-09-11): "the last notification is from 2026-09-07 17:25:37". Nothing had
        // stopped firing — the log was a frozen first-N audit that had reached exactly MAX_NOTIFICATION_LOG on
        // the release account at that instant, so every RecordNotification since returned the same state and
        // the column never listed another cue. A full log must EVICT, never refuse.
        val full =
            SchedulerState.empty().copy(
                notificationLog =
                    (0 until SchedulerState.MAX_NOTIFICATION_LOG).map {
                        NotificationLogEntry(it.toLong(), "t$it", "m$it")
                    },
            )
        val next = SchedulerReducer.reduce(full, SchedulerIntent.RecordNotification("overflow", "kept", 9_999))

        assertEquals(SchedulerState.MAX_NOTIFICATION_LOG, next.notificationLog.size, "the cap still holds")
        assertEquals(
            NotificationLogEntry(9_999, "overflow", "kept"),
            next.notificationLog.last(),
            "the newest notification is recorded even at the cap",
        )
        // The OLDEST is what the cap costs now, not the newest: t0 is gone and t1 is the new floor.
        assertEquals("t1", next.notificationLog.first().title)
        assertTrue(next.notificationLog.none { it.title == "t0" })
    }

    /**
     * The heal path for a DB the old build saturated: a log loaded at (or, defensively, over) the cap keeps
     * recording, and drains back to the cap one eviction per notification rather than being truncated wholesale.
     */
    @Test
    fun a_log_persisted_over_the_cap_still_records_and_drains() {
        val over =
            SchedulerState.empty().copy(
                notificationLog =
                    (0 until SchedulerState.MAX_NOTIFICATION_LOG + 5).map {
                        NotificationLogEntry(it.toLong(), "t$it", "m$it")
                    },
            )
        val next = SchedulerReducer.reduce(over, SchedulerIntent.RecordNotification("fresh", "kept", 9_999))

        assertEquals(SchedulerState.MAX_NOTIFICATION_LOG, next.notificationLog.size)
        assertEquals("fresh", next.notificationLog.last().title)
    }

    @Test
    fun log_round_trips_through_the_codec() {
        val entries = listOf(
            NotificationLogEntry(1_000, "Screen break", "Look away", VoiceCue.LookAway),
            NotificationLogEntry(2_000, "Stop work", "Wind down — bedtime in 1 hour"),
        )
        val state = SchedulerState.empty().copy(notificationLog = entries)
        val decoded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(state))
        assertNotNull(decoded)
        assertEquals(entries, decoded.notificationLog)
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): an entry written before the log recorded its voice cue carries
     * no `cue` and decodes to `null` (replayed from its own text); a cue name no build knows any more does too,
     * rather than failing the whole payload.
     */
    @Test
    fun entries_without_a_cue_or_with_an_unknown_one_decode_to_no_cue() {
        val legacy =
            """{"rootListId":"list/main","lists":[],"cells":[],"tasks":[],"notificationLog":[""" +
                """{"timeMillis":1000,"title":"Screen break over","message":"Resume your work"},""" +
                """{"timeMillis":2000,"title":"Screen break","message":"look away","cue":"RetiredCue"}]}"""
        val decoded = SchedulerStateCodec.decode(legacy)
        assertNotNull(decoded)
        assertEquals(
            listOf(
                NotificationLogEntry(1_000, "Screen break over", "Resume your work"),
                NotificationLogEntry(2_000, "Screen break", "look away"),
            ),
            decoded.notificationLog,
        )
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a payload written before the notification log existed (no
     * `notificationLog` field) must still decode, with the log defaulting to empty.
     */
    @Test
    fun legacy_payload_without_the_field_decodes_to_an_empty_log() {
        val legacy = """{"rootListId":"list/main","lists":[],"cells":[],"tasks":[]}"""
        val decoded = SchedulerStateCodec.decode(legacy)
        assertNotNull(decoded)
        assertTrue(decoded.notificationLog.isEmpty())
    }

    @Test
    fun log_is_local_only_and_never_affects_the_sync_fingerprint() {
        val base = SchedulerState.empty()
        val withLog = base.copy(notificationLog = listOf(NotificationLogEntry(1_000, "t", "m")))
        assertEquals(
            SchedulerStateCodec.syncFingerprint(base),
            SchedulerStateCodec.syncFingerprint(withLog),
        )
    }

    @Test
    fun a_remote_pull_keeps_the_local_log() {
        val local = SchedulerState.empty().copy(notificationLog = listOf(NotificationLogEntry(1_000, "t", "m")))
        val remote = SchedulerState.empty() // a pulled snapshot ships an empty (neutralized) log
        assertEquals(local.notificationLog, remote.withLocalViewStateFrom(local).notificationLog)
    }
}
