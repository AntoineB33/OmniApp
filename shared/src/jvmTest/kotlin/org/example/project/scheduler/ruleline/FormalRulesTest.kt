package org.example.project.scheduler.ruleline

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A set of rules the user writes in the formal syntax (`docs/scheduler/scheduler requirements.md` R35–R49), run by
 * the formal engine. Each case is an example the requirements give, with the answer they give.
 */
class FormalRulesTest {
    private val hundred = Rational.of(100)

    private fun run(doc: String, items: List<TimedItem>, claims: List<Claim> = emptyList(), until: Pos? = null): TimedResult =
        evaluateTimed(parseFormal(doc), lineOf(items), claims, Pos.of(0), until)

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
     * *"If the solver hits a chain of consecutive ε-steps so large it actually becomes significant, switch to δ_n instead as a
     * small value that is significant"*, small in the context around. B refuses itself right after itself: B, C, B, C… ε
     * apart, without end. D at 1/5 refuses C: whatever the length of a δ, that position is not jumped over.
     */
    @Test
    fun a_chain_of_epsilon_steps_goes_on_by_a_delta_of_its_context() {
        val fifth = Pos(Rational.of(1, 5))
        val res = run(
            "- \"A\" → \"B\" or \"C\"\n- \"B\" → no \"B\" at p + ε\n- \"D\" → no \"C\"\n",
            listOf(
                TimedItem("A", Pos.of(0), Pos(Rational.of(1, 2)), hundred),
                TimedItem("D", fifth, fifth + Pos.EPS, hundred),
            ),
        )
        assertEquals(emptyList(), res.contradictions.map { "${it.label} ${it.kind} ${it.where}" })
        val b = on(res.line, "B")
        val c = on(res.line, "C")
        assertEquals(true, b.contains(Pos.ZERO) && b.contains(fifth), "B on $b")
        assertEquals("[0, 1/2)", (b or c).toString())
        assertEquals(true, (b and c).isEmpty)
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

    /**
     * requirements § element rules: the right side has *"algebraic constraints"*. What is on the line keeps its percentage; an element
     * written beside them is as close to 100 % as they let it be, another as close to not being there.
     */
    @Test
    fun algebraic_constraints_of_percentages() {
        fun placed(right: String, a: Int, vararg others: TimedItem): Pair<Int, Map<String, Map<String, String>>> {
            val res = run("- \"A\" → $right\n", listOf(TimedItem("A", Pos.of(0), Pos.of(2), Rational.of(a))) + others)
            return res.contradictions.size to listOf("B", "C").associateWith { at(res, it) }.filterValues { it.isNotEmpty() }
        }
        fun b(v: String, on: String = "[0, 2)") = 0 to mapOf("B" to mapOf(v to on))
        assertEquals(b("20"), placed("p(\"A\") + p(\"B\") = 1", 80))
        assertEquals(0 to emptyMap(), placed("p(\"A\") + p(\"B\") = 1", 100), "an element at 0% is absent")
        assertEquals(b("20"), placed("\"B\" and p(\"A\") + p(\"B\") ≤ 1", 80))
        assertEquals(b("40"), placed("p(\"B\") ≥ p(\"A\") / 2".replace("p(\"A\") / 2", "1/2 p(\"A\")"), 80))
        assertEquals(b("40"), placed("p(\"A\") = 2 p(\"B\")", 80))
        assertEquals(b("50"), placed("\"B\" and 20% ≤ p(\"B\") ≤ 50%", 80))
        assertEquals(b("20"), placed("20% <= p(\"B\") <= 50%", 80))
        assertEquals(b("20"), placed("p(\"B\") = 1 − p(\"A\")", 80))
        assertEquals(0 to emptyMap(), placed("p(\"A\") + p(\"B\") ≤ 1", 80), "nothing to place where it holds")
        assertEquals(0 to mapOf("B" to mapOf("15" to "[0, 2)"), "C" to mapOf("5" to "[0, 2)")), placed("p(\"A\") + p(\"B\") + p(\"C\") = 1 and p(\"B\") = 3 p(\"C\")", 80))
        assertEquals(0 to mapOf("B" to mapOf("15" to "[0, 2)"), "C" to mapOf("5" to "[0, 2)")), placed("\"B\" 15% and p(\"A\") + p(\"B\") + p(\"C\") = 1", 80))
        // One the line has keeps its percentage, over its own stretch.
        assertEquals(
            0 to mapOf("B" to mapOf("10" to "[0, 1)", "20" to "[1, 2)"), "C" to mapOf("10" to "[0, 1)")),
            placed("p(\"A\") + p(\"B\") + p(\"C\") = 1 and p(\"C\") ≤ 10% and p(\"B\") ≥ 10%", 80, TimedItem("B", Pos.of(0), Pos.of(1), Rational.of(10)), TimedItem("B", Pos.of(1), Pos.of(2), Rational.of(20))),
        )
        // What the line has cannot meet it.
        assertEquals(true, placed("p(\"A\") ≤ 50%", 80).first > 0)
        // Its position is relative to l, as an interval's is.
        assertEquals(b("50", "[1, 3]"), placed("(\"B\" and p(\"B\") ≤ 50%) on [l + 1s, l + 3s]", 80))
        assertEquals(b("50", "[1, 3]"), placed("p(\"B\") ≥ 50% on [l + 1s, l + 3s]", 80))
        // And where the user keeps it out it is not there.
        val out = run("- \"A\" → p(\"B\") ≥ 50% or \"C\"\n", listOf(TimedItem("A", Pos.of(0), Pos.of(2), hundred)), listOf(Claim("B", IntervalSet.of(Interval.of(Pos.of(0), Pos.of(1), true, false)), null)))
        assertEquals(mapOf("50" to "[1, 2)"), at(out, "B"))
        assertEquals(mapOf("100" to "[0, 1)"), at(out, "C"))
        for (bad in listOf(
            "p(\"B\") < 50%", "p(\"B\") ≥ 120%", "p(\"B\") + 1", "1 = 1", "p(\"B\") = p(\"B\")", "p(\"B\") = 1h", "p(\"B\") * 2 = 1", "p(\"B\") ≤ 20% and p(\"B\") ≥ 50%",
            "\"B\" 30% and p(\"B\") = 1", "no p(\"B\") = 1", "p_b + p_a = 1", "p(\"B\") = 1 where it is possible",
        )) {
            val why = runCatching { parseFormal("- \"A\" → $bad\n") }.exceptionOrNull()
            assertEquals(true, why is TimedError && "- \"A\" →" in why.message!!, "$bad: $why")
        }
    }

    /**
     * requirements § element rules, "where it is possible": *"what in the elements proposed to satisfy the optimization goals are ignored
     * when checking where"* it is allowed, *"and if it leads to placing something that contradicts [it], then the proposed schedule is
     * invalid"*. What the user put there is not.
     */
    @Test
    fun where_it_is_possible_ignores_what_a_plan_proposes() {
        val rules = parseFormal("- \"A\" → \"B\" and (\"K\" on [l, l + 4s) where it is possible)\n- \"T\" → no \"K\"\n")
        val a = TimedItem("A", Pos.of(1), Pos.of(5), hundred)
        val t = TimedItem("T", Pos.of(2), Pos.of(3), hundred)
        fun on(planned: Planned?, claims: List<Claim>) = evaluateTimed(rules, lineOf(listOf(a, t)), claims, Pos.of(0), null, null, RulesWork(), planned)
        val users = Claim("T", IntervalSet.of(Interval.of(Pos.of(2), Pos.of(3), true, false)), hundred)
        val kept = on(null, listOf(users))
        assertEquals("[1, 2) U [3, 5)", where(kept, "K"))
        assertEquals("[1, 5)", where(kept, "B"))
        assertEquals(emptyList(), kept.contradictions)
        assertEquals("[1, 2) U [3, 5)", where(on(Planned(setOf("T"), made = true), listOf(users)), "K"))
        val proposed = on(Planned(setOf("T"), made = true), emptyList())
        assertEquals("[1, 5)", where(proposed, "K"))
        assertEquals(true, proposed.contradictions.isNotEmpty(), "the plan does not hold")
    }

    /** default constraints and optimization goals.md § given: "task A 80% → no task B or task B 20%". */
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

    /**
     * *"For a "mode rule", if what is on the chip already satisfies the right side, then it doesn't change it. Otherwise, the leftmost
     * operand (leftmost in the expression) that can be chosen is chosen."*
     */
    @Test
    fun an_or_of_a_mode_rule_leaves_what_satisfies_it() {
        val rules = parseFormal("- mode 1 → \"D\" or \"E\" or no \"F\"\n")
        fun item(kind: String) = TimedItem(kind, Pos.of(0), Pos.of(9), hundred)
        fun on(claims: List<Claim>, vararg kinds: String): List<String> {
            val res = evaluateTimed(rules, lineOf(kinds.map(::item)), claims, Pos.of(5), mode = "1")
            return listOf("D", "E", "F").map { where(res, it) }
        }
        val none = IntervalSet.EMPTY.toString()
        assertEquals(listOf(none, "[0, 9)", "[0, 9)"), on(emptyList(), "E", "F"), "E is there: nothing changes")
        assertEquals(listOf(none, none, none), on(emptyList()), "no F there: nothing changes")
        assertEquals(listOf("{5}", none, "[0, 9)"), on(emptyList(), "F"), "nothing satisfies it: the leftmost")
        // The user removed D there: the next one that can be chosen.
        val noD = Claim("D", IntervalSet.of(Interval.of(Pos.of(0), Pos.of(9), true, false)), Rational.ZERO)
        assertEquals(listOf(none, "{5}", "[0, 9)"), on(listOf(noD), "F"), "D can't be chosen")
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

    /** The default constraints of `docs/scheduler/default constraints and optimization goals.md` that are at one position, in the formal syntax. */
    private val defaultText = "- kept: \"sleep\"\n" +
        "- \"sleep\" → \"relaxing without screen\" on [l − 1h, l] where possible\n" +
        "- \"eye rest and moving\" → no \"high eye-strain\"\n- \"eye rest and moving\" → no \"light eye-strain\"\n" +
        "- \"high eye-strain\" → no \"light eye-strain\"\n- \"user action\" → \"high eye-strain\"\n"

    private val nights = mapOf("Nights" to IntervalSet.of(Interval.make(Pos.of(22 * 3_600), Pos.of(30 * 3_600), true, false)!!))

    private fun on(line: TimedLine, kind: String) = line[kind].orEmpty().values.fold(IntervalSet.EMPTY) { a, b -> a or b }

    /** *"Elements placed in the timeline by the program at its first startup: "inactivity" on (−∞, +∞); "sleep", …"*: nothing else, under the default rules. */
    @Test
    fun the_first_startup_places_inactivity_and_the_nights() {
        val start = "\n- start:\n  - not user edit: \"inactivity\" on (−∞, +∞), \"sleep\" on Nights\n"
        val line = startLine(parseFormal("given: Nights, periodic intervals\n" + defaultText + start), nights)
        assertEquals("[79200, 108000)", on(line, "sleep").toString())
        assertEquals("(-inf, +inf)", on(line, "inactivity").toString())
        assertEquals(setOf("sleep", "inactivity"), line.filter { (kind, _) -> on(line, kind).isNotEmpty() }.keys)
    }

    /** "start:" with "where possible": the rest is placed first, with what it brings. */
    @Test
    fun a_start_where_possible_leaves_what_the_rest_refuses() {
        val line = startLine(
            parseFormal(
                "given: Nights, periodic intervals\n- \"sleep\" → no \"up\"\n- \"evening\" → no \"up\"\n- \"sleep\" → \"evening\" on [l − 1h, l] where possible\n" +
                    "- start:\n  - not user edit: \"sleep\" on Nights, \"up\" on (−∞, +∞) where possible\n",
            ),
            nights,
        )
        assertEquals("(-inf, 75600) U [108000, +inf)", on(line, "up").toString())
    }

    /** "E allowed" (head of `default constraints and optimization goals.md`): what the user keeps out, and what would break a rule, cannot be chosen. */
    @Test
    fun what_is_allowed_is_what_can_be_chosen() {
        val rule = "- \"A\" → if \"B\" allowed at p then \"C\" else \"D\"\n- \"B\" → no \"E\"\n"
        val res = run(rule, listOf(TimedItem("A", Pos.of(0), Pos.of(10), hundred), TimedItem("E", Pos.of(7), Pos.of(9), hundred)), listOf(Claim("B", IntervalSet.of(Interval.make(Pos.of(2), Pos.of(4), true, false)!!))))
        assertEquals("[2, 4) U [7, 9)", where(res, "D"))
        assertEquals("[0, 2) U [4, 7) U [9, 10)", where(res, "C"))
    }

    /** "E ignoring F" (there too): what a rule placed, and what follows from it, is not read; what the user placed is. */
    @Test
    fun what_is_ignored_is_what_no_user_placed() {
        val rule = "- \"F\" → \"E\"\n- \"A\" → if (\"E\" ignoring \"F\") at p then \"C\" else \"D\"\n"
        val line = listOf(TimedItem("A", Pos.of(0), Pos.of(10), hundred), TimedItem("F", Pos.of(1), Pos.of(5), hundred), TimedItem("E", Pos.of(7), Pos.of(8), hundred))
        assertEquals("[7, 8)", where(run(rule, line), "C"))
        val stated = Claim("F", IntervalSet.of(Interval.make(Pos.of(2), Pos.of(3), true, false)!!), hundred)
        assertEquals("[2, 3) U [7, 8)", where(run(rule, line, listOf(stated)), "C"))
    }

    /** "in turn:" (there too): from the chip on, one position after the other, in the order written, each on the line those before it left. */
    @Test
    fun rules_applied_in_turn_read_the_line_as_it_was_left() {
        val a = "  - no \"A\" on (p − 10s, p] and no \"B\" on (p − 5s, p] → \"A\" at p\n"
        val b = "  - no \"B\" on (p − 4s, p] → \"B\" at p\n"
        // "A" is there before "B" is, at the chip; from then on, a "B" is always within 5 s.
        val first = run("- in turn:\n$a$b", emptyList(), until = Pos.of(13))
        assertEquals("{0}", where(first, "A"))
        assertEquals("{0} U {4} U {8} U {12}", where(first, "B"))
        assertEquals("{}", where(run("- in turn:\n$b$a", emptyList(), until = Pos.of(13)), "A"))
        // What is behind the chip is read, and nothing is placed there.
        assertEquals("{-1} U {3} U {7} U {11}", where(run("- in turn:\n$b", listOf(TimedItem("B", Pos.of(-1), Pos.of(-1) + Pos.EPS, hundred)), until = Pos.of(13)), "B"))
        // One that changes nothing where it is applied would be for ever.
        assertEquals(true, runCatching { run("- in turn:\n  - no \"A\" at p → \"B\" at p\n", emptyList(), until = Pos.of(13)) }.exceptionOrNull() is TimedError)
    }

    /** *"l(E, x) is the left edge of the largest continuous interval that meets E"*: that position itself, where E leaves it out too. */
    @Test
    fun the_left_edge_is_that_position() {
        for (open in listOf(false, true)) {
            val a = TimedItem("A", if (open) Pos.of(5) + Pos.EPS else Pos.of(5), Pos.of(9), hundred)
            val b = TimedItem("B", Pos.of(7), Pos.of(8), hundred)
            fun put(rule: String) = where(run("- \"B\" → $rule\n", listOf(a, b)), "C")
            assertEquals(put(if (open) "\"C\" at l" else "nothing"), put("if no \"A\" at l(\"A\", l) then \"C\" at l else nothing"))
            assertEquals(put("\"C\" on (l - 2s, l]"), put("let t = first x ≥ l(\"A\", l) for \"C\" on (x, x + 1s]; \"C\" on (t, t + 2s]"))
        }
    }

    /** "first x ≥ a": the chip itself where all of it is right of it, the position after it otherwise; and the end of a refusal, not just before. */
    @Test
    fun the_first_position_is_one_of_the_line() {
        val here = listOf(TimedItem("A", Pos.of(0), Pos.of(0) + Pos.EPS, hundred))
        fun first(x: String, claims: List<Claim> = emptyList()) = where(run("- \"A\" → let t = first x ≥ $x; \"C\" at t\n", here, claims), "C")
        assertEquals("{0}", first("−∞ for \"B\" on (x, x + 1s]"))
        assertEquals("{ε}", first("−∞ for \"B\" on [x, x + 1s]"))
        assertEquals("{4}", first("p + 2s for \"B\" on (x, x + 1s]", listOf(Claim("B", IntervalSet.of(Interval.make(Pos.of(1), Pos.of(4), true, false)!!)))))
    }

    /** What a false "if C" took back had kept another rule from placing something: that one is read again. */
    @Test
    fun what_is_taken_back_keeps_nothing_out() {
        val res = run(
            "- end of \"A\" → if no \"C\" on [p, p + 10s] then \"B\" at p + 1s else nothing\n- end of \"A\" and no \"B\" on (p, p + 2s] → \"D\" at p + 3s\n" +
                "- end of \"A\" and no \"Z\" on (p, p + 5s) → \"C\" at p + 5s\n",
            listOf(TimedItem("A", Pos.of(0), Pos.of(0) + Pos.EPS, hundred)),
        )
        assertEquals(listOf("{}", "{5}", "{3}"), listOf("B", "C", "D").map { where(res, it) })
    }

    /** *"the placement of "sleep" has a higher priority than the constraints"* (2026-12-23): no generated script removes it. */
    @Test
    fun the_default_rules_keep_sleep() {
        assertEquals(setOf("sleep"), parseFormal(defaultText).kept)
    }

    /** The default constraints are accepted. */
    @Test
    fun the_default_rules_are_accepted() {
        assertEquals(null, refusal(parseFormal(defaultText)))
    }

    /** R37: `no "B"` is B 0% — a requirement of absence, reported even where nothing is there to take away. */
    @Test
    fun an_absence_a_rule_requires_is_reported() {
        val res = run("- \"A\" → no \"B\" on [l + 1s, l + 2s]\n", listOf(TimedItem("A", Pos.of(0), Pos.of(1), hundred)))
        assertEquals(listOf("B [1, 2]"), res.absent.map { "${it.kind} ${it.where}" })
        assertEquals(emptyList(), res.placed.map { it.kind })
    }
}
