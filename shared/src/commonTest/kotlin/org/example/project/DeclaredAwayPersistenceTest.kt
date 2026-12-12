package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.DeclaredAwaySpanRecord
import org.example.project.scheduler.persistence.DeclaredAwayStore
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * The stretches declared with the old "I'm away" button (until 2026-12-12; it is "Ping this time" now): no build writes one
 * any more, and those an older build kept are still drawn.
 */
class DeclaredAwayPersistenceTest {

    /** An in-memory [DeclaredAwayStore], keyed by start like the real table. */
    private class FakeAwayStore(seed: List<DeclaredAwaySpanRecord> = emptyList()) : DeclaredAwayStore {
        val rows = seed.associateBy { it.startMillis }.toMutableMap()

        override fun loadDeclaredAwaySpans(): List<DeclaredAwaySpanRecord> = rows.values.sortedBy { it.startMillis }

        override fun saveDeclaredAwaySpan(record: DeclaredAwaySpanRecord) {
            rows[record.startMillis] = record
        }

        override fun pruneDeclaredAwaySpans(floorMillis: Long) {
            rows.values.removeAll { it.endMillis <= floorMillis }
        }
    }

    private class MovableClock(var now: Long) : AppClock {
        override fun nowMillis(): Long = now
    }

    private fun engineOver(store: DeclaredAwayStore, clock: AppClock): SchedulerEngine =
        SchedulerEngine(
            vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default),
            clock = clock,
            scope = CoroutineScope(Dispatchers.Unconfined),
            screenActive = { true },
            speak = {},
            declaredAwayStore = store,
        )

    @Test
    fun what_an_older_build_declared_is_still_read() {
        val clock = MovableClock(400_000)
        val store = FakeAwayStore(listOf(DeclaredAwaySpanRecord(100_000, 130_000)))

        val engine = engineOver(store, clock)

        assertEquals(listOf(TaskTimeRange(100_000, 130_000)), engine.declaredAwaySpans.value)
    }

    /** Read over the last 24 hours. */
    @Test
    fun episodes_older_than_the_evidence_window_are_not_loaded() {
        val dayMillis = 24L * 60 * 60 * 1000
        val clock = MovableClock(10 * dayMillis)
        val store =
            FakeAwayStore(
                listOf(
                    DeclaredAwaySpanRecord(3 * dayMillis, 3 * dayMillis + 60_000), // long gone
                    DeclaredAwaySpanRecord(10 * dayMillis - 60_000, 10 * dayMillis - 30_000), // inside the window
                    DeclaredAwaySpanRecord(5 * dayMillis, 5 * dayMillis), // degenerate: never a span
                ),
            )

        val engine = engineOver(store, clock)

        assertEquals(listOf(TaskTimeRange(10 * dayMillis - 60_000, 10 * dayMillis - 30_000)), engine.declaredAwaySpans.value)
    }

}
