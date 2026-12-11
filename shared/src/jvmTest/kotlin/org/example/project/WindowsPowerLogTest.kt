package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.platform.DeviceSleepGap
import org.example.project.scheduler.platform.PowerTransition
import org.example.project.scheduler.platform.WindowsPowerLog

/**
 * PRD §8 / ADR 0002: the Windows power history feeds the calendar's own layer AND the record bank's no-screen
 * evidence, so every way a raw event stream can lie about whether the user was there is pinned here.
 *
 * The three that shipped wrong: a machine that was SHUT DOWN logged no sleep event and so read as time at the
 * desk; a sub-minute standby bounce became a real "locked" interval (or swallowed the long absence around it);
 * and a window that opened mid-absence dropped its unmatched wake and reported the whole lead-in as present.
 */
class WindowsPowerLogTest {
    private val t0 = 1_700_000_000_000L
    private val minute = 60_000L
    private val hour = 3_600_000L

    private fun down(at: Long) = PowerTransition(at, down = true)
    private fun up(at: Long) = PowerTransition(at, down = false)

    private fun lines(vararg events: Pair<Long, Int>): List<String> =
        listOf("OK") + events.map { (millis, id) -> "$millis,$id" }

    // --- the event vocabulary ---------------------------------------------------------------------------

    @Test
    fun a_shutdown_and_the_boot_that_followed_are_an_absence() {
        // 109 (kernel shutdown initiated), 6006 (event log stopped), then 6005/12 on the way back up. No
        // Kernel-Power sleep event exists anywhere in this sequence.
        val read =
            WindowsPowerLog.transitions(
                lines(t0 to 109, (t0 + 1_000) to 6006, (t0 + 8 * hour) to 6005, (t0 + 8 * hour + 2_000) to 12),
            )!!
        assertEquals(listOf(DeviceSleepGap(t0, t0 + 8 * hour)), WindowsPowerLog.intervals(read))
    }

    @Test
    fun a_power_loss_is_a_down_transition() {
        val read = WindowsPowerLog.transitions(lines(t0 to 6008, (t0 + 2 * hour) to 6005))!!
        // Its own instant is not in the line: it is put a millisecond before its stamp, never after it.
        assertEquals(listOf(DeviceSleepGap(t0 - 1, t0 + 2 * hour)), WindowsPowerLog.intervals(read))
    }

    /**
     * Anomaly 2026-10-07, the release machine's own log of 2026-10-06: sleep 21:00:18, wake 21:07:12, a power cut at
     * 21:07:11.939 that Windows stamped at the boot (21:09:53) — eleven seconds AFTER the boot's own `12` (21:09:42).
     * Read at its stamp the power cut was a down that nothing closed: the computer "away" from the boot on, for as
     * long as the user sat at it. Its real instant is the record's binary time.
     */
    @Test
    fun a_power_loss_is_read_at_the_instant_it_happened_not_at_the_boot_that_recorded_it() {
        val zone = java.time.ZoneId.of("Europe/Paris")
        fun at(h: Int, m: Int, s: Int) =
            java.time.LocalDateTime.of(2026, 10, 6, h, m, s).atZone(zone).toInstant().toEpochMilli()
        // The record's own bytes, as the script prints them: 2026-10-06 (a Tuesday) 21:07:11.939, local.
        val recorded = "234 7 10 0 2 0 6 0 21 0 7 0 11 0 171 3"
        assertEquals(at(21, 7, 11) + 939, WindowsPowerLog.powerLossMillis(recorded, zone))
        assertEquals(null, WindowsPowerLog.powerLossMillis(null))
        assertEquals(null, WindowsPowerLog.powerLossMillis("1 2 3"))
        assertEquals(null, WindowsPowerLog.powerLossMillis("0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0"), "no such date")

        // The stream of that evening, the power loss carrying its bytes — and without them, the worst case.
        val boot = at(21, 9, 53)
        fun evening(powerLoss: String) =
            listOf("OK", "${at(21, 0, 18)},506", "${at(21, 7, 12)},507", "${at(21, 9, 42)},12", powerLoss, "$boot,6005")
        val local = java.time.ZoneId.systemDefault()
        val cut = WindowsPowerLog.powerLossMillis(recorded, local)!!
        for (powerLoss in listOf("$boot,6008,$recorded", "$boot,6008")) {
            val away = WindowsPowerLog.intervals(WindowsPowerLog.transitions(evening(powerLoss))!!, openEndMillis = boot + 6 * hour)
            assertTrue(away.none { it.endMillis > boot }, "nothing is away after the boot: $away")
        }
        // With its instant known, the outage is not time at the machine either: at the desk until the cut, away
        // from the cut to the boot.
        val day = java.time.LocalDateTime.of(2026, 3, 4, 10, 0, 0)
        fun millis(t: java.time.LocalDateTime) = t.atZone(local).toInstant().toEpochMilli()
        val lost = day.plusHours(2)
        val bytes =
            listOf(lost.year, lost.monthValue, 0, lost.dayOfMonth, lost.hour, lost.minute, lost.second, 0)
                .joinToString(" ") { "${it % 256} ${it / 256}" }
        val back = millis(day.plusHours(5))
        val read = WindowsPowerLog.transitions(listOf("OK", "${millis(day)},507", "$back,12", "${back + 11_000},6008,$bytes", "${back + 11_000},6005"))!!
        assertEquals(listOf(DeviceSleepGap(millis(lost), back)), WindowsPowerLog.intervals(read))
    }

