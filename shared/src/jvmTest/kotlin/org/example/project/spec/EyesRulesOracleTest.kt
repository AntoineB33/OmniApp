package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals

import org.example.project.spec.EyesRulesOracle.Break
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Span

/** [EyesRulesOracle] against lines worked out by hand from the goals, and lines broken on purpose: a judge that lets everything by is none. */
class EyesRulesOracleTest {
    private fun at(h: Int, m: Int = 0) = (h * 60L + m) * 60_000
    private val night = Span(at(-1, -10), at(6, 50))
    private val nextNight = Span(at(22, 50), at(30, 50))
    private val hours = listOf(Span(at(-2, -10), at(-1, -10)), Span(at(21, 50), at(22, 50)))
    private fun five(h: Int, m: Int) = Break(Kind.B5, Span(at(h, m), at(h, m + 5)))
    private val day = Line(
        at(6, 50), at(11), sleeps = listOf(night, nextNight), beforeBeds = hours, nights = listOf(night, nextNight),
        breaks = listOf(five(7, 50), five(8, 55), five(10, 0)),
    )
    private fun rules(l: Line) = EyesRulesOracle.check(l).map { it.rule }.distinct()

    @Test
    fun an_hour_between_breaks_is_what_the_goals_ask() = assertEquals(emptyList(), rules(day))

    @Test
    fun a_break_that_is_missing_late_or_too_many_is_caught() {
        assertEquals(listOf("a break in the hour from there"), rules(day.copy(breaks = day.breaks - five(8, 55))))
        assertEquals(listOf("a break in the hour from there"), rules(day.copy(breaks = listOf(five(7, 52), five(8, 57), five(10, 2)))))
        assertEquals(listOf("a break no hour needs"), rules(day.copy(breaks = day.breaks + five(8, 20))))
        assertEquals(true, "a break of 5 minutes" in rules(day.copy(breaks = listOf(five(7, 50), Break(Kind.B5, Span(at(8, 55), at(8, 58))), five(10, 0)))))
    }

    @Test
    fun an_hour_that_cannot_have_one_any_more_has_it_at_once() {
        val late = day.copy(now = at(9), until = at(12), breaks = listOf(five(9, 0), five(10, 5), five(11, 10)))
        assertEquals(emptyList(), rules(late))
        assertEquals(true, "a break as soon as it can be" in rules(late.copy(breaks = listOf(five(9, 10), five(10, 15)))))
    }

    /** "less intensive screen tasks": two of 5 minutes apart, or one of 15, for every hour. */
    @Test
    fun less_intensive_work_needs_two_or_a_long_one() {
        val less = day.copy(less = listOf(Span(0, at(24))), sleeps = day.sleeps)
        assertEquals(listOf("a break in the hour from there"), rules(less))
        assertEquals(emptyList(), rules(less.copy(until = at(9, 30), breaks = listOf(five(7, 20), five(7, 50), five(8, 20), five(8, 50), five(9, 20)))))
        val long = Break(Kind.B5, Span(at(7, 50), at(8, 5)))
        assertEquals(emptyList(), rules(less.copy(until = at(9), breaks = listOf(long), placed = listOf(long))))
    }

    /** What nobody could have is no fault: the user forbade the whole hour. */
    @Test
    fun an_hour_the_user_forbade_is_no_fault() {
        val l = day.copy(until = at(9, 30), breaks = listOf(five(9, 0)), refused = listOf(Kind.B5.label to Span(at(6, 50), at(9))))
        assertEquals(emptyList(), rules(l))
    }

    @Test
    fun the_night_its_hour_and_the_tasks_in_them_are_judged() {
        val all = day.copy(now = at(21), until = at(31), breaks = emptyList(), resting = listOf(Span(at(6), at(40))))
        assertEquals(emptyList(), rules(all))
        assertEquals(listOf("relaxing before sleep"), rules(all.copy(beforeBeds = emptyList())))
        assertEquals(listOf("relaxing placed by no rule"), rules(all.copy(beforeBeds = hours + Span(at(21, 10), at(21, 40)))))
        assertEquals(listOf("relaxing before sleep", "sleep removed (kept)"), rules(all.copy(sleeps = listOf(night, Span(at(23, 30), at(30, 50))))).sorted().filter { it != "relaxing placed by no rule" })
        assertEquals(listOf("a screen task where there is none"), rules(all.copy(eyeTasks = listOf("Work" to Span(at(22, 30), at(23))))))
    }
}
