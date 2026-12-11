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
 * - `summary.txt` — `q`, wall time, CPU, heap, and the CPU spent idle for a minute after.
 * The JSON is what a script is on the wire to the other devices ([PeerPlacement]); the text is one line per run.
 *
 * Opt-in: does nothing unless `omniapp.scriptsProbeDir` names the directory holding the copy.
 */
class GeneratedScriptsProbe {
    // The view model points the global device id at its sync engine's: put it back for the tests after this one.
    private val previousDeviceId = SchedulerReducer.deviceId

    @AfterTest
    fun restoreDeviceId() {
        SchedulerReducer.deviceId = previousDeviceId
    }

    /** What the instantaneous scheduler's pieces cost on the real account, each alone, warm and cold. */
    @Test
    fun instant_pieces_cost() {
        val dir = System.getProperty("omniapp.scriptsProbeDir")?.let(::File) ?: return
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
                vm = vm, clock = SystemAppClock, scope = scope, planDispatcher = Dispatchers.Default,
                planSearch = true, planReachByWork = true, autoPlanResources = true,
                speak = {}, postNotification = { _, _, _ -> }, clearNotifications = {},
                // As `startupCheck`: the stretch the copy was closed for is read as the device locked (a night), not as
                // a screen in use for all of it — which held a 15min break owed at the line for good.
                lockedIntervalsQuery = { since, until -> listOf(org.example.project.scheduler.platform.DeviceSleepGap(since, until)) },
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
                // The text adds what the line is on wherever a mode-1 line would be held ([SchedulerDomain.isLineBranch]):
                // part of the script (the rules for every path of modes), not of what is sent. With [periodsUntil], the
                // breaks and periods over [now, periodsUntil] too: why a stretch holds no run.
                val held = panels.filter { SchedulerDomain.isLineBranch(it) && it.endEpochMillis > now }
                val periods =
                    if (periodsUntil == null) emptyList()
                    else panels.filter { (it.screenBreak || it.isRestrictivePeriod) && it.endEpochMillis > now && it.startEpochMillis < periodsUntil }
                File(out, "$name.txt").writeText(
                    header + "\n" + (p + held + periods).sortedBy { it.startEpochMillis }.joinToString("\n") {
                        "${t(it.startEpochMillis)} -> ${t(it.endEpochMillis)}  %6.1f min  %s%s".format(
                            (it.endEpochMillis - it.startEpochMillis) / 60_000.0,
                            if (it.screenBreak || it.isRestrictivePeriod) "(period) " + it.restrictiveKind.ifEmpty { it.title } else it.title,
                            if (SchedulerDomain.isLineBranch(it)) "  [held at the line: if a screen is still in use there]" else "",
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
                var instantPanels: List<org.example.project.scheduler.model.TaskPanel> = emptyList()
                var instantNow = 0L
                org.example.project.perf.InstantTrace.sink = { what ->
                    val at = (System.nanoTime() - t0) / 1e6
                    if (instantAt.get() < 0L) runTrace += "%s %.1f".format(what, at)
                    if (what == org.example.project.perf.InstantTrace.TEN_SECONDS_PUBLISHED && instantAt.get() < 0L) {
                        instantNow = SystemAppClock.nowMillis()
                        instantPanels = vm.state.value.panels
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
                    dump("$name-1-instant", instantNow, "$label: the instantaneous scheduler's script, published %.1f ms after the trigger (the next 10 s)".format(instantMs), instantPanels, periodsUntil = instantNow + SchedulerDomain.FIRST_DEFINITIVE_MILLIS)
                }
                say("  $label trace (ms after the trigger, to the 10-s script): " + runTrace.toList().takeLast(16).joinToString(" | "))
                say("  $label: the 10-s script published ${instantMs?.let { "%.1f ms".format(it) } ?: "never"} after the trigger")
                if (stopAfterInstant) return
                val now = System.currentTimeMillis()
                val final = pubs.lastOrNull()
                dump("$name-2-final", now, "$label: the big scheduler's last script, published ${final?.atMs} ms after the trigger")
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
            run("launch", "launch", 15 * 60_000L, stopAfterInstant = launchOnly) { uiExecutor.submit { engine.start() }.get() }
            if (launchOnly) {
                // R86's other half of $i_r$: the calendar's window, this week, as App.kt asks for it past the front — the
                // runs it drew before (the plan in force at launch) repaired. First call after the launch, then warm.
                val tzl = kotlinx.datetime.TimeZone.currentSystemDefault()
                repeat(3) { k ->
                    val st = vm.state.value
                    val now = SystemAppClock.nowMillis()
                    val weekEnd = SchedulerDomain.currentWeekEndMillis(now, tzl)
                    val front = SchedulerDomain.firstFreeMoment(st.panels, now)
                    val t1 = System.nanoTime()
                    val drawn = SchedulerDomain.instantDisplayPlan(st, now, front, weekEnd - 7 * 86_400_000L, weekEnd, tzl, previous = launchPlanInForce)
                    say("  this week drawn past the front (call ${k + 1}): %.1f ms, %d plan runs".format((System.nanoTime() - t1) / 1e6, drawn.count { SchedulerDomain.isPlanRun(it) }))
                }
                if (System.getProperty("omniapp.scriptsProbeProfile") != null) {
                    // Where this week's drawing spends its time: this thread's stack sampled each millisecond.
                    val me = Thread.currentThread()
                    val incl = HashMap<String, Int>()
                    var samples = 0
                    val on = java.util.concurrent.atomic.AtomicBoolean(true)
                    val sampler = Thread {
                        while (on.get()) {
                            val st = me.stackTrace
                            if (st.isNotEmpty()) {
                                samples++
                                st.filter { it.className.startsWith("org.example") }.map { it.className.substringAfterLast('.') + "." + it.methodName }.distinct()
                                    .forEach { incl[it] = (incl[it] ?: 0) + 1 }
                            }
                            Thread.sleep(1)
                        }
                    }.apply { start() }
                    repeat(10) {
                        val st = vm.state.value
                        val now = SystemAppClock.nowMillis()
                        val weekEnd = SchedulerDomain.currentWeekEndMillis(now, tzl)
                        SchedulerDomain.instantDisplayPlan(st, now, SchedulerDomain.firstFreeMoment(st.panels, now), weekEnd - 7 * 86_400_000L, weekEnd, tzl, previous = launchPlanInForce)
                    }
                    on.set(false)
                    sampler.join()
                    say("  PROFILE this week ($samples samples, inclusive):")
                    incl.entries.sortedByDescending { it.value }.take(40).forEach { say("    %5.1f%%  %s".format(100.0 * it.value / samples, it.key)) }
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
