package org.example.project.scheduler.ruleline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The port of `C:\code\line_manager\scripts\timed.py` against the reference: `resources/ruleline/timed-rules-golden.json`
 * holds `docs/scheduler/default_scheduler_rules.md` as the reference read it (alone and with given tasks and tree
 * rules), formal and engine rule texts (and the errors it raised), the placement restrictions it refused, and random
 * lines evaluated under those rules and under a set of other rules. The port must give the same answers.
 *
 * Regenerate after a change to the reference or to the default rules: `python -I scripts/ruleline-golden.py --timed`
 * (or the whole script).
 *
 * The golden keeps the document as it was before 2026-12-12 ("no screen", the two devices' elements): it tests the
 * reader. That the file as it is now still read as the golden's is no longer checked, the user having rewritten the rules
 * ("exhausting the eyes", "user action"); `FormalRulesTest` reads the file itself.
 *
 * Nine cases were removed on 2026-12-23, their answers wrong by the user's rules: a break due behind the chip was asked for at
 * the chip in the middle of the rest it was waiting for ("t = max(i + d, now)", as long as it is not met), and one was kept
 * whose own condition ("if "15min break" at u then nothing") the whole line no longer met. `FormalDefaultRulesTest` holds both.
 *
 * Two more on 2026-12-25: `first x ≥ l(E, x)` looked from the first position E holds, where E leaves its left edge out; "l(E, x)
 * is the left edge", which can be that x (`FormalRulesTest.the_left_edge_is_that_position`). They were ε off.
 */
class TimedRulesGoldenTest {

    private val data: JsonObject by lazy {
        val text = javaClass.classLoader.getResource("ruleline/timed-rules-golden.json")!!.readText()
        Json.parseToJsonElement(text).jsonObject
    }

    private fun str(e: kotlinx.serialization.json.JsonElement) = e.jsonPrimitive.content

    private fun strs(e: kotlinx.serialization.json.JsonElement) = e.jsonArray.map { str(it) }

    private fun spec(rules: TimedRules): Map<String, Any> = mapOf(
        "rules" to rules.rules.map { it.toString() },
        "durations" to rules.durations.map { (k, v) -> listOf(k, v.first, v.second.toString()) },
        "restricted" to rules.restricted.map { (k, v) -> listOf(k, v) },
        "closure" to rules.closure.map { it.label },
        "scheduling" to rules.scheduling.map { it.label },
        "goals" to rules.goals,
        "start" to rules.start.map { (k, w, u) -> listOf(k, w, u.toString()) },
        "given" to rules.given.map { (n, k) -> listOf(n, k) },
    )

    private fun expectedSpec(o: JsonObject): Map<String, Any> = mapOf(
        "rules" to strs(o["rules"]!!),
        "durations" to o["durations"]!!.jsonArray.map { strs(it) },
        "restricted" to o["restricted"]!!.jsonArray.map { listOf(str(it.jsonArray[0]), strs(it.jsonArray[1])) },
        "closure" to strs(o["closure"]!!),
        "scheduling" to strs(o["scheduling"]!!),
        "goals" to str(o["goals"]!!),
        "start" to o["start"]!!.jsonArray.map { strs(it) },
        "given" to o["given"]!!.jsonArray.map { strs(it) },
    )

    private val default: TimedRules by lazy { parseFormal(str(data["document"]!!)) }

    private val withTasks: TimedRules by lazy { parseFormal(str(data["document"]!!), strs(data["tasks"]!!), strs(data["tree_rules"]!!)) }

    private val extra: TimedRules by lazy {
        val o = data["extra"]!!.jsonObject
        TimedRules(
            strs(o["texts"]!!).map { parseTimedRule(it) },
            o["durations"]!!.jsonArray.associate { str(it.jsonArray[0]) to (str(it.jsonArray[1]) to Rational.parse(str(it.jsonArray[2]))) },
            o["restricted"]!!.jsonArray.associate { str(it.jsonArray[0]) to strs(it.jsonArray[1]) },
        )
    }

    @Test
    fun theDefaultRulesAreReadAsTheReferenceReadsThem() {
        assertEquals(expectedSpec(data["default"]!!.jsonObject), spec(default))
        assertEquals(expectedSpec(data["with_tasks"]!!.jsonObject), spec(withTasks))
        assertEquals(expectedSpec(data["extra"]!!.jsonObject), spec(extra))
        assertEquals((1..16).map { "R$it" }, default.rules.map { it.label })
    }

    @Test
    fun ruleTexts() {
        for (c in data["formal_texts"]!!.jsonArray) {
            val text = str(c.jsonObject["text"]!!)
            val got = try {
                val (_, a, b) = splitFormalRule(text)
                parseFormalRule("R1", a, b, emptyMap()).toString()
            } catch (e: TimedError) {
                "error: " + e.message
            }
            assertEquals(str(c.jsonObject["result"]!!), got, text)
        }
        for (c in data["texts"]!!.jsonArray) {
            val text = str(c.jsonObject["text"]!!)
            val got = try {
                parseTimedRule(text).toString()
            } catch (e: TimedError) {
                "error: " + e.message
            }
            assertEquals(str(c.jsonObject["result"]!!), got, text)
        }
        for (c in data["restriction_errors"]!!.jsonArray) {
            val text = str(c.jsonObject["text"]!!)
            val got = try {
                TimedRules(default.rules + parseTimedRule(text), default.durations, default.restricted)
                "ok"
            } catch (e: TimedError) {
                "error: " + e.message
            }
            assertEquals(str(c.jsonObject["result"]!!), got, text)
        }
    }

    @Test
    fun linesEvaluated() {
        val cases = data["cases"]!!.jsonArray
        assertTrue(cases.size > 100)
        for ((n, c0) in cases.withIndex()) {
            val c = c0.jsonObject
            val rules = when (str(c["set"]!!)) {
                "default" -> default
                "tasks" -> withTasks
                else -> extra
            }
            val items = c["items"]!!.jsonArray.map {
                val a = strs(it)
                TimedItem(a[0], Pos.parse(a[1]), Pos.parse(a[2]), Rational.parse(a[3]))
            }
            val claims = c["claims"]!!.jsonArray.map {
                val a = it.jsonArray
                Claim(
                    str(a[0]), IntervalSet.of(Interval.of(Pos.parse(str(a[1])), Pos.parse(str(a[2])), true, false)),
                    if (a[3] is JsonNull) null else Rational.parse(str(a[3])),
                )
            }
            val got: Any = try {
                showResult(evaluateTimed(rules, lineOf(items), claims, Pos.parse(str(c["now"]!!)), Pos.parse(str(c["horizon"]!!))))
            } catch (e: TimedError) {
                "error: " + e.message
            }
            val exp = c["expected"]!!
            val expected: Any = if (exp is JsonPrimitive) exp.content else exp.jsonObject.mapValues { (_, v) -> strs(v) }
            assertEquals(expected, got, "case $n: $c")
        }
    }
}
