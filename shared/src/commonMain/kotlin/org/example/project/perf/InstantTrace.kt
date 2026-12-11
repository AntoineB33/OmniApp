package org.example.project.perf

/**
 * **Marks along the instantaneous scheduler's path** (R86: its script *"under 0.1s"*), for `:shared:scriptsProbe`
 * (`GeneratedScriptsProbe`), which times an edit or a launch to the publication of the 10-s script step by step: the rule
 * change seen, the stage launched, the plan dispatcher entered, the fill and its repair, the publication. Null [sink]
 * (always, outside that probe): a mark is one volatile read. A sampling profiler was the first try and stalled the JVM
 * at every sample (`Thread.getAllStackTraces` is a safepoint), 2026-12-11.
 */
object InstantTrace {
    @kotlin.concurrent.Volatile
    var sink: ((String) -> Unit)? = null

    /** Marked right after the instantaneous scheduler's 10-s script is published (the reducer's compare-and-set). */
    const val TEN_SECONDS_PUBLISHED: String = "ten-second script published"

    /** The instantaneous scheduler asked for the line's ten seconds at a launch (R86 times its publication from here). */
    const val INSTANT_STARTED: String = "instantaneous scheduler started"

    fun mark(what: String) {
        sink?.invoke(what)
    }
}
