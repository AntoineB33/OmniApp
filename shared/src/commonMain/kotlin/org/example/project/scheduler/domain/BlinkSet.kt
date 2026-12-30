package org.example.project.scheduler.domain

/**
 * `docs/scheduler/default constraints and optimization goals.md` § *Eye breaks* (user 2026-12-30): **the 15 gentle
 * squeeze-blinks an eye break starts with**, where the last set was at least 5 h ago. What a set is and when one is
 * due; [org.example.project.scheduler.engine.SchedulerEngine] says it and plays its tones.
 *
 * No day is counted: a gap from the last set holds through a night awake, a late morning and a change of time zone, and
 * sets that were missed never pile up.
 */
object BlinkSet {
    /** A set is due this long after the last one began. */
    const val EVERY_MILLIS: Long = 5 * 60 * 60_000L

    const val BLINKS: Int = 15

    /** One blink: close 2 s, squeeze gently 2 s, open 2 s ([org.example.project.scheduler.platform.VoiceCue.BlinkCycle]). */
    const val CYCLE_MILLIS: Long = 6_000L

    /** The hands are off the device for this long before the first tone: the break is announced over a sentence being typed. */
    const val SETTLE_MILLIS: Long = 10_000L

    /** Still acting this long after the announcement: the user works through it, and the set waits for the next break. */
    const val GIVE_UP_MILLIS: Long = 2 * 60_000L

    const val PROMPT: String = "Start with 15 gentle squeeze-blinks"
    const val DONE: String = "Keep resting your eyes"

    /** Is a set due at [nowMillis], the last one having begun at [lastMillis]? One dated far ahead (a clock put back) holds nothing. */
    fun isDue(lastMillis: Long?, nowMillis: Long): Boolean =
        lastMillis == null || nowMillis - lastMillis >= EVERY_MILLIS || lastMillis - nowMillis >= EVERY_MILLIS
}