    @Test
    fun an_unknown_event_id_is_ignored() {
        val read = WindowsPowerLog.transitions(lines(t0 to 41, (t0 + hour) to 42, (t0 + 2 * hour) to 1))!!
        assertEquals(listOf(DeviceSleepGap(t0 + hour, t0 + 2 * hour)), WindowsPowerLog.intervals(read))
    }

    // --- debouncing ------------------------------------------------------------------------------------

    @Test
    fun a_sub_minute_bounce_leaves_no_trace() {
        // 506 -> 507 three seconds later is standby jitter, not three seconds at the machine.
        assertEquals(emptyList(), WindowsPowerLog.debounce(listOf(down(t0), up(t0 + 3_000))))
    }

    @Test
    fun a_bounce_at_the_start_of_a_long_absence_leaves_one_interval() {
        // Standby that bounces awake and settles again: the night is ONE absence, not a three-second sliver
        // of "locked" followed by the rest of it. The sliver is what the undebounced pairing emitted.
        val read =
            WindowsPowerLog.transitions(
                lines(t0 to 42, (t0 + 3_000) to 507, (t0 + 6_000) to 506, (t0 + 8 * hour) to 1),
            )!!
        assertEquals(listOf(DeviceSleepGap(t0 + 6_000, t0 + 8 * hour)), WindowsPowerLog.intervals(read))
    }

    @Test
    fun a_bounce_before_a_wake_does_not_swallow_the_absence_behind_it() {
        // Two wakes with NO sleep between them is not something the machine can do: one of them is spurious.
        // It cannot be the later one (a resume is what ends a standby), so the machine never came back at
        // t0+3s and the absence runs to the real resume. Cancelling the bounce as an ordinary jitter pair
        // used to drop the sleep outright, leaving the genuine wake with nothing to close and reporting the
        // whole stretch as time at the desk.
        //
        // Observed on the release machine 2026-08-29: 506@15:12:40, 507@15:12:41, 507@15:26:53 lost a real
        // 14-minute standby — which the §9 record bank then banked straight through.
        val read = WindowsPowerLog.transitions(lines(t0 to 42, (t0 + 3_000) to 1, (t0 + 8 * hour) to 1))!!
        assertEquals(listOf(DeviceSleepGap(t0, t0 + 8 * hour)), WindowsPowerLog.intervals(read))
    }

