package org.example.project

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import java.io.File
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScriptOfPlan
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.DeclaredAwayStore
import org.example.project.scheduler.persistence.DeviceSleepGapStore
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.persistence.NetworkModeStore
import org.example.project.scheduler.persistence.SchedulerStore
import org.example.project.scheduler.persistence.SleepScanCheckpointStore
import org.example.project.scheduler.persistence.SyncMetaStore
import org.example.project.scheduler.persistence.createDefaultSchedulerStore
import org.example.project.scheduler.state.DevicePlanResources
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.planQ
import org.example.project.scheduler.sync.PeerMessage
import org.example.project.scheduler.sync.PeerPlacement
import org.example.project.scheduler.sync.RemoteSnapshotClient
import org.example.project.scheduler.sync.SchedulerSyncEngine
import org.example.project.scheduler.sync.SnapshotChangeSubscription
import org.example.project.scheduler.sync.SupabaseConfig
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.SystemAppClock

/**
 * **What the two schedulers publish on a real account** — `./gradlew :shared:scriptsProbe` (a measurement, not a gate).
 *
 * On a COPY of the release DB (the task copies it, as `startupCheck` does; offline, a transport that refuses every
 * request), with the device's automatic `q`, it records every generated script the engine publishes in two runs from
 * scratch: the launch, then an edit of the rules (tomorrow night's Sleep start moved 15 min). For each it writes, under
 * `omniapp.scriptsProbeOut` (the repo's `build/generated-scripts/<date-time>/`, kept until a `clean`):
 * - `<run>-1-instant.txt|json` — the instantaneous scheduler's script (`[now, now + 10 s]`), as soon as it is published;
 * - `<run>-2-final.txt|json` — the big scheduler's last script of the run;
 * - `<run>-publications.csv` — every publication between them: when, how many runs, how far ahead, its size;
 * - `<run>-verification/` — what a reviewer needs to check the two scripts against `docs/scheduler/` alone
 *   ([VerificationPackage]): the spec verbatim, the givens, the line before the chip, both scripts complete;
 * - `summary.txt` — `q`, wall time, CPU, heap, and the CPU spent idle for a minute after.
 * The JSON is what a script is on the wire to the other devices ([PeerPlacement]); the text is one line per run.
 *
 * Opt-in: does nothing unless `omniapp.scriptsProbeDir` names the directory holding the copy.
 *
 * The JVM runs as a foreground app ([ProbeForeground]; `-PprobeBackground` to leave Windows' power throttling on). The
 * stretch the copy was closed is read from this device's real lock history (`-PprobeLockStub`: all of it locked).
 * `-PprobeOnly=load` times the load of the account, cold then warm.
 * `-PprobeOnly=launch` stops after the launch's 10-s script and times the week a calendar draws right after
 * (`-PprobePrevious=inForce`: repairing the plan in force, as App.kt does; `-PprobeProfile` samples where it goes);
 * `-PprobeOnly=pieces` times the instant pieces alone; `-PprobeOnly=edit` the script's text and the user's edits of it. `-PprobeWarm=N`, `-PprobeWarmReal=N`, `-PprobeStepDefault`,
 * `-PprobeJvmArgs="…"`: the experiments behind `InstantWarmUp` and `bigSchedulerDispatcher` (2026-12-11).
 */
class GeneratedScriptsProbe {
    // The view model points the global device id at its sync engine's: put it back for the tests after this one.
    private val previousDeviceId = SchedulerReducer.deviceId

    @AfterTest
    fun restoreDeviceId() {
        SchedulerReducer.deviceId = previousDeviceId
    }


