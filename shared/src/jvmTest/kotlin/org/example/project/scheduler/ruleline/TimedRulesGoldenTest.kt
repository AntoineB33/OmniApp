package org.example.project.scheduler.ruleline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The port of `C:\code\line_manager\scripts\timed.py` (the constructs `docs/scheduler/default_scheduler_rules.md` is
 * written with) against the reference: `resources/ruleline/timed-rules-golden.json` holds the default rules as the
 * reference read them, rule texts (and the errors it raised), the placement restrictions it refused, and random lines
 * evaluated under the default rules and under a set of other rules. The port must give the same answers.
 *
 * Regenerate after a change to the reference or to the default rules: `python -I scripts/ruleline-golden.py --timed`
 * (or the whole script).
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
    )

    private fun expectedSpec(o: JsonObject): Map<String, Any> = mapOf(
        "rules" to strs(o["rules"]!!),
        "durations" to o["durations"]!!.jsonArray.map { strs(it) },
        "restricted" to o["restricted"]!!.jsonArray.map { listOf(str(it.jsonArray[0]), strs(it.jsonArray[1])) },
        "closure" to strs(o["closure"]!!),
        "scheduling" to strs(o["scheduling"]!!),
    )

    private val default: TimedRules by lazy { parseDocument(str(data["document"]!!)) }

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
        assertEquals(expectedSpec(data["extra"]!!.jsonObject), spec(extra))
        assertEquals((1..7).map { "R$it" }, default.rules.map { it.label })
    }

    @Test
    fun ruleTexts() {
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
            val rules = if (str(c["set"]!!) == "default") default else extra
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

    /**
     * The file as it is now (the golden holds the text it was made from): its R1–R7 still read, as the golden's do.
     * The rules after them may use constructs the language does not read yet.
     *
     * Since 2026-12-02 the user writes that file in prose (user: *"make sure the default scheduler rules say exactly
     * this"*), with no labelled (R1)–(R7) blocks: the formal reading then lives only in the golden, and there is
     * nothing in the file to compare.
     */
    @Test
    fun theDocumentAsItIsNowReads() {
        val f = listOf("../docs/scheduler/default_scheduler_rules.md", "docs/scheduler/default_scheduler_rules.md").map { File(it) }.firstOrNull { it.exists() }
            ?: return
        val first = (1..7).map { "R$it" }
        val all = ruleTexts(f.readText())
        if (all.isEmpty()) return
        val texts = all.filter { it.first in first }
        assertEquals(first, texts.map { it.first })
        val now = texts.map { parseTimedRule(it.second).toString() }
        assertEquals(default.rules.map { it.toString() }, now)
    }
}