    @Test
    fun a_brief_wake_between_two_sleeps_does_not_lose_the_second_sleep() {
        // Anomaly 2026-10-12, the release machine's own log (times of day as offsets from 11:32:08.661): standby,
        // a resume bounce at 12:08:59, a real wake at 12:09:11, hibernated 26 s later, resumed at 12:51:35 with
        // the usual `506` just before the `507`. The 26-second wake is jitter and the machine was away the whole
        // time — what `Get-SleepCycles.ps1` reports. The symmetric restoration put the brief wake back when that
        // last `506` "repeated" the hibernation that had cancelled it, and the hibernation was lost: the computer
        // read as unlocked from 12:09:11 on.
        val sleep = t0
        fun at(minutes: Int, seconds: Int, millis: Int) = sleep + (minutes - 32) * minute + (seconds - 8) * 1_000L + (millis - 661)
        val read =
            WindowsPowerLog.transitions(
                lines(
                    sleep to 506,
                    at(68, 59, 490) to 507,
                    at(68, 59, 491) to 506,
                    at(69, 11, 714) to 507,
                    at(69, 37, 878) to 42,
                    at(111, 35, 236) to 506,
                    at(111, 35, 600) to 507,
                ),
            )!!
        assertEquals(listOf(DeviceSleepGap(sleep, at(111, 35, 600))), WindowsPowerLog.intervals(read))
        // The shape alone: up, down within the minute, down again much later, and the wake that ends it.
        val kept = WindowsPowerLog.debounce(listOf(down(t0), up(t0 + hour), down(t0 + hour + 26_000), down(t0 + 2 * hour), up(t0 + 2 * hour + 400)))
        assertEquals(listOf(down(t0), up(t0 + 2 * hour + 400)), kept)
    }

    @Test
    fun a_restored_bounce_is_still_re_tested_against_the_debounce() {
        // The restoration is not a licence to invent short absences: the recovered pair goes back through
        // the same minimum-dwell test, so a genuinely brief flip stays jitter and claims nothing.
        val read = WindowsPowerLog.transitions(lines(t0 to 42, (t0 + 1_000) to 1, (t0 + 2_000) to 1))!!
        assertEquals(emptyList(), WindowsPowerLog.intervals(read))
    }

    @Test
    fun a_bounce_the_machine_really_returned_from_still_leaves_no_trace() {
        // The counter-case that keeps the fix honest: here a genuine SLEEP follows the bounce, so the wake at
        // t0+3s really did happen and the cancellation stands — the absence starts at the second sleep, not
        // the first. (Same shape as the long-absence test above, checked from the debouncer's side.)
        val kept = WindowsPowerLog.debounce(listOf(down(t0), up(t0 + 3_000), down(t0 + 6_000), up(t0 + 8 * hour)))
        assertEquals(listOf(down(t0 + 6_000), up(t0 + 8 * hour)), kept)
    }

    @Test
    fun a_repeat_of_the_state_already_held_counts_from_the_first() {
        // A shutdown legitimately logs several downs in a row; the user left at the first one.
        val read = WindowsPowerLog.transitions(lines(t0 to 42, (t0 + 5_000) to 506, (t0 + 3 * hour) to 507))!!
        assertEquals(listOf(DeviceSleepGap(t0, t0 + 3 * hour)), WindowsPowerLog.intervals(read))
    }

    @Test
    fun one_wake_logged_by_two_providers_is_one_wake() {
        val read = WindowsPowerLog.transitions(lines(t0 to 42, (t0 + hour) to 1, (t0 + hour + 500) to 507))!!
        assertEquals(listOf(DeviceSleepGap(t0, t0 + hour)), WindowsPowerLog.intervals(read))
    }

    @Test
    fun the_debounced_timeline_always_alternates() {
        val noisy =
            listOf(
                down(t0), up(t0 + 1_000), down(t0 + 2_000), down(t0 + 5 * minute),
                up(t0 + 2 * hour), up(t0 + 2 * hour + 400), down(t0 + 5 * hour),
            )
        val kept = WindowsPowerLog.debounce(noisy)
        assertTrue(kept.zipWithNext().all { (a, b) -> a.down != b.down }, "not alternating: $kept")
    }

    @Test
    fun a_flip_that_held_for_a_minute_is_a_real_transition() {
        val read = WindowsPowerLog.transitions(lines(t0 to 42, (t0 + minute) to 1))!!
        assertEquals(listOf(DeviceSleepGap(t0, t0 + minute)), WindowsPowerLog.intervals(read))
    }

    // --- window edges ----------------------------------------------------------------------------------