    /** `-PprobeOnly=load`: where a launch's load of the account goes, cold, piece by piece, then the same warm. */
    @Test
    fun launch_load_cost() {
        val dir = System.getProperty("omniapp.scriptsProbeDir")?.let(::File) ?: return
        if (System.getProperty("omniapp.scriptsProbeOnly") != "load") return
        println("as a foreground app (no power throttling): ${ProbeForeground.apply()}")
        val samples = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val main = Thread.currentThread()
        val sampling = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            while (sampling.get()) {
                val st = main.stackTrace
                val seen = HashSet<String>()
                st.take(60).forEach { e -> val k = e.className.substringAfterLast('.') + "." + e.methodName; if (seen.add(k)) samples.merge(k, 1, Int::plus) }
                Thread.sleep(2)
            }
        }.apply { isDaemon = true }
        repeat(2) { pass ->
            fun ms(t0: Long) = (System.nanoTime() - t0) / 1_000_000
            if (pass == 0) sampler.start()
            var t = System.nanoTime()
            val store = createDefaultSchedulerStore()!!
            println("[$pass] open store                 ${ms(t)} ms"); t = System.nanoTime()
            val raw = store.load()!!
            println("[$pass] store.load()               ${ms(t)} ms"); t = System.nanoTime()
            val decoded = org.example.project.scheduler.persistence.SchedulerStateCodec.decodeSnapshot(raw)!!
            println("[$pass] decodeSnapshot             ${ms(t)} ms"); t = System.nanoTime()
            TaskSchedulerViewModel.prepareLoadedState(decoded)
            println("[$pass] prepareLoadedState         ${ms(t)} ms"); t = System.nanoTime()
            val vm = TaskSchedulerViewModel(store = store)
            println("[$pass] whole view model (again)   ${ms(t)} ms  (${vm.state.value.tasks.size} tasks)")
            if (pass == 0) {
                sampling.set(false)
                val total = samples["GeneratedScriptsProbe.launch_load_cost"] ?: 1
                samples.entries.sortedByDescending { it.value }.take(70).forEach { println("  %5.1f%%  %s".format(100.0 * it.value / total, it.key)) }
            }
        }
    }
    /**
     * `-PprobeOnly=edit`: the generated script as the user reads and edits it ([org.example.project.scheduler.domain.ScriptInWords]) —
     * what its text costs, and what "Apply" does on the thread it is pressed on: under 0.2 s is what an instantaneous script may take.
     */
    @Test
    fun an_edit_of_the_script_cost() {
        System.getProperty("omniapp.scriptsProbeDir")?.let(::File) ?: return
        if (System.getProperty("omniapp.scriptsProbeOnly") != "edit") return
        println("as a foreground app (no power throttling): ${ProbeForeground.apply()}")
        val loaded = org.example.project.scheduler.persistence.SchedulerStateCodec.decodeSnapshot(createDefaultSchedulerStore()!!.load()!!)!!
        val now = SystemAppClock.nowMillis()
        val clock = SchedulerReducer.clock
        val horizon = SchedulerReducer.scheduleHorizonEndMillis
        val breaks = SchedulerReducer.frozenScreenBreaks
        SchedulerReducer.clock = object : org.example.project.time.AppClock { override fun nowMillis(): Long = now }
        SchedulerReducer.scheduleHorizonEndMillis = { it + 28 * 3_600_000L }
        SchedulerReducer.frozenScreenBreaks = { anchoredRecord(now) }
        try {
            fun <T> timed(label: String, block: () -> T): T {
                val t0 = System.nanoTime()
                return block().also { println("%-52s %6d ms".format(label, (System.nanoTime() - t0) / 1_000_000)) }
            }
            val s = SchedulerReducer.reduce(loaded, org.example.project.scheduler.state.SchedulerIntent.RefreshSchedule(now))
            println("${s.tasks.size} tasks; the script places ${ScriptOfPlan.placements(s.panels, now).size} stretches up to ${(s.script.untilMillis - now) / 3_600_000.0} h")
            for (round in 0 until 6) {
                val text = timed("[$round] the script's text") { org.example.project.scheduler.domain.ScriptInWords.textOf(s, now) }
                val lines = text.lines()
                if (round == 0) println("${text.length} characters, ${lines.size} lines")
                val puts = lines.filter { Regex("""^  put "(?!20s break|5min break|15min break|1h before bed)""").containsMatchIn(it) }
                val without = puts[puts.size / 2 + round]
                val taken = timed("[$round] Apply: a task taken off") {
                    SchedulerReducer.reduce(s, org.example.project.scheduler.state.SchedulerIntent.EditScript(text, text.replace(without, ""), now))
                }
                val other = puts.first { it.substringBefore(" on ") != puts[round].substringBefore(" on ") }.substringBefore(" on ")
                val moved = timed("[$round] Apply: another task in its place") {
                    SchedulerReducer.reduce(s, org.example.project.scheduler.state.SchedulerIntent.EditScript(text, text.replace(puts[round], other + " on " + puts[round].substringAfter(" on ")), now))
                }
                println("    ${taken.editRefusal ?: "taken"}; ${moved.editRefusal ?: "taken"}")
            }
        } finally {
            SchedulerReducer.clock = clock
            SchedulerReducer.scheduleHorizonEndMillis = horizon
            SchedulerReducer.frozenScreenBreaks = breaks
        }
    }

    /** What the instantaneous scheduler's pieces cost on the real account, each alone, warm and cold. */
    @Test
    fun instant_pieces_cost() {
        val dir = System.getProperty("omniapp.scriptsProbeDir")?.let(::File) ?: return
        if (System.getProperty("omniapp.scriptsProbeBackground") == null) println("as a foreground app (no power throttling): ${ProbeForeground.apply()}")
        if (System.getProperty("omniapp.scriptsProbeOnly") != "pieces") return
        val store = createDefaultSchedulerStore()!!
        val state0 = org.example.project.scheduler.persistence.SchedulerStateCodec.decodeSnapshot(store.load()!!)!!
        println("loaded: ${state0.tasks.size} tasks, ${state0.panels.size} panels")
        val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
        org.example.project.perf.Perf.enabled = true
        fun ms(t0: Long) = (System.nanoTime() - t0) / 1_000_000
        val now = SystemAppClock.nowMillis()
        fun top() = org.example.project.perf.Perf.snapshot().sections.sortedByDescending { it.totalNanos }.take(8).joinToString("; ") { it.name + " " + it.totalNanos / 1_000_000 + "ms x" + it.calls }
        fun <T> timed(label: String, block: () -> T): T {
            org.example.project.perf.Perf.reset()
            val t0 = System.nanoTime()
            val r = block()
            println("%-58s %6d ms   %s".format(label, ms(t0), top()))
            return r
        }
        fun instant(st: org.example.project.scheduler.state.SchedulerState, at: Long) =
            SchedulerReducer.reduce(st, org.example.project.scheduler.state.SchedulerIntent.RefreshSchedule(at, at + 10_000L, 0L, emptyList(), 0L, instant = true, keepPrevious = true, bank = false))
        val weekStart = SchedulerDomain.currentWeekEndMillis(now, tz) - 7 * 86_400_000L
        val weekEnd = weekStart + 7 * 86_400_000L
        // The edit: tomorrow night's Sleep start + 15 min, as the calendar dispatches it.
        val owners = org.example.project.scheduler.domain.SearchDomain.resolve(state0, listOf("RestrictivePeriod/${org.example.project.scheduler.domain.PeriodKinds.SLEEP}"))
        val night = org.example.project.scheduler.domain.SearchDomain.blocksOfAdded(state0, owners, tz, now, now + 30 * 86_400_000L)
            .filter { it.derivedKind == org.example.project.scheduler.domain.PeriodKinds.SLEEP }[1]
        val edited = SchedulerReducer.reduce(state0, org.example.project.scheduler.domain.SearchDomain.blockEditIntent(state0, night, night.startMillis + 15 * 60_000L, night.endMillis, now, tz)!!)
        run {
            val editIntent = org.example.project.scheduler.domain.SearchDomain.blockEditIntent(state0, night, night.startMillis + 15 * 60_000L, night.endMillis, now, tz)!!
            println("the edit's intent: ${editIntent::class.simpleName}")
            repeat(8) { k -> timed("[$k] the edit's own reduce") { SchedulerReducer.reduce(state0, editIntent) } }
        }
        val previous = SchedulerDomain.planInForce(state0, now)
        println("plan in force: ${previous.size} runs to ${previous.lastOrNull()?.endMillis?.let { (it - now) / 3_600_000.0 }} h")
        for (round in 0 until 4) {
            val at = now + round
            val afterInstant = timed("[$round] instant 10 s stage after the edit") { instant(edited, at) }
            val front = SchedulerDomain.firstFreeMoment(afterInstant.panels, at)
            timed("[$round] this week drawn past the front, repaired") {
                SchedulerDomain.instantDisplayPlan(afterInstant, at, front, weekStart, weekEnd, tz, previous = previous)
            }
            timed("[$round] this week drawn past the front, planned (old)") {
                SchedulerDomain.instantDisplayPlan(afterInstant, at, front, weekStart, weekEnd, tz)
            }
            timed("[$round] a week 3 weeks out, nothing to repair") {
                SchedulerDomain.instantDisplayPlan(afterInstant, at, front, weekStart + 21 * 86_400_000L, weekEnd + 21 * 86_400_000L, tz)
            }
        }
        org.example.project.perf.Perf.enabled = false
        // Where a warm instant refresh and a week's display spend their time: sampled stacks, inclusive counts.
        fun profile(label: String, times: Int, block: () -> Unit) {
            val me = Thread.currentThread()
            val incl = HashMap<String, Int>()
            val self = HashMap<String, Int>()
            var samples = 0
            val on = java.util.concurrent.atomic.AtomicBoolean(true)
            val sampler = Thread {
                while (on.get()) {
                    val st = me.stackTrace
                    if (st.isNotEmpty()) {
                        samples++
                        st.map { it.className.substringAfterLast('.') + "." + it.methodName }.distinct().forEach { incl[it] = (incl[it] ?: 0) + 1 }
                        val top = st.first { it.className.startsWith("org.example") || it === st.last() }
                        val k = top.className.substringAfterLast('.') + "." + top.methodName + ":" + top.lineNumber
                        self[k] = (self[k] ?: 0) + 1
                    }
                    Thread.sleep(1)
                }
            }
            sampler.start()
            val t0 = System.nanoTime()
            repeat(times) { block() }
            val each = ms(t0) / times
            on.set(false)
            sampler.join()
            println("PROFILE $label: $each ms each, $samples samples")
            incl.entries.filter { !it.key.startsWith("Thread.") }.sortedByDescending { it.value }.take(60)
                .forEach { println("  incl %5.1f%%  %s".format(100.0 * it.value / samples, it.key)) }
            self.entries.sortedByDescending { it.value }.take(25).forEach { println("  self %5.1f%%  %s".format(100.0 * it.value / samples, it.key)) }
        }
        val edited2 = edited
        profile("instant 10 s stage after the edit", 20) { instant(edited2, now) }
        val after2 = instant(edited2, now)
        val front2 = SchedulerDomain.firstFreeMoment(after2.panels, now)
        profile("this week repaired", 10) { SchedulerDomain.instantDisplayPlan(after2, now, front2, weekStart, weekEnd, tz, previous = previous) }
        profile("a week 3 weeks out", 10) { SchedulerDomain.instantDisplayPlan(after2, now, front2, weekStart + 21 * 86_400_000L, weekEnd + 21 * 86_400_000L, tz) }
    }

    @Test
    fun generated_scripts_of_a_real_account() {
        val dir = System.getProperty("omniapp.scriptsProbeDir")?.let(::File) ?: return
        if (System.getProperty("omniapp.scriptsProbeBackground") == null) println("as a foreground app (no power throttling): ${ProbeForeground.apply()}")
        if (System.getProperty("omniapp.scriptsProbeOnly") == "pieces") return
        check(File(dir, "scheduler-state.db").isFile) { "no database copy in $dir" }
        val out = File(System.getProperty("omniapp.scriptsProbeOut") ?: File(dir, "out").path).apply { mkdirs() }
        val uiExecutor = Executors.newSingleThreadExecutor { Thread(it, "scripts-probe-ui") }
        val scope = CoroutineScope(SupervisorJob() + uiExecutor.asCoroutineDispatcher())
        val log = StringBuilder()
        fun say(s: String) { println(s); log.appendLine(s) }
        val zone = java.time.ZoneId.systemDefault()
        val fmt = java.time.format.DateTimeFormatter.ofPattern("EEE yyyy-MM-dd HH:mm:ss")
        fun t(ms: Long) = fmt.format(java.time.Instant.ofEpochMilli(ms).atZone(zone))
        val wire = ListSerializer(PeerPlacement.serializer())
        val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        try {
            val store = uiExecutor.submit<SchedulerStore> { createDefaultSchedulerStore()!! }.get()
            val sync = SchedulerSyncEngine(
                RemoteSnapshotClient(SupabaseConfig("https://scripts-probe.invalid", "anon"), HttpClient(MockEngine { error("the probe sends nothing") })),
                store as SyncMetaStore, activeSessionStore = store as? ActiveSessionStore, networkModeStore = store as? NetworkModeStore, startOffline = true,
            )
            val vm = uiExecutor.submit<TaskSchedulerViewModel> {
                TaskSchedulerViewModel(
                    store = store, syncEngine = sync, startupLogin = { null },
                    snapshotSubscription = object : SnapshotChangeSubscription {
                        override fun start() = Unit
                        override fun setAccount(userId: String?) = Unit
                    },
                )
            }.get()
            say("account: ${vm.state.value.tasks.size} tasks, ${vm.state.value.panels.size} panels; ${Runtime.getRuntime().availableProcessors()} processors")
            val engine = SchedulerEngine(
                vm = vm, clock = SystemAppClock, scope = scope,
                planDispatcher = Dispatchers.Default,
                stepDispatcher = if (System.getProperty("omniapp.scriptsProbeStepDefault") != null) Dispatchers.Default else org.example.project.scheduler.platform.bigSchedulerDispatcher,
                planSearch = true, planReachByWork = true, autoPlanResources = true,
                speak = {}, postNotification = { _, _, _ -> }, clearNotifications = {},
                // As `startupCheck`: the stretch the copy was closed for is read as the device locked (a night), not as
                // a screen in use for all of it — which held a 15min break owed at the line for good.
                lockedIntervalsQuery =
                    // This device's real lock history, as the app reads it (`-PprobeLockStub`: the whole stretch locked, as
                    // `startupCheck` reads it — which hid a 7.5 s walk through a day with five unlocked stretches, 2026-12-11).
                    if (System.getProperty("omniapp.scriptsProbeLockStub") == null) { since, until -> org.example.project.scheduler.platform.deviceLockedIntervals(since, until) }
                    else { since, until -> listOf(org.example.project.scheduler.platform.DeviceSleepGap(since, until)) },
                sleepGapStore = store as? DeviceSleepGapStore, sleepScanCheckpoint = store as? SleepScanCheckpointStore,
                declaredAwayStore = store as? DeclaredAwayStore, frozenBreakStore = store as? FrozenScreenBreakStore,
                activeSessionStore = store as? ActiveSessionStore, pauseCue = vm.pauseCue, schedulerPeers = vm.schedulerPeers,
            )
            fun field(name: String): Any? = SchedulerEngine::class.java.getDeclaredField(name).apply { isAccessible = true }.get(engine)
            fun plan(now: Long) =
                vm.state.value.panels.filter { SchedulerDomain.isPlanRun(it) && it.endEpochMillis > now }.sortedBy { it.startEpochMillis }
            fun onWire(p: List<org.example.project.scheduler.model.TaskPanel>) =
                Json.encodeToString(wire, p.map { PeerMessage.placementOf(it.taskId!!, it.startEpochMillis, it.endEpochMillis, it.alternativeTaskId, it.alternativeSpans) })
            fun dump(name: String, now: Long, header: String, panels: List<org.example.project.scheduler.model.TaskPanel> = vm.state.value.panels, periodsUntil: Long? = null) {
                val p = panels.filter { SchedulerDomain.isPlanRun(it) && it.endEpochMillis > now }.sortedBy { it.startEpochMillis }
                File(out, "$name.json").writeText(onWire(p))
                // With [periodsUntil], the
                // breaks and periods over [now, periodsUntil] too: why a stretch holds no run.
                val periods =
                    if (periodsUntil == null) emptyList()
                    else panels.filter { (it.screenBreak || it.isRestrictivePeriod) && it.endEpochMillis > now && it.startEpochMillis < periodsUntil }
                File(out, "$name.txt").writeText(
                    header + "\n" + (p + periods).sortedBy { it.startEpochMillis }.joinToString("\n") {
                        "${t(it.startEpochMillis)} -> ${t(it.endEpochMillis)}  %6.1f min  %s".format(
                            (it.endEpochMillis - it.startEpochMillis) / 60_000.0,
                            if (it.screenBreak || it.isRestrictivePeriod) "(period) " + it.restrictiveKind.ifEmpty { it.title } else it.title,
                        )
                    },
                )
            }

            data class Pub(val atMs: Long, val runs: Int, val reachHours: Double, val bytes: Int)

            /** Triggers a run from scratch and records what is published until the engine says the run ended. */
            fun run(label: String, name: String, timeoutMs: Long, stopAfterInstant: Boolean = false, trigger: () -> Unit) {
                val before = field("lastRunEndedAtMillis") as Long?
                val pubs = ArrayList<Pub>()
                var lastPanels: Any? = null
                var lastSig: List<Triple<Any?, Long, Long>>? = null
                var peakHeap = 0L
                val cpu0 = os.processCpuTime
                val wall0 = System.currentTimeMillis()
                val t0 = System.nanoTime()
                // The instantaneous scheduler's script: the panels as the reducer published them, read at the publication
                // itself ([org.example.project.perf.InstantTrace.TEN_SECONDS_PUBLISHED]). Polling the state for "a plan of
                // ten seconds" raced it, and took the walk through the closed stretch dropping the old plan for it.
                val runTrace = java.util.concurrent.ConcurrentLinkedQueue<String>()
                val instantAt = java.util.concurrent.atomic.AtomicLong(-1L)
                val startedAt = java.util.concurrent.atomic.AtomicLong(-1L)
                var instantPanels: List<org.example.project.scheduler.model.TaskPanel> = emptyList()
                var instantNow = 0L
                var instantState: org.example.project.scheduler.state.SchedulerState? = null
                org.example.project.perf.InstantTrace.sink = { what ->
                    val at = (System.nanoTime() - t0) / 1e6
                    if (instantAt.get() < 0L) runTrace += "%s %.1f".format(what, at)
                    if (what == org.example.project.perf.InstantTrace.INSTANT_STARTED && startedAt.get() < 0L) startedAt.set((System.nanoTime() - t0) / 1_000L)
                    if (what == org.example.project.perf.InstantTrace.TEN_SECONDS_PUBLISHED && instantAt.get() < 0L) {
                        instantNow = SystemAppClock.nowMillis()
                        instantPanels = vm.state.value.panels
                        instantState = vm.state.value
                        instantAt.set((System.nanoTime() - t0) / 1_000L)
                    }
                }
                trigger()
                while (true) {
                    val now = System.currentTimeMillis()
                    val panels = vm.state.value.panels
                    if (panels !== lastPanels) {
                        lastPanels = panels
                        val p = plan(now)
                        val sig = p.map { Triple(it.taskId, it.startEpochMillis, it.endEpochMillis) }
                        if (sig != lastSig) {
                            lastSig = sig
                            pubs += Pub(now - wall0, p.size, ((p.lastOrNull()?.endEpochMillis ?: now) - now) / 3_600_000.0, onWire(p).length)
                        }
                    }
                    val rt = Runtime.getRuntime()
                    peakHeap = maxOf(peakHeap, rt.totalMemory() - rt.freeMemory())
                    if (stopAfterInstant && instantAt.get() >= 0L) break
                    val ended = field("lastRunEndedAtMillis") as Long?
                    if (ended != null && ended >= wall0 && ended != before) break
                    if (now - wall0 > timeoutMs) { say("$label: no last script within ${timeoutMs / 1000} s"); break }
                    Thread.sleep(10)
                }
                org.example.project.perf.InstantTrace.sink = null
                val instantMs = instantAt.get().takeIf { it >= 0L }?.let { it / 1000.0 }
                if (instantMs != null) {
                    instantState?.let { File(out, "$name-1-instant.script").writeText(ScriptOfPlan.textOf(it, instantNow)) }
                    dump("$name-1-instant", instantNow, "$label: the instantaneous scheduler's script, published %.1f ms after the trigger (the next 10 s)".format(instantMs), instantPanels, periodsUntil = instantNow + SchedulerDomain.FIRST_DEFINITIVE_MILLIS)
                }
                say("  $label trace (ms after the trigger, to the 10-s script): " + runTrace.toList().takeLast(16).joinToString(" | "))
                say("  $label: the 10-s script published ${instantMs?.let { "%.1f ms".format(it) } ?: "never"} after the trigger")
                if (instantMs != null && startedAt.get() >= 0L) say("  $label: the 10-s script published %.1f ms after the instantaneous scheduler started (R86)".format(instantMs - startedAt.get() / 1000.0))
                if (stopAfterInstant) return
                val now = System.currentTimeMillis()
                val final = pubs.lastOrNull()
                val finalScript = ScriptOfPlan.textOf(vm.state.value, now)
                File(out, "$name-2-final.script").writeText(finalScript)
                dump("$name-2-final", now, "$label: the big scheduler's last script, published ${final?.atMs} ms after the trigger")
                // The package a reviewer checks the two scripts with, against docs/scheduler/ alone ([VerificationPackage]).
                runCatching {
                    val finalState = vm.state.value
                    val reachAt = finalState.panels.filter { SchedulerDomain.isPlanRun(it) }.maxOfOrNull { it.endEpochMillis } ?: now
                    val chip = if (instantNow > 0L) instantNow else wall0
                    val locked = runCatching { org.example.project.scheduler.platform.deviceLockedIntervals(chip - 48 * 3_600_000L, chip)?.map { it.startMillis to it.endMillis } }.getOrNull()
                    VerificationPackage.write(
                        out = File(out, "$name-verification"),
                        label = label,
                        trigger = if (name == "edit") "The run follows a user edit made at the chip: tomorrow night's sleep starts 15 min later (a user edit of the sleep formula's output)." else "The run follows the app's launch; the app had been closed since ${t(field("lastRunEndedAtMillis") as Long? ?: chip)} or earlier.",
                        docsDir = System.getProperty("omniapp.scriptsProbeDocs")?.let(::File),
                        state = finalState,
                        nowMillis = chip,
                        instant = if (instantNow > 0L) VerificationPackage.Script("$label: the instantaneous scheduler's script, published %.1f ms after the trigger".format(instantMs ?: -1.0), instantNow, instantNow + SchedulerDomain.FIRST_DEFINITIVE_MILLIS, instantPanels) else null,
                        final = VerificationPackage.Script("$label: the big scheduler's last script, published ${final?.atMs} ms after the trigger", now, reachAt, finalState.panels),
                        lockedIntervals = locked,
                    )
                    instantState?.let { File(out, "$name-verification/30-instant.script").writeText(ScriptOfPlan.textOf(it, instantNow)) }
                    File(out, "$name-verification/40-final.script").writeText(finalScript)
                    say("  $label: the rules a script can be judged on by itself, checked row by row:")
                    VerificationPackage.selfCheck(finalState, finalState.panels, now, reachAt).forEach { say("    final: $it") }
                    if (instantNow > 0L) VerificationPackage.selfCheck(finalState, instantPanels, instantNow, instantNow + SchedulerDomain.FIRST_DEFINITIVE_MILLIS).forEach { say("    instant: $it") }
                }.onFailure { say("  $label: no verification package: $it") }
                val cpu = (os.processCpuTime - cpu0) / 1_000_000
                say("== $label (q ${vm.state.value.planQ()}, automatic ${DevicePlanResources.auto}) ==")
                say("  instant script: +${instantMs?.let { "%.1f".format(it) }} ms; last script: +${final?.atMs} ms, ${final?.runs} runs, ${"%.1f".format(final?.reachHours ?: 0.0)} h ahead, ${final?.bytes} bytes as JSON")
                say("  ${pubs.size} publications; the run's work ${field("lastRunWorkMillis")} ms; process CPU $cpu ms over ${now - wall0} ms (${"%.2f".format(cpu.toDouble() / (now - wall0))} of ${Runtime.getRuntime().availableProcessors()} processors); peak heap ${peakHeap / 1_000_000} MB")
                val behind = pubs.count { it.runs > 0 && it.reachHours < it.atMs / 10_000.0 * (10.0 / 60) - 10.0 / 60 }
                say("  publications behind the pace (10 min of plan per 10 s): $behind")
                File(out, "$name-publications.csv").writeText(
                    "ms_after_trigger,runs,hours_ahead,json_bytes\n" + pubs.joinToString("\n") { "${it.atMs},${it.runs},${"%.3f".format(it.reachHours)},${it.bytes}" },
                )
            }

            val launchOnly = System.getProperty("omniapp.scriptsProbeOnly") == "launch"
            // What the calendar showed before the launch: the stored plan, the runs a window past the front repairs.
            val launchPlanInForce = SchedulerDomain.planInForce(vm.state.value, SystemAppClock.nowMillis())
            System.getProperty("omniapp.scriptsProbeWarm")?.let { say("  warm-up (InstantWarmUp, before the launch): ${org.example.project.scheduler.domain.InstantWarmUp.run(it.toInt())} ms") }
            if (System.getProperty("omniapp.scriptsProbeWarmReal") != null) {
                val tzw = kotlinx.datetime.TimeZone.currentSystemDefault()
                val sw = vm.state.value
                Thread {
                    val t0 = System.nanoTime()
                    repeat(System.getProperty("omniapp.scriptsProbeWarmReal")!!.toInt()) {
                        val nw = SystemAppClock.nowMillis()
                        val we = SchedulerDomain.currentWeekEndMillis(nw, tzw)
                        SchedulerDomain.instantDisplayPlan(sw, nw, nw + 10_000L, we - 7 * 86_400_000L, we, tzw, previous = launchPlanInForce)
                    }
                    println("real-account warm-up beside the launch: ${(System.nanoTime() - t0) / 1_000_000} ms")
                }.apply { isDaemon = true; start() }
            }
            say("  background warm-up at the launch: ${org.example.project.scheduler.domain.InstantWarmUp.lastRunMillis} ms (-1: still running)")
            // `-PprobeProfile` with `launch`: every thread's stack, every millisecond, until the 10-s script is published.
            val launchSamples = java.util.concurrent.ConcurrentHashMap<String, Int>()
            val launchSelf = java.util.concurrent.ConcurrentHashMap<String, Int>()
            val launchSampling = java.util.concurrent.atomic.AtomicBoolean(launchOnly && System.getProperty("omniapp.scriptsProbeProfile") != null)
            val launchSampleCount = java.util.concurrent.atomic.AtomicInteger()
            if (launchSampling.get()) Thread {
                while (launchSampling.get()) {
                    for ((th, st) in Thread.getAllStackTraces()) {
                        if (th === Thread.currentThread() || st.none { it.className.contains("org.example.project.scheduler") }) continue
                        if (th.state != Thread.State.RUNNABLE) continue
                        launchSampleCount.incrementAndGet()
                        val seen = HashSet<String>()
                        st.take(80).forEach { e -> val k = e.className.substringAfterLast('.') + "." + e.methodName; if (seen.add(k)) launchSamples.merge(k, 1, Int::plus) }
                        st.firstOrNull { it.className.startsWith("org.example") }?.let { e -> launchSelf.merge(e.className.substringAfterLast('.') + "." + e.methodName + ":" + e.lineNumber, 1, Int::plus) }
                    }
                    Thread.sleep(1)
                }
            }.apply { isDaemon = true; start() }
            if (launchOnly) { org.example.project.perf.Perf.reset(); org.example.project.perf.Perf.enabled = true }
            say("  launch trigger at JVM uptime ${java.lang.management.ManagementFactory.getRuntimeMXBean().uptime} ms")
            run("launch", "launch", 15 * 60_000L, stopAfterInstant = launchOnly) { uiExecutor.submit { engine.start() }.get() }
            if (launchOnly) {
                org.example.project.perf.Perf.enabled = false
                launchSampling.set(false)
                val nS = launchSampleCount.get().coerceAtLeast(1)
                launchSamples.entries.sortedByDescending { it.value }.filter { !it.key.startsWith("Thread.") }.take(70).forEach { say("    incl %5.1f%%  %s".format(100.0 * it.value / nS, it.key)) }
                launchSelf.entries.sortedByDescending { it.value }.take(25).forEach { say("    self %5.1f%%  %s".format(100.0 * it.value / nS, it.key)) }
                org.example.project.perf.Perf.snapshot().sections.sortedByDescending { it.totalNanos }.take(30).forEach { say("    perf %-60s %7.1f ms x%d".format(it.name, it.totalNanos / 1e6, it.calls)) }
            }
            // The walk through the stretch the copy was closed, behind the display (`SchedulerEngine.catchUpBehindTheDisplay`):
            // how long the window showed the held line, and how long the main thread was held meanwhile.
            val heldFrom = System.nanoTime()
            val uiStalls = java.util.concurrent.atomic.AtomicLong(0L)
            val stallProbe = Thread {
                while (vm.held.value != null) {
                    val t = System.nanoTime()
                    uiExecutor.submit {}.get()
                    uiStalls.accumulateAndGet((System.nanoTime() - t) / 1_000_000, ::maxOf)
                    Thread.sleep(5)
                }
            }.apply { isDaemon = true; start() }
            while (vm.held.value != null && System.nanoTime() - heldFrom < 120_000_000_000L) Thread.sleep(5)
            stallProbe.join(1_000)
            say("  launch: the window held while the closed stretch was walked, %.0f ms more after the 10-s script; the main thread's longest wait meanwhile %d ms".format((System.nanoTime() - heldFrom) / 1e6, uiStalls.get()))
            if (launchOnly) {
                // R86's other half of $i_r$: the calendar's window, this week, as App.kt asks for it past the front. What it
                // repairs: nothing by default — a window's drawn runs are not kept across a launch, so App.kt's first draw
                // has none (`-PprobePrevious=inForce` gives it the plan in force at launch). First call after the launch,
                // then warm; `-PprobeProfile=1` samples where the FIRST call spends its time.
                val tzl = kotlinx.datetime.TimeZone.currentSystemDefault()
                val previousGiven = if (System.getProperty("omniapp.scriptsProbePrevious") == "inForce") launchPlanInForce else emptyList()
                val profiling = System.getProperty("omniapp.scriptsProbeProfile") != null
                fun <T> sampled(label: String, on: Boolean, block: () -> T): T {
                    if (!on) return block()
                    val me = Thread.currentThread()
                    val incl = HashMap<String, Int>()
                    val self = HashMap<String, Int>()
                    var samples = 0
                    val running = java.util.concurrent.atomic.AtomicBoolean(true)
                    val sampler = Thread {
                        while (running.get()) {
                            val st = me.stackTrace
                            if (st.isNotEmpty()) {
                                samples++
                                st.filter { it.className.startsWith("org.example") }.map { it.className.substringAfterLast('.') + "." + it.methodName }.distinct()
                                    .forEach { incl[it] = (incl[it] ?: 0) + 1 }
                                val top = st.first()
                                val k = top.className.substringAfterLast('.') + "." + top.methodName
                                self[k] = (self[k] ?: 0) + 1
                            }
                            Thread.sleep(1)
                        }
                    }.apply { start() }
                    val r = block()
                    running.set(false)
                    sampler.join()
                    say("  PROFILE $label ($samples samples, inclusive):")
                    incl.entries.sortedByDescending { it.value }.take(60).forEach { say("    %5.1f%%  %s".format(100.0 * it.value / samples, it.key)) }
                    say("  PROFILE $label (self):")
                    self.entries.sortedByDescending { it.value }.take(25).forEach { say("    %5.1f%%  %s".format(100.0 * it.value / samples, it.key)) }
                    return r
                }
                org.example.project.perf.Perf.enabled = false // (the big scheduler's own fills would be counted in it)
                repeat(5) { k ->
                    val st = vm.state.value
                    val now = SystemAppClock.nowMillis()
                    val weekEnd = SchedulerDomain.currentWeekEndMillis(now, tzl)
                    val front = SchedulerDomain.firstFreeMoment(st.panels, now)
                    if (k == 0) {
                        say("  week ${t(weekEnd - 7 * 86_400_000L)} -> ${t(weekEnd)}; front ${t(front)}; attached to ${t(SchedulerDomain.instantAttachedEndMillis(st, front, tzl))}; previous ${previousGiven.size} runs")
                    }
                    val t1 = System.nanoTime()
                    val drawn = sampled("this week, call ${k + 1}, the big scheduler running", profiling && k < 2) {
                        SchedulerDomain.instantDisplayPlan(st, now, front, weekEnd - 7 * 86_400_000L, weekEnd, tzl, previous = previousGiven)
                    }
                    say("  this week drawn past the front (call ${k + 1}): %.1f ms, %d plan runs   %s".format((System.nanoTime() - t1) / 1e6, drawn.count { SchedulerDomain.isPlanRun(it) }, ""))
                }
                // The same windows with the big scheduler stopped: what the drawing costs alone, and where (Perf sections).
                val st0 = vm.state.value
                val now0 = SystemAppClock.nowMillis()
                val front0 = SchedulerDomain.firstFreeMoment(st0.panels, now0)
                scope.cancel()
                Thread.sleep(2_000)
                org.example.project.perf.Perf.enabled = true
                fun top() = org.example.project.perf.Perf.snapshot().sections.sortedByDescending { it.totalNanos }.take(10)
                    .joinToString("; ") { it.name + " " + it.totalNanos / 1_000_000 + "ms x" + it.calls }
                for ((label, from, until) in listOf(
                    Triple("this week", SchedulerDomain.currentWeekEndMillis(now0, tzl) - 7 * 86_400_000L, SchedulerDomain.currentWeekEndMillis(now0, tzl)),
                    Triple("the next 7 days", now0, now0 + 7 * 86_400_000L),
                )) {
                    repeat(4) { k ->
                        org.example.project.perf.Perf.reset()
                        val t1 = System.nanoTime()
                        SchedulerDomain.instantDisplayPlan(st0, now0, front0, from, until, tzl, previous = previousGiven)
                        say("  $label, the big scheduler stopped (call ${k + 1}): %.1f ms   %s".format((System.nanoTime() - t1) / 1e6, top()))
                    }
                }
                org.example.project.perf.Perf.enabled = false
                if (profiling) {
                    sampled("the next 7 days x40, warm, the big scheduler stopped", true) {
                        repeat(40) { SchedulerDomain.instantDisplayPlan(st0, now0, front0, now0, now0 + 7 * 86_400_000L, tzl, previous = previousGiven) }
                    }
                }
                File(out, "summary.txt").writeText(log.toString())
                println("written to ${out.absolutePath}")
                return
            }
            Thread.sleep(5_000)
            val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
            run("edit (tomorrow night's Sleep start + 15 min)", "edit", 15 * 60_000L) {
                uiExecutor.submit {
                    val st = vm.state.value
                    val from = SystemAppClock.nowMillis()
                    val owners = SearchDomain.resolve(st, listOf("RestrictivePeriod/${PeriodKinds.SLEEP}"))
                    val night = SearchDomain.blocksOfAdded(st, owners, tz, from, from + 30 * 86_400_000L)
                        .filter { it.derivedKind == PeriodKinds.SLEEP }.getOrNull(1) ?: error("no night tomorrow")
                    val intent = SearchDomain.blockEditIntent(st, night, night.startMillis + 15 * 60_000L, night.endMillis, from, tz) ?: error("no edit")
                    vm.dispatch(intent)
                }.get()
            }
            repeat(6) { k ->
                Thread.sleep(4_000)
                uiExecutor.submit {
                    val st = vm.state.value
                    val from = SystemAppClock.nowMillis()
                    val owners = SearchDomain.resolve(st, listOf("RestrictivePeriod/${PeriodKinds.SLEEP}"))
                    val night = SearchDomain.blocksOfAdded(st, owners, tz, from, from + 30 * 86_400_000L)
                        .filter { it.derivedKind == PeriodKinds.SLEEP }.getOrNull(1) ?: error("no night tomorrow")
                    val shift = if (k % 2 == 0) -15 * 60_000L else 15 * 60_000L
                    val intent = SearchDomain.blockEditIntent(st, night, night.startMillis + shift, night.endMillis, from, tz) ?: error("no edit")
                    val before = vm.state.value.panels
                    val t0 = System.nanoTime()
                    val trace = java.util.concurrent.ConcurrentLinkedQueue<String>()
                    // The 10-s script published: marked by the engine at the publication itself (a watcher polling the
                    // state for a plan of ten seconds raced it, 2026-12-11).
                    val published = java.util.concurrent.atomic.AtomicLong(-1L)
                    org.example.project.perf.InstantTrace.sink = { what ->
                        val at = System.nanoTime() - t0
                        trace += "%s %.1f [%s]".format(what, at / 1e6, Thread.currentThread().name.substringBefore("-worker"))
                        if (what == org.example.project.perf.InstantTrace.TEN_SECONDS_PUBLISHED) published.compareAndSet(-1L, at)
                    }
                    vm.dispatch(intent)
                    val reduced = (System.nanoTime() - t0) / 1_000_000
                    trace += "edit reduced $reduced"
                    Thread {
                        val limit = System.nanoTime() + 5_000_000_000L
                        while (published.get() < 0L && System.nanoTime() < limit) Thread.sleep(1)
                        val at = published.get()
                        if (at < 0L) say("  edit #$k: no instant script within 5 s")
                        else say("  edit #$k: reduced in $reduced ms; the instant script published %.1f ms after the edit (%.1f ms after its reduce)".format(at / 1e6, at / 1e6 - reduced))
                        Thread.sleep(300)
                        say("    trace: " + trace.joinToString(" | "))
                    }.apply { start() }
                }.get()
                Thread.sleep(1_500)
            }
            // Idle: once the last edit's run has ended (its last script published), what the app costs doing nothing.
            val editsDone = System.currentTimeMillis()
            while (((field("lastRunEndedAtMillis") as Long?) ?: 0L) < editsDone && System.currentTimeMillis() - editsDone < 15 * 60_000L) Thread.sleep(200)
            say("the last edit's run ended ${System.currentTimeMillis() - editsDone} ms after the edits")
            val c0 = os.processCpuTime
            val w0 = System.currentTimeMillis()
            Thread.sleep(60_000)
            say("idle for a minute after: process CPU ${(os.processCpuTime - c0) / 1_000_000} ms over ${System.currentTimeMillis() - w0} ms")
            File(out, "summary.txt").writeText(log.toString())
            println("written to ${out.absolutePath}")
        } finally {
            scope.cancel()
            uiExecutor.shutdownNow()
        }
    }
}
