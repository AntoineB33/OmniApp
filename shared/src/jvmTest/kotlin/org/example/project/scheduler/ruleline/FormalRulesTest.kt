package org.example.project.scheduler.ruleline

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A set of rules the user writes in the formal syntax (`docs/scheduler/scheduler_requirements.md` R35–R49), run by
 * the formal engine. Each case is an example the requirements give, with the answer they give.
 */
class FormalRulesTest {
    private val hundred = Rational.of(100)

    private fun run(doc: String, items: List<TimedItem>, claims: List<Claim> = emptyList()): TimedResult =
        evaluateTimed(parseFormal(doc), lineOf(items), claims, Pos.of(0))

    private fun where(res: TimedResult, kind: String): String =
        res.line[kind].orEmpty().values.fold(IntervalSet.EMPTY) { a, b -> a or b }.toString()

    /** R57: "A → B or C", "B → E", "B → no E on (0, 1] of l", A on [0, 2]: B is at 0 and at 1 + ε. */
    @Test
    fun the_or_tie_breaker_example() {
        val res = run(
            "- \"A\" → \"B\" or \"C\"\n- \"B\" → \"E\"\n- \"B\" → no \"E\" on (l, l + 1s]\n",
            listOf(TimedItem("A", Pos.of(0), Pos.of(2) + Pos.EPS, hundred)), // A on [0, 2]
        )
        assertEquals(emptyList(), res.contradictions.map { "${it.label} ${it.kind} ${it.where}" })
        assertEquals("{0} U {1+ε}", where(res, "B"))
        assertEquals(where(res, "B"), where(res, "E"))
        assertEquals("(0, 1] U [1+2ε, 2]", where(res, "C"))
    }

    /**
     * *"The left bound of intervals applied from intervals relative to l in the "right side" of the element rule are open if the
     * "right side" says it is open or if the intervals that match the "left side" exclude l. Example: A -> B [1, 2] at l, A at
     * (0, 1] adds B at (1, 2]"* — as the requirements write it, and in their formal syntax.
     */
    @Test
    fun the_left_bound_is_open_where_the_right_side_says_so_or_l_is_not_held() {
        val held = TimedItem("A", Pos.of(0), Pos.of(1) + Pos.EPS, hundred) // A on [0, 1]
        val open = TimedItem("A", Pos.of(0) + Pos.EPS, Pos.of(1) + Pos.EPS, hundred) // A on (0, 1]
        for (rule in listOf("- \"A\" -> \"B\" [1, 2] at l\n", "- \"A\" → \"B\" on [l + 1s, l + 2s]\n", "- \"A\" → \"B\" on [l(\"A\", l) + 1s, l(\"A\", l) + 2s]\n")) {
            assertEquals("(1, 2]", where(run(rule, listOf(open)), "B"), rule)
            assertEquals("[1, 2]", where(run(rule, listOf(held)), "B"), rule)
        }
        assertEquals("(0, 2)", where(run("- \"A\" → \"B\" [0, 2) at l\n", listOf(open)), "B"))
        // Written open: open, l held or not.
        for (rule in listOf("- \"A\" → \"B\" (1, 2] at l\n", "- \"A\" → \"B\" on (l + 1s, l + 2s]\n", "- \"A\" → \"B\" on (l(\"A\", l) + 1s, l(\"A\", l) + 2s]\n")) {
            assertEquals("(1, 2]", where(run(rule, listOf(held)), "B"), rule)
            assertEquals("(1, 2]", where(run(rule, listOf(open)), "B"), rule)
        }
        // What follows from what followed: C is on (2, 3].
        assertEquals("(2, 3]", where(run("- \"A\" → \"B\" [1, 2] at l\n- \"B\" → \"C\" [1, 2] at l\n", listOf(open)), "C"))
    }

    /** The user's default rules write *"1h before bed" [-1h, 0] at l where it is possible*. */
    @Test
    fun an_interval_is_written_around_a_position() {
        fun rhs(right: String) = parseFormalRule("", "\"A\"", right, emptyMap()).rhs.toString()
        assertEquals(rhs("\"B\" on [l - 1h, l] where possible"), rhs("\"B\" [-1h, 0] at l where it is possible"))
        assertEquals(rhs("\"B\" on [p, p + 20s)"), rhs("\"B\" [0, 20s)"))
        assertEquals(rhs("\"B\" on [l + 5min, +∞)"), rhs("\"B\" [5min, +∞) at l"))
        assertEquals(rhs("no \"B\" on (l, l + 1h]"), rhs("no \"B\" (0, 1h] at l"))
        assertEquals(true, runCatching { rhs("\"B\" [x, 1h] at l") }.exceptionOrNull() is TimedError)
    }

