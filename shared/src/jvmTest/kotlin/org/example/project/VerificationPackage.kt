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
            |- Each script has two parts: **what it places** on the line, and **rules it adds** for a chip still at a screen
            |  where the script expects the computer locked (written in the spec's syntax, acting at the chip only).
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
            val all = s.panels.filter { it.endEpochMillis > s.nowMillis && it.startEpochMillis < s.untilMillis && (it.taskId != null || it.isRestrictivePeriod || it.screenBreak) }
                .sortedWith(compareBy({ it.startEpochMillis }, { it.endEpochMillis }))
            val (held, placed) = all.partition { SchedulerDomain.isLineBranch(it) }
            val b = StringBuilder()
            b.appendLine("# ${s.header}").appendLine()
            b.appendLine("The chip at ${t(s.nowMillis)}; the script covers the line from there to ${t(s.untilMillis)}. A generated script")
            b.appendLine("is the output of a rules generator: what it places on the line, and the rules it adds for what the chip meets.").appendLine()
            b.appendLine("## 1. What the script places (${placed.size} elements)").appendLine()
            b.appendLine("Every task run, period and break, overlapping where they overlap. Start → end, length in minutes, element.").appendLine()
            b.appendLine("```")
            placed.forEach { b.appendLine("${t(it.startEpochMillis)} → ${t(it.endEpochMillis)}  %9s  %s".format(min(it.startEpochMillis, it.endEpochMillis).removeSuffix(" min"), row(it))) }
            b.appendLine("```").appendLine()
            b.appendLine("## 2. The script's rules for a chip still at a screen (${held.size} rules)").appendLine()
            if (held.isEmpty()) b.appendLine("None.")
            else {
                b.appendLine("Where the script expects the computer locked (a night, the hour before bed, a 5- or 15-min break), the user may")
                b.appendLine("still be at the screen when the chip gets there. Then the mode rules of `calendar_requirements.md` keep")
                b.appendLine("\"no computer unlocked\" and \"not on computer\" off the chip, so \"no screen\" cannot be at the chip and neither can")
                b.appendLine("what implies it there. For that case the script adds these rules, in the syntax of `scheduler_requirements.md`.")
                b.appendLine("They act at the chip only, and only while it is in their interval; nothing of them is placed ahead of the chip.")
                b.appendLine("\"not on computer\" is at the chip whenever a 20s break is (`calendar_requirements.md`), so they yield to the 20s breaks.").appendLine()
                b.appendLine("```")
                held.forEach {
                    b.appendLine("chip on [${t(it.startEpochMillis)}, ${t(it.endEpochMillis)}) and no \"no computer unlocked\" at chip and no \"not on computer\" at chip → \"${it.title}\" at chip where possible")
                }
                b.appendLine("```")
            }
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

    /**
     * **The rules a script can be judged on by itself, checked row by row** — printed by the probe (never written into the
     * package, so the reviewer is not told the answer). Each line is a rule and what was found; an empty list of
     * violations is "satisfied over the script's span".
     */
    fun selfCheck(state: SchedulerState, panels: List<TaskPanel>, nowMillis: Long, untilMillis: Long): List<String> {
        val MIN = 60_000L
        val config = state.periodKindConfig
        val inSpan = panels.filter { it.endEpochMillis > nowMillis && it.startEpochMillis < untilMillis }
        val held = inSpan.filter { SchedulerDomain.isLineBranch(it) }
        val placed = inSpan - held.toSet()
        val tasks = placed.filter { it.taskId != null && !it.isRestrictivePeriod && !it.screenBreak }
        val breaks = placed.filter { it.screenBreak }
        val periods = placed.filter { it.isRestrictivePeriod && !it.screenBreak }
        fun dur(p: TaskPanel) = p.endEpochMillis - p.startEpochMillis
        fun overlaps(a: TaskPanel, s: Long, e: Long) = a.startEpochMillis < e && s < a.endEpochMillis
        val out = ArrayList<String>()
        fun report(rule: String, bad: List<String>) {
            out += "$rule: ${if (bad.isEmpty()) "satisfied" else "${bad.size} VIOLATIONS"}"
            bad.take(5).forEach { out += "    $it" }
        }
        val zone = java.time.ZoneId.systemDefault()
        val fmt = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
        fun t(ms: Long) = fmt.format(java.time.Instant.ofEpochMilli(ms).atZone(zone))
        // No-screen elements on the line: breaks, and periods whose kind is or implies "no screen".
        val noScreen = breaks.map { it to setOf(org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN) } +
            periods.filter { config.isOrImpliesNoScreen(it.restrictiveKind) }.map { it to config.kindsOf(it.restrictiveKind) }
        report(
            "TreeRules: a task never where a kind it is not resilient to is",
            tasks.flatMap { task ->
                (noScreen.map { it.first to it.second } + periods.map { it to config.kindsOf(it.restrictiveKind) })
                    .filter { (p, kinds) -> overlaps(task, p.startEpochMillis, p.endEpochMillis) && SchedulerDomain.taskResilienceIn(state, task.taskId!!, kinds) == 0.0 }
                    .map { (p, _) -> "${task.title} ${t(task.startEpochMillis)}–${t(task.endEpochMillis)} under ${p.restrictiveKind.ifEmpty { p.title }} ${t(p.startEpochMillis)}–${t(p.endEpochMillis)}" }
            }.distinct(),
        )
        val sorted = tasks.sortedBy { it.startEpochMillis }
        report("one task at a time (each is 100 %)", sorted.zipWithNext().filter { (a, b) -> b.startEpochMillis < a.endEpochMillis }.map { (a, b) -> "${a.title} ${t(a.startEpochMillis)}–${t(a.endEpochMillis)} / ${b.title} ${t(b.startEpochMillis)}" })
        // The breaks' spacing, read where the script expects a screen: a gap is excused by a stretch of "no screen" in it.
        val sleepLike = periods.filter { config.isOrImpliesNoScreen(it.restrictiveKind) }
        fun excused(s: Long, e: Long, atLeast: Long) = sleepLike.any { it.startEpochMillis < e && s < it.endEpochMillis && minOf(it.endEpochMillis, e) - maxOf(it.startEpochMillis, s) >= atLeast } ||
            breaks.any { dur(it) >= 5 * MIN - 1000 && it.startEpochMillis < e && s < it.endEpochMillis }
        val looks = breaks.filter { dur(it) <= 21_000L }.sortedBy { it.startEpochMillis }
        report(
            "20s break: no 20 min without one where the line is expected at a screen",
            looks.zipWithNext().filter { (a, b) -> b.startEpochMillis - a.endEpochMillis > 20 * MIN + 1000 && !excused(a.endEpochMillis, b.startEpochMillis, 1) }
                .map { (a, b) -> "${t(a.endEpochMillis)} → ${t(b.startEpochMillis)} (${(b.startEpochMillis - a.endEpochMillis) / MIN} min)" },
        )
        report(
            "20s break: never closer than 20 min after the last one ends",
            looks.zipWithNext().filter { (a, b) -> b.startEpochMillis - a.endEpochMillis < 20 * MIN - 1000 }.map { (a, b) -> "${t(a.endEpochMillis)} → ${t(b.startEpochMillis)}" },
        )
        // "E for ≥ d" and "end of E" read the LARGEST continuous interval of E: touching no-screen elements (a night, a
        // break right after it) are one stretch of "no screen".
        val stretches = run {
            val spans = (breaks + sleepLike).map { it.startEpochMillis to it.endEpochMillis }.sortedBy { it.first }
            val merged = ArrayList<Pair<Long, Long>>()
            for ((s, e) in spans) if (merged.isNotEmpty() && s <= merged.last().second) merged[merged.size - 1] = merged.last().first to maxOf(merged.last().second, e) else merged += s to e
            merged
        }
        val longStretches = stretches.filter { it.second - it.first >= 15 * MIN }
        val fives = breaks.filter { dur(it) in (5 * MIN - 1000)..(5 * MIN + 1000) }
        // An anchor p is inside the script's span and its window ends before the span does.
        fun followed(p: Long, window: Long, by: List<Pair<Long, Long>>) = by.any { (s, e) -> e > p && s <= p + window + 1000 }
        report(
            "5min break: after the end of a 5min break or of 15 min of no screen, one within the hour (or 15 min of no screen)",
            (fives.map { it.endEpochMillis } + longStretches.map { it.second }).filter { it >= nowMillis && it + 60 * MIN < untilMillis }.sorted()
                .filterNot { p -> followed(p, 60 * MIN, fives.filter { it.startEpochMillis > p }.map { it.startEpochMillis to it.endEpochMillis } + longStretches.filter { it.first > p || it.second > p + 1000 }) }
                .map { "from ${t(it)}: nothing by ${t(it + 60 * MIN)}" },
        )
        report(
            "15min break: after the end of 15 min of no screen, 15 min of no screen within 2 h",
            longStretches.map { it.second }.filter { it >= nowMillis && it + 120 * MIN < untilMillis }
                .filterNot { p -> followed(p, 120 * MIN, longStretches.filter { it.first > p }) }
                .map { "from ${t(it)}: nothing by ${t(it + 120 * MIN)}" },
        )
        val nights = periods.filter { it.sleep }
        val beds = periods.filter { it.restrictiveKind == org.example.project.scheduler.domain.PeriodKinds.BEFORE_BED }
        report(
            "\"sleep\" → \"1h before bed\" on [l − 1h, l) where possible",
            nights.filter { it.startEpochMillis - HOUR >= nowMillis }.filter { n -> beds.none { it.startEpochMillis <= n.startEpochMillis - HOUR + 1000 && it.endEpochMillis >= n.startEpochMillis - 1000 } }.map { "night from ${t(it.startEpochMillis)}" },
        )
        report(
            "the rules for a chip at a screen only where the script expects no screen",
            held.filter { h -> noScreen.none { (p, _) -> p.startEpochMillis <= h.startEpochMillis && h.endEpochMillis <= p.endEpochMillis } &&
                !(noScreen.filter { (p, _) -> overlaps(h, p.startEpochMillis, p.endEpochMillis) }.let { cover -> cover.isNotEmpty() && cover.minOf { it.first.startEpochMillis } <= h.startEpochMillis && cover.maxOf { it.first.endEpochMillis } >= h.endEpochMillis }) }
                .map { "${it.title} ${t(it.startEpochMillis)}–${t(it.endEpochMillis)}" },
        )
        report("inactivity: no stretch the line is expected at a screen with no task", run {
            val busy = (tasks + breaks + sleepLike).sortedBy { it.startEpochMillis }
            var at = maxOf(nowMillis, busy.firstOrNull()?.startEpochMillis ?: nowMillis)
            val gaps = ArrayList<String>()
            for (p in busy) { if (p.startEpochMillis > at + 1000) gaps += "${t(at)} → ${t(p.startEpochMillis)}"; at = maxOf(at, p.endEpochMillis) }
            gaps
        })
        return out
    }
}