    @Test
    fun a_window_that_opens_mid_absence_pairs_with_the_event_before_it() {
        // What the prior-events query buys: the down is older than the asked window, and without it the wake
        // would be dropped and the whole lead-in reported as time at the machine.
        val read = WindowsPowerLog.transitions(lines((t0 - 3 * hour) to 42, (t0 + hour) to 1))!!
        assertEquals(listOf(DeviceSleepGap(t0 - 3 * hour, t0 + hour)), WindowsPowerLog.intervals(read))
    }

    @Test
    fun an_absence_still_open_at_the_end_of_the_window_is_clipped() {
        val read = WindowsPowerLog.transitions(lines(t0 to 42))!!
        assertEquals(
            listOf(DeviceSleepGap(t0, t0 + hour)),
            WindowsPowerLog.intervals(read, openEndMillis = t0 + hour),
        )
    }

    @Test
    fun an_open_absence_is_dropped_when_nothing_may_close_it() {
        val read = WindowsPowerLog.transitions(lines(t0 to 42))!!
        assertEquals(emptyList(), WindowsPowerLog.intervals(read))
    }

    @Test
    fun a_wake_with_nothing_to_close_claims_nothing() {
        val read = WindowsPowerLog.transitions(lines(t0 to 1))!!
        assertEquals(emptyList(), WindowsPowerLog.intervals(read))
    }

    // --- the sentinel ----------------------------------------------------------------------------------

    @Test
    fun output_without_the_sentinel_means_nothing_is_known() {
        // "Could not read the log" and "read it, the device was never away" are opposite answers: null keeps
        // the record bank from treating a failed query as evidence.
        assertNull(WindowsPowerLog.transitions(listOf("$t0,42", "${t0 + hour},1")))
        assertNull(WindowsPowerLog.transitions(null))
    }

    @Test
    fun the_sentinel_alone_means_the_device_was_never_away() {
        assertEquals(emptyList(), WindowsPowerLog.transitions(listOf("OK")))
    }

    @Test
    fun duplicate_lines_from_the_overlapping_queries_are_one_event() {
        val read =
            WindowsPowerLog.transitions(listOf("OK", "$t0,42", "$t0,42", "${t0 + hour},1", "${t0 + hour},1"))!!
        assertEquals(listOf(down(t0), up(t0 + hour)), read)
    }

    // --- the query itself ------------------------------------------------------------------------------

    @Test
    fun every_id_belongs_to_exactly_one_provider() {
        // Ids are unique only WITHIN a provider: `1` is Kernel-Power's "the system has resumed" and also
        // Kernel-General's "the system time has changed", which Windows writes a second after almost every
        // sleep. Asking all three providers for one flat id list turns each clock resync into a wake and eats
        // the night around it. This partition is also what lets a printed line stay a plain `millis,id`.
        val claimed = WindowsPowerLog.PROVIDERS.flatMap { it.second }
        assertEquals(claimed.size, claimed.distinct().size, "an id is claimed by two providers: $claimed")
        assertEquals(
            (WindowsPowerLog.UP_IDS + WindowsPowerLog.DOWN_IDS).sorted(),
            claimed.sorted(),
            "the queried ids and the classified ids have drifted apart",
        )
    }

    @Test
    fun the_script_carries_every_id_and_asks_for_the_state_before_the_window() {
        val windowed = WindowsPowerLog.script(1000, t0, t0 + hour)
        WindowsPowerLog.PROVIDERS.forEach { (provider, ids) ->
            assertTrue(
                windowed.contains("Read-Power '$provider' @(${ids.joinToString(",")}) \$since \$until 1000"),
                "$provider is not asked for its own ids over the window",
            )
            assertTrue(
                windowed.contains(
                    "Read-Power '$provider' @(${ids.joinToString(",")}) \$null \$since ${WindowsPowerLog.PRIOR_EVENTS}",
                ),
                "$provider is not asked for the state the window opens in",
            )
        }
        assertTrue(windowed.contains("NoMatchingEventsFound"), "an unreadable log would print the sentinel")
        // The unbounded form asks the same question with no window and no prior-state probe.
        val unbounded = WindowsPowerLog.script(240)
        assertTrue(unbounded.contains("Read-Power 'EventLog' @(6005,6006,6008) \$null \$null 240"))
        assertTrue(!unbounded.contains("\$since"))
    }