    /** Where nothing interferes, the leftmost operand holds everywhere. */
    @Test
    fun the_leftmost_operand_where_it_can_be_chosen() {
        val res = run("- \"A\" → \"B\" or \"C\"\n", listOf(TimedItem("A", Pos.of(0), Pos.of(2), hundred)))
        assertEquals("[0, 2)", where(res, "B"))
        assertEquals(IntervalSet.EMPTY.toString(), where(res, "C"))
    }

    private fun at(res: TimedResult, kind: String): Map<String, String> =
        res.line[kind].orEmpty().filter { it.value.isNotEmpty() }.entries.associate { "${it.key}" to it.value.toString() }

    /** requirements § element rules: "A → A or D and B and A and p_b + p_a = 1". */
    @Test
    fun percentages_adding_up_to_one() {
        val rule = "- \"A\" → \"A\" or \"D\" and \"B\" and \"A\" and p(\"A\") + p(\"B\") = 1\n"
        val whole = run(rule, listOf(TimedItem("A", Pos.of(0), Pos.of(2), hundred)))
        assertEquals(emptyList(), whole.contradictions.map { "$it" })
        assertEquals(emptyMap(), at(whole, "B"))
        assertEquals(emptyMap(), at(whole, "D"))
        val most = run(rule, listOf(TimedItem("A", Pos.of(0), Pos.of(2), Rational.of(80)), TimedItem("A", Pos.of(3), Pos.of(4), hundred)))
        assertEquals(emptyList(), most.contradictions.map { "$it" })
        assertEquals(mapOf("20" to "[0, 2)"), at(most, "B"))
        assertEquals(mapOf("100" to "[0, 2)"), at(most, "D"))
        // A 80 % and B 50 %: no operand can be chosen, the user's line stays as it is.
        val neither = run(
            rule,
            listOf(TimedItem("A", Pos.of(0), Pos.of(2), Rational.of(80)), TimedItem("B", Pos.of(0), Pos.of(2), Rational.of(50))),
        )
        assertEquals(mapOf("50" to "[0, 2)"), at(neither, "B"))
        assertEquals(emptyMap(), at(neither, "D"))
        // Alone, the sum is required: what does not add up is a contradiction.
        val alone = "- \"A\" → \"B\" and p(\"A\") + p(\"B\") = 100%\n"
        assertEquals(mapOf("30" to "[0, 2)"), at(run(alone, listOf(TimedItem("A", Pos.of(0), Pos.of(2), Rational.of(70)))), "B"))
        assertEquals(1, run(alone, listOf(TimedItem("A", Pos.of(0), Pos.of(2), hundred))).contradictions.map { it.label }.distinct().size)
        assertEquals(true, runCatching { parseFormal("- \"A\" → p(\"A\") + p(\"B\") = 3\n") }.exceptionOrNull() is TimedError)
    }

    /** default_scheduler_rules.md § given: "task A 80% → no task B or task B 20%". */
    @Test
    fun a_constraint_of_the_task_tree_with_percentages() {
        val rule = "- \"A\" 80% → no \"B\" or \"B\" 20%\n"
        val a = TimedItem("A", Pos.of(0), Pos.of(2), Rational.of(80))
        assertEquals(emptyMap(), at(run(rule, listOf(a)), "B"))
        assertEquals(emptyList(), run(rule, listOf(a, TimedItem("B", Pos.of(0), Pos.of(2), Rational.of(20)))).contradictions.map { "$it" })
        val b = TimedItem("B", Pos.of(0), Pos.of(2), Rational.of(50))
        assertEquals(true, run(rule, listOf(a, b)).contradictions.isNotEmpty())
    }

    /** R64: an interval stretching to +∞ placed at −∞ is placed on the whole line. */
    @Test
    fun an_interval_to_plus_infinity_placed_at_minus_infinity_is_the_whole_line() {
        val res = run("- −∞ → \"B\" on [l, +∞)\n", emptyList())
        assertEquals("(-inf, +inf)", where(res, "B"))
    }

