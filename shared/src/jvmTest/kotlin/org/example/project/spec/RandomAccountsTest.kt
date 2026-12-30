package org.example.project.spec

import java.time.ZoneOffset
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `docs/scheduler/` on accounts nobody wrote by hand ([RandomAccounts]): tasks on and off the screen, what the user placed, the rules they
 * wrote; each planned, drawn, and held against the default rules and theirs.
 *
 * `-Domniapp.accountSeeds=<count>` for more of each family, `-Domniapp.accountSeed=<seed>` for one alone, with what is drawn.
 */
class RandomAccountsTest {
    private val zone = TimeZone.getDefault()
    private val drawnZone = DrawnLine.zone

    /** Accounts that once had a break or a run where the text has none, each for a reason of its own. */
    private val once = listOf<Long>(
        69, 3001, 3059, 11001, 13056, 20073, 22014, 41244, 41450, 42050, 43012, 51158, 60462, 62678, 62723, 66079, 80599, 80871, 93138, 175122, 220845, 226882,
    )

    /** And those whose plan turned between two sets of breaks, or left to nobody what it had kept somebody out of for a break that has moved since. */
    private val turned = listOf<Long>(300009, 300089, 300212, 300307, 300344, 302190, 302249, 304192)

    /** And those where the task a rule asks for at each break had the break leave its place, or go back by a millisecond at each reading. */
    private val drivenOut = listOf<Long>(15, 43, 59, 101, 109, 156, 365, 380, 395, 414, 446)

    @BeforeTest
    fun utc() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        DrawnLine.zone = ZoneOffset.UTC
    }

    @AfterTest
    fun back() {
        TimeZone.setDefault(zone)
        DrawnLine.zone = drawnZone
    }

    private fun holds(family: RandomAccounts.Family, count: Int, known: List<Long> = emptyList(), atOnceOnly: Boolean = false) {
        val one = System.getProperty("omniapp.accountSeed")?.toLong()
        val seeds = if (one != null) listOf(one) else (1L..(System.getProperty("omniapp.accountSeeds")?.toLong() ?: count.toLong())) + known
        var judged = 0
        val wrong = seeds.mapNotNull { seed ->
            val v = RandomAccounts(family).verdict(seed, atOnceOnly, dump = one != null)
            if (v != null) judged++
            if (one != null) println("$family: ${v ?: "refused"}\n${v?.dump}")
            v?.takeIf { it.wrong.isNotEmpty() || it.unsettled }
        }
        assertEquals(emptyList(), wrong.map { it.toString() }, "$family")
        if (one == null) assertTrue(judged >= seeds.size / 4, "$family: only $judged of ${seeds.size} accounts were judged")
    }

    @Test
    fun without_rules_of_their_own() = holds(RandomAccounts.Family.NoRules, 60, once + turned)

    @Test
    fun with_rules_that_refuse_a_task() = holds(RandomAccounts.Family.Refusing, 10, once, atOnceOnly = true)

    @Test
    fun with_rules_that_ask_for_something_around_what_the_user_placed() = holds(RandomAccounts.Family.Asking, 40, listOf(400007, 400245, 400332, 400563), atOnceOnly = true)

    @Test
    fun with_a_rule_that_asks_for_a_task_because_of_a_break() = holds(RandomAccounts.Family.AskingOfABreak, 25, listOf<Long>(7, 9, 63, 103, 107, 119, 168, 400035, 400044, 400080, 400141, 400146, 400157, 400169) + drivenOut, atOnceOnly = true)
}
