package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import org.example.project.scheduler.domain.PeriodKinds

/** [PeriodKinds.normalize]'s fast path (a kind already normal is returned as is) answers what the full one does. */
class PeriodKindNormalizeTest {
    private fun reference(raw: String): String = raw.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }.joinToString(" ")

    @Test
    fun the_fast_path_answers_what_the_full_normalization_does() {
        val samples = listOf(
            "", " ", "sleep", "no screen", "1h before bed", "  deep   work ", "deep\twork", "deep\nwork", "a  b", " a", "a ",
            "deep work", " deep", "x y z", "x  y", "\tx", "20s break", "no computer unlocked",
        )
        for (s in samples) assertEquals(reference(s), PeriodKinds.normalize(s), "for \"$s\"")
    }
}