    // --- the query itself -------------------------------------------------------------------------------

    /**
     * A child's stdout is a pipe with a small fixed buffer (4 KB on Windows), and a process that fills it
     * blocks on its next write until somebody reads. [WindowsPowerLog.run] therefore drains the stream WHILE
     * the process runs; waiting for the exit first deadlocks as soon as the answer outgrows the buffer, and
     * the timeout that follows reads — through [WindowsPowerLog.transitions]' sentinel — as "the log cannot
     * be read at all".
     *
     * That is not hypothetical: the release machine's 168 h window crossed 4 KB on 2026-08-30 (72 h still
     * answered in 1.3 s at 1.6 KB; 168 h hung at 4.2 KB), so every layer scan timed out for a week. The
     * answer only grows with the log, so this is pinned against a payload far past any buffer.
     */
    @Test
    fun an_answer_larger_than_the_pipe_buffer_still_comes_back() {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        // ~64 KB, sixteen times the Windows pipe buffer, printed by a script that exits as soon as it can.
        val script = "'OK'" + "\n" + "1..4000 | ForEach-Object { '' + \$_ + ',42' }"
        val lines = WindowsPowerLog.run(script, timeoutSeconds = 20)
        assertTrue(lines != null, "a large answer timed out — the output is not being drained while it runs")
        assertTrue(lines.any { it == "OK" }, "the sentinel is missing from a large answer")
        assertEquals(4000, lines.count { it.endsWith(",42") }, "the answer was truncated")
    }

    /**
     * The in-process reader ([NativePowerLog], R86 2026-12-11) answers what the `powershell` script answers, on this
     * machine's own log: the same events, window and the state before it, and the unbounded newest events. It replaced
     * the script at a launch, where the script made the catch-up wait 3–5 s.
     */
    @Test
    fun the_native_reader_answers_what_the_script_answers() {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        val now = System.currentTimeMillis()
        val since = now - 14 * 24 * hour
        val native = org.example.project.scheduler.platform.NativePowerLog.lines(1000, since, now)
        assertTrue(native != null, "the event log API could not be read on Windows")
        val script = WindowsPowerLog.run(WindowsPowerLog.script(1000, since, now), timeoutSeconds = 30)
        assertTrue(script != null && script.any { it == "OK" }, "powershell could not read the log")
        fun events(lines: List<String>) = lines.filter { it != "OK" && it.isNotEmpty() }.sorted()
        assertEquals(events(script), events(native), "the two readers disagree over the window")
        assertEquals(WindowsPowerLog.transitions(script), WindowsPowerLog.transitions(native))
        val nativeRecent = org.example.project.scheduler.platform.NativePowerLog.lines(240, null, null)!!
        val scriptRecent = WindowsPowerLog.run(WindowsPowerLog.script(240), timeoutSeconds = 30)!!
        assertEquals(events(scriptRecent), events(nativeRecent), "the two readers disagree over the newest events")
        val t = System.nanoTime()
        org.example.project.scheduler.platform.NativePowerLog.lines(1000, since, now)
        println("native read of 14 days: ${(System.nanoTime() - t) / 1_000_000} ms, ${events(native).size} events")
    }

    @Test
    fun a_rendered_power_loss_carries_the_bytes_of_its_systemtime() {
        val xml =
            "<Event><System><Provider Name='EventLog'/><EventID Qualifiers='32768'>6008</EventID>" +
                "<TimeCreated SystemTime='2026-10-06T19:09:53.1234567Z'/></System><EventData><Data>21:07:11</Data>" +
                "<Binary>EA070A0002000600150007000B00AB030000000000000000</Binary></EventData></Event>"
        assertEquals(
            "${java.time.Instant.parse("2026-10-06T19:09:53.123Z").toEpochMilli()},6008,234 7 10 0 2 0 6 0 21 0 7 0 11 0 171 3",
            org.example.project.scheduler.platform.NativePowerLog.line(xml),
        )
    }
}