    /** R66/R69: "mode 1 → D 100% & E 100%" places D and E at the chip only, and only in mode 1. */
    @Test
    fun a_mode_rule_acts_at_the_chip_only() {
        val rules = parseFormal("- mode 1 → \"D\" 100% & \"E\" 100%\n")
        val inMode1 = evaluateTimed(rules, lineOf(emptyList()), emptyList(), Pos.of(5), mode = "1")
        assertEquals("{5}", where(inMode1, "D"))
        assertEquals("{5}", where(inMode1, "E"))
        val inMode2 = evaluateTimed(rules, lineOf(emptyList()), emptyList(), Pos.of(5), mode = "2")
        assertEquals(IntervalSet.EMPTY.toString(), where(inMode2, "D"))
        val bad = runCatching { parseFormal("- mode 1 → \"D\" on [p, p + 1s]\n") }.exceptionOrNull()
        assertEquals(true, bad is TimedError, "a mode rule placing right of the chip is refused")
    }

    /** *"A "mode rule" is the same as an element rule"*: its left side is any expression of elements. */
    @Test
    fun a_mode_rule_reads_any_expression_of_elements() {
        fun d(left: String, vararg on: String) =
            where(evaluateTimed(parseFormal("- $left → \"D\"\n"), lineOf(on.map { TimedItem(it, Pos.of(0), Pos.of(9), hundred) }), emptyList(), Pos.of(5), mode = "1"), "D")
        assertEquals("{5}", d("mode 1 and \"A\" and \"B\"", "A", "B"))
        assertEquals("{}", d("mode 1 and \"A\" and \"B\"", "A"))
        assertEquals("{5}", d("mode 1 and no \"A\" and (\"B\" or \"C\")", "C"))
        assertEquals("{5}", d("mode 1 and \"A\" for ≥ 9s", "A"))
        assertEquals("{}", d("mode 1 and \"A\" for ≥ 10s", "A"))
        // Without parentheses it is "(mode 1 and A) or B", which is no mode rule.
        assertEquals(true, runCatching { d("mode 1 and \"A\" or \"B\"") }.exceptionOrNull() is TimedError)
    }

    /** "if C then A else B" with C about p: read at each position where the left side is met. */
    @Test
    fun a_condition_on_p_is_read_at_each_position() {
        val on = listOf(TimedItem("A", Pos.of(0), Pos.of(10), hundred), TimedItem("B", Pos.of(3), Pos.of(5), hundred))
        val res = run("- \"A\" → if \"B\" at p then \"C\" else \"D\"\n", on)
        assertEquals("[3, 5)", where(res, "C"))
        assertEquals("[0, 3) U [5, 10)", where(res, "D"))
        assertEquals("[2, 4)", where(run("- \"A\" → if \"B\" at p + 1s then \"C\" else nothing\n", on), "C"))
    }

    /** R96: "A → B 100% or C 100%", A and B on [1, 2], the user removes B at 1.5: B on [1, 1.5) ∪ (1.5, 2], C at 1.5. */
    @Test
    fun an_edit_of_the_user_wins() {
        val res = run(
            "- \"A\" → \"B\" 100% or \"C\" 100%\n",
            // the line as the edit leaves it: B taken off at 1.5, the user's "no B" there kept as a claim
            listOf(
                TimedItem("A", Pos.of(1), Pos.of(2) + Pos.EPS, hundred),
                TimedItem("B", Pos.of(1), Pos(Rational.of(3, 2)), hundred),
                TimedItem("B", Pos(Rational.of(3, 2)) + Pos.EPS, Pos.of(2) + Pos.EPS, hundred),
            ),
            claims = listOf(Claim("B", IntervalSet.of(Interval.point(Pos(Rational.of(3, 2)))))),
        )
        assertEquals("{3/2}", where(res, "C"))
    }

    /**
     * R96 with B not yet on the line: the sweep places it. A on [0, 7200], the user's "no B" on [1800, 3600]: B on the
     * rest of A, C where B is refused. Until 2026-12-10 a rule writing no distance gave the sweep no boundary to stop
     * at, and it stepped ε at a time (minutes of CPU, then "finds no choice").
     */
    @Test
    fun an_edit_of_the_user_wins_where_the_or_places_both_operands() {
        val started = kotlin.time.TimeSource.Monotonic.markNow()
        val res = run(
            "- \"A\" → \"B\" or \"C\"\n",
            listOf(TimedItem("A", Pos.of(0), Pos.of(7200), hundred)),
            claims = listOf(Claim("B", IntervalSet.of(Interval.of(Pos.of(1800), Pos.of(3600), true, false)))),
        )
        assertEquals("[0, 1800) U [3600, 7200)", where(res, "B"))
        assertEquals("[1800, 3600)", where(res, "C"))
        kotlin.test.assertTrue(started.elapsedNow().inWholeSeconds < 5, "the or took ${started.elapsedNow()}")
    }

