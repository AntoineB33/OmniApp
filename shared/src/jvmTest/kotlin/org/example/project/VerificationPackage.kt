package org.example.project

import java.io.File
import org.example.project.scheduler.domain.PeriodFormula
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerState

/**
 * **A self-contained package to check a run's two scripts against `docs/scheduler/`** — written by
 * `:shared:scriptsProbe` next to the scripts (`<run>-verification/`), for a reviewer (a person, another model) who has
 * nothing else: `docs/scheduler/` verbatim, the givens the default rules name (`given:`) as this account holds them, the
 * line before the chip, and both scripts COMPLETE — the runs, the breaks, the periods, the user's edits, the runs held for
 * a line still at a screen. Every file says how the app's data maps onto the spec's words; the mapping is the app's
 * reading, stated so a reviewer can contest it.
 */
object VerificationPackage {
    private const val HOUR = 3_600_000L

    class Script(val header: String, val nowMillis: Long, val untilMillis: Long, val panels: List<TaskPanel>)

    fun write(
        out: File,
        label: String,
        trigger: String,
        docsDir: File?,
        state: SchedulerState,
        nowMillis: Long,
        instant: Script?,
        final: Script,
        lockedIntervals: List<Pair<Long, Long>>?,
    ) {
        out.mkdirs()
        val zone = java.time.ZoneId.systemDefault()
        val fmt = java.time.format.DateTimeFormatter.ofPattern("EEE yyyy-MM-dd HH:mm:ss")
        fun t(ms: Long) = if (ms == Long.MAX_VALUE) "+∞" else if (ms == Long.MIN_VALUE) "−∞" else fmt.format(java.time.Instant.ofEpochMilli(ms).atZone(zone))
        fun min(a: Long, b: Long) = "%.2f min".format((b - a) / 60_000.0)
        val docs = File(out, "docs-scheduler").apply { mkdirs() }
        val copied = docsDir?.listFiles { f -> f.isFile && f.name.endsWith(".md") }?.sortedBy { it.name }.orEmpty()
        copied.forEach { it.copyTo(File(docs, it.name), overwrite = true) }

        val instantSpan = if (instant == null) "not published" else "[now, now + 10 s]"
        File(out, "00-README.md").writeText(
            """
            |# Checking two generated scripts against docs/scheduler/
            |
            |Run: **$label**. $trigger
            |Times are local ($zone). The chip ("now line") was at **${t(nowMillis)}** when the run started.
            |
            |## What to do
            |
            |Using ONLY `docs-scheduler/` as the specification (${copied.joinToString { "`${it.name}`" }}), check whether
            |the two generated scripts below satisfy it, given the givens and the line before the chip.
            |For every rule of `default_scheduler_rules.md` and every requirement of `scheduler_requirements.md` and
            |`calendar_requirements.md` that the scripts can be judged on, answer one of:
            |- **satisfied**;
            |- **violated**, quoting the rows of the script that break it;
            |- **cannot tell**, saying what is missing from this package.
            |Do not assume anything the files do not say. `consequences.md` is part of the specification.
            |
            |## Files
            |
            |- `docs-scheduler/` — the specification, verbatim.
            |- `10-givens.md` — what `default_scheduler_rules.md` names with `given:` (the tasks, the tree's rules, the sleep
            |  formula, the goals), and the user's own rules and edits, as this account holds them.
            |- `20-line-before-the-chip.md` — the left of the chip: what the line holds there (it can no longer change),
            |  and the device's lock history, which is what the mode rules of `calendar_requirements.md` read.
            |- `30-instant-script.md` — the instantaneous scheduler's script ($instantSpan).
            |- `40-final-script.md` — the big scheduler's last script of the run, from the chip to its reach.
            |
            |## How the app's data maps onto the spec's words (the app's reading — contest it if it is wrong)
            |
            |- A **task** is an element type of `Tasks`; a row "task X" over [a, b) is X 100 % on [a, b).
            |- A **period** row (sleep, the hour before bed, a screen break, "no screen"…) is that element on its span.
            |- A **task's resilience** to a period kind (10-givens) is a rule of `TreeRules`: resilience 0 to kind K reads
            |  `X → no K` (X can't be where K is); 1 means no rule; a fraction scales X's share inside K.
            |- **Kind rules** ("sleep" → "no screen" and the like) are element rules (`→`).
            |- A row marked **[held at the line]** is the script's answer for a line still at a screen there (mode 1):
            |  what the chip is on IF a screen is still in use when it gets there. It is not placed ahead of the chip; it
            |  is what the chip pushes forward while a screen stays in use (the mode rules act at the chip only).
            |- A row marked **[user edit]** was placed by the user (outlined in blue): no script may remove it.
            |- "inactivity" is every stretch with no task (`"inactivity" ↔ no Tasks`): it is not written as rows.
            |""".trimMargin(),
        )

        val g = StringBuilder()
        g.appendLine("# The givens, as this account holds them").appendLine()
        g.appendLine("The chip at ${t(nowMillis)}. ${state.tasks.size} tasks in the tree.").appendLine()
        val leaves = SchedulerDomain.schedulableLeaves(state)
        val shares = SchedulerDomain.absoluteTaskPriorities(state, nowMillis)
        g.appendLine("## Tasks (element types) and their goals").appendLine()
        g.appendLine("`PresenceRatios`: each task's target share of the time tasks can be on (its absolute priority).")
        g.appendLine("`MinimumTimes`: each task's minimum time per run (the app's minimum).").appendLine()
        g.appendLine("| task (path in the tree) | id | presence target | minimum | resilience (TreeRules) |")
        g.appendLine("|---|---|---|---|---|")
        for (id in leaves) {
            val task = state.tasks[id] ?: continue
            val res = task.resilience.entries.sortedBy { it.key }.joinToString("; ") { "${it.key} ${"%.2f".format(it.value)}" }.ifEmpty { "—" }
            val minimum = "${task.minimumMinutes} min" + (task.minimumFormula.takeIf { it.isNotBlank() }?.let { " (formula: `$it`)" } ?: "")
            g.appendLine("| ${SchedulerDomain.taskPathLabel(state, id).replace("|", "\\|")} | `${id.value}` | ${"%.2f %%".format(100 * (shares[id] ?: 0.0))} | $minimum | $res |")
        }
        g.appendLine().appendLine("Minimum-time weight in the goals: ${state.minimumTimeWeight}.").appendLine()
        g.appendLine("## Kind rules (element rules between period kinds)").appendLine()
        state.periodCombinations.forEach { g.appendLine("- `${PeriodFormula.describe(it.condition)}` → `${PeriodFormula.describe(it.then)}`") }
        g.appendLine().appendLine("## Screen breaks (`default_scheduler_rules.md`'s three)").appendLine()
        state.screenBreaks.forEach { g.appendLine("- ${it.title}: every ${it.intervalMillis / 60_000.0} min, lasting ${it.durationMillis / 1000.0} s${if (it.restBreak) " (a pose: no screen)" else ""}") }
        g.appendLine().appendLine("## SleepRules — the sleep formula").appendLine()
        g.appendLine("Parameters: ${state.sleep ?: "none (no sleep schedule)"}.").appendLine()
        val reach = maxOf(final.untilMillis, nowMillis + 24 * HOUR)
        g.appendLine("What it places from 24 h before the chip to the final script's reach (\"sleep\" and \"1h before bed\"):").appendLine()
        val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
        val nights = state.sleep?.let { SchedulerDomain.sleepPanels(it, nowMillis - 24 * HOUR, reach, tz) }.orEmpty()
        val beforeBed = SchedulerDomain.beforeBedPanels(state, nowMillis - 24 * HOUR, reach, tz)
        (nights + beforeBed).sortedBy { it.startEpochMillis }.forEach { g.appendLine("- ${t(it.startEpochMillis)} → ${t(it.endEpochMillis)}  ${it.restrictiveKind.ifEmpty { it.title }}") }
        g.appendLine().appendLine("## The user's own rules").appendLine()
        g.appendLine(state.userRules.ifBlank { "None." }.let { if (it == "None.") it else "```\n$it\n```" }).appendLine()
        g.appendLine("## The user's edits around the chip (outlined in blue), from 24 h before it to the reach").appendLine()
        val edits = state.panels.filter { SchedulerDomain.isUserPlaced(it) && it.endEpochMillis > nowMillis - 24 * HOUR && it.startEpochMillis < reach }.sortedBy { it.startEpochMillis }
        if (edits.isEmpty()) g.appendLine("None.")
        edits.forEach { g.appendLine("- ${t(it.startEpochMillis)} → ${t(it.endEpochMillis)}  ${row(it)}") }
        File(out, "10-givens.md").writeText(g.toString())

        val l = StringBuilder()
        l.appendLine("# The line before the chip (${t(nowMillis)})").appendLine()
        l.appendLine("Left of the chip nothing can change (\"A generated script must never change the left side of the chip\").").appendLine()
        l.appendLine("## The device's lock history, 48 h back").appendLine()
        l.appendLine("Read from the operating system's event log. Locked → \"no computer unlocked\" (this account's only computer here);")
        l.appendLine("unlocked → a screen in use (mode 1), unless the user said they left. The chip itself is UNLOCKED (the run was made at this computer).").appendLine()
        if (lockedIntervals == null) l.appendLine("Could not be read.")
        else if (lockedIntervals.isEmpty()) l.appendLine("Never locked in the 48 h.")
        else lockedIntervals.forEach { (a, b) -> l.appendLine("- locked ${t(a)} → ${t(b)} (${min(a, b)})") }
        l.appendLine().appendLine("## What the tasks were on, 48 h back (the record)").appendLine()
        val since = nowMillis - 48 * HOUR
        val record = state.tasks.values.flatMap { task -> task.record.filter { it.endEpochMillis > since && it.startEpochMillis < nowMillis }.map { task.title to it } }.sortedBy { it.second.startEpochMillis }
        if (record.isEmpty()) l.appendLine("Nothing recorded.")
        record.forEach { (title, r) -> l.appendLine("- ${t(r.startEpochMillis)} → ${t(minOf(r.endEpochMillis, nowMillis))}  $title") }
        l.appendLine().appendLine("## Periods and breaks on the line, 48 h back").appendLine()
        val past = state.panels.filter { (it.isRestrictivePeriod || it.screenBreak) && it.endEpochMillis > since && it.startEpochMillis < nowMillis }.sortedBy { it.startEpochMillis }
        if (past.isEmpty()) l.appendLine("None.")
        past.forEach { l.appendLine("- ${t(it.startEpochMillis)} → ${t(it.endEpochMillis)}  ${row(it)}") }
        File(out, "20-line-before-the-chip.md").writeText(l.toString())

        fun script(file: String, s: Script) {
            val rows = s.panels.filter { it.endEpochMillis > s.nowMillis && it.startEpochMillis < s.untilMillis && (it.taskId != null || it.isRestrictivePeriod || it.screenBreak) }
                .sortedWith(compareBy({ it.startEpochMillis }, { it.endEpochMillis }))
            val b = StringBuilder()
            b.appendLine("# ${s.header}").appendLine()
            b.appendLine("The chip at ${t(s.nowMillis)}; the script from there to ${t(s.untilMillis)}. ${rows.size} rows: every task run,")
            b.appendLine("every period and every break, overlapping where they overlap. Start → end, length, element.").appendLine()
            b.appendLine("```")
            rows.forEach { b.appendLine("${t(it.startEpochMillis)} → ${t(it.endEpochMillis)}  %9s  %s".format(min(it.startEpochMillis, it.endEpochMillis).removeSuffix(" min"), row(it))) }
            b.appendLine("```")
            File(out, file).writeText(b.toString())
        }
        instant?.let { script("30-instant-script.md", it) }
        script("40-final-script.md", final)
    }

    private fun row(it: TaskPanel): String {
        val what =
            when {
                it.screenBreak -> "(break) ${it.title}"
                it.isRestrictivePeriod -> "(period) ${it.restrictiveKind.ifEmpty { it.title }}"
                else -> "task ${it.title}"
            }
        val marks =
            listOfNotNull(
                "[held at the line: if a screen is still in use there]".takeIf { _ -> SchedulerDomain.isLineBranch(it) },
                "[user edit]".takeIf { _ -> SchedulerDomain.isUserPlaced(it) },
            )
        return (listOf(what) + marks).joinToString("  ")
    }
}
