package org.example.project.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.domain.EyeGoals
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.QuotaDomain.LengthUnit
import org.example.project.scheduler.model.BlinkGoal
import org.example.project.scheduler.model.EyeGoal
import org.example.project.scheduler.model.EyeRest
import org.example.project.scheduler.state.SchedulerIntent

private const val MINUTE = 60_000L
private val UNITS = listOf(LengthUnit.Seconds, LengthUnit.Minutes, LengthUnit.Hours)

/**
 * **What the eye breaks are placed for**, § *Eye breaks* of `docs/scheduler/default constraints and optimization goals.md` as the account has it: each
 * goal a sentence whose figures are fields, one more of them, one less. What cannot be had of one is said under it, and asks for nothing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EyeGoalsEditor(goals: List<EyeGoal>, blinks: BlinkGoal, run: (SchedulerIntent) -> Unit) {
    fun write(of: List<EyeGoal>) = run(SchedulerIntent.SetEyeGoals(of))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (goals.isEmpty()) NoteText("No goal: no eye break is placed.")
        goals.forEachIndexed { g, goal ->
            fun set(to: EyeGoal) = write(goals.mapIndexed { i, x -> if (i == g) to else x })
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Line {
                    Word("From any time with")
                    ChoiceDropDown(
                        "eye-strain", options = listOf(false, true), selected = goal.light,
                        label = { if (it) "light eye-strain" else "high eye-strain" }, onSelect = { set(goal.copy(light = it)) },
                    )
                    Word("on, within")
                    LengthField(goal.withinMillis, mixed = false, blank = "1", defaultUnit = LengthUnit.Hours, units = UNITS) { set(goal.copy(withinMillis = it)) }
                    CrossButton { write(goals.filterIndexed { i, _ -> i != g }) }
                }
                goal.rests.forEachIndexed { r, rest ->
                    fun put(to: EyeRest) = set(goal.copy(rests = goal.rests.mapIndexed { i, x -> if (i == r) to else x }))
                    Column(Modifier.padding(start = 16.dp)) {
                        Line {
                            Word(if (r == 0) "have" else "or")
                            CountField(rest.count) { put(rest.copy(count = it)) }
                            Word(if (rest.count == 1) "rest of" else "separate rests of")
                            LengthField(rest.lengthMillis, mixed = false, blank = "5", defaultUnit = LengthUnit.Minutes, units = UNITS) { put(rest.copy(lengthMillis = it)) }
                            if (goal.rests.size > 1) CrossButton { set(goal.copy(rests = goal.rests.filterIndexed { i, _ -> i != r })) }
                        }
                        EyeGoals.problemOf(rest, goal.withinMillis)?.let { NoteText("Asks for nothing: $it.", color = MaterialTheme.colorScheme.error) }
                    }
                }
                FrameButton("+ Or") { set(goal.copy(rests = goal.rests + EyeRest(1, 15 * MINUTE))) }
            }
        }
        FrameButton("+ Goal") { write(goals + EyeGoal(light = false, withinMillis = 60 * MINUTE, rests = listOf(EyeRest(1, 5 * MINUTE)))) }
        NoteText("A rest is \"${PeriodKinds.periodTitle(PeriodKinds.BREAK_5MIN)}\" or \"${PeriodKinds.periodTitle(PeriodKinds.SLEEP)}\". One as long as several take, the work between them included, is all of them: a night is.")
        fun set(to: BlinkGoal) = run(SchedulerIntent.SetBlinkGoal(to))
        Line {
            Word("\"${PeriodKinds.periodTitle(PeriodKinds.SQUEEZE_BLINKS)}\"")
            CountField(blinks.times) { set(blinks.copy(times = it)) }
            Word("times a day, from")
            LengthField(blinks.leastApartMillis, mixed = false, blank = "3", defaultUnit = LengthUnit.Hours, units = UNITS) { set(blinks.copy(leastApartMillis = it)) }
            Word("to")
            LengthField(blinks.mostApartMillis, mixed = false, blank = "8", defaultUnit = LengthUnit.Hours, units = UNITS) { set(blinks.copy(mostApartMillis = it)) }
            Word("apart")
        }
        if (blinks.leastApartMillis > blinks.mostApartMillis) NoteText("The first is longer than the second: both cannot be.", color = MaterialTheme.colorScheme.error)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Line(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) { content() }

@Composable
private fun Word(text: String) = Text(searchHighlighted(text), style = MaterialTheme.typography.bodyMedium)

/** A whole number from 1 on: written as soon as it reads as one, and read again when it was changed elsewhere. */
@Composable
private fun CountField(count: Int, onChange: (Int) -> Unit) {
    fun read(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..EyeGoals.MOST_RESTS }
    var draft by remember { mutableStateOf(count.toString()) }
    var seen by remember { mutableStateOf(count) }
    if (seen != count) {
        seen = count
        if (read(draft) != count) draft = count.toString()
    }
    OutlinedTextField(
        value = draft,
        onValueChange = { text ->
            draft = text
            read(text)?.takeIf { it != count }?.let(onChange)
        },
        singleLine = true,
        isError = draft.isNotBlank() && read(draft) == null,
        modifier = Modifier.width(64.dp).endsEditOnOutsidePress { draft = count.toString() },
    )
}