    /** R14–R23, written as the requirements write them (user 2026-12-07: the user must be able to edit them). */
    @Test
    fun percentage_rules_are_read_and_held() {
        val doc = """
            - "A" is always 100%
            - "B" can be:
              - 100%
              - 20% with other elements that have a total sum of 80%
            - "C" can be:
              - 100%
              - 80% with only "B"
        """.trimIndent() + "\n"
        val rules = parseFormal(doc)
        assertEquals(listOf("A", "B", "C"), rules.percent.keys.toList())
        // B 20% with C 80%: allowed (the others sum to 80%); C 80% with only B: allowed
        val ok = evaluateTimed(rules, lineOf(listOf(TimedItem("B", Pos.of(0), Pos.of(1), Rational.of(20)), TimedItem("C", Pos.of(0), Pos.of(1), Rational.of(80)))))
        assertEquals(emptyList(), ok.contradictions.map { "${it.label} ${it.kind} ${it.where}" })
        // A 50%: never allowed
        val bad = evaluateTimed(rules, lineOf(listOf(TimedItem("A", Pos.of(0), Pos.of(1), Rational.of(50)))))
        assertEquals(listOf("[0, 1)"), bad.contradictions.filter { it.kind == "A" }.map { it.where.toString() })
    }

    /** R71: a set no line satisfies is refused; a set some line satisfies (here the empty one) is not. */
    @Test
    fun an_impossible_set_is_refused() {
        val impossible = "- \"X\" → no \"A\"\n- no \"X\" → no \"A\"\n- no \"A\" → \"B\"\n- no \"A\" → no \"B\"\n"
        assertEquals(true, refusal(parseFormal(impossible)) != null)
        assertEquals(null, refusal(parseFormal("- \"A\" → \"B\"\n- \"A\" → no \"B\"\n")))
        assertEquals(null, refusal(parseFormal("- \"A\" → \"B\" or \"C\"\n- \"B\" → \"E\"\n- \"B\" → no \"E\" on (l, l + 1s]\n")))
        assertEquals(true, refusal(parseFormal("- mode 1 → \"D\"\n- \"D\" → no \"D\"\n")) != null, "impossible in mode 1")
    }

    private val defaultText: String by lazy {
        val repo = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "docs/scheduler").isDirectory }
        java.io.File(repo, "docs/scheduler/default_scheduler_rules.md").readText()
    }

    /** The first startup (end of `scheduler_requirements.md`) under the default rules: the nights, "exhausting the eyes" elsewhere. */
    @Test
    fun the_first_startup_exhausts_the_eyes_outside_the_nights_and_the_hour_before() {
        val h = 3_600L
        val night = IntervalSet.of(Interval.make(Pos.of(22 * h), Pos.of(30 * h), true, false)!!)
        val start = "\n- start:\n  - not user edit: \"inactivity\" on (−∞, +∞), \"sleep\" on Nights, \"exhausting the eyes\" on (−∞, +∞) where possible\n"
        val rules = parseFormal("given: Nights, periodic intervals\n" + defaultText + start)
        val line = startLine(rules, mapOf("Nights" to night))
        fun on(kind: String) = line[kind].orEmpty().values.fold(IntervalSet.EMPTY) { a, b -> a or b }.toString()
        assertEquals("[79200, 108000)", on("sleep"))
        assertEquals("(-inf, 75600) U [108000, +inf)", on("exhausting the eyes"))
        assertEquals("(-inf, +inf)", on("inactivity"))
    }

    /** *"the placement of "sleep" has a higher priority than the constraints"* (2026-12-23): no generated script removes it. */
    @Test
    fun the_default_rules_keep_sleep() {
        assertEquals(setOf("sleep"), parseFormal(defaultText).kept)
    }

    /** The default rules, as the document holds them, are accepted. */
    @Test
    fun the_default_rules_are_accepted() {
        val repo = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "docs/scheduler").isDirectory }
        assertEquals(null, refusal(parseFormal(java.io.File(repo, "docs/scheduler/default_scheduler_rules.md").readText())))
    }

    /** R37: `no "B"` is B 0% — a requirement of absence, reported even where nothing is there to take away. */
    @Test
    fun an_absence_a_rule_requires_is_reported() {
        val res = run("- \"A\" → no \"B\" on [l + 1s, l + 2s]\n", listOf(TimedItem("A", Pos.of(0), Pos.of(1), hundred)))
        assertEquals(listOf("B [1, 2]"), res.absent.map { "${it.kind} ${it.where}" })
        assertEquals(emptyList(), res.placed.map { it.kind })
    }
}
