@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package org.example.project.scheduler.persistence

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import org.example.project.scheduler.domain.AlarmDomain
import org.example.project.scheduler.domain.TimerDomain
import org.example.project.scheduler.domain.CategoryRules
import org.example.project.scheduler.domain.NewElementDefaults
import org.example.project.scheduler.domain.NewDate
import org.example.project.scheduler.domain.NewElementTimes
import org.example.project.scheduler.domain.NewTime
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.AlertSettings
import org.example.project.scheduler.platform.AlertSound
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.domain.ChronoDomain
import org.example.project.scheduler.domain.QuotaDomain
import org.example.project.scheduler.model.QuotaEntry
import org.example.project.scheduler.model.QuotaLoop
import org.example.project.scheduler.state.instanceOfWindowColumn
import org.example.project.scheduler.state.windowColumn
import org.example.project.scheduler.state.QuotasDelta
import org.example.project.scheduler.state.ChronosDelta
import org.example.project.scheduler.state.ExternalDelta
import org.example.project.scheduler.state.EntryChanges
import org.example.project.scheduler.state.SettingsDelta
import org.example.project.scheduler.state.ElementLinksDelta
import org.example.project.scheduler.state.PressBindingsDelta
import org.example.project.scheduler.state.MdElementsDelta
import org.example.project.scheduler.state.TreeAndMdDelta
import org.example.project.scheduler.state.CompositeDelta
import org.example.project.scheduler.state.WorkplaceSetupsDelta
import org.example.project.scheduler.state.ContextDefaultsDelta
import org.example.project.scheduler.state.PresenceEvolutionsDelta
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.CategoryKind
import org.example.project.scheduler.model.CategoryRule
import org.example.project.scheduler.model.BlinkGoal
import org.example.project.scheduler.model.EyeGoal
import org.example.project.scheduler.model.EyeRest
import org.example.project.scheduler.model.Cell
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellList
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.ChoreRecurrenceUnit
import org.example.project.scheduler.model.DEFAULT_MINIMUM_MINUTES
import org.example.project.scheduler.model.ForcedTaskStart
import org.example.project.scheduler.model.ForcedTaskSwitch
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.PanelRepeat
import org.example.project.scheduler.model.PriorityWeightPin
import org.example.project.scheduler.model.RelativePriorityPinKey
import org.example.project.scheduler.model.ScheduleUnitEntry
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.domain.PeriodDrawing
import org.example.project.scheduler.domain.PeriodFormula
import org.example.project.scheduler.domain.PeriodFormulaToken
import org.example.project.scheduler.domain.PeriodKindStyle
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.ScriptOfPlan
import org.example.project.scheduler.ruleline.Script
import org.example.project.scheduler.ruleline.parseScript
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskRelationKey
import org.example.project.scheduler.model.TaskRelationMark
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.model.TaskTreeId
import org.example.project.scheduler.state.AlarmsDelta
import org.example.project.scheduler.state.CellEditMode
import org.example.project.scheduler.state.Delta
import org.example.project.scheduler.state.EmptyCellsDelta
import org.example.project.scheduler.state.FocusDelta
import org.example.project.scheduler.state.ViewSelectionDelta
import org.example.project.scheduler.state.WindowSelectionDelta
import org.example.project.scheduler.state.HistoryCategory
import org.example.project.scheduler.state.HistoryUnit
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.NoOpDelta
import org.example.project.scheduler.state.NotificationLogEntry
import org.example.project.scheduler.state.SupabaseUsageEntry
import org.example.project.scheduler.state.PanelDelta
import org.example.project.scheduler.state.RecordChanges
import org.example.project.scheduler.state.RecordDelta
import org.example.project.scheduler.state.SchedulerEditSession
import org.example.project.scheduler.state.SchedulerHistories
import org.example.project.scheduler.state.SchedulerHistory
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerSelection
import org.example.project.perf.Perf
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.SetSelectionDelta
import org.example.project.scheduler.state.SleepDelta
import org.example.project.scheduler.state.DefaultSubtreeDelta
import org.example.project.scheduler.state.DefaultSubtreeTemplate
import org.example.project.scheduler.state.defaultSubtreeIsEmpty
import org.example.project.scheduler.state.TaskTreeDelta
import org.example.project.scheduler.state.TaskTreesDiff
import org.example.project.scheduler.state.TreeDiff
import org.example.project.scheduler.platform.GlobalShortcut
import org.example.project.scheduler.platform.GlobalShortcutBindings
import org.example.project.scheduler.platform.ShortcutBinding
import org.example.project.scheduler.platform.ShortcutKey
import org.example.project.scheduler.platform.VoiceCue
import org.example.project.scheduler.state.ShortcutBindingDelta
import org.example.project.scheduler.state.TaskTreeEntry
import org.example.project.scheduler.state.TaskTreeStateSnapshot
import org.example.project.scheduler.state.SetExpandedDelta
import org.example.project.scheduler.state.ToggleExpandDelta
import org.example.project.scheduler.state.EditDrafts
import org.example.project.scheduler.state.TreeMutationDelta
import org.example.project.scheduler.state.TimersDelta
import org.example.project.scheduler.state.TreeSnapshot

/**
 * Serializes the durable part of [SchedulerState] for [SchedulerStore]: the Task Tree, occurrences,
 * expansion, selection, calendar panels, chores, sleep schedule, settings, and the Undo/Redo history.
 *
 * The Undo/Redo history IS persisted (PRD §6): each unit's polymorphic
 * [org.example.project.scheduler.state.Delta] round-trips through its serializable mirror, so a
 * reloaded session keeps its undo/redo timeline. (Units committed under the diverged debug clock are
 * reverted on load — see [org.example.project.scheduler.state.SchedulerReducer.rollbackDebugTainted], §16.)
 * [encodeSnapshot]/[decodeSnapshot] split this into the SQLite shape — the non-history state as one JSON
 * row plus one row per history unit — while [encode]/[decode] keep the whole-blob JSON for legacy migration.
 *
 * An in-flight [SchedulerEditSession] is persisted so a crash mid-edit can be detected;
 * [org.example.project.scheduler.ui.TaskSchedulerViewModel] cancels it on load. The `titleToTaskIds`
 * index is derived, so it is rebuilt on load rather than stored.
 */
object SchedulerStateCodec {
    // Compact: every byte of a payload and of a history unit is written to the device's database AND to the account's
    // server (`docs/invariants/server-quota.md`); indentation roughly doubled both. Pretty-printed payloads an older
    // build wrote still decode.
    private val json = Json {
        ignoreUnknownKeys = true
    }

    /**
     * A unit text longer than this was written with whole copies by an older build: a unit that records only what it
     * changed is far smaller (`HistoryUnitSizeTest`). It is re-encoded on load instead of trusted.
     */
    private const val LEGACY_UNIT_CHARS = 32_000

    fun encode(state: SchedulerState): String = json.encodeToString(state.toPersisted())

    /** Returns the decoded state, or `null` if the payload is missing/corrupt. */
    fun decode(text: String): SchedulerState? =
        runCatching { decodePersisted(text).toHealedState() }.getOrNull()

    // ----- The pre-1.6.0 root/main migration ----------------------------------------------------
    //
    // The tree used to be rooted at a conceptual `task/root` whose one child was `task/main`, and
    // `task/main`'s cells lived in `list/main`. The second level existed so that sibling trees could hang
    // beside `main`; named task trees (PRD §6) are how the account actually holds several trees, so the
    // level was removed and the survivor is `task/root` / `list/root` (see [WellKnownIds]).
    //
    // The rename cannot be done on the typed model alone, because those two ids are named from far more
    // places than the tree: the relative-priority pin keys, the task-relation keys, a category rule's
    // legacy `scopeTaskId`, every stored task tree, the default sub-tree template — and, the one that
    // decides the shape of this code, the FULL tree snapshot carried inside every history unit, which is a
    // separate row and a separate `decodeFromString` call. So the rewrite runs on the parsed JSON, before
    // any of it is deserialized, and every entry point goes through it. One rule, one funnel.
    //
    // It rewrites an id only where the string is the WHOLE value (or the whole map key), never as a
    // substring: cell ids embed their list's id (`cell/list/main/3`), and those must stay exactly as they
    // are or every expansion, selection and category-rule scope in the payload would stop resolving.
    // The one accepted false positive is a task *titled* `task/main`, which is retitled `task/root`.

    /** The marker that says a payload predates the migration — `task/main` as a whole JSON string. */
    private const val LEGACY_PAYLOAD_MARKER = "\"task/main\""

    private const val LEGACY_ROOT_TASK_ID = "task/main"
    private const val LEGACY_ROOT_LIST_ID = "list/main"

    /**
     * Ids that a legacy payload must be stripped of before the rename, because the rename would otherwise
     * collide with them: the conceptual `task/root` the survivor takes the id of, and — in a payload written
     * by a build that had the root cell but not yet the rename — the root cell and the list holding it,
     * which [SchedulerDomain.withRoot] mints again under their current ids.
     */
    private val LEGACY_DROPPED_ENTRIES =
        mapOf(
            "tasks" to WellKnownIds.ROOT_TASK.value,
            "lists" to WellKnownIds.ROOT_LIST.value,
            "cells" to WellKnownIds.ROOT_CELL.value,
        )

    private inline fun <reified T> decodeMigrating(text: String): T =
        if (!text.contains(LEGACY_PAYLOAD_MARKER)) {
            json.decodeFromString(text)
        } else {
            json.decodeFromJsonElement(migrateLegacyRoot(json.parseToJsonElement(text)))
        }

    private fun decodePersisted(text: String): PersistedState = decodeMigrating(text)

    /**
     * The decoded state with the PRD §2 root shape healed onto it — the ONE place a payload becomes a live
     * state, so a tree that predates the root cell (or the root task's current id) can never reach the app
     * unhealed. See [SchedulerDomain.withRoot].
     *
     * PRD §8 is healed here too: **overlapping "No screen" periods are one period**
     * ([SchedulerDomain.unifyNoScreenPeriods]), so a payload a build before that rule wrote — two periods
     * that would draw as two blocks splitting the day column's width — loads as the union rather than
     * surfacing a shape the current invariants forbid (docs/invariants/persistence.md § *Persisted-DB compatibility*).
     *
     * And the root task of every tree the payload carries **beside** the live one — the §4 template's and
     * each stored task tree's — is healed with it ([SchedulerDomain.withRootTask]): [SchedulerDomain.withRoot]
     * only ever sees the live tree, so those kept the pre-1.6.0 `main` title the id migration cannot reach.
     */
    private fun PersistedState.toHealedState(): SchedulerState =
        SchedulerDomain.withRoot(toState()).let { state ->
            val panels = SchedulerDomain.unifyNoScreenPeriods(state.panels)
            if (panels === state.panels) state else state.copy(panels = panels)
        }.let { state ->
            // A look-away the app conducted allows no task; an older build recorded the work it interrupted straight
            // through it (2026-10-03). The records the advance banks are derived and local, so they are healed here.
            SchedulerDomain.withWorkOutOfBreaks(state, state.panels.filter { it.conductedBreak })
        }.let { state ->
            val template = SchedulerDomain.withRootTask(state.defaultSubtree.tree)
            if (template === state.defaultSubtree.tree) state else state.copy(defaultSubtree = state.defaultSubtree.copy(tree = template))
        }.let {
            // User rule 2026-11-16: a task tree is a task under the global root — the stored trees an older build wrote
            // are brought into the one structure ([TaskTreesAsTasks]).
            org.example.project.scheduler.domain.TaskTreesAsTasks.of(it)
        }.let {
            // User rule 2026-11-19: a task's text is an md element associated with it — what an older build wrote is lifted.
            org.example.project.scheduler.domain.MdDomain.liftTaskTexts(it)
        }.let {
            // User rule 2026-12-09: a link is `[Name](name.md)` — the `[[Name]]` an older build wrote is read as the file it means.
            org.example.project.scheduler.domain.MdDomain.healLegacyLinks(it)
        }.let {
            // User rule 2026-11-19: a place's presence ratio target is an evolution element: what the build of that
            // morning wrote on the cell is lifted.
            org.example.project.scheduler.domain.PresenceEvolutions.liftCellFormulas(it)
        }.let {
            // User rule 2026-11-20: a task's minimum formula is a minimum length target evolution — what an older build
            // wrote on the task is lifted.
            org.example.project.scheduler.domain.PresenceEvolutions.liftTaskMinimumFormulas(it)
        }.let { state ->
            // User 2026-12-28: only a category sub-list keeps tasks apart: siblings make one, unless the user said otherwise.
            org.example.project.scheduler.domain.SiblingsAsSubLists.read(state)
        }.let(SchedulerReducer::settleDefaultSubtree)
            .let { it.copy(script = generatedScript(it)) }

    /**
     * The generated script the payload holds for [state], the one it decodes to. One this build cannot read (written by
     * another, in a language that has grown since) is no script: the generator runs, as at the absolute start.
     *
     * A payload written before the script was kept (2026-12-22) says only which rules its plan was made for, and when:
     * it is the script of a run that goes on from where the plan ends, asking for that at once — what every launch of
     * those builds did. A plan it says was laid and still owed a run of the big scheduler was found for no rules.
     */
    private fun PersistedState.generatedScript(state: SchedulerState): GeneratedScript {
        script?.let { stored ->
            val by = GeneratedScript.By.entries.firstOrNull { it.name == stored.by } ?: return GeneratedScript.INITIAL
            fun events(text: String) = runCatching { parseScript(text, Script.of()).events }.getOrNull()
            val users = if (stored.users.isBlank()) emptyList() else events(stored.users).orEmpty()
            // (a script no generator has published is stored for the user's own instructions in it alone)
            if (by == GeneratedScript.By.Start) return GeneratedScript.INITIAL.copy(users = users)
            return GeneratedScript(
                by = by, chipMillis = stored.chip, mode = stored.mode, signature = stored.signature, plannedFromMillis = stored.plannedFrom,
                untilMillis = stored.until, originMillis = stored.origin, waiting = events(stored.waiting) ?: return GeneratedScript.INITIAL,
                runGoesOn = stored.runGoesOn, users = users, leftEmpty = stored.leftEmpty.map { TaskTimeRange(it.start, it.end) },
                reachMillis = stored.reach ?: (stored.until - stored.chip).coerceAtLeast(0L),
            )
        }
        val basis = planBasis ?: return GeneratedScript.INITIAL
        // (the breaks are the app's, seeded after the load: a payload holds none)
        val seeded = if (state.screenBreaks.isEmpty()) state.copy(screenBreaks = SchedulerDomain.effectiveDefaultScreenBreaks()) else state
        val until = state.panels.asSequence().filter(SchedulerDomain::isPlanRun).maxOfOrNull { it.endEpochMillis } ?: basis.madeAtMillis
        return ScriptOfPlan.published(
            seeded, GeneratedScript.By.Big, basis.madeAtMillis, DynamicPeriods.MODE_AT_SCREEN,
            signature = basis.signature.takeUnless { basis.bigRunOwed }, plannedFromMillis = basis.madeAtMillis,
            untilMillis = maxOf(until, basis.madeAtMillis), nextRunAtMillis = basis.madeAtMillis, runGoesOn = true,
        )
    }

    private fun migrateLegacyRoot(element: JsonElement): JsonElement =
        when (element) {
            is JsonObject ->
                JsonObject(
                    element.entries.associate { (key, value) ->
                        migrateLegacyId(key) to
                            migrateLegacyRoot(
                                LEGACY_DROPPED_ENTRIES[key]?.let { dropped -> value.withoutEntry(dropped) }
                                    ?: value,
                            )
                    },
                )
            is JsonArray -> JsonArray(element.map(::migrateLegacyRoot))
            is JsonPrimitive ->
                if (element.isString) JsonPrimitive(migrateLegacyId(element.content)) else element
        }

    private fun migrateLegacyId(value: String): String =
        when (value) {
            LEGACY_ROOT_TASK_ID -> WellKnownIds.ROOT_TASK.value
            LEGACY_ROOT_LIST_ID -> WellKnownIds.ROOT_LIST.value
            else -> value
        }

    /** [this] with the array element carrying `id == [id]` removed; anything but an array is untouched. */
    private fun JsonElement.withoutEntry(id: String): JsonElement =
        if (this !is JsonArray) {
            this
        } else {
            JsonArray(
                filterNot { entry ->
                    entry is JsonObject && (entry["id"] as? JsonPrimitive)?.stringOrNull() == id
                },
            )
        }

    private fun JsonPrimitive.stringOrNull(): String? = if (isString) content else null

    /**
     * Splits a [SchedulerState] into the structured [PersistedSnapshot] the SQLite store persists: the
     * non-history state as one JSON [PersistedSnapshot.statePayload] row, plus one [HistoryRow] per
     * History Unit and one [HistoryPointerRow] per category. The history is intentionally *omitted*
     * from the payload blob (it lives in its own per-row table instead).
     */
    fun encodeSnapshot(state: SchedulerState): PersistedSnapshot = Perf.measure("persist.encodeSnapshot") {
        // `withHistories = false`, not `.copy(histories = null)`: the copy still BUILT the whole history
        // into PersistedDelta objects first and then threw it away — ~40 ms per call on a full 1000-unit
        // stack, and this runs on every save AND again for every syncFingerprint.
        val statePayload = json.encodeToString(state.toPersisted(withHistories = false))
        val rows = mutableListOf<HistoryRow>()
        val pointers = mutableListOf<HistoryPointerRow>()
        for ((category, history) in state.histories.all()) {
            pointers.add(HistoryPointerRow(category.name, history.pointer.toLong()))
            history.units.forEachIndexed { index, unit ->
                val encoded = encodedDeltaOf(unit)
                rows.add(
                    HistoryRow(
                        category = category.name,
                        ordinal = index,
                        timeMillis = unit.timeMillis,
                        chronoId = unit.chronoId,
                        debugTainted = unit.debugTainted,
                        deltaJson = encoded.json,
                        window = unit.windowColumn(),
                    ).also { it.deltaHash = encoded.hash },
                )
            }
        }
        return PersistedSnapshot(statePayload, rows, pointers)
    }

    /**
     * The **authoritative projection** of [state] for cross-device sync (docs/invariants/persistence.md reconstructibility rule):
     * the same [PersistedSnapshot] [encodeSnapshot] produces, but with everything that another device can
     * re-derive or that is purely local removed — namely the derived (regenerated) panels (see
     * [SchedulerDomain.isRegeneratedPanel]) and the per-device **view state** (focused window, tree
     * selection, calendar display switches, and their WindowNav/Selection history; see
     * [SchedulerState.withLocalViewStateNeutralized]). Two states with an equal fingerprint carry identical
     * authoritative data — task tree, records, pinned/user panels, reminders, sleep, settings, history — so
     * there is nothing to sync between them. An engine-tick reschedule that only re-derives the auto/side/
     * sleep panels, or a UI change that only navigates windows / zooms / toggles a calendar switch, leaves
     * the fingerprint unchanged, which is how the ViewModel avoids marking state dirty / pushing (the "known
     * deviation"). Transient, non-persisted fields (clipboard, edit session…) are already absent from the
     * encoded snapshot, so they never count as an authoritative change either.
     *
     * This projection is also **the payload that goes over the wire**: the ViewModel binds it as the sync
     * engine's `localSnapshot`, so a push ships only the irreducible data — never the regenerated panels or
     * the per-device view state, which every device recomputes/keeps locally (bandwidth rule, ARCHITECTURE.md
     * §8). A puller regenerates the panels on its next reschedule and carries its own view state across the
     * pull (`withLocalViewStateFrom`), so nothing is lost by the stripping.
     */
    fun syncFingerprint(state: SchedulerState): PersistedSnapshot =
        encodeSnapshot(
            state.withLocalViewStateNeutralized()
                .copy(panels = state.panels.filterNot(SchedulerDomain::isRegeneratedPanel)),
        )

    /** Rebuilds a [SchedulerState] from a [PersistedSnapshot], or `null` if the payload is corrupt. */
    fun decodeSnapshot(snapshot: PersistedSnapshot): SchedulerState? =
        runCatching {
            decodePersisted(snapshot.statePayload)
                .toHealedState()
                .copy(histories = buildHistories(snapshot.history, snapshot.pointers))
        }.getOrNull()

    /**
     * [unit]'s delta serialized, computed at most once per unit and kept on the unit itself.
     *
     * This is the ONE place [HistoryUnit.encodedDelta] is read or written. `encodeSnapshot` runs on every
     * save AND again for every [syncFingerprint], so without the memo a mature account re-serialized its
     * whole Undo/Redo history — tens of MB — twice per keystroke debounce, before the store had even been
     * asked to write anything. A unit is immutable once committed, so the answer can never go stale.
     */
    /**
     * A unit's row text: its delta, with its owner, number and undone flag as three more keys beside the delta's own
     * (`docs/invariants/persistence.md` § *One history, per-device undo*) — omitted while they hold their defaults,
     * which is also what a unit written before they existed looks like. The delta decoder ignores them.
     */
    private fun encodedDeltaOf(unit: HistoryUnit): EncodedDelta =
        unit.encodedDelta ?: run {
            val delta = json.encodeToJsonElement(PersistedDelta.serializer(), unit.delta.toPersisted()) as JsonObject
            val extra = LinkedHashMap<String, JsonElement>()
            if (unit.deviceId.isNotEmpty()) extra[UNIT_DEVICE_KEY] = JsonPrimitive(unit.deviceId)
            if (unit.deviceSeq != 0L) extra[UNIT_SEQ_KEY] = JsonPrimitive(unit.deviceSeq)
            if (unit.undone) extra[UNIT_UNDONE_KEY] = JsonPrimitive(true)
            if (unit.undone) unit.undoneBy?.let { extra[UNIT_UNDONE_BY_KEY] = JsonPrimitive(it) }
            if (unit.changedAtMillis != 0L) extra[UNIT_CHANGED_KEY] = JsonPrimitive(unit.changedAtMillis)
            if (extra.isEmpty()) delta.toString() else JsonObject(delta + extra).toString()
        }.let { EncodedDelta(json = it, hash = HistoryDigest.hash(it)) }
            .also { unit.encodedDelta = it }

    /** A unit's row text — what the store writes. */
    fun encodeUnit(unit: HistoryUnit): String = encodedDeltaOf(unit).json

    /**
     * What the account's `history_unit` row holds of [unit]: its row text without what the row's own columns say (its owner,
     * number and undone flag) nor when it last changed here, which no other device reads (`docs/invariants/server-quota.md`).
     * [decodeUnit] takes them from the columns, of a row that has them in its text as well.
     */
    fun encodeUnitForAccount(unit: HistoryUnit): String {
        val text = json.parseToJsonElement(encodeUnit(unit)) as JsonObject
        return JsonObject(text - setOf(UNIT_DEVICE_KEY, UNIT_SEQ_KEY, UNIT_UNDONE_KEY, UNIT_CHANGED_KEY)).toString()
    }

    /** A unit read back from a `history_unit` row, or null when this build cannot read its delta (a newer build's). */
    fun decodeUnit(
        timeMillis: Long,
        chronoId: Long,
        tainted: Boolean,
        window: String?,
        deviceId: String,
        deviceSeq: Long,
        undone: Boolean,
        text: String,
    ): HistoryUnit? =
        runCatching {
            HistoryUnit(
                timeMillis = timeMillis,
                chronoId = chronoId,
                delta = decodeMigrating<PersistedDelta>(text).toDelta(),
                debugTainted = tainted,
                window = window?.let { name -> windowNamed(name) },
                instance = instanceOfWindowColumn(window),
                deviceId = deviceId,
                deviceSeq = deviceSeq,
                undone = undone,
                undoneBy = undoneByOf(text).takeIf { undone },
            )
        }.getOrNull()

    private const val UNIT_DEVICE_KEY = "deviceId"
    private const val UNIT_SEQ_KEY = "deviceSeq"
    private const val UNIT_UNDONE_KEY = "undone"
    /** User rule 2026-11-22: the pin that undid the unit (`HistoryUnit.undoneBy`); absent on one written before. */
    private const val UNIT_UNDONE_BY_KEY = "undoneBy"

    /** The pin a unit's row text says undid it, or null (applied, or undone before pins were recorded). */
    private fun undoneByOf(text: String): String? {
        if (!text.contains("\"$UNIT_UNDONE_BY_KEY\"")) return null
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        return (obj[UNIT_UNDONE_BY_KEY] as? JsonPrimitive)?.content
    }
    private const val UNIT_CHANGED_KEY = "changedAt"

    /** The owner, number and undone flag a unit's row text carries; the flag is null when the row predates it. */
    /** When the unit last changed on its device (`HistoryUnit.changedAtMillis`), from its row text; 0 when absent. */
    private fun changedAtOf(text: String): Long {
        val at = text.indexOf("\"$UNIT_CHANGED_KEY\":")
        if (at < 0) return 0L
        return text.substring(at + UNIT_CHANGED_KEY.length + 3).takeWhile { it.isDigit() }.toLongOrNull() ?: 0L
    }

    private fun unitOwnerOf(text: String): Triple<String, Long, Boolean?> {
        if (!text.contains("\"$UNIT_DEVICE_KEY\"") && !text.contains("\"$UNIT_UNDONE_KEY\"")) return Triple("", 0L, null)
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return Triple("", 0L, null)
        fun prim(key: String) = obj[key] as? JsonPrimitive
        val device = prim(UNIT_DEVICE_KEY)?.content.orEmpty()
        return Triple(
            device,
            prim(UNIT_SEQ_KEY)?.content?.toLongOrNull() ?: 0L,
            prim(UNIT_UNDONE_KEY)?.content?.toBooleanStrictOrNull() ?: if (device.isNotEmpty()) false else null,
        )
    }

    private fun buildHistories(
        rows: List<HistoryRow>,
        pointers: List<HistoryPointerRow>,
    ): SchedulerHistories {
        val pointerByCategory = pointers.associate { it.category to it.pointer }
        val rowsByCategory = rows.groupBy { it.category }
        var histories = SchedulerHistories()
        for (category in HistoryCategory.entries) {
            val units =
                (rowsByCategory[category.name] ?: emptyList())
                    .sortedBy { it.ordinal }
                    .mapIndexed { index, row ->
                        val owner = unitOwnerOf(row.deltaJson)
                        HistoryUnit(
                            timeMillis = row.timeMillis,
                            chronoId = row.chronoId,
                            delta = decodeMigrating<PersistedDelta>(row.deltaJson).toDelta(),
                            debugTainted = row.debugTainted,
                            deviceId = owner.first,
                            deviceSeq = owner.second,
                            // A unit written before units carried the flag was undone exactly when it sat past its
                            // category's pointer.
                            undone = owner.third ?: (index > (pointerByCategory[category.name] ?: -1)),
                            undoneBy = undoneByOf(row.deltaJson),
                            changedAtMillis = changedAtOf(row.deltaJson),
                            // An unknown name (a window this build no longer has) heals to "no window":
                            // the unit is still listed, under the drop-down's "All windows".
                            window = row.window?.let { name ->
                                windowNamed(name)
                            },
                            instance = instanceOfWindowColumn(row.window),
                        ).also {
                            // Seed the memo from the text we were just handed: re-serializing a unit the
                            // store (or a peer's snapshot) already spelled out would be pure waste, and it
                            // is what made the first save of every launch re-encode the whole history.
                            //
                            // EXCEPT a unit written in an older shape — pretty-printed, or with whole copies of
                            // what it changed (`docs/invariants/persistence.md`): its text is not what this build
                            // writes, so it is left unseeded, re-encoded once as the change it describes, and the
                            // store's digest diff rewrites that one row small. Both shapes show in the text itself.
                            if (!row.deltaJson.contains('\n') && row.deltaJson.length <= LEGACY_UNIT_CHARS) {
                                it.encodedDelta =
                                    EncodedDelta(
                                        json = row.deltaJson,
                                        hash =
                                            row.deltaHash.takeIf { hash -> hash != HistoryDigest.UNKNOWN_HASH }
                                                ?: HistoryDigest.hash(row.deltaJson),
                                    )
                            }
                        }
                    }
            histories =
                histories.withCategory(
                    category,
                    SchedulerHistory(pointer = (pointerByCategory[category.name] ?: -1L).toInt(), units = units),
                )
        }
        // A snapshot written before the whole app's pin existed has no row: the pin is then read off the units.
        // Healed (2026-11-21): the keystrokes stored in Main before they had their own list move there.
        // The whole app's pin a build before 2026-11-22 stored ([WHOLE_PIN_ROW]) is read no more: each unit says which
        // pin undid it (`HistoryUnit.undoneBy`).
        return histories.withSearchTextApart()
    }

    /**
     * [withHistories] is false for [encodeSnapshot], which stores the Undo/Redo history as its own rows and
     * must not pay to build it into the payload blob it would then have to strip out again.
     */
    private fun SchedulerState.toPersisted(withHistories: Boolean = true): PersistedState =
        PersistedState(
            rootListId = rootListId.value,
            lists =
                lists.values.map {
                    PersistedList(
                        it.id.value,
                        it.parentCellId?.value,
                        it.cellIds.map(CellId::value),
                        it.weightColumns,
                        it.optionalTaskIds.map(TaskId::value),
                        it.optionalTaskValues.mapKeys { (taskId, _) -> taskId.value },
                        it.defaultWeights,
                    )
                },
            cells =
                cells.values.map {
                    PersistedCell(it.id.value, it.parentListId.value, it.taskId?.value, it.priorityWeights, it.categoryIds.map(CategoryId::value), it.weightFormula, it.presenceFormula)
                },
            tasks =
                tasks.values.map {
                    PersistedTask(
                        id = it.id.value,
                        title = it.title,
                        childTaskIds = it.childTaskIds.map(TaskId::value),
                        occurrences = it.occurrences.map(CellId::value),
                        childListId = it.childListId?.value,
                        minimumMinutes = it.minimumMinutes,
                        minimumFormula = it.minimumFormula,
                        inputValues = it.inputValues,
                        record = it.record.map { r -> PersistedTimeRange(r.startEpochMillis, r.endEpochMillis) },
                        scheduleUnit = it.scheduleUnit.map { e -> PersistedScheduleUnitEntry(e.title, e.spanMinutes) },
                        text = it.text,
                        // Written for an OLDER build's benefit: it has no `resilience` field, so the derived
                        // on-screen reading is the only thing that still tells it where the task may run.
                        onScreen = it.onScreen,
                        doableDuringBreak = false,
                        resilience = it.resilience,
                        categoryIds = it.categoryIds.map(CategoryId::value),
                        pendingDefaultSubtree = it.pendingDefaultSubtree.map(CellListId::value),
                        lastTreePath = it.lastTreePath,
                        fulfilment = it.fulfilment.entries.sortedBy { e -> e.key.value }.associate { e -> e.key.value to e.value },
                    )
                },
            expanded = expanded.map(CellId::value),
            taskTrees = taskTrees.map { it.toPersisted() },
            activeTaskTreeId = activeTaskTreeId?.value,
            nextTaskTreeCounter = nextTaskTreeCounter,
            selectionMain = selection.main?.value,
            selectionSelected = selection.selected.map(CellId::value),
            selectionRangeAnchor = selection.rangeAnchor?.value,
            selectionRenderVia = selection.renderVia?.value,
            nextTaskCounter = nextTaskCounter,
            nextCellCounter = nextCellCounter,
            editSession = editSession?.toPersisted(),
            panels =
                panels.map {
                    PersistedPanel(
                        id = it.id,
                        taskId = it.taskId?.value,
                        title = it.title,
                        start = it.startEpochMillis,
                        end = it.endEpochMillis,
                        pinned = it.pinned,
                        auto = it.auto,
                        layoutWeight = it.layoutWeight,
                        presence = it.presence,
                        chore = it.chore,
                        checked = it.checked,
                        screenBreak = it.screenBreak,
                        sleep = it.sleep,
                        noScreen = it.noScreen,
                        inactivity = it.inactivity,
                        conductedBreak = it.conductedBreak,
                        // The panel's own field, NOT `restrictiveKind`: what is read back out has to be what
                        // was written, and a panel that only carries a legacy flag goes on being healed from
                        // it on decode rather than being silently upgraded here.
                        periodKind = it.periodKind,
                        periodUnpinned = it.periodUnpinned,
                        statedAtMillis = it.statedAtMillis,
                        panelCategoryIds = it.categoryIds.map(CategoryId::value),
                        repeatEveryDays = it.repeat?.everyDays ?: 0,
                        repeatUntil = it.repeat?.untilMillis,
                        repeatSkipped = it.repeat?.skipped.orEmpty().sorted(),
                        heldAtLine = it.heldAtLine.map { r -> PersistedTimeRange(r.startEpochMillis, r.endEpochMillis) },
                        tmLevel = it.tmLevel,
                        tmOrigin = it.tmOrigin,
                        tmShare = it.tmShare,
                        saidAtMillis = it.saidAtMillis,
                        tmFill = it.tmFill,
                        patternOrigin = it.patternOrigin,
                        tmLeft = it.tmLeft.map { r -> PersistedTimeRange(r.startEpochMillis, r.endEpochMillis) },
                    )
                },
            hiddenPanels = hiddenPanels.map { it.toPersistedHidden() },
            nextPanelCounter = nextPanelCounter,
            automaticSchedule = automaticSchedule,
            soundVolume = soundVolume,
            minimumTimeWeight = minimumTimeWeight,
            serverDatabaseLimitBytes = serverDatabaseLimitBytes,
            deviceDatabaseLimitBytes = deviceDatabaseLimitBytes,
            chores = chores.map { it.toPersisted() },
            alarms = alarms.map { it.toPersisted() },
            // PRD §18 Timers: the run state rides along with the settings — `endsAtMillis` is an absolute
            // instant nothing else can recompute, so it is authoritative and belongs on the wire (docs/invariants/persistence.md
            // § State). The remaining time never is: it is derived from that instant and the now-line.
            timers = timers.map { it.toPersisted() },
            // PRD §18 Chronos: the run state rides along, the timers' rule — the start instant is authoritative.
            chronos = chronos.map { it.toPersisted() },
            workplaceSetups = workplaceSetups.map { it.toPersisted() },
            contextDefaults = contextDefaults.map { PersistedContextDefault(it.id, it.config) },
            mdElements = mdElements.map { PersistedMdElement(it.id, it.text, it.of) },
            audios = audios.map { it.toPersisted() },
            playlists = playlists.map { it.toPersisted() },
            presenceEvolutions = presenceEvolutions.map { it.toPersisted() },
            elementLinks = elementLinks.map { it.toPersisted() },
            categoryTimes = categoryTimes.map { PersistedCategoryTime(it.id, it.atMillis) },
            pressBindings = pressBindings.map { it.toPersisted() },
            deviceWindows = deviceWindows.map { it.toPersisted() },
            displayModes = displayModes.map { PersistedDisplayMode(it.element, it.mode.name) },
            associations = associations.map { PersistedAssociation(it.element, it.other, oneWay = true, it.rank) },
            elementLists = elementLists.map { PersistedElementList(it.id, it.element, it.title, it.members) },
            elementCategories = elementCategories.map { it.toPersisted() },
            // (those the siblings of the task tree make of themselves are read off it: [SiblingsAsSubLists])
            categorySubLists = org.example.project.scheduler.domain.SiblingsAsSubLists.stored(this).map { PersistedSubListMember(it.element, it.list) },
            graphRules = graphRules.map { PersistedGraphRule(it.element, it.kind.name, it.other) },
            categoryPriorities = categoryPriorities.map { PersistedCategoryPriority(it.task.value, it.relativeTo.value, it.share) },
            elementPriorities = elementPriorities.map { PersistedElementPriority(it.element, it.share) },
            heldValues = heldValues.sorted(),
            defaultLevels = defaultLevels.map { d ->
                PersistedDefaultLevel(
                    d.level, d.kind, d.alarm?.toPersisted(), d.alarmTimes?.toPersisted(), d.timer?.toPersisted(), d.reminder?.toPersisted(),
                    d.reminderTimes?.toPersisted(), d.quota?.toPersisted(), d.workplace?.toPersisted(), d.task?.toPersisted(),
                )
            },
            // Quotas (2026-10-03): the list whole; a quota's progression is derived and never written.
            quotas = quotas.map { it.toPersisted() },
            // PRD §5: the relative-priority window's pinned cells, sorted so the encoded payload (and the
            // sync fingerprint with it) does not depend on the map's iteration order.
            relativePriorityPins =
                relativePriorityPins.entries
                    .sortedWith(compareBy({ it.key.taskId.value }, { it.key.relativeTo.value }))
                    .map { (key, cellIds) ->
                        PersistedRelativePriorityPins(
                            taskId = key.taskId.value,
                            relativeTo = key.relativeTo.value,
                            cellIds = cellIds.map(CellId::value).sorted(),
                        )
                    },
            // PRD §5 the priority-weight window's pinned inputs, per table and sorted for the same reason
            // the pins above are: the payload (and the sync fingerprint with it) must not depend on a
            // map's — or a set's — iteration order. A header pin encodes its cell id as the empty string.
            priorityWeightPins =
                priorityWeightPins.entries
                    .sortedBy { it.key.value }
                    .map { (listId, pins) ->
                        PersistedPriorityWeightPins(
                            listId = listId.value,
                            fields =
                                pins
                                    .sortedWith(compareBy({ it.column }, { it.cellId?.value.orEmpty() }))
                                    .map { PersistedPriorityWeightPin(it.cellId?.value.orEmpty(), it.column) },
                        )
                    },
            // PRD §5 the task-relations window: the pairs the user has worked on, sorted for the same
            // reason the pins above are — the fingerprint must not depend on a map's iteration order.
            taskRelations =
                taskRelations.entries
                    .sortedWith(compareBy({ it.key.taskId.value }, { it.key.relativeTo.value }))
                    .map { (key, mark) ->
                        PersistedTaskRelation(
                            taskId = key.taskId.value,
                            relativeTo = key.relativeTo.value,
                            kept = mark.kept,
                            retargeted = mark.retargeted,
                            hidden = mark.hidden,
                        )
                    },
            // User rule 2026-10-20: one row per link (`id` is the task, so the row sync keys it), sorted for the fingerprint.
            taskLinks = taskLinks.sortedBy { it.taskId.value }.map { PersistedTaskLink(id = it.taskId.value, linkedTo = it.linkedTo.value) },
            showScreenBreaks = showScreenBreaks,
            planResources = planResources,
            soundMuted = soundMuted,
            popupsFarFromBottomRight = popupsFarFromBottomRight,
            periodCrossings = periodCrossings.entries.sortedBy { it.key }.map { (id, crossing) ->
                PersistedPeriodCrossing(
                    id, crossing.sinceMillis.takeIf { it != Long.MIN_VALUE },
                    crossing.ranges.map { PersistedTimeRange(it.startEpochMillis, it.endEpochMillis) },
                )
            },
            showReminders = showReminders,
            calendarDayMode = calendarDayMode,
            script = script.takeUnless { it.isInitial && it.users.isEmpty() }?.let {
                PersistedScript(
                    by = it.by.name, chip = it.chipMillis, mode = it.mode, signature = it.signature, plannedFrom = it.plannedFromMillis,
                    until = it.untilMillis, origin = it.originMillis, waiting = Script.of(it.waiting).text(), runGoesOn = it.runGoesOn,
                    users = if (it.users.isEmpty()) "" else Script.of(it.users).text(),
                    leftEmpty = it.leftEmpty.map { r -> PersistedTimeRange(r.startEpochMillis, r.endEpochMillis) },
                    reach = it.reachMillis,
                )
            },
            // The persisted key keeps the name it was written under when the voice was the look-away cue's
            // alone; the field it decodes into now governs every notification's spoken half. Renaming the key
            // would make an older build on the same account read the payload as "voice on" and an older
            // payload read as nothing at all, for no gain a comment cannot give.
            lookAwayVoiceEnabled = notificationVoiceEnabled,
            notificationsEnabled = notificationsEnabled,
            // PRD §4 Default sub-tree: the template — a real tree, in the same shape a task tree is stored
            // in — and whether the policy is currently applied. The pre-1.6.0 `defaultSubtree` node list is
            // still READ (below) but never written again.
            // An empty template is written as *nothing*, so an account that never opened the window keeps a
            // payload free of it — which is also what makes "written before the feature existed" and "empty"
            // the same thing on the way back in.
            defaultSubtreeTree = defaultSubtree.takeIf { !defaultSubtreeIsEmpty }?.tree?.toPersisted(),
            defaultSubtreeExpanded =
                if (defaultSubtreeIsEmpty) emptyList()
                else defaultSubtree.expanded.map(CellId::value).sorted(),
            defaultSubtreeBoundCells =
                if (defaultSubtreeIsEmpty) emptyList()
                else defaultSubtree.boundCells.map(CellId::value).sorted(),
            defaultSubtreeEnabled = defaultSubtreeEnabled,
            bedtimeDevices = bedtimeDevices.takeIf { it != org.example.project.scheduler.domain.BedtimeDevices.Every }?.name,
            // PRD §13: the account's one deep-copy depth, and its three "what does a copy carry" switches.
            deepCopyMaxDepth = deepCopyMaxDepth,
            deepCopyUnlimited = deepCopyUnlimited,
            copyIncludeIds = copyIncludeIds,
            copyPriorityTables = copyPriorityTables,
            copyIncludeText = copyIncludeText,
            copyIncludePriorityPercentages = copyIncludePriorityPercentages,
            copyIncludeMinimumTime = copyIncludeMinimumTime,
            copyIncludeTitles = copyIncludeTitles,
            copyExcludeTitle = copyExcludeTitle,
            // PRD §14/§18: what a new alarm / timer / reminder starts with.
            newAlarmDefaults = newAlarmDefaults.toPersisted(),
            newTimerDefaults = newTimerDefaults.toPersisted(),
            // Written only once the account changed it: an untouched default is no field at all.
            newQuotaDefaults = newQuotaDefaults.takeIf { it != NewElementDefaults.QUOTA }?.toPersisted(),
            newWorkplaceDefaults = newWorkplaceDefaults.takeIf { it != NewElementDefaults.WORKPLACE }?.toPersisted(),
            newReminderDefaults = newReminderDefaults.toPersisted(),
            // Written only once the account changed them: an untouched rule is no field at all.
            newAlarmTimes = newAlarmTimes.takeIf { it != NewElementDefaults.ALARM_TIMES }?.toPersisted(),
            newReminderTimes = newReminderTimes.takeIf { it != NewElementDefaults.REMINDER_TIMES }?.toPersisted(),
            // User 2026-12-01: written only once the account changed it, as the times above.
            newTaskDefaults = newTaskDefaults.takeIf { it != org.example.project.scheduler.domain.NewTaskDefaults.DEFAULT }?.toPersisted(),
            appSeeded = appSeeded.sorted(),
            // PRD §7 Keyboard shortcuts: the account's system-wide chord OVERRIDES, sorted by shortcut so
            // one binding table has exactly one encoding (the fingerprint is this payload, byte for byte).
            shortcutBindings = shortcutBindings.toPersistedRows(),
            // `side-dev/README.md`: the kinds of restrictive period this account has defined.
            periodKinds = periodKinds,
            userRules = userRules,
            // The period edit window's overrides, one entry per kind (so one sync row per kind), sorted by kind so
            // one setting has exactly one encoding. `folded` says the kind's companions are in the rules below.
            periodKindStyles =
                periodKindStyles.entries.sortedBy { it.key }.map { (kind, style) ->
                    style.toPersistedStyle(kind)
                },
            // The period edit window's combination rules — absent while they are the defaults, so an account that
            // never edited them writes nothing (and one row, a field, once it has: an emptied list included).
            periodCombinations =
                periodCombinations.takeIf { it != PeriodKinds.DEFAULT_COMBINATIONS }?.let { rules ->
                    PersistedPeriodCombinations(rules.map { it.toPersisted() }, folded = true, lookingAway = true, awayFromScreen = true)
                },
            // PRD §5: the account's categories and the rules they impose. The tasks carrying each one are
            // written on the TASKS (`categoryIds`), so nothing here is a second copy of that; what lives
            // here is only what a category IS. The rules are sorted by scope so the encoded payload — and
            // the sync fingerprint with it — cannot depend on the order two devices happened to add them in.
            //
            // A rule's scope is a CELL, and `scopeTaskId` is still written beside it: that field is what a
            // build made before the scope was a cell reads, and the task the cell points at is exactly the
            // answer such a build gave. A newer build prefers `scopeCellId` and never looks at it.
            //
            // The **whole-tree** scope writes the empty string rather than the root task's id. It used to
            // write `task/main`, and writing `task/root` in its place would have been the one thing the
            // root rename could not migrate: a pre-rename build reading this payload does not know that id,
            // would fail to resolve it to an occurrence, and would drop the rule. The empty string is read
            // as "the whole tree" by every build that has ever existed, so the account-wide rules survive a
            // downgrade — and `main` leaves the wire entirely.
            categories =
                categories.map { category ->
                    PersistedCategory(
                        id = category.id.value,
                        title = category.title,
                        rules =
                            category.rules
                                .sortedWith(compareBy({ it.relativeToCellId?.value ?: "" }, { it.distance ?: 0 }))
                                .map { rule ->
                                    PersistedCategoryRule(
                                        scopeTaskId =
                                            rule.relativeToCellId?.let { cells[it]?.taskId?.value }.orEmpty(),
                                        scopeCellId = rule.relativeToCellId?.value,
                                        share = rule.share,
                                        distance = rule.distance,
                                    )
                                },
                        kind = category.kind.takeIf { it != CategoryKind.TaskId }?.name,
                        quotasOn = category.quotasProgressOn.map { it.value },
                        stopsQuotas = category.stopsQuotas,
                    )
                },
            nextCategoryCounter = nextCategoryCounter,
            focusedWindow = focusedWindow.name,
            focusedInstance = focusedInstance,
            histories = if (withHistories) histories.toPersisted() else null,
            sleep = sleep?.toPersistedSleep(),
            sleepingUntilMillis = sleepingUntilMillis,
            sleepingSinceMillis = sleepingSinceMillis,
            blinkSets = blinkSets.takeIf { it.isNotEmpty() },
            eyeGoals = eyeGoals?.let { PersistedEyeGoals(it.toPersistedGoals()) },
            blinkGoal = blinkGoal.takeIf { it != BlinkGoal() }?.toPersisted(),
            modeSwitches = modeSwitches,
            modeActions = modeActions,
            // PRD §7 "Switch task": the outstanding refusal, flattened to its two scalars.
            forcedSwitchTaskId = forcedSwitch?.taskId?.value,
            forcedSwitchAtMillis = forcedSwitch?.atMillis,
            // PRD §13 "start this task now": the outstanding request, flattened the same way.
            forcedStartTaskId = forcedStart?.taskId?.value,
            forcedStartAtMillis = forcedStart?.atMillis,
            notificationLog =
                notificationLog.map { PersistedNotificationEntry(it.timeMillis, it.title, it.message, it.cue?.name, it.spoken) },
            supabaseUsageLog =
                supabaseUsageLog.map {
                    PersistedSupabaseUsageEntry(it.timeMillis, it.resource, it.operation, it.requestBytes, it.responseBytes, it.status)
                },
        )

    /**
     * PRD §4 **Default sub-tree**, load-time migration: builds the pre-1.6.0 template — a tree of *titles*
     * ([PersistedDefaultSubtreeNode]) — into the real tree the app now stores.
     *
     * Each node becomes a cell plus a task carrying its title, under the ordinary root every tree has. A node
     * that was **bound** to an existing task keeps that binding: its cell points straight at the live task id
     * and joins `boundCells` (the switch, off), so it still mirrors what it always mirrored. Such a node
     * builds no template task of its own — the title lives on the task it points at — and so its stored
     * children go, exactly as they were already ignored: a sub-list belongs to the task id, and the old shape
     * never applied them either.
     *
     * Ids are minted from [startTaskCounter] / [startCellCounter], i.e. the account's own counters, so the
     * migrated template can never be handed an id the live tree already uses. The caller pushes the counters
     * past what this took.
     */
    private fun migrateDefaultSubtreeNodes(
        nodes: List<PersistedDefaultSubtreeNode>,
        startTaskCounter: Int,
        startCellCounter: Int,
    ): DefaultSubtreeTemplate {
        val cells = LinkedHashMap<CellId, Cell>()
        val lists = LinkedHashMap<CellListId, CellList>()
        val tasks = LinkedHashMap<TaskId, Task>()
        val bound = LinkedHashSet<CellId>()
        val expanded = LinkedHashSet<CellId>()
        var nextTask = startTaskCounter
        var nextCell = startCellCounter

        tasks[WellKnownIds.ROOT_TASK] =
            Task(
                id = WellKnownIds.ROOT_TASK,
                title = SchedulerDomain.ROOT_TASK_TITLE,
                childListId = WellKnownIds.ROOT_LIST,
            )

        // Returns the ids of the cells it placed, in order, so the caller can wire up its list.
        fun buildList(listId: CellListId, parentCellId: CellId?, source: List<PersistedDefaultSubtreeNode>) {
            val placed = mutableListOf<CellId>()
            for (node in source) {
                // The blank title is what deletes, here as in the tree: such a node was never grafted.
                if (node.title.isBlank()) continue
                val cellId = CellId("cell/${listId.value}/${nextCell++}")
                val liveTaskId = node.taskId?.let(::TaskId)
                if (liveTaskId != null) {
                    cells[cellId] = Cell(id = cellId, parentListId = listId, taskId = liveTaskId)
                    bound += cellId
                } else {
                    val taskId = TaskId("task/user/${nextTask++}")
                    val childListId = CellListId("${taskId.value}/children")
                    cells[cellId] = Cell(id = cellId, parentListId = listId, taskId = taskId)
                    tasks[taskId] =
                        Task(
                            id = taskId,
                            title = node.title,
                            occurrences = listOf(cellId),
                            childListId = childListId,
                        )
                    expanded += cellId
                    buildList(childListId, cellId, node.children)
                }
                placed += cellId
            }
            // Every list ends with the empty placeholder PRD §4 Auto-Expansion keeps.
            val placeholderId = CellId("cell/${listId.value}/${nextCell++}")
            cells[placeholderId] = Cell(id = placeholderId, parentListId = listId, taskId = null)
            placed += placeholderId
            lists[listId] = CellList(id = listId, parentCellId = parentCellId, cellIds = placed)
        }

        buildList(WellKnownIds.ROOT_LIST, null, nodes)

        // childTaskIds is denormalized off the cells that were just placed.
        for ((listId, list) in lists) {
            val parentTaskId =
                if (listId == WellKnownIds.ROOT_LIST) WellKnownIds.ROOT_TASK
                else list.parentCellId?.let { cells[it]?.taskId } ?: continue
            val childIds = list.cellIds.mapNotNull { cells[it]?.taskId }
            tasks[parentTaskId]?.let { tasks[parentTaskId] = it.copy(childTaskIds = childIds) }
        }

        return DefaultSubtreeTemplate(
            tree =
                TreeSnapshot(
                    cells = cells,
                    lists = lists,
                    tasks = tasks,
                    titleToTaskIds = SchedulerDomain.buildTitleIndex(tasks),
                    nextTaskCounter = nextTask,
                    nextCellCounter = nextCell,
                ),
            expanded = expanded,
            boundCells = bound,
        )
    }

    private fun SchedulerHistories.toPersisted(): PersistedHistories =
        PersistedHistories(
            edit = forCategory(HistoryCategory.Edit).toPersisted(),
            selection = forCategory(HistoryCategory.Selection).toPersisted(),
            calendar = forCategory(HistoryCategory.Calendar).toPersisted(),
            main = forCategory(HistoryCategory.Main).toPersisted(),
            windowNav = forCategory(HistoryCategory.WindowNav).toPersisted(),
            searchText = forCategory(HistoryCategory.SearchText).toPersisted(),
        )

    private fun SchedulerHistory.toPersisted(): PersistedHistory =
        PersistedHistory(
            pointer = pointer,
            units =
                units.map { unit ->
                    PersistedHistoryUnit(
                        timeMillis = unit.timeMillis,
                        chronoId = unit.chronoId,
                        debugTainted = unit.debugTainted,
                        window = unit.window?.name,
                        delta = unit.delta.toPersisted(),
                    )
                },
        )

    private fun SchedulerSelection.toPersisted(): PersistedSelection =
        PersistedSelection(
            main = main?.value,
            selected = selected.map(CellId::value),
            rangeAnchor = rangeAnchor?.value,
            renderVia = renderVia?.value,
        )

    /** Maps each [Delta] subtype to its serializable mirror. Exhaustive over the sealed hierarchy. */
    private fun Delta.toPersisted(): PersistedDelta =
        when (this) {
            // `docs/invariants/persistence.md` § *A History Unit records what it changed*: every diff is written in
            // its tag's original before/after shape, holding ONLY the touched entries on each side. Decoding rebuilds
            // the diff from whatever the two sides hold (`TreeDiff.of`, `EntryChanges.ofList`, `SetChanges.of`), so a
            // unit an older build wrote with whole copies is converted by the very same path.
            is TreeMutationDelta ->
                PersistedDelta.TreeMutation(
                    diff.side(forward = false), diff.side(forward = true), label,
                    drafts?.drafts?.map { it.value }.orEmpty(), drafts?.base?.value,
                )
            is EmptyCellsDelta ->
                PersistedDelta.EmptyCells(
                    diff.side(forward = false),
                    diff.side(forward = true),
                    selectionBefore.toPersisted(),
                    selectionAfter.toPersisted(),
                )
            is SetSelectionDelta -> PersistedDelta.SetSelection(before.toPersisted(), after.toPersisted())
            is FocusDelta -> PersistedDelta.Focus(before.name, after.name, beforeInstance, afterInstance)
            is ViewSelectionDelta ->
                PersistedDelta.ViewSelection(window.name, before.toPersisted(), after.toPersisted(), section, beforeList?.value, afterList?.value)
            is WindowSelectionDelta -> PersistedDelta.WindowSelection(window.name, instance, before, after)
            is PanelDelta ->
                PersistedDelta.Panels(
                    changes.before.values.map { it.toPersistedPanel() },
                    changes.after.values.map { it.toPersistedPanel() },
                    label,
                    recordRemoved = records.removed.toPersistedRanges(),
                    recordAdded = records.added.toPersistedRanges(),
                    hiddenBefore = hidden.before.values.map { it.toPersistedHidden() }.takeIf { it.isNotEmpty() },
                    hiddenAfter = hidden.after.values.map { it.toPersistedHidden() }.takeIf { it.isNotEmpty() },
                )
            is ToggleExpandDelta -> PersistedDelta.ToggleExpand(cellId.value)
            // A set change is written as (removed, added): `SetChanges.of(removed, added)` gives it back.
            is SetExpandedDelta ->
                PersistedDelta.SetExpanded(changes.removed.map { it.value }, changes.added.map { it.value })
            is TaskTreeDelta -> PersistedDelta.TaskTrees(diff.side(forward = false), diff.side(forward = true), label)
            is DefaultSubtreeDelta ->
                PersistedDelta.DefaultSubtreeUnit(
                    PersistedDefaultSubtree(tree.side(forward = false), expanded.removed.map { it.value }, boundCells.removed.map { it.value }),
                    PersistedDefaultSubtree(tree.side(forward = true), expanded.added.map { it.value }, boundCells.added.map { it.value }),
                    label,
                    // The account's tree, when the gesture reached it through a row pointing at a live task.
                    // Left out entirely when it did not, which is every unit a build before this wrote.
                    liveBefore = if (live.isEmpty()) null else live.side(forward = false),
                    liveAfter = if (live.isEmpty()) null else live.side(forward = true),
                )
            // Written as (removed periods, added periods) per task: `RecordChanges.of` gives the change back.
            is RecordDelta ->
                PersistedDelta.Record(
                    byUser = byUser,
                    before = changes.removed.mapKeys { it.key.value }.mapValues { e -> e.value.map { PersistedTimeRange(it.startEpochMillis, it.endEpochMillis) } },
                    after = changes.added.mapKeys { it.key.value }.mapValues { e -> e.value.map { PersistedTimeRange(it.startEpochMillis, it.endEpochMillis) } },
                )
            is SleepDelta ->
                PersistedDelta.Sleep(
                    before?.toPersistedSleep(),
                    after.toPersistedSleep(),
                )
            is ShortcutBindingDelta ->
                PersistedDelta.ShortcutBindings(before.toPersistedRows(), after.toPersistedRows())
            is AlarmsDelta ->
                PersistedDelta.Alarms(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is TimersDelta ->
                PersistedDelta.Timers(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is ElementLinksDelta ->
                PersistedDelta.ElementLinks(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is PressBindingsDelta ->
                PersistedDelta.PressBindings(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is TreeAndMdDelta -> PersistedDelta.TreeAndMd(tree.toPersisted() as PersistedDelta.TreeMutation, md.toPersisted() as PersistedDelta.MdElements)
            is CompositeDelta -> PersistedDelta.Composite(parts.map { it.toPersisted() }, label)
            is MdElementsDelta ->
                PersistedDelta.MdElements(changes.before.values.map { PersistedMdElement(it.id, it.text, it.of) }, changes.after.values.map { PersistedMdElement(it.id, it.text, it.of) })
            is PresenceEvolutionsDelta ->
                PersistedDelta.PresenceEvolutions(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is org.example.project.scheduler.state.AudiosDelta ->
                PersistedDelta.Audios(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is org.example.project.scheduler.state.PlaylistsDelta ->
                PersistedDelta.Playlists(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is WorkplaceSetupsDelta ->
                PersistedDelta.WorkplaceSetups(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is ContextDefaultsDelta ->
                PersistedDelta.ContextDefaults(
                    changes.before.values.map { PersistedContextDefault(it.id, it.config) },
                    changes.after.values.map { PersistedContextDefault(it.id, it.config) },
                )
            is ChronosDelta ->
                PersistedDelta.Chronos(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is QuotasDelta ->
                PersistedDelta.Quotas(changes.before.values.map { it.toPersisted() }, changes.after.values.map { it.toPersisted() })
            is ExternalDelta -> PersistedDelta.External(key, before, after, label, runStart)
            is SettingsDelta ->
                PersistedDelta.Settings(
                    label = label,
                    kindsBefore = kinds?.first,
                    kindsAfter = kinds?.second,
                    stylesBefore = styles.before.map { (kind, style) -> style.toPersistedStyle(kind) },
                    stylesAfter = styles.after.map { (kind, style) -> style.toPersistedStyle(kind) },
                    combinationsBefore = combinations.before.values.map { it.toPersisted() },
                    combinationsAfter = combinations.after.values.map { it.toPersisted() },
                    categoriesBefore = categories.before.values.map { it.toPersistedCategory() },
                    categoriesAfter = categories.after.values.map { it.toPersistedCategory() },
                    notificationsBefore = notifications?.first,
                    notificationsAfter = notifications?.second,
                    voiceBefore = voice?.first,
                    voiceAfter = voice?.second,
                    treeBefore = tree?.side(forward = false),
                    treeAfter = tree?.side(forward = true),
                    panelsBefore = panels.before.values.map { it.toPersistedPanel() },
                    panelsAfter = panels.after.values.map { it.toPersistedPanel() },
                    valuesBefore = values.before,
                    valuesAfter = values.after,
                )
            NoOpDelta -> PersistedDelta.NoOp
        }

    private fun TaskPanel.toPersistedPanel(): PersistedPanel =
        PersistedPanel(
            id = id,
            taskId = taskId?.value,
            title = title,
            start = startEpochMillis,
            end = endEpochMillis,
            pinned = pinned,
            auto = auto,
            layoutWeight = layoutWeight,
            presence = presence,
            chore = chore,
            checked = checked,
            screenBreak = screenBreak,
            sleep = sleep,
            noScreen = noScreen,
            inactivity = inactivity,
            conductedBreak = conductedBreak,
            periodKind = periodKind,
            periodUnpinned = periodUnpinned,
            statedAtMillis = statedAtMillis,
            panelCategoryIds = categoryIds.map(CategoryId::value),
            repeatEveryDays = repeat?.everyDays ?: 0,
            repeatUntil = repeat?.untilMillis,
            repeatSkipped = repeat?.skipped.orEmpty().sorted(),
            heldAtLine = heldAtLine.map { PersistedTimeRange(it.startEpochMillis, it.endEpochMillis) },
            tmLevel = tmLevel,
            tmOrigin = tmOrigin,
            tmShare = tmShare,
            saidAtMillis = saidAtMillis,
            tmFill = tmFill,
            patternOrigin = patternOrigin,
            tmLeft = tmLeft.map { PersistedTimeRange(it.startEpochMillis, it.endEpochMillis) },
        )

    private fun org.example.project.scheduler.model.HiddenPanel.toPersistedHidden(): PersistedHiddenPanel =
        PersistedHiddenPanel(id = id, panel = panel.toPersistedPanel(), record = record)

    private fun PersistedHiddenPanel.toHidden(): org.example.project.scheduler.model.HiddenPanel =
        org.example.project.scheduler.model.HiddenPanel(panel.toPanel(), record)

    private fun SchedulerEditSession.toPersisted(): PersistedEditSession =
        PersistedEditSession(
            cellId = cellId.value,
            renderVia = renderVia?.value,
            draftText = draftText,
            mode = mode.name,
            selectedAssignTaskId = selectedAssignTaskId?.value,
            newTaskDraftId = newTaskDraftId?.value,
            draftTaskIds = draftTaskIds.map { it.value },
            treeBefore = treeBefore.toPersisted(),
            renameTreeBefore = renameTreeBefore?.toPersisted(),
        )

    /** One side of a [TreeDiff]: a partial tree holding only the touched entries present on that side. */
    private fun TreeDiff.side(forward: Boolean): PersistedTreeSnapshot =
        TreeSnapshot(
            cells = if (forward) cells.after else cells.before,
            lists = if (forward) lists.after else lists.before,
            tasks = if (forward) tasks.after else tasks.before,
            titleToTaskIds = emptyMap(),
            nextTaskCounter = if (forward) nextTaskCounterAfter else nextTaskCounterBefore,
            nextCellCounter = if (forward) nextCellCounterAfter else nextCellCounterBefore,
        ).toPersisted()

    /**
     * One side of a [TaskTreesDiff]: the entries created or deleted on it whole, every changed entry as its partial
     * self, the live tree partial, and the full ORDER of the trees (which the partial list cannot carry).
     */
    private fun TaskTreesDiff.side(forward: Boolean): PersistedTaskTreeState =
        PersistedTaskTreeState(
            trees =
                (if (forward) added else removed).map { it.toPersisted() } +
                    changed.map { c ->
                        PersistedTaskTree(
                            id = c.id.value,
                            title = if (forward) c.titleAfter else c.titleBefore,
                            tree = c.tree.side(forward),
                            expanded = (if (forward) c.expanded.added else c.expanded.removed).map { it.value },
                            date = if (forward) c.dateAfter else c.dateBefore,
                        )
                    },
            activeId = (if (forward) activeAfter else activeBefore)?.value,
            nextCounter = if (forward) counterAfter else counterBefore,
            tree = live.side(forward),
            expanded = (if (forward) liveExpanded.added else liveExpanded.removed).map { it.value },
            order = (if (forward) orderAfter else orderBefore).map { it.value },
        )

    private fun TaskTreeEntry.toPersisted(): PersistedTaskTree =
        PersistedTaskTree(
            id = id.value,
            title = title,
            tree = tree.toPersisted(),
            expanded = expanded.map(CellId::value),
            date = dateMillis,
        )

    private fun TaskTreeStateSnapshot.toPersisted(): PersistedTaskTreeState =
        PersistedTaskTreeState(
            trees = trees.map { it.toPersisted() },
            activeId = activeId?.value,
            nextCounter = nextCounter,
            tree = tree.toPersisted(),
            expanded = expanded.map(CellId::value),
        )

    private fun DefaultSubtreeTemplate.toPersisted(): PersistedDefaultSubtree =
        PersistedDefaultSubtree(
            tree = tree.toPersisted(),
            expanded = expanded.map(CellId::value).sorted(),
            boundCells = boundCells.map(CellId::value).sorted(),
        )

    private fun PersistedDefaultSubtree.toTemplate(): DefaultSubtreeTemplate =
        DefaultSubtreeTemplate(
            tree = tree.toSnapshot(),
            expanded = expanded.map(::CellId).toSet(),
            boundCells = boundCells.map(::CellId).toSet(),
        )

    private fun TreeSnapshot.toPersisted(): PersistedTreeSnapshot =
        PersistedTreeSnapshot(
            lists =
                lists.values.map {
                    PersistedList(
                        it.id.value,
                        it.parentCellId?.value,
                        it.cellIds.map(CellId::value),
                        it.weightColumns,
                        it.optionalTaskIds.map(TaskId::value),
                        it.optionalTaskValues.mapKeys { (taskId, _) -> taskId.value },
                        it.defaultWeights,
                    )
                },
            cells =
                cells.values.map {
                    PersistedCell(it.id.value, it.parentListId.value, it.taskId?.value, it.priorityWeights, it.categoryIds.map(CategoryId::value), it.weightFormula, it.presenceFormula)
                },
            tasks =
                tasks.values.map {
                    PersistedTask(
                        id = it.id.value,
                        title = it.title,
                        childTaskIds = it.childTaskIds.map(TaskId::value),
                        occurrences = it.occurrences.map(CellId::value),
                        childListId = it.childListId?.value,
                        minimumMinutes = it.minimumMinutes,
                        minimumFormula = it.minimumFormula,
                        inputValues = it.inputValues,
                        record = it.record.map { r -> PersistedTimeRange(r.startEpochMillis, r.endEpochMillis) },
                        scheduleUnit = it.scheduleUnit.map { e -> PersistedScheduleUnitEntry(e.title, e.spanMinutes) },
                        text = it.text,
                        // Written for an OLDER build's benefit: it has no `resilience` field, so the derived
                        // on-screen reading is the only thing that still tells it where the task may run.
                        onScreen = it.onScreen,
                        doableDuringBreak = false,
                        resilience = it.resilience,
                        categoryIds = it.categoryIds.map(CategoryId::value),
                        pendingDefaultSubtree = it.pendingDefaultSubtree.map(CellListId::value),
                        lastTreePath = it.lastTreePath,
                        fulfilment = it.fulfilment.entries.sortedBy { e -> e.key.value }.associate { e -> e.key.value to e.value },
                    )
                },
            nextTaskCounter = nextTaskCounter,
            nextCellCounter = nextCellCounter,
        )

    private fun PersistedState.toState(): SchedulerState {
        val resolvedNextCellCounter =
            nextCellCounter ?: SchedulerState.deriveNextCellCounter(cells.map { CellId(it.id) })
        // PRD §4 Default sub-tree — resolved before the state is built because migrating the pre-1.6.0
        // shape mints ids, which the account's counters then have to be pushed past (below).
        val migratedDefaultSubtree =
            defaultSubtreeTree?.let {
                DefaultSubtreeTemplate(
                    tree = it.toSnapshot(),
                    expanded = defaultSubtreeExpanded.map(::CellId).toSet(),
                    boundCells = defaultSubtreeBoundCells.map(::CellId).toSet(),
                )
            }
                ?: if (defaultSubtree.isEmpty()) {
                    DefaultSubtreeTemplate.empty()
                } else {
                    migrateDefaultSubtreeNodes(defaultSubtree, nextTaskCounter, resolvedNextCellCounter)
                }
        val tasks =
            tasks.associate { p ->
                TaskId(p.id) to
                    Task(
                        id = TaskId(p.id),
                        title = p.title,
                        childTaskIds = p.childTaskIds.map(::TaskId),
                        occurrences = p.occurrences.map(::CellId),
                        childListId = p.childListId?.let(::CellListId),
                        minimumMinutes = p.minimumMinutes,
                        minimumFormula = p.minimumFormula,
                        inputValues = org.example.project.scheduler.domain.TaskInputDomain.normalizedValues(p.inputValues),
                        record = p.record.map { TaskTimeRange(it.start, it.end) },
                        scheduleUnit = p.scheduleUnit.map { ScheduleUnitEntry(it.title, it.spanMinutes) },
                        text = p.text,
                        resilience = decodeResilience(p),
                        categoryIds = p.categoryIds.map(::CategoryId).distinct(),
                        pendingDefaultSubtree = p.pendingDefaultSubtree.map(::CellListId),
                        lastTreePath = p.lastTreePath,
                        fulfilment = decodeFulfilment(p),
                    )
            }
        val cells =
            cells.associate { p ->
                CellId(p.id) to
                    Cell(
                        id = CellId(p.id),
                        parentListId = CellListId(p.parentListId),
                        taskId = p.taskId?.let(::TaskId),
                        priorityWeights = p.priorityWeights,
                        categoryIds = p.categoryIds.distinct().map(::CategoryId),
                        weightFormula = p.weightFormula,
                        presenceFormula = p.presenceFormula,
                    )
            }
        val lists =
            lists.associate { p ->
                CellListId(p.id) to
                    CellList(
                        id = CellListId(p.id),
                        parentCellId = p.parentCellId?.let(::CellId),
                        cellIds = p.cellIds.map(::CellId),
                        weightColumns = p.weightColumns,
                        defaultWeights = p.defaultWeights,
                        optionalTaskIds = p.optionalTaskIds.map(::TaskId).toSet(),
                        optionalTaskValues = p.optionalTaskValues.mapKeys { (taskId, _) -> TaskId(taskId) },
                    )
            }
        // PRD §5: a rule's scope is a CELL, and a payload written when it was a task names one — so the
        // tree has to be walkable before the categories are decoded, to resolve that task to its first
        // occurrence. Only the four fields that walk reads are filled in.
        val scopeSource =
            SchedulerState(
                rootListId = CellListId(rootListId),
                lists = lists,
                cells = cells,
                tasks = tasks,
                titleToTaskIds = emptyMap(),
                expanded = emptySet(),
                selection = SchedulerSelection(main = null, selected = emptySet(), rangeAnchor = null, renderVia = null),
            )
        return SchedulerState(
            rootListId = CellListId(rootListId),
            lists = lists,
            cells = cells,
            tasks = tasks,
            titleToTaskIds = SchedulerDomain.buildTitleIndex(tasks),
            expanded = expanded.map(::CellId).toSet(),
            // A payload written before the task-tree selector existed decodes to no trees and an unnamed
            // live tree — exactly the state a fresh account starts in, so no migration is needed.
            taskTrees = taskTrees.map { it.toEntry() },
            activeTaskTreeId = activeTaskTreeId?.let(::TaskTreeId),
            nextTaskTreeCounter = nextTaskTreeCounter,
            selection =
                SchedulerSelection(
                    main = selectionMain?.let(::CellId),
                    selected = selectionSelected.map(::CellId).toSet(),
                    rangeAnchor = selectionRangeAnchor?.let(::CellId),
                    renderVia = selectionRenderVia?.let(::CellId),
                ),
            // Ids are handed out from one counter but live in every tree, the template included — so the
            // counters clear whatever the template holds, or the live tree could re-mint an id it uses.
            nextTaskCounter = maxOf(nextTaskCounter, migratedDefaultSubtree.tree.nextTaskCounter),
            nextCellCounter =
                maxOf(resolvedNextCellCounter, migratedDefaultSubtree.tree.nextCellCounter),
            editSession = editSession?.toSession(),
            // (a run an older build held for a line still at a screen in a night: no rule reads the devices' mode any more)
            panels =
                panels.filterNot { it.id.startsWith(SchedulerDomain.LINE_BRANCH_ID_PREFIX) }.map {
                    TaskPanel(
                        id = it.id,
                        taskId = it.taskId?.let(::TaskId),
                        title = PeriodKinds.migrateStoredTitle(it.title),
                        startEpochMillis = it.start,
                        endEpochMillis = it.end,
                        pinned = it.pinned,
                        // PRD §8: reconstruct [pins] from the persisted [pinned] (the only wired pin).
                        pins = PanelPins(existence = it.pinned),
                        auto = it.auto,
                        layoutWeight = it.layoutWeight,
                        presence = it.presence,
                        chore = it.chore,
                        checked = it.checked,
                        screenBreak = it.screenBreak,
                        sleep = it.sleep,
                        noScreen = it.noScreen,
                        inactivity = it.inactivity,
                        conductedBreak = it.conductedBreak,
                        periodKind = it.periodKind,
                        periodUnpinned = it.periodUnpinned,
                        statedAtMillis = it.statedAtMillis,
                        categoryIds = it.panelCategoryIds.distinct().map(::CategoryId),
                        repeat = PanelRepeat.of(it.repeatEveryDays, it.repeatUntil, it.repeatSkipped.toSet()),
                        heldAtLine = it.heldAtLine.map { r -> TaskTimeRange(r.start, r.end) },
                        tmLevel = it.tmLevel,
                        tmOrigin = it.tmOrigin,
                        tmShare = it.tmShare,
                        saidAtMillis = it.saidAtMillis,
                        tmFill = it.tmFill,
                        patternOrigin = it.patternOrigin,
                        tmLeft = it.tmLeft.map { r -> TaskTimeRange(r.start, r.end) },
                    )
                },
            hiddenPanels = hiddenPanels.map { it.toHidden() },
            nextPanelCounter = nextPanelCounter,
            automaticSchedule = automaticSchedule,
            soundVolume = soundVolume,
            // Healed on the way in: a value out of its bounds (or not a number) is not a balance.
            minimumTimeWeight = org.example.project.scheduler.state.minimumTimeWeightOf(minimumTimeWeight),
            // Healed on the way in, as the field clamps it: never above a tenth of the free tier.
            serverDatabaseLimitBytes = org.example.project.scheduler.domain.ServerBudget.serverLimitOf(serverDatabaseLimitBytes),
            deviceDatabaseLimitBytes = org.example.project.scheduler.domain.ServerBudget.deviceLimitOf(deviceDatabaseLimitBytes),
            chores = SchedulerDomain.assignReminderIds(
                chores.map { it.toChoreEntry() },
            ),
            // PRD §18 Alarms: a payload written before alarms existed decodes to an empty list; a row whose
            // id was somehow blank gets one minted here (the same healing the reminders get above).
            alarms = AlarmDomain.assignAlarmIds(alarms.map { it.toAlarmEntry() }),
            // PRD §18 Timers: a payload written before timers existed decodes to an empty list. Every row
            // is healed on the way in (docs/invariants/persistence.md: decode heals a shape an older build wrote rather than
            // surfacing it) — a blank id gets one minted, and a row holding BOTH run fields keeps only the
            // instant it is due at.
            timers = TimerDomain.assignTimerIds(timers.map { it.toTimerEntry() }).map(TimerDomain::healed),
            workplaceSetups = workplaceSetups.map { it.toWorkplaceSetup() },
            // User rule 2026-11-25: a row naming no context, or with no configuration, is no default: dropped.
            contextDefaults = contextDefaults.filter { it.id.isNotBlank() && it.config.isNotBlank() }
                .distinctBy { it.id }.map { org.example.project.scheduler.domain.ContextDefault(it.id, it.config) },
            mdElements = mdElements.map { it.toMdElement() },
            audios = audios.map { it.toAudio() },
            playlists = playlists.map { it.toPlaylist() },
            presenceEvolutions = presenceEvolutions.map { it.toPresenceEvolution() },
            elementLinks = elementLinks.map { it.toElementLink() },
            // New 2026-11-29: a payload written before has none; the history still dates what it holds (`categoryGivenAt`).
            categoryTimes = categoryTimes.filter { it.id.isNotBlank() }.distinctBy { it.id }
                .map { org.example.project.scheduler.domain.CategoryTime(it.id, it.atMillis) },
            // New 2026-11-29: a payload written before has none — every press does what the app does.
            pressBindings = pressBindings.filter { it.id.isNotBlank() && it.element.isNotBlank() }.distinctBy { it.id }.map { it.toPressBinding() },
            // New 2026-12-16: a payload written before has none — each device publishes its windows again as it starts.
            // A row naming no device or no window is healed away.
            deviceWindows = deviceWindows
                .filter { it.id.substringBefore('/', "").isNotEmpty() && it.id.substringAfter('/', "").isNotEmpty() }
                .distinctBy { it.id }.map { it.toDeviceWindow() },
            // New 2026-12-16: a payload written before has none.
            heldValues = org.example.project.scheduler.domain.ElementDefaults.healedHeld(heldValues),
            // New 2026-12-16: a payload written before has none; each level healed to settings only, as level 1 is.
            defaultLevels = org.example.project.scheduler.domain.DefaultLevels.healed(
                defaultLevels.map { p ->
                    org.example.project.scheduler.domain.DefaultLevel(
                        p.level, p.kind,
                        alarm = p.alarm?.toAlarmEntry()?.let(NewElementDefaults::alarmDefaults),
                        alarmTimes = p.alarmTimes?.toNewElementTimes(),
                        timer = p.timer?.toTimerEntry()?.let(NewElementDefaults::timerDefaults),
                        reminder = p.reminder?.toChoreEntry()?.let(NewElementDefaults::reminderDefaults),
                        reminderTimes = p.reminderTimes?.toNewElementTimes(),
                        quota = p.quota?.toQuotaEntry()?.let(NewElementDefaults::quotaDefaults),
                        workplace = p.workplace?.toWorkplaceSetup()?.let(NewElementDefaults::workplaceDefaults),
                        task = p.task?.toNewTaskDefaults(),
                    )
                },
            ),
            // New 2026-12-16: a payload written before has none. A row written before 2026-12-30 said both ways.
            associations = org.example.project.scheduler.domain.Associations.healed(
                associations.flatMap {
                    if (it.oneWay) listOf(org.example.project.scheduler.domain.ElementAssociation(it.a, it.b, it.rank))
                    else org.example.project.scheduler.domain.Associations.eachOther(it.a, it.b)
                },
            ),
            // New 2026-12-30: a payload written before has none.
            elementLists = org.example.project.scheduler.domain.ElementLists.healed(
                elementLists.map { org.example.project.scheduler.domain.ElementList(it.id, it.element, it.title, it.members) },
            ),
            // New 2026-12-28: a payload written before has neither.
            elementCategories = org.example.project.scheduler.domain.ElementCategories.healedCategories(elementCategories.map { it.toElementLink() }),
            categorySubLists = org.example.project.scheduler.domain.ElementCategories.healedSubLists(
                categorySubLists.map { org.example.project.scheduler.domain.CategorySubListMember(it.element, it.list) },
            ),
            // New 2026-12-31: a payload written before has none. A kind this build does not know is left out.
            graphRules = org.example.project.scheduler.domain.GraphRules.healed(graphRules.mapNotNull { it.toGraphRule() }),
            // New 2026-12-29: a payload written before has none.
            elementPriorities = org.example.project.scheduler.domain.ElementPriorities.healed(
                elementPriorities.map { org.example.project.scheduler.domain.ElementPriority(it.element, it.share) },
            ),
            // New 2026-12-28: a payload written before has none.
            categoryPriorities = categoryPriorities.filter { it.task.isNotBlank() && it.relativeTo.isNotBlank() && it.share.isFinite() }
                .map { org.example.project.scheduler.domain.CategoryPriority(TaskId(it.task), TaskId(it.relativeTo), it.share.coerceIn(0.0, 1.0)) }.distinctBy { it.id },
            // New 2026-12-16: a payload written before has none; a mode this build does not know reads as a plain row.
            displayModes = org.example.project.scheduler.domain.ElementDisplayModes.healed(
                displayModes.mapNotNull { p ->
                    org.example.project.scheduler.domain.DisplayMode.entries.firstOrNull { it.name == p.mode }
                        ?.let { org.example.project.scheduler.domain.ElementDisplayMode(p.element, it) }
                },
            ),
            // PRD §18 Chronos: a payload written before chronos existed decodes to an empty list; every row healed.
            chronos = ChronoDomain.assignChronoIds(chronos.map { it.toChronoEntry() }).map(ChronoDomain::healed),
            // Quotas: a payload written before quotas existed decodes to an empty list; every row healed.
            quotas = QuotaDomain.assignQuotaIds(quotas.map { it.toQuotaEntry() }).map(QuotaDomain::healed),
            // PRD §5: a payload written before the relative-priority window existed decodes to no pins.
            relativePriorityPins =
                relativePriorityPins
                    .filter { it.cellIds.isNotEmpty() }
                    .associate { entry ->
                        RelativePriorityPinKey(TaskId(entry.taskId), TaskId(entry.relativeTo)) to
                            entry.cellIds.map(::CellId).toSet()
                    },
            // PRD §5: a payload written before the weight-table pins were KEPT decodes to none — which is
            // exactly what that build did (a pin died with the window it was set in). An empty table entry
            // is dropped rather than stored, and a negative column is a shape no build wrote.
            priorityWeightPins =
                priorityWeightPins
                    .mapNotNull { entry ->
                        val fields =
                            entry.fields
                                .filter { it.column >= 0 }
                                .map { PriorityWeightPin(it.cellId.takeIf(String::isNotEmpty)?.let(::CellId), it.column) }
                                .toSet()
                        if (fields.isEmpty()) null else CellListId(entry.listId) to fields
                    }
                    .toMap(),
            // PRD §5: a payload written before the task-relations window existed decodes to no pairs — and
            // an empty mark is KEPT, since its mere existence is the window's "opened, never changed" fact.
            taskRelations =
                taskRelations.associate { entry ->
                    TaskRelationKey(TaskId(entry.taskId), TaskId(entry.relativeTo)) to
                        TaskRelationMark(
                            kept = entry.kept,
                            retargeted = entry.retargeted,
                            hidden = entry.hidden,
                        )
                },
            // A payload written before links existed holds none (its trees' shared ids are linked by being the same);
            // a link to itself says nothing and is dropped, and a task linked twice keeps its last link.
            taskLinks =
                taskLinks.filter { it.id.isNotBlank() && it.linkedTo.isNotBlank() && it.id != it.linkedTo }
                    .associateBy { it.id }.values
                    .map { org.example.project.scheduler.model.TaskLink(TaskId(it.id), TaskId(it.linkedTo)) },
            showScreenBreaks = showScreenBreaks,
            // Healed into [0, 1]: an older payload has none (its time limit is ignored), a hand-edited one may hold anything.
            // None, or not a number, is the device's automatic `q` (2026-11-30) — so a payload that held the old fixed
            // default (written as no field) now follows the device.
            planResources = planResources?.takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0),
            soundMuted = soundMuted,
            popupsFarFromBottomRight = popupsFarFromBottomRight,
            // Healed on the way in: a crossing of a panel the state no longer holds is dropped, and an empty stretch too.
            periodCrossings = periodCrossings
                .filter { stored -> panels.any { it.id == stored.panelId } }
                .associate { stored ->
                    stored.panelId to org.example.project.scheduler.state.PeriodCrossing(
                        stored.sinceMillis ?: Long.MIN_VALUE,
                        stored.ranges.filter { it.end > it.start }.map { TaskTimeRange(it.start, it.end) },
                    )
                },
            showReminders = showReminders,
            calendarDayMode = calendarDayMode,
            notificationVoiceEnabled = lookAwayVoiceEnabled,
            notificationsEnabled = notificationsEnabled,
            // PRD §4: three generations, all readable. A payload written before the "Default sub-tree"
            // window existed decodes to the empty template and the policy off — exactly the behaviour it
            // had. One written while the template was a tree of titles is MIGRATED into the real tree the
            // app now stores (ids minted past the account's own counters). One written since simply
            // decodes.
            defaultSubtree = migratedDefaultSubtree,
            defaultSubtreeEnabled = defaultSubtreeEnabled,
            bedtimeDevices = bedtimeDevicesNamed(bedtimeDevices),
            // PRD §13: a payload written before the account-wide deep-copy depth existed decodes to the
            // default the window used to open on, and a hand-edited out-of-range one is healed into range.
            deepCopyMaxDepth = deepCopyMaxDepth.coerceIn(SchedulerDomain.DEEP_COPY_DEPTH_RANGE),
            deepCopyUnlimited = deepCopyUnlimited,
            copyIncludeIds = copyIncludeIds,
            copyPriorityTables = copyPriorityTables,
            copyIncludeText = copyIncludeText,
            copyIncludePriorityPercentages = copyIncludePriorityPercentages,
            copyIncludeMinimumTime = copyIncludeMinimumTime,
            copyIncludeTitles = copyIncludeTitles,
            copyExcludeTitle = copyExcludeTitle,
            // PRD §14/§18: healed to settings only — no id, name, time of day or run survives in a default.
            newAlarmDefaults =
                newAlarmDefaults?.toAlarmEntry()?.let(NewElementDefaults::alarmDefaults) ?: NewElementDefaults.ALARM,
            newTimerDefaults =
                newTimerDefaults?.toTimerEntry()?.let(NewElementDefaults::timerDefaults) ?: NewElementDefaults.TIMER,
            newQuotaDefaults =
                newQuotaDefaults?.toQuotaEntry()?.let(NewElementDefaults::quotaDefaults) ?: NewElementDefaults.QUOTA,
            newWorkplaceDefaults =
                newWorkplaceDefaults?.toWorkplaceSetup()?.let(NewElementDefaults::workplaceDefaults) ?: NewElementDefaults.WORKPLACE,
            newReminderDefaults =
                newReminderDefaults?.toChoreEntry()?.let(NewElementDefaults::reminderDefaults)
                    ?: NewElementDefaults.REMINDER,
            newAlarmTimes = newAlarmTimes?.toNewElementTimes() ?: NewElementDefaults.ALARM_TIMES,
            newReminderTimes = newReminderTimes?.toNewElementTimes() ?: NewElementDefaults.REMINDER_TIMES,
            newTaskDefaults = newTaskDefaults?.toNewTaskDefaults() ?: org.example.project.scheduler.domain.NewTaskDefaults.DEFAULT,
            appSeeded = appSeeded.filter { it.isNotBlank() }.toSet(),
            // PRD §7 Keyboard shortcuts: a payload written before the window could rebind anything has no
            // entries at all, which is exactly "every chord is the one it ships with". A row naming a
            // shortcut or a key this build does not have is DROPPED rather than surfaced (that shortcut
            // falls back to its default), and so is one the rules would refuse — decode heals what an older
            // or hand-edited payload holds, it never hands the claim a chord the app would not accept.
            shortcutBindings = shortcutBindings.toShortcutBindings(),
            // A blank or built-in name is not a kind; duplicates collapse. A payload written
            // before kinds existed decodes to the two built-ins alone, which is right — an account that
            // defined no kind has none.
            // Migrated FIRST, then filtered: the two legacy names are built-ins under their new spellings,
            // and a payload holding one would otherwise pass `isUserDefined` and turn into an account-defined
            // kind that duplicates a built-in.
            periodKinds = decodedPeriodKinds(),
            userRules = userRules,
            // A payload written before the period edit window had these holds none: every kind at its default.
            // Heals what an older or hand-edited payload may hold — a style for a kind the account does not
            // have, a companion naming one, a kind named as its own companion, a drawing this build does not
            // know (the kind's default drawing instead).
            // The screen breaks' kinds too: a setting of theirs (their notifications) is the account's like any other.
            periodKindStyles = periodKindStyles.toPeriodKindStyles(PeriodKinds.BUILT_IN + PeriodKinds.BREAK_KINDS + decodedPeriodKinds()),
            // Heals a rule naming a kind the account does not hold (the kind is dropped from it), and a rule left with
            // nothing on either side (dropped). A payload written before 2026-10-01 has its "always present with it"
            // sets folded into rules.
            periodCombinations =
                decodePeriodCombinations(
                    periodCombinations,
                    periodKindStyles,
                    PeriodKinds.BUILT_IN + PeriodKinds.BREAK_KINDS + decodedPeriodKinds(),
                ),
            // PRD §5: a blank-titled category is dropped (a category is named by its title; a blank one
            // could never be typed or picked), duplicate ids collapse, and a rule's share is healed into
            // `[0, 1]` — decode heals what an older or hand-edited payload holds rather than surfacing it.
            // A second rule about one scope is dropped too: at most one rule per scope is the invariant
            // `SetCategoryRule` keeps, and two would be the plainest contradiction there is.
            categories = categories.toCategories(scopeSource),
            // Never lowered: an id already handed out must not be minted again, so the counter clears
            // whatever the payload's own categories used even if the field itself is missing or stale.
            nextCategoryCounter =
                maxOf(nextCategoryCounter, categories.maxOfOrNull { categoryIdSuffix(it.id) + 1 } ?: 0),
            // By name: the five focus targets an older build wrote are all windows of the list, and a name this
            // build does not know is the tree.
            focusedWindow = windowNamed(focusedWindow) ?: HistoryWindow.Tree,
            // Only with the window it was written with: a name this build does not know is the tree itself.
            focusedInstance = if (windowNamed(focusedWindow) != null) focusedInstance else "",
            histories = histories?.toHistories() ?: SchedulerHistories(),
            sleep = sleep?.toSleepSchedule(),
            sleepingUntilMillis = sleepingUntilMillis,
            sleepingSinceMillis = sleepingSinceMillis,
            blinkSets = org.example.project.scheduler.domain.BlinkSet.kept(blinkSets.orEmpty() + listOfNotNull(lastBlinkSetMillis)),
            eyeGoals = org.example.project.scheduler.domain.EyeGoals.normalized(eyeGoals?.goals?.toEyeGoals()),
            blinkGoal = blinkGoal?.toBlinkGoal() ?: BlinkGoal(),
            modeSwitches = modeSwitches,
            modeActions = modeActions,
            // PRD §7 "Switch task": both halves are needed for a refusal to mean anything, so a payload
            // written before the button existed — or a half-written one — decodes to "nothing outstanding".
            forcedSwitch =
                forcedSwitchTaskId?.let { id ->
                    forcedSwitchAtMillis?.let { at -> ForcedTaskSwitch(TaskId(id), at) }
                },
            // PRD §13 "start this task now": same two-halves rule as the refusal above.
            forcedStart =
                forcedStartTaskId?.let { id ->
                    forcedStartAtMillis?.let { at -> ForcedTaskStart(TaskId(id), at) }
                },
            notificationLog =
                notificationLog.map { entry ->
                    NotificationLogEntry(
                        entry.timeMillis,
                        entry.title,
                        entry.message,
                        entry.cue?.let { name -> VoiceCue.entries.firstOrNull { it.name == name } },
                        entry.spoken,
                    )
                },
            supabaseUsageLog =
                supabaseUsageLog.map {
                    SupabaseUsageEntry(it.timeMillis, it.resource, it.operation, it.requestBytes, it.responseBytes, it.status)
                },
        )
    }

    private fun PersistedHistories.toHistories(): SchedulerHistories =
        SchedulerHistories(
            edit = edit.toHistory(),
            selection = selection.toHistory(),
            calendar = calendar.toHistory(),
            main = main.toHistory(),
            windowNav = windowNav.toHistory(),
            searchText = searchText.toHistory(),
        ).withSearchTextApart()

    private fun PersistedHistory.toHistory(): SchedulerHistory =
        SchedulerHistory(
            pointer = pointer,
            units =
                units.map { u ->
                    HistoryUnit(
                        timeMillis = u.timeMillis,
                        chronoId = u.chronoId,
                        delta = u.delta.toDelta(),
                        debugTainted = u.debugTainted,
                        window = u.window?.let { name ->
                            windowNamed(name)
                        },
                    )
                },
        )

    private fun PersistedSelection.toSelection(): SchedulerSelection =
        SchedulerSelection(
            main = main?.let(::CellId),
            selected = selected.map(::CellId).toSet(),
            rangeAnchor = rangeAnchor?.let(::CellId),
            renderVia = renderVia?.let(::CellId),
        )

    private fun PersistedDelta.toDelta(): Delta =
        when (this) {
            is PersistedDelta.TreeMutation ->
                TreeMutationDelta(
                    before.toSnapshot(), after.toSnapshot(), label,
                    draftTaskIds.takeIf { it.isNotEmpty() }?.let { ids -> EditDrafts(ids.mapTo(LinkedHashSet(), ::TaskId), baseTaskId?.let(::TaskId)) },
                )
            is PersistedDelta.EmptyCells ->
                EmptyCellsDelta(
                    treeBefore.toSnapshot(),
                    treeAfter.toSnapshot(),
                    selectionBefore.toSelection(),
                    selectionAfter.toSelection(),
                )
            is PersistedDelta.SetSelection -> SetSelectionDelta(before.toSelection(), after.toSelection())
            is PersistedDelta.Focus ->
                FocusDelta(
                    windowNamed(before) ?: HistoryWindow.Tree,
                    windowNamed(after) ?: HistoryWindow.Tree,
                    beforeInstance,
                    afterInstance,
                )
            // A window this build does not know cannot be put back: the unit decodes to a selection of nothing.
            is PersistedDelta.ViewSelection ->
                ViewSelectionDelta(
                    windowNamed(window) ?: HistoryWindow.Tree, before.toSelection(), after.toSelection(),
                    section, beforeList?.let(::CellListId), afterList?.let(::CellListId),
                )
            is PersistedDelta.WindowSelection ->
                WindowSelectionDelta(windowNamed(window) ?: HistoryWindow.Tree, instance, before, after)
            is PersistedDelta.Panels ->
                PanelDelta(
                    before.map { it.toPanel() },
                    after.map { it.toPanel() },
                    label,
                    RecordChanges(added = recordAdded.toRecordRanges(), removed = recordRemoved.toRecordRanges()),
                    EntryChanges(
                        hiddenBefore.orEmpty().associate { it.id to it.toHidden() },
                        hiddenAfter.orEmpty().associate { it.id to it.toHidden() },
                    ),
                )
            is PersistedDelta.ToggleExpand -> ToggleExpandDelta(CellId(cellId))
            is PersistedDelta.SetExpanded ->
                SetExpandedDelta(before.map { CellId(it) }.toSet(), after.map { CellId(it) }.toSet())
            is PersistedDelta.TaskTrees ->
                TaskTreeDelta(
                    TaskTreesDiff.of(before.toTaskTreeState(), after.toTaskTreeState()).let { diff ->
                        diff.copy(
                            orderBefore = before.order?.map(::TaskTreeId) ?: diff.orderBefore,
                            orderAfter = after.order?.map(::TaskTreeId) ?: diff.orderAfter,
                        )
                    },
                    label,
                )
            is PersistedDelta.DefaultSubtreeUnit ->
                DefaultSubtreeDelta(
                    before.toTemplate(),
                    after.toTemplate(),
                    label,
                    // Absent in every unit written before the live half existed: such a unit moved only the
                    // template, so an empty diff is exactly what it meant.
                    liveBefore = liveBefore?.toSnapshot(),
                    liveAfter = liveAfter?.toSnapshot(),
                )
            is PersistedDelta.Record ->
                RecordDelta(
                    before.mapKeys { TaskId(it.key) }.mapValues { e -> e.value.map { TaskTimeRange(it.start, it.end) } },
                    after.mapKeys { TaskId(it.key) }.mapValues { e -> e.value.map { TaskTimeRange(it.start, it.end) } },
                    byUser,
                )
            is PersistedDelta.Sleep ->
                SleepDelta(
                    before?.toSleepSchedule(),
                    after.toSleepSchedule(),
                )
            is PersistedDelta.Alarms ->
                // Healed on the way in like the live list is: an older build's row keeps ringing the way it
                // did, and a blank id gets one, so an undo can never install a shape the invariants forbid.
                AlarmsDelta(
                    AlarmDomain.assignAlarmIds(before.map { it.toAlarmEntry() }),
                    AlarmDomain.assignAlarmIds(after.map { it.toAlarmEntry() }),
                )
            is PersistedDelta.Timers ->
                TimersDelta(
                    TimerDomain.assignTimerIds(before.map { it.toTimerEntry() }).map(TimerDomain::healed),
                    TimerDomain.assignTimerIds(after.map { it.toTimerEntry() }).map(TimerDomain::healed),
                )
            is PersistedDelta.ElementLinks -> ElementLinksDelta(before.map { it.toElementLink() }, after.map { it.toElementLink() })
            is PersistedDelta.PressBindings -> PressBindingsDelta(before.map { it.toPressBinding() }, after.map { it.toPressBinding() })
            is PersistedDelta.TreeAndMd -> TreeAndMdDelta(tree.toDelta() as TreeMutationDelta, md.toDelta() as MdElementsDelta)
            is PersistedDelta.Composite -> CompositeDelta(parts.map { it.toDelta() }, label)
            is PersistedDelta.MdElements -> MdElementsDelta(before.map { it.toMdElement() }, after.map { it.toMdElement() })
            is PersistedDelta.PresenceEvolutions ->
                PresenceEvolutionsDelta(before.map { it.toPresenceEvolution() }, after.map { it.toPresenceEvolution() })
            is PersistedDelta.Audios -> org.example.project.scheduler.state.AudiosDelta(before.map { it.toAudio() }, after.map { it.toAudio() })
            is PersistedDelta.Playlists -> org.example.project.scheduler.state.PlaylistsDelta(before.map { it.toPlaylist() }, after.map { it.toPlaylist() })
            is PersistedDelta.WorkplaceSetups ->
                WorkplaceSetupsDelta(before.map { it.toWorkplaceSetup() }, after.map { it.toWorkplaceSetup() })
            is PersistedDelta.ContextDefaults ->
                ContextDefaultsDelta(
                    before.map { org.example.project.scheduler.domain.ContextDefault(it.id, it.config) },
                    after.map { org.example.project.scheduler.domain.ContextDefault(it.id, it.config) },
                )
            is PersistedDelta.Chronos ->
                ChronosDelta(
                    ChronoDomain.assignChronoIds(before.map { it.toChronoEntry() }).map(ChronoDomain::healed),
                    ChronoDomain.assignChronoIds(after.map { it.toChronoEntry() }).map(ChronoDomain::healed),
                )
            is PersistedDelta.Quotas ->
                QuotasDelta(
                    QuotaDomain.assignQuotaIds(before.map { it.toQuotaEntry() }).map(QuotaDomain::healed),
                    QuotaDomain.assignQuotaIds(after.map { it.toQuotaEntry() }).map(QuotaDomain::healed),
                )
            is PersistedDelta.ShortcutBindings ->
                ShortcutBindingDelta(before.toShortcutBindings(), after.toShortcutBindings())
            is PersistedDelta.External -> ExternalDelta(key, before, after, label, runStart = runStart)
            is PersistedDelta.Settings ->
                SettingsDelta(
                    label = label,
                    kinds = if (kindsBefore != null && kindsAfter != null) kindsBefore to kindsAfter else null,
                    styles = EntryChanges(stylesBefore.associate { it.id to it.toStyle() }, stylesAfter.associate { it.id to it.toStyle() }),
                    combinations =
                        EntryChanges(
                            combinationsBefore.associate { it.id to it.toCombinationAsWritten() },
                            combinationsAfter.associate { it.id to it.toCombinationAsWritten() },
                        ),
                    categories =
                        EntryChanges(
                            categoriesBefore.associate { CategoryId(it.id) to it.toCategoryAsWritten() },
                            categoriesAfter.associate { CategoryId(it.id) to it.toCategoryAsWritten() },
                        ),
                    notifications = if (notificationsBefore != null && notificationsAfter != null) notificationsBefore to notificationsAfter else null,
                    voice = if (voiceBefore != null && voiceAfter != null) voiceBefore to voiceAfter else null,
                    tree = if (treeBefore != null && treeAfter != null) TreeDiff.of(treeBefore.toSnapshot(), treeAfter.toSnapshot()) else null,
                    panels =
                        EntryChanges(
                            panelsBefore.associate { it.id to it.toPanel() },
                            panelsAfter.associate { it.id to it.toPanel() },
                        ),
                    values = EntryChanges(valuesBefore, valuesAfter),
                )
            PersistedDelta.NoOp -> NoOpDelta
        }

    private fun PersistedPanel.toPanel(): TaskPanel =
        TaskPanel(
            id = id,
            taskId = taskId?.let(::TaskId),
            // The "I'm away" kinds' titles before their 2026-09-30 rename ([PeriodKinds.migrateStoredTitle]).
            title = PeriodKinds.migrateStoredTitle(title),
            startEpochMillis = start,
            endEpochMillis = end,
            pinned = pinned,
            // PRD §8: reconstruct [pins] from the persisted [pinned] (the only wired pin).
            pins = PanelPins(existence = pinned),
            auto = auto,
            layoutWeight = layoutWeight,
            presence = presence,
            chore = chore,
            checked = checked,
            screenBreak = screenBreak,
            sleep = sleep,
            noScreen = noScreen,
            inactivity = inactivity,
            conductedBreak = conductedBreak,
            // Healed here as well as in `restrictiveKind`, so the STATE holds the current spelling rather
            // than re-deriving it at every read: the two legacy names, and `sleep` telling apart the two
            // kinds the README's one grey kind became ([PeriodKinds.migrateStoredKind]).
            periodKind = PeriodKinds.migrateStoredKind(periodKind, sleep),
            periodUnpinned = periodUnpinned,
            statedAtMillis = statedAtMillis,
            categoryIds = panelCategoryIds.distinct().map(::CategoryId),
            repeat = PanelRepeat.of(repeatEveryDays, repeatUntil, repeatSkipped.toSet()),
            heldAtLine = heldAtLine.map { TaskTimeRange(it.start, it.end) },
            tmLevel = tmLevel,
            tmOrigin = tmOrigin,
            tmShare = tmShare,
            saidAtMillis = saidAtMillis,
            tmFill = tmFill,
            patternOrigin = patternOrigin,
            tmLeft = tmLeft.map { TaskTimeRange(it.start, it.end) },
        )

    private fun PersistedTaskTree.toEntry(): TaskTreeEntry =
        TaskTreeEntry(
            id = TaskTreeId(id),
            title = title,
            tree = tree.toSnapshot(),
            expanded = expanded.map(::CellId).toSet(),
            dateMillis = date,
        )

    private fun PersistedTaskTreeState.toTaskTreeState(): TaskTreeStateSnapshot =
        TaskTreeStateSnapshot(
            trees = trees.map { it.toEntry() },
            activeId = activeId?.let(::TaskTreeId),
            nextCounter = nextCounter,
            tree = tree.toSnapshot(),
            expanded = expanded.map(::CellId).toSet(),
        )

    private fun PersistedTreeSnapshot.toSnapshot(): TreeSnapshot {
        val tasks =
            tasks.associate { p ->
                TaskId(p.id) to
                    Task(
                        id = TaskId(p.id),
                        title = p.title,
                        childTaskIds = p.childTaskIds.map(::TaskId),
                        occurrences = p.occurrences.map(::CellId),
                        childListId = p.childListId?.let(::CellListId),
                        minimumMinutes = p.minimumMinutes,
                        minimumFormula = p.minimumFormula,
                        inputValues = org.example.project.scheduler.domain.TaskInputDomain.normalizedValues(p.inputValues),
                        record = p.record.map { TaskTimeRange(it.start, it.end) },
                        scheduleUnit = p.scheduleUnit.map { ScheduleUnitEntry(it.title, it.spanMinutes) },
                        text = p.text,
                        resilience = decodeResilience(p),
                        categoryIds = p.categoryIds.map(::CategoryId).distinct(),
                        pendingDefaultSubtree = p.pendingDefaultSubtree.map(::CellListId),
                        lastTreePath = p.lastTreePath,
                        fulfilment = decodeFulfilment(p),
                    )
            }
        val cells =
            cells.associate { p ->
                CellId(p.id) to
                    Cell(
                        id = CellId(p.id),
                        parentListId = CellListId(p.parentListId),
                        taskId = p.taskId?.let(::TaskId),
                        priorityWeights = p.priorityWeights,
                        categoryIds = p.categoryIds.distinct().map(::CategoryId),
                        weightFormula = p.weightFormula,
                        presenceFormula = p.presenceFormula,
                    )
            }
        val lists =
            lists.associate { p ->
                CellListId(p.id) to
                    CellList(
                        id = CellListId(p.id),
                        parentCellId = p.parentCellId?.let(::CellId),
                        cellIds = p.cellIds.map(::CellId),
                        weightColumns = p.weightColumns,
                        defaultWeights = p.defaultWeights,
                    )
            }
        return TreeSnapshot(
            cells = cells,
            lists = lists,
            tasks = tasks,
            titleToTaskIds = SchedulerDomain.buildTitleIndex(tasks),
            nextTaskCounter = nextTaskCounter,
            nextCellCounter =
                nextCellCounter
                    ?: SchedulerState.deriveNextCellCounter(cells.keys),
        )
    }

    private fun PersistedEditSession.toSession(): SchedulerEditSession =
        SchedulerEditSession(
            cellId = CellId(cellId),
            renderVia = renderVia?.let(::CellId),
            draftText = draftText,
            mode = CellEditMode.valueOf(mode),
            selectedAssignTaskId = selectedAssignTaskId?.let(::TaskId),
            newTaskDraftId = newTaskDraftId?.let(::TaskId),
            draftTaskIds = draftTaskIds.map(::TaskId),
            treeBefore = treeBefore.toSnapshot(),
            renameTreeBefore = renameTreeBefore?.toSnapshot(),
        )
}

@Serializable
private data class PersistedState(
    val version: Int = 1,
    val rootListId: String,
    val lists: List<PersistedList>,
    val cells: List<PersistedCell>,
    val tasks: List<PersistedTask>,
    val expanded: List<String> = emptyList(),
    // The named alternative task trees and which one the live tree is; missing values decode to "no named
    // trees / unnamed live tree" (payloads written before the task-tree selector existed).
    val taskTrees: List<PersistedTaskTree> = emptyList(),
    val activeTaskTreeId: String? = null,
    val nextTaskTreeCounter: Int = 0,
    val selectionMain: String? = null,
    val selectionSelected: List<String> = emptyList(),
    val selectionRangeAnchor: String? = null,
    val selectionRenderVia: String? = null,
    val nextTaskCounter: Int = 0,
    val nextCellCounter: Int? = null,
    val editSession: PersistedEditSession? = null,
    // PRD §8/§9: defaults keep payloads written before task panels existed loadable. (A pre-1.2.0
    // payload's `scheduled`/`manualEntries` fields are ignored on load; the next refresh refills.)
    val panels: List<PersistedPanel> = emptyList(),
    /** `docs/scheduler_input_requirements.md`: the hidden `tm_levels`; a payload that predates them holds none. */
    val hiddenPanels: List<PersistedHiddenPanel> = emptyList(),
    val nextPanelCounter: Int = 0,
    // PRD §7: default on keeps auto-scheduling running for payloads written before the switch existed.
    val automaticSchedule: Boolean = true,
    // The app's global volume: full for a payload written before the setting existed (2026-10-02).
    val soundVolume: Double = 1.0,
    // The balance of the score's two criteria: the default for a payload written before the setting existed (2026-10-06).
    val minimumTimeWeight: Double = org.example.project.scheduler.state.DEFAULT_MINIMUM_TIME_WEIGHT,
    // The memory limits (2026-11-03): the tenth of the free tier and the device default for a payload written before them.
    val serverDatabaseLimitBytes: Long = org.example.project.scheduler.domain.ServerBudget.databaseBudgetBytes,
    val deviceDatabaseLimitBytes: Long = org.example.project.scheduler.domain.ServerBudget.DEFAULT_DEVICE_LIMIT_BYTES,
    // PRD §14: a missing chores list decodes to empty (payloads written before the chores manager existed).
    val chores: List<PersistedChoreEntry> = emptyList(),
    // PRD §18: a missing alarm list decodes to empty (payloads written before the Alarms window existed).
    val alarms: List<PersistedAlarm> = emptyList(),
    // PRD §18: a missing timer list decodes to empty (payloads written before the Timers section existed).
    val timers: List<PersistedTimer> = emptyList(),
    // PRD §18: a missing chrono list decodes to empty (payloads written before the Chronos section existed).
    val chronos: List<PersistedChrono> = emptyList(),
    /** New 2026-11-01: absent from every older payload, which has none. */
    val workplaceSetups: List<PersistedWorkplaceSetup> = emptyList(),
    /** New 2026-11-25: absent from every older payload, whose contexts all open with the code's defaults. */
    val contextDefaults: List<PersistedContextDefault> = emptyList(),
    /** New 2026-11-19: absent from every older payload, whose task texts are lifted into md elements on decode. */
    val mdElements: List<PersistedMdElement> = emptyList(),
    /** New 2027-01-01: absent from every older payload, which has none. */
    val audios: List<PersistedAudio> = emptyList(),
    val playlists: List<PersistedPlaylist> = emptyList(),
    /** New 2026-11-19: absent from every older payload, which has none (a cell's presence formula is lifted on decode). */
    val presenceEvolutions: List<PersistedPresenceEvolution> = emptyList(),
    /** New 2026-11-02: absent from every older payload, which has none. */
    val elementLinks: List<PersistedElementLink> = emptyList(),
    /** New 2026-11-29: absent from every older payload, which has none. */
    val categoryTimes: List<PersistedCategoryTime> = emptyList(),
    /** New 2026-11-29: absent from every older payload, which has none. */
    val pressBindings: List<PersistedPressBinding> = emptyList(),
    /** New 2026-12-16: absent from every older payload, which has none. */
    val deviceWindows: List<PersistedDeviceWindow> = emptyList(),
    /** New 2026-12-16: absent from every older payload, which has none. */
    val displayModes: List<PersistedDisplayMode> = emptyList(),
    /** New 2026-12-16: absent from every older payload, which has none. */
    val associations: List<PersistedAssociation> = emptyList(),
    /** New 2026-12-30: absent from every older payload, which has none. */
    val elementLists: List<PersistedElementList> = emptyList(),
    val elementCategories: List<PersistedElementLink> = emptyList(),
    val categorySubLists: List<PersistedSubListMember> = emptyList(),
    val categoryPriorities: List<PersistedCategoryPriority> = emptyList(),
    /** New 2026-12-31: absent from every older payload, which has none. */
    val graphRules: List<PersistedGraphRule> = emptyList(),
    /** New 2026-12-29: absent from every older payload, which has none. */
    val elementPriorities: List<PersistedElementPriority> = emptyList(),
    /** New 2026-12-16: absent from every older payload, which has none. */
    val defaultLevels: List<PersistedDefaultLevel> = emptyList(),
    /** New 2026-12-16: absent from every older payload, which has none. */
    val heldValues: List<String> = emptyList(),
    // User rule 2026-10-03: a missing quota list decodes to empty (payloads written before quotas existed).
    val quotas: List<PersistedQuota> = emptyList(),
    // PRD §5: the relative-priority window's pinned cells; a missing list decodes to no pins (payloads
    // written before the window existed).
    val relativePriorityPins: List<PersistedRelativePriorityPins> = emptyList(),
    // PRD §5: the priority-weight tables' pinned inputs; a missing list decodes to no pins (payloads
    // written before pins outlived the window they were set in).
    val priorityWeightPins: List<PersistedPriorityWeightPins> = emptyList(),
    // PRD §5: the task-relations window's pairs; a missing list decodes to none (payloads written before
    // the window existed).
    val taskRelations: List<PersistedTaskRelation> = emptyList(),
    // User rule 2026-10-20: the links between the task trees' tasks; a missing list decodes to none.
    val taskLinks: List<PersistedTaskLink> = emptyList(),
    // PRD §15: screen breaks are hidden by default, so payloads written before the display toggle existed
    // (and any that omit the field) decode with the switch off. Migration: DBs written under the old name
    // (the legacy "side tasks") stored this as `showSideTasks`; [JsonNames] lets those still decode into this
    // field while new writes use `showScreenBreaks`.
    @JsonNames("showSideTasks")
    val showScreenBreaks: Boolean = false,
    // New 2026-11-18: q, the allocated resources quantity; absent = the device's automatic one (2026-11-30; until then
    // absent was the fixed default 0.25, which was never written). The time limit it replaced
    // (`planCalculationLimitSeconds`, 2026-10-04) is ignored.
    val planResources: Double? = null,
    /** New 2026-10-18: every sound of the app off on this device; missing = sound on. Local-only (neutralized for the wire). */
    val soundMuted: Boolean = false,
    // Absent (written before 2026-12-22): on, which is how every pop-up was placed.
    val popupsFarFromBottomRight: Boolean = true,
    // New 2026-10-06, written by no build since 2026-12-25: what the line crossed of the user's "no screen" periods; absent = nothing crossed.
    val periodCrossings: List<PersistedPeriodCrossing> = emptyList(),
    // PRD §14: default on keeps reminders visible for payloads written before the display toggle existed.
    val showReminders: Boolean = true,
    // PRD §8: the calendar's Day/Week display mode; default Week, which is what every payload written before
    // the mode was persisted (2026-10-02) decodes to.
    val calendarDayMode: Boolean = false,
    // The generated script in force (SchedulerState.script), 2026-12-22. Absent: the script at the absolute start.
    val script: PersistedScript? = null,
    // What stood in its place until then: the rules the persisted plan was made for. Read, never written — a payload
    // that has it and no script is the script of a finished run which asks for the next one at once ([scriptOf]), as
    // every launch of the builds that wrote it did. Absent before 2026-10-03 too: no plan to keep.
    val planBasis: PersistedPlanBasis? = null,
    // PRD §11/§15: whether the app speaks its notifications aloud; default on (payloads written before the
    // toggle existed get the voice). The KEY keeps the name it has always been written under — when the
    // switch governed the look-away cue alone — so payloads move in both directions between builds; the state
    // field it decodes into is `notificationVoiceEnabled`.
    val lookAwayVoiceEnabled: Boolean = true,
    // PRD §11: whether the app posts system notifications at all (the lateral menu's Notifications switch /
    // Ctrl+Shift+Alt+N). Default on, so a payload written before the switch existed decodes to exactly the
    // behaviour it had. The notification LOG is a separate, local-only field: muting never removed an entry
    // from it, so a payload written while muted still carries the whole History column.
    val notificationsEnabled: Boolean = true,
    // PRD §4 Default sub-tree: the template grafted under a newly created task, and whether the policy is
    // applied. Missing values decode to "empty template, switch off" — payloads written before the window
    // existed, for which nothing was ever grafted.
    //
    // The template is a real tree, stored exactly as a task tree is. [defaultSubtree] is the **pre-1.6.0**
    // shape — a tree of titles — kept because a payload outlives a rebuild: it is still read (and migrated
    // on load, see `migrateDefaultSubtreeNodes`) and never written again. A payload holding
    // [defaultSubtreeTree] ignores it.
    val defaultSubtreeTree: PersistedTreeSnapshot? = null,
    val defaultSubtreeExpanded: List<String> = emptyList(),
    val defaultSubtreeBoundCells: List<String> = emptyList(),
    val defaultSubtree: List<PersistedDefaultSubtreeNode> = emptyList(),
    /** New 2027-01-01, by name: absent from every older payload, which reads the default (every device). */
    val bedtimeDevices: String? = null,
    val defaultSubtreeEnabled: Boolean = false,
    // PRD §13 deep copy: the account-wide maximum depth. A missing value decodes to the depth the window
    // used to open on, which is exactly what a payload written before the setting existed behaved as.
    val deepCopyMaxDepth: Int = SchedulerDomain.DEEP_COPY_DEFAULT_DEPTH,
    val deepCopyUnlimited: Boolean = false,
    // PRD §13 deep copy: the account's three "what does a copy carry" switches. Missing values decode to
    // ON — a payload written before the switches existed came from a build that always carried all three.
    val copyIncludeIds: Boolean = true,
    val copyPriorityTables: Boolean = true,
    val copyIncludeText: Boolean = true,
    val copyIncludePriorityPercentages: Boolean = true,
    val copyIncludeMinimumTime: Boolean = true,
    // User 2026-11-27: missing = a payload written before the switch — titles copied, as then.
    val copyIncludeTitles: Boolean = true,
    val copyExcludeTitle: String = "",
    // PRD §14/§18: what a new alarm / timer / reminder starts with. Missing = a payload written before the
    // defaults existed, which decodes to the built-in defaults every new element had then.
    val newAlarmDefaults: PersistedAlarm? = null,
    val newTimerDefaults: PersistedTimer? = null,
    /** New 2026-10-03; missing = the built-in default a new quota had before. */
    val newQuotaDefaults: PersistedQuota? = null,
    // User rule 2026-11-02: absent in a payload written before it existed, or left as built in.
    val newWorkplaceDefaults: PersistedWorkplaceSetup? = null,
    val newReminderDefaults: PersistedChoreEntry? = null,
    /** New 2026-10-18: when a new alarm / reminder is set; missing = the kind's own (`NewElementDefaults.ALARM_TIMES`…). */
    val newAlarmTimes: PersistedNewElementTimes? = null,
    val newReminderTimes: PersistedNewElementTimes? = null,
    /** New 2026-12-01: what a new task starts with; missing = the app's ("New task", the category "can use token"). */
    val newTaskDefaults: PersistedNewTaskDefaults? = null,
    /** New 2026-12-01: the app's defaults put in this account once; missing = none yet. */
    val appSeeded: List<String> = emptyList(),
    // PRD §7 Keyboard shortcuts: the account's system-wide chord overrides. A missing value decodes to none,
    // i.e. every chord is the one it ships with — which is what every payload written before the window could
    // rebind anything behaved as.
    val shortcutBindings: List<PersistedShortcutBinding> = emptyList(),
    // `side-dev/README.md` § Restrictive Period: the account's own period kinds; absent ⇒ none.
    val periodKinds: List<String> = emptyList(),
    // The user's rules in the formal syntax (2026-12-07): none for a payload written before them.
    val userRules: String = "",
    // The period edit window's companions + drawing per kind (overrides only); absent ⇒ every kind at its default.
    val periodKindStyles: List<PersistedPeriodKindStyle> = emptyList(),
    // The period edit window's combination rules; absent ⇒ the defaults (every payload written before 2026-09-30).
    val periodCombinations: PersistedPeriodCombinations? = null,
    // PRD §5: a payload written before categories existed has neither field, which decodes to an account
    // with no category at all — exactly what it had.
    val categories: List<PersistedCategory> = emptyList(),
    val nextCategoryCounter: Int = 0,
    // PRD §7: the focused window; a missing value decodes to the task tree (payloads written before window
    // focus was persisted).
    val focusedWindow: String = "Tree",
    // Which copy of it ("#3"; "" = the window itself) — persisted since the copies come back after a restart (anomaly
    // 2026-10-14). A missing value decodes to the window itself, which is all a payload written before could say.
    val focusedInstance: String = "",
    // PRD §5/§6: the Undo/Redo history, now persisted so debug-time changes can be reverted at restart.
    // A missing value decodes to empty (payloads written before history was persisted start fresh).
    val histories: PersistedHistories? = null,
    // The user's sleep schedule; a missing value decodes to null (payloads written before the sleep
    // window existed) and the ViewModel then seeds the default.
    val sleep: PersistedSleep? = null,
    // Sleep/Work toggle: the next wake instant while the user is deliberately away, or null when working. A
    // missing value decodes to null (payloads written before the toggle existed decode as "working").
    val sleepingUntilMillis: Long? = null,
    // The instant the current sleep session began (see [SchedulerState.sleepingSinceMillis]); a missing value
    // decodes to null (payloads written before past-sleep materialization existed decode with no live band).
    val sleepingSinceMillis: Long? = null,
    // When each set of guided blinks done began ([SchedulerState.blinkSets]). Absent: none, but the one [lastBlinkSetMillis] says.
    val blinkSets: List<Long>? = null,
    // The goals of the eye breaks and of the squeeze-blinks as the user changed them, since 2026-12-31. Absent: the user's text's.
    val eyeGoals: PersistedEyeGoals? = null,
    val blinkGoal: PersistedBlinkGoal? = null,
    // What a build of 2026-12-30 wrote, the last set alone: read, never written.
    val lastBlinkSetMillis: Long? = null,
    // The user's modes as they were switched ([SchedulerState.modeSwitches]); none in a payload written before 2026-12-25: those
    // on by default, which is what the app did.
    @Serializable(with = org.example.project.scheduler.domain.ModeSwitchesSerializer::class)
    val modeSwitches: List<org.example.project.scheduler.domain.ModeSwitch> = emptyList(),
    // What a mode's switch does to the others ([SchedulerState.modeActions]); none in a payload written before 2026-12-27: the defaults.
    val modeActions: Map<String, String> = emptyMap(),
    // PRD §7 "Switch task" (see [org.example.project.scheduler.model.ForcedTaskSwitch]): the task the user
    // refused and the instant they refused it. Missing values decode to no outstanding refusal — which is
    // what every payload written before the button existed says.
    val forcedSwitchTaskId: String? = null,
    val forcedSwitchAtMillis: Long? = null,
    // PRD §13 "start this task now" (see [org.example.project.scheduler.model.ForcedTaskStart]): the task the
    // user asked for and the instant they asked for it. Missing values decode to no outstanding request —
    // which is what every payload written before the menu entry existed says.
    val forcedStartTaskId: String? = null,
    val forcedStartAtMillis: Long? = null,
    // The local-only diagnostic notification log; a missing value decodes to empty (payloads written before
    // the History Manager's Notifications column existed). Local-only — stripped from the sync fingerprint.
    val notificationLog: List<PersistedNotificationEntry> = emptyList(),
    // The local-only Supabase-usage diagnostic log; a missing value decodes to empty (payloads written before
    // the History Manager's "Supabase usage" column existed). Local-only — stripped from the sync fingerprint.
    val supabaseUsageLog: List<PersistedSupabaseUsageEntry> = emptyList(),
)

/**
 * The account's own kinds as decoded. A blank or built-in name is not a kind; duplicates collapse. Migrated
 * FIRST, then filtered: the two legacy names are built-ins under their new spellings, and a payload holding one
 * would otherwise pass `isUserDefined` and turn into an account-defined kind that duplicates a built-in.
 */
private fun PersistedState.decodedPeriodKinds(): List<String> =
    periodKinds.map { PeriodKinds.migrateStoredKind(it) }
        .filter(PeriodKinds::isUserDefined)
        .distinct()

/**
 * PRD §4 Default sub-tree, **pre-1.6.0 only**: one node of the template back when it was a tree of titles.
 * Read so an older payload still loads (and is migrated by `migrateDefaultSubtreeNodes`); never written.
 * Recursive, and every field carries a default so a payload written by an older shape decodes cleanly.
 * `taskId == null` was the node's switch in its **on** position ("new id").
 */
@Serializable
private data class PersistedDefaultSubtreeNode(
    val id: String = "",
    val title: String = "",
    val taskId: String? = null,
    val children: List<PersistedDefaultSubtreeNode> = emptyList(),
)

@Serializable
private data class PersistedNotificationEntry(
    val timeMillis: Long,
    val title: String,
    val message: String,
    // The name of the bundled VoiceCue it was spoken with; absent on entries written before the History
    // window could replay a notification's voice, and on every entry spoken from its own text. An unknown
    // name (a cue a later build retired) decodes to null, i.e. replayed from the text.
    val cue: String? = null,
    // Its own spoken sentence ([NotificationLogEntry.spoken]); absent on entries written before 2026-09-26, which
    // replay their text read out, as they were spoken.
    val spoken: String? = null,
)

@Serializable
private data class PersistedScript(
    val by: String,
    val chip: Long,
    val mode: Int = 1,
    val signature: Int? = null,
    val plannedFrom: Long,
    val until: Long,
    val origin: Long,
    // The instructions that wait, in the script language (`parseScript`).
    val waiting: String,
    val runGoesOn: Boolean = false,
    // The user's own instructions in it, in the same language, and where they left it empty (2026-12-22): absent, none.
    val users: String = "",
    val leftEmpty: List<PersistedTimeRange> = emptyList(),
    // How far its generator placed past the chip (2026-12-22): absent, up to `until` from `chip`.
    val reach: Long? = null,
)

@Serializable
private data class PersistedPlanBasis(
    val signature: Int,
    val madeAtMillis: Long,
    // A plan laid at a mode flip, still owed a run of the big scheduler (2026-11-30). Absent before: a searched plan.
    val bigRunOwed: Boolean = false,
)

@Serializable
private data class PersistedSupabaseUsageEntry(
    val timeMillis: Long,
    val resource: String,
    val operation: String,
    val requestBytes: Long,
    val responseBytes: Long,
    val status: Int,
)

/**
 * PRD §18 Alarms: an ISO day number (1 = Monday … 7 = Sunday) back to its [DayOfWeek], or null when the
 * payload holds something that is not one — a corrupt/hand-edited DB drops that day rather than failing the
 * whole decode.
 */
private fun dayOfWeekOrNull(isoDayNumber: Int): DayOfWeek? =
    DayOfWeek.entries.firstOrNull { it.isoDayNumber == isoDayNumber }

/**
 * PRD §7 Keyboard shortcuts: the stored override rows, back as the map
 * [org.example.project.scheduler.state.SchedulerState.shortcutBindings] holds.
 *
 * **Decode heals** (docs/invariants/persistence.md): a row this build cannot name — a shortcut or a key that has since gone, a
 * duplicate, or a chord [GlobalShortcutBindings] would refuse today because the rules tightened — is dropped,
 * and that shortcut falls back to the chord it ships with. The alternative is an account whose claim silently
 * holds a chord the app would never let the user set, which is undiagnosable from the window.
 */
/**
 * PRD §7 Keyboard shortcuts: the override map as stored rows, **sorted by shortcut** so one binding table has
 * exactly one encoding — the sync fingerprint is this payload byte for byte, and a map's iteration order must
 * never be able to look like an edit.
 */
private fun Map<GlobalShortcut, ShortcutBinding>.toPersistedRows(): List<PersistedShortcutBinding> =
    entries.sortedBy { it.key.name }
        .map { (shortcut, b) -> PersistedShortcutBinding(shortcut.name, b.key.name, b.ctrl, b.shift, b.alt) }

private fun List<PersistedShortcutBinding>.toShortcutBindings(): Map<GlobalShortcut, ShortcutBinding> {
    val resolved = LinkedHashMap<GlobalShortcut, ShortcutBinding>()
    for (row in this) {
        val shortcut = GlobalShortcut.entries.firstOrNull { it.name == row.shortcut } ?: continue
        val key = ShortcutKey.entries.firstOrNull { it.name == row.key } ?: continue
        if (shortcut in resolved) continue
        val binding = ShortcutBinding(key, ctrl = row.ctrl, shift = row.shift, alt = row.alt)
        if (GlobalShortcutBindings.rejection(resolved, shortcut, binding) != null) continue
        resolved[shortcut] = binding
    }
    return resolved
}

/**
 * PRD §7 Keyboard shortcuts: one system-wide chord the user has rebound (defaults are simply absent).
 *
 * Both enums are stored by **entry name**, which is why [org.example.project.scheduler.platform.ShortcutKey]
 * is a closed set that must not be renamed. Every field carries a default so a hand-edited or older payload
 * decodes rather than failing — a row that decodes to something this build cannot name is then dropped by
 * [toShortcutBindings], leaving that shortcut on the chord it ships with.
 */
@Serializable
private data class PersistedShortcutBinding(
    val shortcut: String = "",
    val key: String = "",
    val ctrl: Boolean = false,
    val shift: Boolean = false,
    val alt: Boolean = false,
)

/**
 * PRD §5 the relative-priority window: the cells pinned for one (task, ancestor) pair. Every field carries
 * a default so a payload written before the window existed decodes cleanly (as no pins at all).
 */
@Serializable
private data class PersistedRelativePriorityPins(
    val taskId: String = "",
    val relativeTo: String = "",
    val cellIds: List<String> = emptyList(),
)

/**
 * PRD §5 the priority-weight window: one table's pinned inputs. Filed under the sub-list the table belongs
 * to, exactly as the state holds them.
 */
@Serializable
private data class PersistedPriorityWeightPins(
    val listId: String = "",
    val fields: List<PersistedPriorityWeightPin> = emptyList(),
)

/**
 * PRD §5: one pinned input — a cell's weight in [column], or that column's own header, which is written as
 * an **empty** cell id (a JSON `null` would be one more shape for `decode` to heal, and no cell id is ever
 * empty).
 */
@Serializable
private data class PersistedPriorityWeightPin(
    val cellId: String = "",
    val column: Int = 0,
)

/** User rule 2026-10-20: one task's link ([org.example.project.scheduler.model.TaskLink]); [id] is the task, so it is one synced row. */
@Serializable
private data class PersistedTaskLink(val id: String = "", val linkedTo: String = "")

/**
 * PRD §5 the task-relations window: one (task, relational target) pair and what the user has done with it.
 * Every flag defaults to false, which is the "opened, never changed" mark — so a row written by an older
 * shape (or one that only ever recorded the visit) decodes to exactly that.
 */
@Serializable
private data class PersistedTaskRelation(
    val taskId: String = "",
    val relativeTo: String = "",
    val kept: Boolean = false,
    val retargeted: Boolean = false,
    val hidden: Boolean = false,
)

/**
 * PRD §18 Alarms: the persisted form of one alarm row. One function, because the row is written in two
 * places now — the account's live list and the before/after sides of an [AlarmsDelta] History Unit — and two
 * spellings of it would be two shapes to keep in step.
 */
private fun ChoreEntry.toPersisted(): PersistedChoreEntry =
    PersistedChoreEntry(
        title, spanDays, timeOfDayMinutes, daysFormula, recurrenceUnit, id, constrainedToReminderId, alert.toPersisted(),
    )

private fun PersistedChoreEntry.toChoreEntry(): ChoreEntry =
    ChoreEntry(
        title = title,
        spanDays = spanDays,
        timeOfDayMinutes = timeOfDayMinutes,
        daysFormula = daysFormula,
        recurrenceUnit = recurrenceUnit,
        id = id,
        constrainedToReminderId = constrainedToReminderId,
        // PRD §11: a payload written before a reminder had an alert says nothing here, and a reminder that said
        // nothing is exactly what [AlertSettings.REMINDER] is.
        alert = alert.toAlertSettings(AlertSettings.REMINDER),
    )

private fun AlarmEntry.toPersisted(): PersistedAlarm =
    PersistedAlarm(
        id = id,
        label = label,
        timeOfDayMinutes = timeOfDayMinutes,
        soundSeconds = soundSeconds,
        alert = alert.toPersisted(),
        // Sorted ISO day numbers, so the encoded payload (and therefore the sync fingerprint) is stable
        // whatever order the set iterates in.
        days = days.map { day -> day.isoDayNumber }.sorted(),
        repeats = repeats,
        enabled = enabled,
        onlyOnEpochDay = onlyOnEpochDay,
        // Sorted for the same reason as the days.
        skippedEpochDays = skippedEpochDays.sorted(),
        isolatedFrom = isolatedFrom,
    )

/** The inverse of [AlarmEntry.toPersisted]. A blank id is minted by the caller's `assignAlarmIds`. */
private fun PersistedAlarm.toAlarmEntry(): AlarmEntry =
    AlarmEntry(
        id = id,
        label = label,
        timeOfDayMinutes = timeOfDayMinutes,
        soundSeconds = soundSeconds,
        // PRD §11: a payload written before the alert block existed carries the four channels an alarm had
        // then — it rang, spoke and posted — with the vibration it actually stored ([legacyVibrate]).
        alert = alert.toAlertSettings(AlertSettings.RING.copy(vibrate = legacyVibrate)),
        // A payload written before the days existed (null) rings every day — what it did.
        days = days?.mapNotNullTo(mutableSetOf(), ::dayOfWeekOrNull) ?: AlarmEntry.EVERY_DAY,
        repeats = repeats,
        enabled = enabled,
        onlyOnEpochDay = onlyOnEpochDay,
        skippedEpochDays = skippedEpochDays.toSet(),
        isolatedFrom = isolatedFrom,
    )

/** PRD §18 Timers: the persisted form of one timer row — [AlarmEntry.toPersisted]'s rule for the timers. */
private fun TimerEntry.toPersisted(): PersistedTimer =
    PersistedTimer(
        id = id,
        label = label,
        durationSeconds = durationSeconds,
        soundSeconds = soundSeconds,
        alert = alert.toPersisted(),
        endsAtMillis = endsAtMillis,
        remainingMillis = remainingMillis,
        runMillis = runMillis,
        goesNegative = goesNegative,
        endedAtMillis = endedAtMillis,
        calendarPlaced = calendarPlaced,
    )

/** The inverse of [TimerEntry.toPersisted]. The caller heals the run fields ([TimerDomain.healed]). */
private fun PersistedTimer.toTimerEntry(): TimerEntry =
    TimerEntry(
        id = id,
        label = label,
        durationSeconds = durationSeconds,
        soundSeconds = soundSeconds,
        // The alarms' rule, for the same reason (see [PersistedAlarm.legacyVibrate]).
        alert = alert.toAlertSettings(AlertSettings.RING.copy(vibrate = legacyVibrate)),
        endsAtMillis = endsAtMillis,
        remainingMillis = remainingMillis,
        runMillis = runMillis,
        goesNegative = goesNegative,
        endedAtMillis = endedAtMillis,
        calendarPlaced = calendarPlaced,
    )

/** PRD §18 Chronos: the persisted form of one chrono row, run state included. */
private fun ChronoEntry.toPersisted(): PersistedChrono =
    PersistedChrono(id = id, label = label, startedAtMillis = startedAtMillis, bankedMillis = bankedMillis)

/** The inverse of [ChronoEntry.toPersisted]. The caller heals it ([ChronoDomain.healed]). */
private fun PersistedChrono.toChronoEntry(): ChronoEntry =
    ChronoEntry(id = id, label = label, startedAtMillis = startedAtMillis, bankedMillis = bankedMillis)

/**
 * PRD §18 Alarms: one persisted alarm. Every field carries a default so a payload written by an older shape
 * (or by a build before a field existed) decodes cleanly.
 */
@Serializable
private data class PersistedAlarm(
    val id: String = "",
    val label: String = "",
    val timeOfDayMinutes: Int = 0,
    val soundSeconds: Int = AlarmEntry.DEFAULT_ALARM_SOUND_SECONDS,
    /**
     * PRD §11: the four channels and the chosen sound. **null** = a payload written before the alert block
     * existed, which decodes to what an alarm did then (ring + voice + notification) with [legacyVibrate]'s
     * vibration.
     */
    val alert: PersistedAlert? = null,
    /**
     * The vibrate flag as it was stored **before** [alert] existed — read on decode when [alert] is absent,
     * and written no more. It keeps its old name on the wire (`vibrate`) because that is what the old
     * payloads call it; there is no second spelling of the live value, only this one reading of an old one.
     */
    @SerialName("vibrate")
    val legacyVibrate: Boolean = true,
    /**
     * PRD §18: the days the alarm is triggered on, as ISO day numbers (1 = Monday … 7 = Sunday). **null**
     * means every day — which is both the default and what a payload written before the field existed says,
     * so an old DB's alarms keep ringing daily exactly as they did. An explicit empty list is a set the user
     * emptied and is not the same thing (it never rings).
     */
    val days: List<Int>? = null,
    // Migration: DBs written before the days existed stored the repeat flag as `repeatDaily` (it then meant
    // "every day"); [JsonNames] lets those still decode into this field while new writes use `repeats`.
    @JsonNames("repeatDaily")
    val repeats: Boolean = true,
    val enabled: Boolean = true,
    /** [AlarmEntry.onlyOnEpochDay]. New 2026-10-02: absent from an older payload, which reads as a rule. */
    val onlyOnEpochDay: Long? = null,
    /** [AlarmEntry.skippedEpochDays]. New 2026-10-02: absent from an older payload, which skips no date. */
    val skippedEpochDays: List<Long> = emptyList(),
    /** [AlarmEntry.isolatedFrom]. New 2026-10-11: absent from an older payload, an isolated ring that names no rule. */
    val isolatedFrom: String = "",
)

/**
 * PRD §18 Timers: one persisted timer. Every field carries a default so a payload written by an older shape
 * (or by a build before a field existed) decodes cleanly.
 *
 * [endsAtMillis] and [remainingMillis] are the run state, and at most one of them is ever set — a payload
 * holding both is healed on decode ([TimerDomain.healed]).
 */
@Serializable
private data class PersistedTimer(
    val id: String = "",
    val label: String = "",
    val durationSeconds: Int = TimerEntry.DEFAULT_TIMER_SECONDS,
    val soundSeconds: Int = AlarmEntry.DEFAULT_ALARM_SOUND_SECONDS,
    /** PRD §11: the four channels and the chosen sound — [PersistedAlarm.alert]'s rule. */
    val alert: PersistedAlert? = null,
    /** The pre-[alert] vibrate flag — [PersistedAlarm.legacyVibrate]'s rule. */
    @SerialName("vibrate")
    val legacyVibrate: Boolean = true,
    /** Running: the absolute instant it fires at. Null when idle or paused. */
    val endsAtMillis: Long? = null,
    /** Paused: the banked remainder. Null when idle or running. */
    val remainingMillis: Long? = null,
    /**
     * The current run's length ([TimerEntry.runMillis]). Null when idle, and in a payload written before the
     * field existed — whose run then reads its elapsed time against the duration, as it did.
     */
    val runMillis: Long? = null,
    /** [TimerEntry.goesNegative]. New 2026-09-26: absent from an older payload, which reads as off. */
    val goesNegative: Boolean = false,
    /** [TimerEntry.endedAtMillis]. New 2026-09-26: absent from an older payload, which reads as none. */
    val endedAtMillis: Long? = null,
    /** [TimerEntry.calendarPlaced]. New 2026-10-02: absent from an older payload, which reads as not moved. */
    val calendarPlaced: Boolean = false,
)

/** A quota as stored. Every field defaulted, so a later build's shape decodes cleanly; healed on the way in. */
@Serializable
private data class PersistedQuota(
    val id: String = "",
    val title: String = "",
    val amount: Double = 1.0,
    val unit: String = "",
    val startMillis: Long = 0L,
    val endMillis: Long = 0L,
    val repeats: Boolean = true,
    val resilience: Map<String, Double> = emptyMap(),
    val loops: List<PersistedQuotaLoop> = emptyList(),
    // New 2026-10-04: absent = the end is a length after the start, which is how every earlier quota behaved.
    val endByDelta: Boolean = true,
    // New 2026-10-04: absent = it repeats without end (while `repeats`).
    val repeatCount: Int? = null,
    // New 2026-10-04: absent = the percentage runs once over a period.
    val renewals: Int = 1,
    // New 2026-10-08: absent = it is looked at now and at no other time.
    val lookTimes: List<PersistedQuotaLookTime> = emptyList(),
    // New 2027-01-01: absent = it looks for nothing on the line.
    val movesOn: String = "",
    val standsStillOn: String = "",
)

/** [org.example.project.scheduler.model.QuotaLookTime], as stored. */
@Serializable
private data class PersistedQuotaLookTime(
    val dateEpochDay: Long? = null,
    val daysFromToday: Int = 0,
    val minuteOfDay: Int? = null,
    // New 2027-01-01 ("in 5h"): absent = the day and the time say it.
    val minutesFromNow: Int? = null,
)

/** What is particular to one loop of a quota, as stored. */
@Serializable
private data class PersistedQuotaLoop(
    val index: Int = 0,
    val startMillis: Long? = null,
    val endMillis: Long? = null,
    // (`amountFactor`, "two times more quota in that loop", was dropped on 2026-10-04: an older payload's is ignored,
    // and a loop that held nothing else is no longer particular.)
    // What a build before 2026-10-04 reads, and wrote: 1 was "nothing particular" there, the quota having no number
    // of its own. Kept written (the loop's own, else 1) so such a build still reads a quota it is handed.
    val renewals: Int = 1,
    // New 2026-10-04: the loop's own number, null = the quota's. Absent in an older payload, which is then read off
    // [renewals] — anything but 1 was particular.
    val ownRenewals: Int? = null,
)

/** [NewElementTimes] as stored: names, so a rule this build does not know reads as the default one. */
@Serializable
private data class PersistedNewElementTimes(val date: String? = null, val time: String? = null, val fixedMinutes: Int = 0)

private fun NewElementTimes.toPersisted(): PersistedNewElementTimes = PersistedNewElementTimes(date.name, time.name, fixedMinutes)

private fun PersistedNewElementTimes.toNewElementTimes(): NewElementTimes =
    NewElementTimes(
        date = NewDate.entries.firstOrNull { it.name == date } ?: NewDate.OnItsDays,
        time = NewTime.entries.firstOrNull { it.name == time } ?: NewTime.MadeAt,
        fixedMinutes = fixedMinutes,
    ).healed()

private fun QuotaEntry.toPersisted(): PersistedQuota =
    PersistedQuota(
        id = id, title = title, amount = amount, unit = unit, startMillis = startMillis, endMillis = endMillis,
        repeats = repeats,
        // Sorted, so the payload — and the sync fingerprint with it — does not depend on the order edits were made in.
        resilience = resilience.entries.sortedBy { it.key }.associate { it.key to it.value },
        loops = loops.sortedBy { it.index }.map {
            PersistedQuotaLoop(it.index, it.startMillis, it.endMillis, it.renewals ?: 1, ownRenewals = it.renewals)
        },
        endByDelta = endByDelta,
        repeatCount = repeatCount,
        renewals = renewals,
        lookTimes = lookTimes.map { PersistedQuotaLookTime(it.dateEpochDay, it.daysFromToday, it.minuteOfDay, it.minutesFromNow) },
        movesOn = movesOn,
        standsStillOn = standsStillOn,
    )

/** The inverse of [QuotaEntry.toPersisted]. The caller heals it ([QuotaDomain.healed]). */
private fun PersistedQuota.toQuotaEntry(): QuotaEntry =
    QuotaEntry(
        id = id, title = title, amount = amount, unit = unit, startMillis = startMillis, endMillis = endMillis,
        repeats = repeats, resilience = resilience,
        loops = loops.map {
            QuotaLoop(it.index, it.startMillis, it.endMillis, it.ownRenewals ?: it.renewals.takeIf { n -> n != 1 })
        },
        endByDelta = endByDelta,
        repeatCount = repeatCount,
        renewals = renewals,
        lookTimes = lookTimes.map { org.example.project.scheduler.model.QuotaLookTime(it.dateEpochDay, it.daysFromToday, it.minuteOfDay, it.minutesFromNow) },
        movesOn = movesOn,
        standsStillOn = standsStillOn,
    )

/** User rule 2026-11-02: one link between two elements. */
@Serializable
private data class PersistedCategoryTime(val id: String = "", val atMillis: Long = 0L)

/**
 * User 2026-12-16: [b] in the "associations" list of [a] ([org.example.project.scheduler.domain.ElementAssociation]). [oneWay] is
 * absent from a row written before 2026-12-30, which said two elements associated with each other
 * ([org.example.project.scheduler.domain.Associations.eachOther]), as is [rank], its place in the list.
 */
@Serializable
private data class PersistedAssociation(val a: String = "", val b: String = "", val oneWay: Boolean = false, val rank: Double = 0.0)

/** `docs/general/window_row.md` § *Elements*: a titled list of elements ([org.example.project.scheduler.domain.ElementList]). */
@Serializable
private data class PersistedElementList(val id: String = "", val element: String = "", val title: String = "", val members: List<String> = emptyList())

/** `docs/general/directed graph.md`: the sub-list an element is in ([org.example.project.scheduler.domain.CategorySubListMember]). */
@Serializable
private data class PersistedSubListMember(val element: String = "", val list: String = "")

/** `docs/general/directed graph.md`: what must not be above, below or between ([org.example.project.scheduler.domain.GraphRule]). */
@Serializable
private data class PersistedGraphRule(val element: String = "", val kind: String = "", val other: String = "") {
    fun toGraphRule(): org.example.project.scheduler.domain.GraphRule? =
        org.example.project.scheduler.domain.GraphRule.Kind.entries.firstOrNull { it.name == kind }?.let { org.example.project.scheduler.domain.GraphRule(element, it, other) }
}

/** `docs/general/directed graph.md`: a task's priority relative to one it is under by its categories ([org.example.project.scheduler.domain.CategoryPriority]). */
@Serializable
private data class PersistedCategoryPriority(val task: String = "", val relativeTo: String = "", val share: Double = 0.0)

/** `docs/general/window_row.md` § *Elements*: an element's stated priority ([org.example.project.scheduler.domain.ElementPriority]). */
@Serializable
private data class PersistedElementPriority(val element: String = "", val share: Double = 0.0)

/** User 2026-12-16: a default configuration past the first ([org.example.project.scheduler.domain.DefaultLevel]). */
@Serializable
private data class PersistedDefaultLevel(
    val level: Int = 0,
    val kind: String = "",
    val alarm: PersistedAlarm? = null,
    val alarmTimes: PersistedNewElementTimes? = null,
    val timer: PersistedTimer? = null,
    val reminder: PersistedChoreEntry? = null,
    val reminderTimes: PersistedNewElementTimes? = null,
    val quota: PersistedQuota? = null,
    val workplace: PersistedWorkplaceSetup? = null,
    val task: PersistedNewTaskDefaults? = null,
)

/** User 2026-12-16: how one element's row is drawn ([org.example.project.scheduler.domain.ElementDisplayMode]). */
@Serializable
private data class PersistedDisplayMode(val element: String = "", val mode: String = "")

/** User rule 2026-12-16: one window of one device ([org.example.project.scheduler.domain.DeviceWindow]); its defaults are left out of the row. */
@Serializable
private data class PersistedDeviceWindow(
    val id: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
    val visible: Boolean = false,
    val fillWidth: Boolean = false,
    val fillHeight: Boolean = false,
    val minimized: Boolean = false,
    val config: String? = null,
    val atMillis: Long = 0,
)

private fun org.example.project.scheduler.domain.DeviceWindow.toPersisted(): PersistedDeviceWindow =
    PersistedDeviceWindow(id, x, y, width, height, visible, fillWidth, fillHeight, minimized, config, atMillis)

private fun PersistedDeviceWindow.toDeviceWindow(): org.example.project.scheduler.domain.DeviceWindow =
    org.example.project.scheduler.domain.DeviceWindow(id, x, y, width, height, visible, fillWidth, fillHeight, minimized, config, atMillis)

/** User rule 2026-11-29: what one press on an element's row does. */
@Serializable
private data class PersistedPressBinding(val id: String = "", val element: String = "", val press: String = "", val does: String = "", val config: String? = null, /** New 2026-12-29: null in every older payload. */ val parts: String? = null)

private fun org.example.project.scheduler.domain.PressBinding.toPersisted(): PersistedPressBinding = PersistedPressBinding(id, element, press, does, config, parts)

private fun PersistedPressBinding.toPressBinding(): org.example.project.scheduler.domain.PressBinding =
    org.example.project.scheduler.domain.PressBinding(id, element, press, does, config, parts)

@Serializable
private data class PersistedElementLink(val id: String = "", val parent: String = "", val child: String = "", val rank: Double = 0.0)

private fun org.example.project.scheduler.domain.ElementLink.toPersisted(): PersistedElementLink = PersistedElementLink(id, parent, child, rank)

private fun PersistedElementLink.toElementLink(): org.example.project.scheduler.domain.ElementLink = org.example.project.scheduler.domain.ElementLink(id, parent, child, rank)

/** User rule 2026-11-01: one window of a workplace setup. */
@Serializable
private data class PersistedWorkplaceWindow(
    val tabs: List<String> = emptyList(),
    // User rule 2026-11-02, by name: absent before VS Code windows existed, and one a later build added reads as a file explorer.
    val app: String? = null,
    // User rule 2026-11-04: written only when turned off; absent (every older payload) is maximized.
    val maximized: Boolean? = null,
)

/** User rule 2026-11-19: one md element ([org.example.project.scheduler.domain.MdElement]). */
@Serializable
private data class PersistedMdElement(
    val id: String = "",
    val text: String = "",
    val of: List<String> = emptyList(),
)

private fun PersistedMdElement.toMdElement(): org.example.project.scheduler.domain.MdElement =
    org.example.project.scheduler.domain.MdElement(id, text, of.distinct())

private fun bedtimeDevicesNamed(name: String?): org.example.project.scheduler.domain.BedtimeDevices =
    org.example.project.scheduler.domain.BedtimeDevices.entries.firstOrNull { it.name == name } ?: org.example.project.scheduler.domain.BedtimeDevices.Every

/** User 2027-01-01: one audio ([org.example.project.scheduler.domain.AudioElement]). */
@Serializable
private data class PersistedAudio(
    val id: String = "",
    val title: String = "",
    val url: String = "",
    val startMillis: Long = 0L,
    val endMillis: Long? = null,
)

private fun org.example.project.scheduler.domain.AudioElement.toPersisted(): PersistedAudio = PersistedAudio(id, title, url, startMillis, endMillis)

private fun PersistedAudio.toAudio(): org.example.project.scheduler.domain.AudioElement =
    org.example.project.scheduler.domain.AudioDomain.healed(org.example.project.scheduler.domain.AudioElement(id, title, url, startMillis, endMillis))

/** User 2027-01-01: one playlist ([org.example.project.scheduler.domain.PlaylistElement]). */
@Serializable
private data class PersistedPlaylist(
    val id: String = "",
    val title: String = "",
    val audioIds: List<String> = emptyList(),
    val random: Boolean = true,
    val onlyWithEarbuds: Boolean = true,
)

private fun org.example.project.scheduler.domain.PlaylistElement.toPersisted(): PersistedPlaylist = PersistedPlaylist(id, title, audioIds, random, onlyWithEarbuds)

private fun PersistedPlaylist.toPlaylist(): org.example.project.scheduler.domain.PlaylistElement =
    org.example.project.scheduler.domain.PlaylistElement(id, title, audioIds.distinct(), random, onlyWithEarbuds)

/** User rule 2026-11-19: one presence ratio target evolution ([org.example.project.scheduler.domain.PresenceEvolution]). */
@Serializable
private data class PersistedPresenceEvolution(
    val id: String = "",
    val taskIds: List<String> = emptyList(),
    val relativeTask: String? = null,
    val parentDistance: Int = 1,
    val periods: List<PersistedEvolutionPeriod> = emptyList(),
    val formula: String = "",
    /** New 2026-11-20: what it sets ([org.example.project.scheduler.domain.EvolutionTarget]); absent = a presence ratio target. */
    val target: String = "Presence",
    /** New 2026-12-09: the version the schedulers read while this one is incoherent; absent = none (an older build's). */
    val applied: PersistedPresenceEvolution? = null,
)

@Serializable
private data class PersistedEvolutionPeriod(val from: Long? = null, val until: Long? = null)

private fun org.example.project.scheduler.domain.PresenceEvolution.toPersisted(): PersistedPresenceEvolution =
    PersistedPresenceEvolution(
        id, taskIds.map { it.value }, relativeTask?.value, parentDistance, periods.map { PersistedEvolutionPeriod(it.fromMillis, it.untilMillis) },
        formula, target.name, applied?.toPersisted(),
    )

private fun PersistedPresenceEvolution.toPresenceEvolution(): org.example.project.scheduler.domain.PresenceEvolution =
    org.example.project.scheduler.domain.PresenceEvolution(
        id = id,
        taskIds = taskIds.filter { it.isNotBlank() }.distinct().map(::TaskId),
        relativeTask = relativeTask?.takeIf { it.isNotBlank() }?.let(::TaskId),
        parentDistance = parentDistance.coerceAtLeast(1),
        periods = periods.map { org.example.project.scheduler.domain.EvolutionPeriod(it.from, it.until) },
        formula = formula,
        target = org.example.project.scheduler.domain.EvolutionTarget.entries.firstOrNull { it.name == target }
            ?: org.example.project.scheduler.domain.EvolutionTarget.Presence,
        // A version read in its place is one level deep: its own never has one.
        applied = applied?.toPresenceEvolution()?.copy(applied = null),
    )

/** User rule 2026-11-25: a context's default as the user changed it ([org.example.project.scheduler.domain.ContextDefault]). */
@Serializable
private data class PersistedContextDefault(val id: String = "", val config: String = "")

/** User rule 2026-11-01: one workplace setup. Its OS by name: one a later build added reads as the first this one knows. */
@Serializable
private data class PersistedWorkplaceSetup(
    val id: String = "",
    val title: String = "",
    val os: String? = null,
    val windows: List<PersistedWorkplaceWindow> = emptyList(),
)

private fun org.example.project.scheduler.domain.WorkplaceSetup.toPersisted(): PersistedWorkplaceSetup =
    PersistedWorkplaceSetup(id, title, os.name, windows.map { PersistedWorkplaceWindow(it.tabs, it.app.name, if (it.maximized) null else false) })

private fun PersistedWorkplaceSetup.toWorkplaceSetup(): org.example.project.scheduler.domain.WorkplaceSetup =
    org.example.project.scheduler.domain.WorkplaceSetup(
        id, title,
        org.example.project.scheduler.domain.WorkplaceOs.entries.firstOrNull { it.name == os }
            ?: org.example.project.scheduler.domain.WorkplaceOs.entries.first(),
        windows.map { window ->
            org.example.project.scheduler.domain.WorkplaceWindow(
                window.tabs,
                org.example.project.scheduler.domain.WorkplaceApp.entries.firstOrNull { it.name == window.app }
                    ?: org.example.project.scheduler.domain.WorkplaceApp.FileExplorer,
                maximized = window.maximized ?: true,
            )
        },
    )

/** PRD §18 Chronos: one persisted chrono. Every field defaulted, so a later build's shape decodes cleanly. */
@Serializable
private data class PersistedChrono(
    val id: String = "",
    val label: String = "",
    /** Running: the instant the current stretch began. Null when idle or paused. */
    val startedAtMillis: Long? = null,
    /** What the earlier stretches counted. */
    val bankedMillis: Long = 0L,
)

/**
 * PRD §11/§14/§18: the persisted form of one row's [AlertSettings] — an alarm's, a timer's or a reminder's,
 * one shape for all three exactly as the live type is one type for all three.
 *
 * [tone] is the sound's **name**, not its ordinal: the set of sounds is a list a later build may add to or
 * reorder, and a payload that silently changed which sound an alarm rings with would be the worst kind of
 * migration bug. An unknown name (a sound this build does not have) decodes to the default rather than to
 * silence — a row that rang must go on ringing.
 */
@Serializable
private data class PersistedAlert(
    val sound: Boolean = true,
    val tone: String = AlertSound.DEFAULT.name,
    val voice: Boolean = true,
    val notification: Boolean = true,
    val vibrate: Boolean = true,
)

private fun AlertSettings.toPersisted(): PersistedAlert =
    PersistedAlert(sound = sound, tone = tone.name, voice = voice, notification = notification, vibrate = vibrate)

/**
 * The inverse. **null is not "no alert"** — it is a payload written before the block existed, so the caller
 * names what that build's behaviour was ([fallback]) and that is what it decodes to.
 */
private fun PersistedAlert?.toAlertSettings(fallback: AlertSettings): AlertSettings =
    if (this == null) fallback
    else AlertSettings(
        sound = sound,
        tone = AlertSound.entries.firstOrNull { it.name == tone } ?: AlertSound.DEFAULT,
        voice = voice,
        notification = notification,
        vibrate = vibrate,
    )

@Serializable
private data class PersistedSleep(
    val wakeMinutes: Int = 450,
    val goalWakeMinutes: Int = 450,
    val sleepDurationMinutes: Int = 510,
    val anchorEpochDay: Long? = null,
    /** [SleepSchedule.skippedWakeEpochDays]. New 2026-10-07: absent from an older payload, which skips no night. */
    val skippedWakeEpochDays: List<Long> = emptyList(),
    /** [SleepSchedule.skippedBeforeBedEpochDays]. New 2026-10-07: absent from an older payload. */
    val skippedBeforeBedEpochDays: List<Long> = emptyList(),
    /** [SleepSchedule.beforeBedMinutes]. New 2026-10-09: absent from an older payload, whose period was an hour. */
    val beforeBedMinutes: Int = 60,
    /** [SleepSchedule.goalWakeEpochDay]. New 2026-10-13: absent from an older payload, whose goal had no date. */
    val goalWakeEpochDay: Long? = null,
)

private fun SleepSchedule.toPersistedSleep(): PersistedSleep =
    PersistedSleep(
        wakeMinutes, goalWakeMinutes, sleepDurationMinutes, anchorEpochDay,
        skippedWakeEpochDays.sorted(), skippedBeforeBedEpochDays.sorted(), beforeBedMinutes, goalWakeEpochDay,
    )

private fun PersistedSleep.toSleepSchedule(): SleepSchedule =
    SleepSchedule(
        wakeMinutes, goalWakeMinutes, sleepDurationMinutes, anchorEpochDay,
        skippedWakeEpochDays.toSet(), skippedBeforeBedEpochDays.toSet(),
        beforeBedMinutes.coerceIn(0, SchedulerDomain.MAX_BEFORE_BED_MINUTES),
        goalWakeEpochDay,
    )

@Serializable
private data class PersistedHistories(
    val edit: PersistedHistory = PersistedHistory(),
    val selection: PersistedHistory = PersistedHistory(),
    val calendar: PersistedHistory = PersistedHistory(),
    val main: PersistedHistory = PersistedHistory(),
    val windowNav: PersistedHistory = PersistedHistory(),
    /** New 2026-11-21: the Search bars' keystrokes, a list of their own (`HistoryCategory.SearchText`); absent = none. */
    val searchText: PersistedHistory = PersistedHistory(),
)

@Serializable
private data class PersistedHistory(
    val pointer: Int = -1,
    val units: List<PersistedHistoryUnit> = emptyList(),
)

@Serializable
private data class PersistedHistoryUnit(
    val timeMillis: Long,
    val chronoId: Long = 0,
    val debugTainted: Boolean = false,
    /** PRD §6: the [HistoryWindow] the unit was committed in; absent on payloads written before this field. */
    val window: String? = null,
    val delta: PersistedDelta,
)

@Serializable
private data class PersistedSelection(
    val main: String? = null,
    val selected: List<String> = emptyList(),
    val rangeAnchor: String? = null,
    val renderVia: String? = null,
)

/**
 * Serializable mirror of the in-memory [Delta] sealed hierarchy. Closed polymorphism — kotlinx writes a
 * `type` discriminator from each variant's [SerialName], so units round-trip without a serializers module.
 */
@Serializable
private sealed interface PersistedDelta {
    @Serializable
    @SerialName("treeMutation")
    data class TreeMutation(
        val before: PersistedTreeSnapshot,
        val after: PersistedTreeSnapshot,
        val label: String,
        /** New 2026-11-03 ([EditDrafts]): absent = a unit that made no task from a cell's Edit Mode. */
        val draftTaskIds: List<String> = emptyList(),
        val baseTaskId: String? = null,
    ) : PersistedDelta

    @Serializable
    @SerialName("emptyCells")
    data class EmptyCells(
        val treeBefore: PersistedTreeSnapshot,
        val treeAfter: PersistedTreeSnapshot,
        val selectionBefore: PersistedSelection,
        val selectionAfter: PersistedSelection,
    ) : PersistedDelta

    @Serializable
    @SerialName("setSelection")
    data class SetSelection(val before: PersistedSelection, val after: PersistedSelection) : PersistedDelta

    /** The two instances are new (2026-09-25): a focus move written before them is between two originals. */
    @Serializable
    @SerialName("focus")
    data class Focus(
        val before: String,
        val after: String,
        val beforeInstance: String = "",
        val afterInstance: String = "",
    ) : PersistedDelta

    /**
     * New 2026-09-25: the selection of the Default sub-tree or the Search window's sub-trees (or the retired All tasks). Since
     * 2026-12-24 the section it is of and the lists holding it ([ViewSelectionDelta]); absent, an older unit, of none.
     */
    @Serializable
    @SerialName("viewSelection")
    data class ViewSelection(
        val window: String,
        val before: PersistedSelection,
        val after: PersistedSelection,
        val section: String = "",
        val beforeList: String? = null,
        val afterList: String? = null,
    ) : PersistedDelta

    /** New 2026-09-25: the Search window's row, the Task trees window's open entry. */
    @Serializable
    @SerialName("windowSelection")
    data class WindowSelection(
        val window: String,
        val instance: String = "",
        val before: String? = null,
        val after: String? = null,
    ) : PersistedDelta

    @Serializable
    @SerialName("panels")
    data class Panels(
        val before: List<PersistedPanel>,
        val after: List<PersistedPanel>,
        val label: String,
        /**
         * The record periods the same gesture removed / added per task ([PanelDelta.records]): a past block
         * dragged off its record (2026-10-04). Absent (null) in every unit written before, and in every panel
         * edit that moved no record.
         */
        val recordRemoved: Map<String, List<PersistedTimeRange>>? = null,
        val recordAdded: Map<String, List<PersistedTimeRange>>? = null,
        /**
         * The pieces the same edit hid in a `tm_level` or brought back out of one ([PanelDelta.hidden]). Absent
         * (null) in every unit written before the levels, and in every edit that hid nothing.
         */
        val hiddenBefore: List<PersistedHiddenPanel>? = null,
        val hiddenAfter: List<PersistedHiddenPanel>? = null,
    ) : PersistedDelta

    @Serializable
    @SerialName("toggleExpand")
    data class ToggleExpand(val cellId: String) : PersistedDelta

    /**
     * The whole expansion set on both sides of revealing a row ([org.example.project.scheduler.state.SchedulerIntent.RevealCell], PRD §8 "go to task tree"). New in
     * 1.6.0 — a history written by an older build simply has none of these, and every older unit still
     * decodes, since this is a new [PersistedDelta] subtype and not a field on an existing one.
     */
    @Serializable
    @SerialName("setExpanded")
    data class SetExpanded(val before: List<String>, val after: List<String>) : PersistedDelta

    @Serializable
    @SerialName("record")
    data class Record(
        val before: Map<String, List<PersistedTimeRange>>,
        val after: Map<String, List<PersistedTimeRange>>,
        /** New 2026-11-01: the user took it out. Absent from every unit before, which were all the app's. */
        val byUser: Boolean = false,
    ) : PersistedDelta

    @Serializable
    @SerialName("sleep")
    data class Sleep(val before: PersistedSleep? = null, val after: PersistedSleep) : PersistedDelta

    @Serializable
    @SerialName("defaultSubtree")
    data class DefaultSubtreeUnit(
        val before: PersistedDefaultSubtree,
        val after: PersistedDefaultSubtree,
        val label: String,
        /**
         * The ACCOUNT's tree on each side, for the gestures that reach it — a row of the template pointing
         * at a live task draws that task's own sub-list. Null (the default, and what every unit written
         * before this carries) means the gesture moved only the template.
         */
        val liveBefore: PersistedTreeSnapshot? = null,
        val liveAfter: PersistedTreeSnapshot? = null,
    ) : PersistedDelta

    @Serializable
    @SerialName("taskTrees")
    data class TaskTrees(
        val before: PersistedTaskTreeState,
        val after: PersistedTaskTreeState,
        val label: String,
    ) : PersistedDelta

    /**
     * PRD §7 Keyboard shortcuts: one rebinding of a system-wide chord. New in 1.6.0 — a history written by
     * an older build simply holds none of these, and every older unit still decodes, since this is a new
     * [PersistedDelta] subtype and not a field on an existing one.
     */
    @Serializable
    @SerialName("shortcutBindings")
    data class ShortcutBindings(
        val before: List<PersistedShortcutBinding>,
        val after: List<PersistedShortcutBinding>,
    ) : PersistedDelta

    /**
     * PRD §18 Alarms: the account's alarm list before and after one change in the Alarms window. New in
     * 1.6.0 — a history written by an older build simply holds none of these, and every older unit still
     * decodes, since this is a new [PersistedDelta] subtype and not a field on an existing one.
     *
     * The delta's `coalesceKey` is deliberately **not** here: it names a field-focus session in the window
     * that wrote it, and a unit read back from the DB has closed its gesture — nothing may merge into it, so
     * it decodes with no key at all.
     */
    @Serializable
    @SerialName("alarms")
    data class Alarms(
        val before: List<PersistedAlarm>,
        val after: List<PersistedAlarm>,
    ) : PersistedDelta

    /** PRD §18 Timers: [Alarms]' rule for the timer list. New in 1.6.0, and additive in the same way. */
    @Serializable
    @SerialName("timers")
    data class Timers(
        val before: List<PersistedTimer>,
        val after: List<PersistedTimer>,
    ) : PersistedDelta

    /** The quota list ([QuotasDelta]). New 2026-10-03, additive like [Chronos]. */
    @Serializable
    @SerialName("quotas")
    data class Quotas(
        val before: List<PersistedQuota>,
        val after: List<PersistedQuota>,
    ) : PersistedDelta

    /** New 2026-11-02: the links between elements; an older build cannot read it and skips the unit (`decodeUnit`). */
    @Serializable
    @SerialName("elementLinks")
    data class ElementLinks(
        val before: List<PersistedElementLink>,
        val after: List<PersistedElementLink>,
    ) : PersistedDelta


    /** New 2026-12-01: one gesture over several parts — a task wiped out ([CompositeDelta]); an older build skips the unit. */
    @Serializable
    @SerialName("composite")
    data class Composite(val parts: List<PersistedDelta>, val label: String) : PersistedDelta

    /** New 2026-11-19: a tree change that made md elements too ([TreeAndMdDelta]); an older build skips the unit. */
    @Serializable
    @SerialName("treeAndMd")
    data class TreeAndMd(val tree: TreeMutation, val md: MdElements) : PersistedDelta

    /** New 2026-11-19: the md elements; an older build cannot read it and skips the unit (`decodeUnit`). */
    @Serializable
    @SerialName("mdElements")
    data class MdElements(
        val before: List<PersistedMdElement>,
        val after: List<PersistedMdElement>,
    ) : PersistedDelta

    /** New 2027-01-01: the audios; an older build cannot read it and skips the unit. */
    @Serializable
    @SerialName("audios")
    data class Audios(val before: List<PersistedAudio>, val after: List<PersistedAudio>) : PersistedDelta

    /** New 2027-01-01: the playlists; an older build cannot read it and skips the unit. */
    @Serializable
    @SerialName("playlists")
    data class Playlists(val before: List<PersistedPlaylist>, val after: List<PersistedPlaylist>) : PersistedDelta

    /** New 2026-11-19: the presence ratio target evolutions; an older build cannot read it and skips the unit. */
    @Serializable
    @SerialName("presenceEvolutions")
    data class PresenceEvolutions(
        val before: List<PersistedPresenceEvolution>,
        val after: List<PersistedPresenceEvolution>,
    ) : PersistedDelta

    /** New 2026-11-29: what the presses on elements' rows do; an older build cannot read it and skips the unit (`decodeUnit`). */
    @Serializable
    @SerialName("pressBindings")
    data class PressBindings(
        val before: List<PersistedPressBinding>,
        val after: List<PersistedPressBinding>,
    ) : PersistedDelta

    /** New 2026-11-25: the contexts' defaults; an older build cannot read it and skips the unit (`decodeUnit`). */
    @Serializable
    @SerialName("contextDefaults")
    data class ContextDefaults(
        val before: List<PersistedContextDefault>,
        val after: List<PersistedContextDefault>,
    ) : PersistedDelta

    /** New 2026-11-01: the workplace setups; an older build cannot read it and skips the unit (`decodeUnit`). */
    @Serializable
    @SerialName("workplaceSetups")
    data class WorkplaceSetups(
        val before: List<PersistedWorkplaceSetup>,
        val after: List<PersistedWorkplaceSetup>,
    ) : PersistedDelta

    /** PRD §18 Chronos: [Timers]' rule for the chrono list. New 2026-09-26, and additive in the same way. */
    @Serializable
    @SerialName("chronos")
    data class Chronos(
        val before: List<PersistedChrono>,
        val after: List<PersistedChrono>,
    ) : PersistedDelta

    /**
     * New 2026-10-01: a change to something `App` keeps (a Search window's configuration, a window's layout, the lateral
     * menu's buttons). An older build cannot read it and skips the unit (`decodeUnit`).
     */
    @Serializable
    @SerialName("external")
    data class External(
        val key: String,
        val before: String? = null,
        val after: String? = null,
        val label: String = "",
        /** New 2026-11-20 (`ExternalDelta.runStart`): absent — every unit written before — is false. Written only when true. */
        val runStart: Boolean = false,
    ) : PersistedDelta

    /** New 2026-10-01: an account setting — each piece only when it changed, entries as the state writes them. */
    @Serializable
    @SerialName("settings")
    data class Settings(
        val label: String = "",
        val kindsBefore: List<String>? = null,
        val kindsAfter: List<String>? = null,
        val stylesBefore: List<PersistedPeriodKindStyle> = emptyList(),
        val stylesAfter: List<PersistedPeriodKindStyle> = emptyList(),
        val combinationsBefore: List<PersistedPeriodCombination> = emptyList(),
        val combinationsAfter: List<PersistedPeriodCombination> = emptyList(),
        val categoriesBefore: List<PersistedCategory> = emptyList(),
        val categoriesAfter: List<PersistedCategory> = emptyList(),
        val notificationsBefore: Boolean? = null,
        val notificationsAfter: Boolean? = null,
        val voiceBefore: Boolean? = null,
        val voiceAfter: Boolean? = null,
        val treeBefore: PersistedTreeSnapshot? = null,
        val treeAfter: PersistedTreeSnapshot? = null,
        val panelsBefore: List<PersistedPanel> = emptyList(),
        val panelsAfter: List<PersistedPanel> = emptyList(),
        /** New 2026-11-01: the other settings it moved ([SettingEntries]). Absent from every older unit. */
        val valuesBefore: Map<String, String> = emptyMap(),
        val valuesAfter: Map<String, String> = emptyMap(),
    ) : PersistedDelta

    @Serializable
    @SerialName("noOp")
    data object NoOp : PersistedDelta
}

/**
 * A kind's settings as the state's rows and a settings unit write them, its id the kind. [PeriodKindStyle.tellsTimeline]
 * is written only where it is not the kind's default, so a row written before it existed keeps its bytes.
 */
private fun PeriodKindStyle.toPersistedStyle(kind: String): PersistedPeriodKindStyle =
    PersistedPeriodKindStyle(
        id = kind, drawing = drawing.name, folded = true, notices = notices,
        tellsTimeline = tellsTimeline.takeIf { it != PeriodKinds.defaultStyle(kind).tellsTimeline },
        guidesBlinks = guidesBlinks.takeIf { it != PeriodKinds.defaultStyle(kind).guidesBlinks },
        breakNotices = true.takeIf { kind in PeriodKinds.BREAK_KINDS },
    )

/** The leads the row says were chosen; null: the kind's default. An eye break's "none" of before [PersistedPeriodKindStyle.breakNotices] chose nothing. */
private fun PersistedPeriodKindStyle.chosenNotices(): List<Long>? =
    notices?.takeUnless { it.isEmpty() && breakNotices != true && PeriodKinds.migrateStoredKind(id) in PeriodKinds.BREAK_KINDS }

/** A unit written before the notices (or the timeline switch) existed carries none: the kind's default, as the state's own rows read. */
private fun PersistedPeriodKindStyle.toStyle(): PeriodKindStyle =
    PeriodKindStyle(
        PeriodDrawing.entries.firstOrNull { it.name == drawing } ?: PeriodKinds.defaultStyle(id).drawing,
        chosenNotices() ?: PeriodKinds.defaultStyle(id).notices,
        tellsTimeline ?: PeriodKinds.defaultStyle(id).tellsTimeline,
        guidesBlinks ?: PeriodKinds.defaultStyle(id).guidesBlinks,
    )

/**
 * A combination rule read back exactly as a settings unit wrote it — no healing against the account's kinds: a unit
 * puts back what was there, a rule still being filled in (nothing on one side) included. A kind's default is its default.
 */
private fun PersistedPeriodCombination.toCombinationAsWritten(): org.example.project.scheduler.domain.PeriodCombination {
    fun formula(tokens: List<PersistedFormulaToken>) =
        tokens.map { t ->
            when (t.op) {
                "and" -> PeriodFormulaToken.And
                "or" -> PeriodFormulaToken.Or
                "not" -> PeriodFormulaToken.Not
                "(" -> PeriodFormulaToken.Open
                ")" -> PeriodFormulaToken.Close
                else -> PeriodFormulaToken.Kinds(t.kinds.toCollection(LinkedHashSet()))
            }
        }
    return PeriodKinds.healedCombination(
        org.example.project.scheduler.domain.PeriodCombination(
            id,
            condition?.let(::formula) ?: PeriodFormula.of(kinds.toSet()),
            thenFormula?.let(::formula) ?: then?.let { fields -> PeriodFormula.allOf(fields.map { it.toSet() }) } ?: PeriodFormula.of(implies.toSet()),
        ),
    )
}

/** A category as a settings unit writes it: its rules by scope CELL (blank-free: a unit is never read by an old build). */
private fun Category.toPersistedCategory(): PersistedCategory =
    PersistedCategory(
        id = id.value,
        title = title,
        rules = rules.map { PersistedCategoryRule(scopeCellId = it.relativeToCellId?.value, share = it.share, distance = it.distance) },
        kind = kind.takeIf { it != CategoryKind.TaskId }?.name,
        quotasOn = quotasProgressOn.map { it.value },
        stopsQuotas = stopsQuotas,
    )

private fun PersistedCategory.toCategoryAsWritten(): Category =
    Category(
        id = CategoryId(id),
        title = title,
        rules = rules.map { r -> CategoryRule(r.scopeCellId?.let(::CellId), r.distance, r.share) },
        kind = categoryKindNamed(kind),
        quotasProgressOn = quotasOn.map(::CategoryId),
        stopsQuotas = stopsQuotas,
    )

@Serializable
private data class PersistedChoreEntry(
    val title: String,
    val spanDays: Double,
    // PRD §14: a missing time-of-day decodes to midnight (payloads written before the field existed).
    val timeOfDayMinutes: Int = 0,
    // PRD §14: the raw "Days" formula text (e.g. "31/21") so the field round-trips; a missing value decodes
    // to "" (payloads written before formulas existed), and the UI then shows the numeric [spanDays].
    val daysFormula: String = "",
    // PRD §14: the recurrence unit chosen in the dropdown; a missing value decodes to days (payloads written
    // before the unit dropdown existed), for which [spanDays] is already a plain day cadence.
    val recurrenceUnit: ChoreRecurrenceUnit = ChoreRecurrenceUnit.Days,
    // PRD §14: the reminder's stable id; a missing value decodes to "" and is filled by assignReminderIds.
    val id: String = "",
    // PRD §14 "constrained in": the id of the reminder this one is constrained to; "" when unconstrained
    // (and for payloads written before the feature existed).
    val constrainedToReminderId: String = "",
    // PRD §11/§14: how the reminder announces itself. **null** = a payload written before reminders had an
    // alert, which decodes to [AlertSettings.REMINDER] — said and posted, neither rung nor buzzed.
    val alert: PersistedAlert? = null,
)

@Serializable
private data class PersistedPanel(
    val id: String,
    val taskId: String? = null,
    val title: String,
    val start: Long,
    val end: Long,
    val pinned: Boolean = false,
    val auto: Boolean = false,
    val layoutWeight: Double = 1.0,
    /** [org.example.project.scheduler.model.TaskPanel.presence]. New 2026-12-22: absent before, none was stated. */
    val presence: Double? = null,
    // PRD §14: a missing chore flag decodes to false (payloads written before chore panels existed).
    val chore: Boolean = false,
    // PRD §14: a missing checked flag decodes to false (payloads written before reminders were checkable).
    val checked: Boolean = false,
    // PRD §15: a missing screenBreak flag decodes to false (payloads written before screen breaks existed).
    // Migration: DBs written under the old name stored this panel flag as `sideTask`; [JsonNames] lets those
    // still decode into this field while new writes use `screenBreak`.
    @JsonNames("sideTask")
    val screenBreak: Boolean = false,
    // A missing sleep flag decodes to false (payloads written before the sleep window existed).
    val sleep: Boolean = false,
    // PRD §8/§9: missing flags decode to false (payloads written before no-screen / inactivity panels existed).
    val noScreen: Boolean = false,
    val inactivity: Boolean = false,
    // PRD §15: a missing conductedBreak flag decodes to false (payloads written before a conducted break said
    // so). The consequence is bounded and self-healing: such a panel bars the next 20 s period for the twenty
    // minutes after it only once this build has recorded one.
    val conductedBreak: Boolean = false,
    /**
     * `side-dev/README.md` § *Restrictive Period*: **the KIND of period this panel is**, blank when it is not
     * one — [org.example.project.scheduler.model.TaskPanel.periodKind].
     *
     * It has to be on the wire, and it has to be here, because it is the only statement of the kind a panel
     * of a kind with **no legacy flag** carries: PRD §17's `before bed` and every kind the account defined
     * have none, so a period of one written without this field decoded as a TASK PANEL — a period the user
     * drew silently becoming a block of work on the next load. The four flags beside it still stand for the
     * four kinds that have one, which is what makes a missing field safe: a payload that predates this one
     * decodes to blank and [org.example.project.scheduler.model.TaskPanel.restrictiveKind] heals it back out
     * of the flags exactly as it always has.
     */
    val periodKind: String = "",
    /** `calendar requirements.md`: the user unpinned this period ([TaskPanel.periodUnpinned]); missing = pinned. */
    val periodUnpinned: Boolean = false,
    /** When the user last placed this block or period ([TaskPanel.statedAtMillis]); missing = unknown (an older row). */
    val statedAtMillis: Long? = null,
    /** The categories this interval carries ([TaskPanel.categoryIds]); missing = none (an older row). */
    val panelCategoryIds: List<String> = emptyList(),
    /**
     * *"the pre-placed tasks and
     * restrictive periods can be in infinite patterns"* — [org.example.project.scheduler.model.TaskPanel.repeat],
     * flattened. `0` (and a payload that predates the field) is a panel that does not repeat.
     */
    val repeatEveryDays: Int = 0,
    /** The instant a repeating panel stops starting new occurrences; null repeats for ever. */
    val repeatUntil: Long? = null,
    /**
     * [org.example.project.scheduler.model.PanelRepeat.skipped]: the occurrences taken out of the pattern by hand.
     * A payload that predates the field has none.
     */
    val repeatSkipped: List<Long> = emptyList(),
    /** [org.example.project.scheduler.model.TaskPanel.heldAtLine]; a payload that predates it holds none. */
    val heldAtLine: List<PersistedTimeRange> = emptyList(),
    /** [org.example.project.scheduler.model.TaskPanel.tmLevel]; a payload that predates the levels stands on 0. */
    val tmLevel: Int = 0,
    /** [org.example.project.scheduler.model.TaskPanel.tmOrigin]; blank (and absent before) on a block of its own. */
    val tmOrigin: String = "",
    /** [org.example.project.scheduler.model.TaskPanel.tmShare]; false (and absent before) hides what it stands over. */
    val tmShare: Boolean = false,
    /** [org.example.project.scheduler.model.TaskPanel.tmFill]; false (and absent before) is a block a hand placed. */
    val tmFill: Boolean = false,
    /** [org.example.project.scheduler.model.TaskPanel.patternOrigin]. New 2026-10-11: absent before, a block of no pattern. */
    val patternOrigin: String = "",
    /** [org.example.project.scheduler.model.TaskPanel.tmLeft]. New 2026-10-17: absent before, nothing the hole rule filled. */
    val tmLeft: List<PersistedTimeRange> = emptyList(),
    /** [org.example.project.scheduler.model.TaskPanel.saidAtMillis]. New 2026-12-24: absent before, no percentage whose date is known. */
    val saidAtMillis: Long? = null,
)

/**
 * [org.example.project.scheduler.model.HiddenPanel]: one piece a hidden `tm_level` holds. Its [id] is the piece's
 * own, at the top of the object, so the row sync writes one row per piece (`EntityRows`).
 */
@Serializable
private data class PersistedHiddenPanel(
    val id: String,
    val panel: PersistedPanel,
    /** [org.example.project.scheduler.model.HiddenPanel.record]: completed work, not a block. */
    val record: Boolean = false,
)

@Serializable
private data class PersistedEditSession(
    val cellId: String,
    val renderVia: String? = null,
    val draftText: String,
    val mode: String,
    val selectedAssignTaskId: String? = null,
    val newTaskDraftId: String? = null,
    /** New 2026-11-03: absent = the session made none we know of. */
    val draftTaskIds: List<String> = emptyList(),
    val treeBefore: PersistedTreeSnapshot,
    val renameTreeBefore: PersistedTreeSnapshot? = null,
)

/** PRD §4 the default sub-tree template on one side of a history unit (see [DefaultSubtreeTemplate]). */
@Serializable
private data class PersistedDefaultSubtree(
    val tree: PersistedTreeSnapshot,
    val expanded: List<String> = emptyList(),
    val boundCells: List<String> = emptyList(),
)

/** One named alternative task tree (see [org.example.project.scheduler.state.TaskTreeEntry]). */
@Serializable
private data class PersistedTaskTree(
    val id: String,
    val title: String,
    val tree: PersistedTreeSnapshot,
    val expanded: List<String> = emptyList(),
    // The tree's position on the "All task trees" timeline. Absent (the default) = not on the timeline,
    // which is what every payload written before the timeline existed decodes to.
    val date: Long? = null,
)

/** The whole task-tree state on one side of a task-tree History Unit. */
@Serializable
private data class PersistedTaskTreeState(
    val trees: List<PersistedTaskTree> = emptyList(),
    val activeId: String? = null,
    val nextCounter: Int = 0,
    val tree: PersistedTreeSnapshot,
    val expanded: List<String> = emptyList(),
    /** The trees' ids in order. Absent on a unit written with whole copies, whose [trees] ARE the order. */
    val order: List<String>? = null,
)

@Serializable
private data class PersistedTreeSnapshot(
    val lists: List<PersistedList>,
    val cells: List<PersistedCell>,
    val tasks: List<PersistedTask>,
    val nextTaskCounter: Int,
    val nextCellCounter: Int? = null,
)

@Serializable
private data class PersistedList(
    val id: String,
    val parentCellId: String?,
    val cellIds: List<String>,
    val weightColumns: List<Double> = listOf(1.0),
    val optionalTaskIds: List<String> = emptyList(),
    val optionalTaskValues: Map<String, List<Double>> = emptyMap(),
    /**
     * PRD §5 the weight table's **default row**. Absent from every payload written before it existed, and
     * its default here is the built-in row (1 in the first column, 0 in the rest) — which is exactly what
     * a new task used to be given, so an older account loads behaving as it always did.
     */
    val defaultWeights: List<Double> = listOf(1.0),
)

@Serializable
private data class PersistedCell(
    val id: String,
    val parentListId: String,
    val taskId: String?,
    val priorityWeights: List<Double> = listOf(1.0),
    /** User rule 2026-10-03: the task cell categories this occurrence carries; absent before they existed. */
    val categoryIds: List<String> = emptyList(),
    /** User rule 2026-11-16: the weight as a formula of the instant; absent (blank) before it existed. */
    val weightFormula: String = "",
    /** User rule 2026-11-19: the presence ratio target as a formula of the instant; absent (blank) before it existed. */
    val presenceFormula: String = "",
)

/**
 * `side-dev/README.md` § *Restrictive Period*: the task's resilience map as loaded — its own if the payload
 * has one, else **migrated from the pre-resilience screen switches**.
 *
 * The migration is the identity the new model is built on: an on-screen task is exactly one forbidden inside
 * a "no on-screen task" period, so `onScreen = true` becomes a `0` against [PeriodKinds.NO_SCREEN] and
 * `onScreen = false` becomes no override at all (the default `1`). `doableDuringBreak` has no image here and
 * is deliberately dropped: the three dynamic periods are "no task allowed" end to end under the README, so
 * there is nothing left for the switch to open.
 *
 * Values are healed into `[0, 1]` on the way in ([PeriodKinds.clamp]) and an override equal to its kind's own
 * default is dropped, so a hand-edited or older payload cannot leave a task carrying a resilience the current
 * invariants forbid.
 */
    /**
     * A task's set of tasks, healed (docs/invariants/persistence.md: decode heals what current invariants forbid): a fraction above 1 is 1,
     * one at or below 0 (or not a number) fulfils nothing and is dropped, and a task never fulfils itself.
     */
    private fun decodeFulfilment(p: PersistedTask): Map<TaskId, Double> =
        p.fulfilment
            .filter { (id, fraction) -> id.isNotBlank() && id != p.id && fraction > 0.0 && !fraction.isNaN() }
            .entries.associate { (id, fraction) -> TaskId(id) to fraction.coerceAtMost(1.0) }

private fun decodeResilience(p: PersistedTask): Map<String, Double> {
    val raw = p.resilience ?: return if (p.onScreen) mapOf(PeriodKinds.NO_SCREEN to 0.0) else emptyMap()
    val out = HashMap<String, Double>(raw.size)
    for ((kindRaw, value) in raw) {
        // **Re-keyed, not just normalized.** A task is on-screen exactly when it holds a `0` against
        // `no screen`, and that kind was stored as `no on-screen task` until 2026-09-12: left alone, every
        // task in an existing account would carry its `0` under a name nothing asks about any more and would
        // read as OFF-screen — free to be placed inside the very periods it was being kept out of.
        val kind = PeriodKinds.migrateStoredKind(kindRaw)
        if (kind.isEmpty()) continue
        val clamped = PeriodKinds.clamp(value)
        if (clamped == PeriodKinds.defaultResilience(kind)) continue
        out[kind] = clamped
    }
    return out
}

/**
 * PRD §5: the account's categories as loaded. Everything an older or hand-edited payload could hold that the
 * current invariants forbid is healed here rather than surfaced — a blank title (a category is named by its
 * title, so a blank one is unreachable from every field that picks one), a duplicate id, a share outside
 * `[0, 1]`, and a second rule about one scope (at most one per scope is what the reducer keeps, keyed on the
 * sub-LIST so two cells of one mirrored task collapse into one rule here as well).
 *
 * A rule's scope is **migrated** the same way: a payload written while the scope was a *task* is read
 * through [SchedulerDomain.firstTaskOccurrence], the same cell "go to task" lands on, and a blank (which
 * is what the whole-tree scope has always been written as, and what a pre-root-rename payload's `task/main`
 * is rewritten to) becomes the whole tree. A legacy rule about a task no cell points at names no place the new model can
 * express, and is dropped — decode heals what an older payload holds rather than surfacing it.
 */
private fun List<PersistedCategory>.toCategories(scopeSource: SchedulerState): List<Category> {
    val seen = HashSet<String>()
    val out = mutableListOf<Category>()
    for (p in this) {
        if (p.title.isBlank()) continue
        if (!seen.add(p.id)) continue
        val keys = HashSet<String>()
        val rules = mutableListOf<CategoryRule>()
        for (r in p.rules) {
            val distance = r.distance
            if (distance != null && distance < 1) continue
            val legacy = r.scopeTaskId
            // A parent distance rule names no cell; a task cell rule names its cell, or — written before the scope
            // was a cell — its task's first occurrence, a blank (or the pre-rename root task) being the whole tree.
            val scope: CellId? =
                when {
                    distance != null -> null
                    r.scopeCellId != null -> CellId(r.scopeCellId)
                    legacy.isBlank() || legacy == WellKnownIds.ROOT_TASK.value -> null
                    else ->
                        SchedulerDomain.firstTaskOccurrence(scopeSource, TaskId(legacy))?.cellId
                            ?: continue
                }
            if (!keys.add(CategoryRules.ruleKey(scopeSource, scope, distance))) continue
            rules += CategoryRule(scope, distance, r.share.coerceIn(0.0, 1.0))
        }
        out += Category(
            id = CategoryId(p.id), title = p.title, rules = rules, kind = categoryKindNamed(p.kind),
            quotasProgressOn = p.quotasOn.filter { it.isNotBlank() && it != p.id }.distinct().map(::CategoryId),
            stopsQuotas = p.stopsQuotas.filter { it.isNotBlank() }.distinct(),
        )
    }
    return out
}

/** The `{n}` of a `category/user/{n}`, so the counter can be walked past ids the payload already used. */
private fun categoryIdSuffix(id: String): Int = id.substringAfterLast('/').toIntOrNull() ?: -1

/**
 * The period edit window's settings for one kind, as stored. `id` is the KIND, so the sync splits the list into
 * one row per kind (`EntityRows`) and an edit rewrites only that kind's row.
 */
@Serializable
private data class PersistedPeriodKindStyle(
    val id: String,
    /** The kind's "always present with it" set, as written before 2026-10-01 (read only while [folded] is false). */
    val companions: List<String> = emptyList(),
    val drawing: String = "",
    /** Written since 2026-10-01: what the kind carries is in the combination rules, not in [companions]. */
    val folded: Boolean = false,
    /**
     * [PeriodKindStyle.notices], in milliseconds — written since 2026-10-15. Absent (every row written before, and a
     * row an older build rewrites) reads as the KIND'S DEFAULT, never as none: the hour before bed keeps its 20 and 1
     * minute notices on an account that only ever chose its drawing.
     */
    val notices: List<Long>? = null,
    /** [PeriodKindStyle.tellsTimeline] — written since 2026-10-16, and only where it is not the kind's default. Absent: the default. */
    val tellsTimeline: Boolean? = null,
    /** [PeriodKindStyle.guidesBlinks] — written since 2026-12-30, and only where it is not the kind's default. Absent: the default. */
    val guidesBlinks: Boolean? = null,
    /**
     * Written with an eye break's row since 2026-12-30, when its notices began to be said. Until then every such row carried an
     * empty [notices] whatever was edited, so without this mark "none" is the default, not a choice.
     */
    val breakNotices: Boolean? = null,
)

/** The drawings four built-in kinds shipped with until 2026-10-02, when their default became [PeriodDrawing.None]. */
private val LEGACY_DEFAULT_DRAWINGS: Map<String, PeriodDrawing> =
    mapOf(
        PeriodKinds.INACTIVITY to PeriodDrawing.VerticalLines,
        PeriodKinds.SLEEP to PeriodDrawing.HorizontalLines,
        PeriodKinds.NO_SCREEN to PeriodDrawing.HalfCirclesLeft,
        PeriodKinds.BEFORE_BED to PeriodDrawing.Zigzags,
    )

private fun List<PersistedPeriodKindStyle>.toPeriodKindStyles(kinds: List<String>): Map<String, PeriodKindStyle> {
    val known = kinds.toSet()
    val out = LinkedHashMap<String, PeriodKindStyle>()
    for (p in this) {
        val kind = PeriodKinds.migrateStoredKind(p.id)
        if (kind !in known || kind in out) continue
        val stored = PeriodDrawing.entries.firstOrNull { it.name == p.drawing }
        // A row written before 2026-10-01 held the whole style whenever the kind's companion set was edited, its
        // drawing included even when nobody chose it. The four kinds whose default became "no drawing" (2026-10-02)
        // would read that as a chosen pattern: such a row at the drawing the kind SHIPPED with is the default.
        val drawing = stored?.takeUnless { !p.folded && it == LEGACY_DEFAULT_DRAWINGS[kind] } ?: PeriodKinds.defaultStyle(kind).drawing
        // Absent: the kind's default (a row written before the notices existed); present, healed to one value.
        val notices = p.chosenNotices()?.let(PeriodKinds::normalizedNotices) ?: PeriodKinds.defaultStyle(kind).notices
        out[kind] = PeriodKindStyle(
            drawing, notices, p.tellsTimeline ?: PeriodKinds.defaultStyle(kind).tellsTimeline, p.guidesBlinks ?: PeriodKinds.defaultStyle(kind).guidesBlinks,
        )
    }
    // A style at the kind's default (only its old companion set was stored) is no override any more.
    return out.filter { (kind, style) -> PeriodKinds.isUserDefined(kind) || style != PeriodKinds.defaultStyle(kind) }
}

/**
 * The period edit window's combination rules, as stored: ONE object (so one sync row of kind `field`), present only
 * once the account edited them — an emptied list still says "no rule", where an absent one says "the defaults".
 * [folded] is written since 2026-10-01, when the kinds' "always present with it" sets became rules; [lookingAway] since
 * 2026-12-25, when the breaks, the night and its hour came to bring "looking 20 feet away" ([PeriodKinds.healedCombinations]).
 */
@Serializable
private data class PersistedPeriodCombinations(
    val rules: List<PersistedPeriodCombination> = emptyList(),
    val folded: Boolean = false,
    val lookingAway: Boolean = false,
    /** Since 2026-12-27, when the night and its hour came to bring nothing. */
    val awayFromScreen: Boolean = false,
)

/**
 * One rule. [condition] is written since 2026-10-01 and [thenFormula] since its "then" could hold an `or`; before, a
 * rule was one field on each side ([kinds], [implies]), then a "then" of fields joined by `and` ([then]). Each older
 * shape is still written for a rule that still has it, so an older build reads it.
 */
@Serializable
private data class PersistedPeriodCombination(
    val id: String,
    val kinds: List<String> = emptyList(),
    val implies: List<String> = emptyList(),
    val condition: List<PersistedFormulaToken>? = null,
    val then: List<List<String>>? = null,
    val thenFormula: List<PersistedFormulaToken>? = null,
)

/** A formula token: [op] is `and`, `or`, `not`, `(` or `)`, or empty for a field of [kinds]. */
@Serializable
private data class PersistedFormulaToken(
    val op: String = "",
    val kinds: List<String> = emptyList(),
)

private fun List<PeriodFormulaToken>.toPersistedFormula(): List<PersistedFormulaToken> =
    map {
        when (it) {
            is PeriodFormulaToken.Kinds -> PersistedFormulaToken(kinds = it.kinds.sorted())
            PeriodFormulaToken.And -> PersistedFormulaToken("and")
            PeriodFormulaToken.Or -> PersistedFormulaToken("or")
            PeriodFormulaToken.Not -> PersistedFormulaToken("not")
            PeriodFormulaToken.Open -> PersistedFormulaToken("(")
            PeriodFormulaToken.Close -> PersistedFormulaToken(")")
        }
    }

/** The fields of a formula that is only fields joined by `and`, else `null`. */
private fun List<PeriodFormulaToken>.andFieldsOrNull(): List<Set<String>>? {
    val fields = filterIsInstance<PeriodFormulaToken.Kinds>().map { it.kinds }
    return if (this == PeriodFormula.allOf(fields)) fields else null
}

private fun org.example.project.scheduler.domain.PeriodCombination.toPersisted(): PersistedPeriodCombination {
    val thenFields = then.andFieldsOrNull()
    val single = (condition.singleOrNull() as? PeriodFormulaToken.Kinds)?.takeIf { thenFields?.size == 1 }
    return PersistedPeriodCombination(
        id = id,
        kinds = single?.kinds?.sorted().orEmpty(),
        implies = if (single != null) implies.sorted() else emptyList(),
        condition = condition.toPersistedFormula(),
        then = thenFields?.map { it.sorted() },
        thenFormula = then.toPersistedFormula(),
    )
}

private fun PersistedPeriodCombinations.toPeriodCombinations(
    known: List<String>,
): List<org.example.project.scheduler.domain.PeriodCombination> {
    val kinds = known.toSet()
    fun heal(names: List<String>) = names.map { PeriodKinds.migrateStoredKind(it) }.filterTo(LinkedHashSet()) { it in kinds }
    fun formula(tokens: List<PersistedFormulaToken>) =
        tokens.map { t ->
            when (t.op) {
                "and" -> PeriodFormulaToken.And
                "or" -> PeriodFormulaToken.Or
                "not" -> PeriodFormulaToken.Not
                "(" -> PeriodFormulaToken.Open
                ")" -> PeriodFormulaToken.Close
                else -> PeriodFormulaToken.Kinds(heal(t.kinds))
            }
        }
    return rules.mapNotNull { r ->
        val condition = r.condition?.let(::formula) ?: PeriodFormula.of(heal(r.kinds))
        val then =
            r.thenFormula?.let(::formula)
                ?: r.then?.let { fields -> PeriodFormula.allOf(fields.map(::heal)) }
                ?: PeriodFormula.of(heal(r.implies))
        val rule = org.example.project.scheduler.domain.PeriodCombination(r.id, condition, then)
        val namesAny = condition.any { it is PeriodFormulaToken.Kinds && it.kinds.isNotEmpty() }
        val readable = PeriodFormula.parse(condition) != null && PeriodFormula.parse(then) != null
        if (r.id.isBlank() || !namesAny || rule.implies.isEmpty() || !readable) null
        else rule
    }.distinctBy { it.id }
}

/**
 * The account's combination rules. A payload written before 2026-10-01 kept, per kind, an "always present with it" set
 * beside the rules: each becomes the rule `when <kind> then <set>` ([PeriodKinds.companionRule]) — the stored set where
 * the kind's style held one, else the kind's default one ([PeriodKinds.LEGACY_DEFAULT_COMPANIONS]); and its four layer
 * rules become [PeriodKinds.LAYERS_RULE] ([collapseLegacyLayerRules]). What was a kind's default until 2026-12-25 is its
 * default since ([PeriodKinds.healedCombinations]). An account that never edited either therefore decodes to exactly
 * [PeriodKinds.DEFAULT_COMBINATIONS].
 */
private fun decodePeriodCombinations(
    stored: PersistedPeriodCombinations?,
    styles: List<PersistedPeriodKindStyle>,
    known: List<String>,
): List<org.example.project.scheduler.domain.PeriodCombination> {
    if (stored?.folded == true) return stored.toPeriodCombinations(known).let { if (stored.awayFromScreen) it else PeriodKinds.healedCombinations(it) }
    val knownSet = known.toSet()
    val legacyStyles =
        styles.filterNot { it.folded }.associateBy { PeriodKinds.migrateStoredKind(it.id) }
            .filterKeys { it in knownSet }
    val folded =
        (PeriodKinds.LEGACY_DEFAULT_COMPANIONS.keys + known).distinct().mapNotNull { kind ->
            if (kind !in knownSet) return@mapNotNull null
            val companions =
                legacyStyles[kind]?.companions
                    ?.map { PeriodKinds.migrateStoredKind(it) }
                    ?.filterTo(LinkedHashSet()) { it != kind && it in knownSet }
                    ?: PeriodKinds.LEGACY_DEFAULT_COMPANIONS[kind].orEmpty()
            companions.takeIf { it.isNotEmpty() }?.let { PeriodKinds.companionRule(kind, it) }
        }
    val rules = stored?.toPeriodCombinations(known)?.let(::collapseLegacyLayerRules)
            ?: listOf(PeriodKinds.LAYERS_RULE, PeriodKinds.NO_SCREEN_LAYERS_RULE)
    return PeriodKinds.healedCombinations((rules + folded).distinctBy { it.id })
}

/**
 * The four one-field layer rules an account held by default until 2026-10-01, still all there and untouched, are the one
 * formula rule that replaced them ([PeriodKinds.LAYERS_RULE], same meaning) — put where the first of them stood. An
 * account that edited or removed any of them keeps what it has.
 */
private fun collapseLegacyLayerRules(
    rules: List<org.example.project.scheduler.domain.PeriodCombination>,
): List<org.example.project.scheduler.domain.PeriodCombination> {
    val legacy = PeriodKinds.LEGACY_LAYER_COMBINATIONS
    if (!rules.containsAll(legacy)) return rules
    val at = rules.indexOfFirst { it in legacy }
    val rest = rules.filterNot { it in legacy }
    return rest.take(at) + PeriodKinds.LAYERS_RULE + rest.drop(at)
}

@Serializable
private data class PersistedCategory(
    val id: String,
    val title: String,
    val rules: List<PersistedCategoryRule> = emptyList(),
    /** User rule 2026-10-03: `TaskCell` for a task cell category; absent (a task id category) before the switch. */
    val kind: String? = null,
    /** New 2026-12-01 ([Category.quotasProgressOn]): absent = it gates no quota. */
    val quotasOn: List<String> = emptyList(),
    /** New 2027-01-01 ([Category.stopsQuotas]): absent = it stops no quota. */
    val stopsQuotas: List<String> = emptyList(),
)

/** User 2026-12-01: [org.example.project.scheduler.domain.NewTaskDefaults] as stored. */
@Serializable
private data class PersistedNewTaskDefaults(
    val naming: List<String?> = emptyList(),
    /** Absent: the app's ([org.example.project.scheduler.domain.NewTaskDefaults.DEFAULT_CATEGORY_IDS]). */
    val categoryIds: List<String>? = null,
)

private fun org.example.project.scheduler.domain.NewTaskDefaults.toPersisted(): PersistedNewTaskDefaults =
    PersistedNewTaskDefaults(naming, categoryIds.takeIf { it != org.example.project.scheduler.domain.NewTaskDefaults.DEFAULT_CATEGORY_IDS })

private fun PersistedNewTaskDefaults.toNewTaskDefaults(): org.example.project.scheduler.domain.NewTaskDefaults =
    org.example.project.scheduler.domain.NewTaskDefaults(
        naming, categoryIds ?: org.example.project.scheduler.domain.NewTaskDefaults.DEFAULT_CATEGORY_IDS,
    ).healed()

/** A stored category kind, a task id category for an absent or unknown one. */
private fun categoryKindNamed(name: String?): CategoryKind =
    CategoryKind.entries.firstOrNull { it.name == name } ?: CategoryKind.TaskId

@Serializable
private data class PersistedCategoryRule(
    /**
     * PRD §5: the scope as a build made before it was a cell reads it — the task the scope cell points at,
     * and **blank for the whole tree**. Still written so such a build keeps holding the rule; never read when
     * [scopeCellId] is there.
     *
     * Blank rather than the root task's own id: a blank has decoded as "the whole tree" in every build there
     * has ever been, where the root's id moved (`task/main` before the root rename, `task/root` after) and a
     * pre-rename build handed the new one would fail to resolve it and drop the rule.
     */
    val scopeTaskId: String = "",
    /**
     * The scope CELL — since 2026-10-03 the cell the rule is RELATIVE TO (null: every carrier's ancestor at
     * [distance]). Absent in a payload written before the scope was one.
     */
    val scopeCellId: String? = null,
    val share: Double,
    /**
     * User rule 2026-10-03: a PARENT DISTANCE rule's distance — how many levels above each carrier its ancestor is.
     * Absent for a task cell rule, which is every rule written before the switch.
     */
    val distance: Int? = null,
)

@Serializable
private data class PersistedTask(
    val id: String,
    val title: String,
    val childTaskIds: List<String> = emptyList(),
    val occurrences: List<String> = emptyList(),
    val childListId: String? = null,
    // PRD §10 / §8: defaults keep payloads written before these fields existed loadable. A missing
    // minimum time decodes to the §10 default (45 min), matching a freshly created task.
    val minimumMinutes: Int = DEFAULT_MINIMUM_MINUTES,
    // User rule 2026-11-16: the minimum as a formula of the instant; absent (blank) before it existed.
    val minimumFormula: String = "",
    // User-authored numeric formula inputs; absent in previous payloads.
    val inputValues: Map<String, Int> = emptyMap(),
    val record: List<PersistedTimeRange> = emptyList(),
    // PRD §13: a missing schedule unit decodes to empty (a task with no schedule unit).
    val scheduleUnit: List<PersistedScheduleUnitEntry> = emptyList(),
    // PRD §13 Edit window: a missing text document decodes to empty (a task with no notes).
    val text: String = "",
    // PRD §8 screen switches — the PRE-RESILIENCE shape, kept for one reason: a payload written by an older
    // build carries them and nothing else, and `resilience` below is migrated FROM them on load. Still
    // written, so an older build reading a newer payload keeps scheduling on-screen tasks correctly.
    val onScreen: Boolean = true,
    val doableDuringBreak: Boolean = false,
    // `side-dev/README.md` § Restrictive Period: the task's resilience per period KIND, overrides only.
    // Absent (every payload written before kinds existed) ⇒ migrated from [onScreen] on load.
    val resilience: Map<String, Double>? = null,
    // PRD §5: the categories the task carries, by id. Absent (every payload written before categories
    // existed) ⇒ none, which is what a task that has never been given one holds.
    val categoryIds: List<String> = emptyList(),
    // PRD §4 Default sub-tree: the template lists whose rows are owed here and not written yet. Absent
    // (every payload written before the promise existed, and every task that owes nothing) ⇒ none, which is
    // exactly what a build that grafted the template eagerly left behind.
    val pendingDefaultSubtree: List<String> = emptyList(),
    // PRD §9 the set of tasks this task fulfils, by task id, each at its fraction in (0, 1]. Absent (every payload
    // written before 2026-10-03, and every task with no set) ⇒ none.
    val fulfilment: Map<String, Double> = emptyMap(),
    // PRD §7 Search: where a task in no task tree last sat. Absent (every payload written before the field
    // existed, and every task a tree still holds) ⇒ none — a task cut from the tree by an older build has no
    // path to recover, and the search window draws its path box empty.
    val lastTreePath: List<String> = emptyList(),
)

@Serializable
private data class PersistedScheduleUnitEntry(
    val title: String,
    val spanMinutes: Int,
)

@Serializable
private data class PersistedTimeRange(
    val start: Long,
    val end: Long,
)

/**
 * A window read back by the name it was persisted under — a unit's window, the focused window, a focus move's two
 * ends — or null for a name this build does not know (a newer build's window). The one reading, so the three
 * cannot disagree about what an unknown name means.
 *
 * Heals the retired names (windows removed 2026-09-25), each read back as the window its edits now live in, so
 * they stay undoable from there: `TaskList`, the "All tasks" window, recorded edits to the live tree — the tree's;
 * `Reminders`, the list of every reminder, recorded reminder edits — the Search window's, where a reminder is now
 * opened (its own window takes no focus of its own, so its edits are stamped with Search's).
 */
/** A stored window name — or a copy's frame id, `Search#2` ([windowColumn]): its window. */
private fun windowNamed(stored: String): HistoryWindow? {
    val name = stored.substringBefore('#')
    return RETIRED_WINDOWS[name] ?: HistoryWindow.entries.firstOrNull { it.name == name }
}

private val RETIRED_WINDOWS: Map<String, HistoryWindow> =
    mapOf("TaskList" to HistoryWindow.Tree, "Reminders" to HistoryWindow.Search)

/** [PanelDelta.records]' half on the wire: null when the gesture moved no record, so older units read the same. */
private fun Map<TaskId, List<TaskTimeRange>>.toPersistedRanges(): Map<String, List<PersistedTimeRange>>? =
    takeIf { it.isNotEmpty() }
        ?.mapKeys { it.key.value }
        ?.mapValues { e -> e.value.map { PersistedTimeRange(it.startEpochMillis, it.endEpochMillis) } }

private fun Map<String, List<PersistedTimeRange>>?.toRecordRanges(): Map<TaskId, List<TaskTimeRange>> =
    orEmpty().mapKeys { TaskId(it.key) }.mapValues { e -> e.value.map { TaskTimeRange(it.start, it.end) } }

/** [SchedulerState.eyeGoals]: an object, so that no goal at all is not the absence of a choice. */
@Serializable
private data class PersistedEyeGoals(val goals: List<PersistedEyeGoal> = emptyList())

@Serializable
private data class PersistedEyeGoal(val light: Boolean = false, val within: Long = 0L, val rests: List<PersistedEyeRest> = emptyList())

@Serializable
private data class PersistedEyeRest(val count: Int = 1, val length: Long = 0L)

@Serializable
private data class PersistedBlinkGoal(val times: Int = 3, val least: Long = 0L, val most: Long = 0L)

private fun List<EyeGoal>.toPersistedGoals(): List<PersistedEyeGoal> =
    map { g -> PersistedEyeGoal(g.light, g.withinMillis, g.rests.map { PersistedEyeRest(it.count, it.lengthMillis) }) }

private fun List<PersistedEyeGoal>.toEyeGoals(): List<EyeGoal> = map { g -> EyeGoal(g.light, g.within, g.rests.map { EyeRest(it.count, it.length) }) }

private fun BlinkGoal.toPersisted(): PersistedBlinkGoal = PersistedBlinkGoal(times, leastApartMillis, mostApartMillis)

private fun PersistedBlinkGoal.toBlinkGoal(): BlinkGoal = BlinkGoal(times, least, most)

/** [org.example.project.scheduler.state.PeriodCrossing] of one panel; [sinceMillis] null = never restated. */
@Serializable
private data class PersistedPeriodCrossing(
    val panelId: String,
    val sinceMillis: Long? = null,
    val ranges: List<PersistedTimeRange> = emptyList(),
)

/**
 * PRD §6 (user rule 2026-10-01, "history units for almost every user action"; 2026-11-01): **the settings a
 * [org.example.project.scheduler.state.SettingsDelta] carries as plain entries** — every switch, number and default of
 * the account that has no kind of its own in the delta, each pin, each task relation's mark and each task's link. Key →
 * value as text, diffed entry by entry, so a unit holds the one entry it moved and undoes it three-way
 * ([org.example.project.scheduler.state.EntryChanges]). Here for the `Persisted*` mappers. A new setting is one line in
 * [of] and one in [with]; `SettingEntriesTest` walks them all back.
 */
internal object SettingEntries {
    private val json = Json { ignoreUnknownKeys = true }

    /** The entries that are local-only view state: the fields [SchedulerState.withLocalViewStateNeutralized] resets. */
    val LOCAL_ONLY: Set<String> =
        setOf("showScreenBreaks", "showReminders", "calendarDayMode", "planResources", "soundMuted", "popupsFarFromBottomRight", "deviceDatabaseLimitBytes")

    private fun pair(prefix: String, a: String, b: String): String = "$prefix|$a|$b"

    /** The elements (by key) the entry [key] is about, from what it held ([values], before and after): none for a setting of the account. */
    fun elementsOf(key: String, values: List<String>): List<String> =
        when (key.substringBefore('|')) {
            // (whose list it is; what is put in it is not changed by it)
            "association" -> values.map { it.substringBefore('\n') }
            "elementCategory" -> values.mapNotNull { it.split('\n').getOrNull(1) }
            "elementList" -> values.mapNotNull { runCatching { json.decodeFromString(PersistedElementList.serializer(), it).element }.getOrNull() }
            "elementPriority", "subList" -> listOf(key.substringAfter('|'))
            else -> emptyList()
        }.distinct()

    fun of(s: SchedulerState): Map<String, String> =
        buildMap {
            put("automaticSchedule", s.automaticSchedule.toString())
            put("soundVolume", s.soundVolume.toString())
            put("minimumTimeWeight", s.minimumTimeWeight.toString())
            put("userRules", s.userRules)
            s.eyeGoals?.let { put("eyeGoals", json.encodeToString(PersistedEyeGoals.serializer(), PersistedEyeGoals(it.toPersistedGoals()))) }
            if (s.blinkGoal != BlinkGoal()) put("blinkGoal", json.encodeToString(PersistedBlinkGoal.serializer(), s.blinkGoal.toPersisted()))
            put("serverDatabaseLimitBytes", s.serverDatabaseLimitBytes.toString())
            put("deviceDatabaseLimitBytes", s.deviceDatabaseLimitBytes.toString())
            put("soundMuted", s.soundMuted.toString())
            put("popupsFarFromBottomRight", s.popupsFarFromBottomRight.toString())
            put("planResources", s.planResources?.toString() ?: "auto")
            put("showScreenBreaks", s.showScreenBreaks.toString())
            put("showReminders", s.showReminders.toString())
            put("calendarDayMode", s.calendarDayMode.toString())
            put("defaultSubtreeEnabled", s.defaultSubtreeEnabled.toString())
            put("bedtimeDevices", s.bedtimeDevices.name)
            put("deepCopyMaxDepth", s.deepCopyMaxDepth.toString())
            put("deepCopyUnlimited", s.deepCopyUnlimited.toString())
            put("copyIncludeIds", s.copyIncludeIds.toString())
            put("copyPriorityTables", s.copyPriorityTables.toString())
            put("copyIncludeText", s.copyIncludeText.toString())
            put("copyIncludePriorityPercentages", s.copyIncludePriorityPercentages.toString())
            put("copyIncludeMinimumTime", s.copyIncludeMinimumTime.toString())
            put("copyIncludeTitles", s.copyIncludeTitles.toString())
            put("copyExcludeTitle", s.copyExcludeTitle)
            s.sleepingUntilMillis?.let { put("sleepingUntilMillis", it.toString()) }
            s.sleepingSinceMillis?.let { put("sleepingSinceMillis", it.toString()) }
            for (mode in LineMode.entries) LineModes.textOf(s.modeSwitches, mode)?.let { put("mode|" + mode.name, it) }
            for ((key, does) in s.modeActions) put("modeAction|" + key, does)
            put("newAlarmDefaults", json.encodeToString(PersistedAlarm.serializer(), s.newAlarmDefaults.toPersisted()))
            put("newTimerDefaults", json.encodeToString(PersistedTimer.serializer(), s.newTimerDefaults.toPersisted()))
            put("newQuotaDefaults", json.encodeToString(PersistedQuota.serializer(), s.newQuotaDefaults.toPersisted()))
            put("newWorkplaceDefaults", json.encodeToString(PersistedWorkplaceSetup.serializer(), s.newWorkplaceDefaults.toPersisted()))
            put("newReminderDefaults", json.encodeToString(PersistedChoreEntry.serializer(), s.newReminderDefaults.toPersisted()))
            put("newAlarmTimes", json.encodeToString(PersistedNewElementTimes.serializer(), s.newAlarmTimes.toPersisted()))
            put("newReminderTimes", json.encodeToString(PersistedNewElementTimes.serializer(), s.newReminderTimes.toPersisted()))
            put("newTaskDefaults", json.encodeToString(PersistedNewTaskDefaults.serializer(), s.newTaskDefaults.toPersisted()))
            put("appSeeded", s.appSeeded.sorted().joinToString(","))
            for ((key, cells) in s.relativePriorityPins) {
                put(pair("rpin", key.taskId.value, key.relativeTo.value), cells.map { it.value }.sorted().joinToString(","))
            }
            for ((list, pins) in s.priorityWeightPins) {
                put("wpin|" + list.value, pins.map { "${it.column}:${it.cellId?.value.orEmpty()}" }.sorted().joinToString(","))
            }
            for ((key, mark) in s.taskRelations) {
                put(pair("mark", key.taskId.value, key.relativeTo.value), "${mark.kept},${mark.retargeted},${mark.hidden}")
            }
            for (link in s.taskLinks) put("link|" + link.taskId.value, link.linkedTo.value)
            for (c in s.elementCategories) put("elementCategory|" + c.id, c.parent + "\n" + c.child + "\n" + c.rank)
            for (a in s.associations) put("association|" + a.id, a.element + "\n" + a.other + "\n" + a.rank)
            for (l in s.elementLists) put("elementList|" + l.id, json.encodeToString(PersistedElementList.serializer(), PersistedElementList(l.id, l.element, l.title, l.members)))
            for (id in s.heldValues) put("held|$id", "true")
            for (m in s.categorySubLists) put("subList|" + m.element, m.list)
            for (r in s.graphRules) put("graphRule|" + r.id, r.kind.name + "\n" + r.element + "\n" + r.other)
            for (p in s.elementPriorities) put("elementPriority|" + p.element, p.share.toString())
            for (p in s.categoryPriorities) put(pair("categoryPriority", p.task.value, p.relativeTo.value), p.share.toString())
        }

    /** [s] with the entry [key] set to [value] — null removes a pin, a mark, a link, a mode's switches, or clears a sleeping instant. */
    fun with(s: SchedulerState, key: String, value: String?): SchedulerState {
        val parts = key.split('|', limit = 3)
        return when (parts[0]) {
            "rpin" -> {
                val pin = RelativePriorityPinKey(TaskId(parts[1]), TaskId(parts[2]))
                val cells = value?.split(',')?.filter { it.isNotEmpty() }?.mapTo(LinkedHashSet()) { CellId(it) }
                s.copy(relativePriorityPins = if (cells.isNullOrEmpty()) s.relativePriorityPins - pin else s.relativePriorityPins + (pin to cells))
            }
            "wpin" -> {
                val list = CellListId(parts[1])
                val pins =
                    value?.split(',')?.filter { it.isNotEmpty() }?.mapTo(LinkedHashSet()) { text ->
                        PriorityWeightPin(text.substringAfter(':').ifEmpty { null }?.let(::CellId), text.substringBefore(':').toInt())
                    }
                s.copy(priorityWeightPins = if (pins.isNullOrEmpty()) s.priorityWeightPins - list else s.priorityWeightPins + (list to pins))
            }
            "mark" -> {
                val pairKey = TaskRelationKey(TaskId(parts[1]), TaskId(parts[2]))
                val flags = value?.split(',')
                s.copy(
                    taskRelations =
                        if (flags == null) s.taskRelations - pairKey
                        else s.taskRelations + (pairKey to TaskRelationMark(kept = flags[0].toBoolean(), retargeted = flags[1].toBoolean(), hidden = flags[2].toBoolean())),
                )
            }
            "link" -> {
                val task = TaskId(parts[1])
                val others = s.taskLinks.filterNot { it.taskId == task }
                s.copy(taskLinks = if (value == null) others else others + org.example.project.scheduler.model.TaskLink(task, TaskId(value)))
            }
            "elementCategory" -> {
                val id = key.substringAfter('|')
                val others = s.elementCategories.filterNot { it.id == id }
                val row = value?.split('\n')?.takeIf { it.size == 3 }
                s.copy(elementCategories = if (row == null) others else others + org.example.project.scheduler.domain.ElementLink(id, row[0], row[1], row[2].toDoubleOrNull() ?: 0.0))
            }
            "association" -> {
                val id = key.substringAfter('|')
                val row = value?.split('\n')?.takeIf { it.size == 3 }?.let { org.example.project.scheduler.domain.ElementAssociation(it[0], it[1], it[2].toDoubleOrNull() ?: 0.0) }
                val others = s.associations.filterNot { it.id == id }
                s.copy(associations = if (row == null) others else others + row)
            }
            "elementList" -> {
                val id = key.substringAfter('|')
                val at = s.elementLists.indexOfFirst { it.id == id }
                val row = value?.let { runCatching { json.decodeFromString(PersistedElementList.serializer(), it) }.getOrNull() }
                    ?.let { org.example.project.scheduler.domain.ElementList(it.id, it.element, it.title, it.members) }
                s.copy(
                    elementLists = when {
                        row == null -> s.elementLists.filterNot { it.id == id }
                        at < 0 -> s.elementLists + row
                        else -> s.elementLists.toMutableList().also { it[at] = row }
                    },
                )
            }
            "held" -> key.substringAfter('|').let { id -> s.copy(heldValues = if (value == null) s.heldValues - id else (s.heldValues + id).distinct()) }
            "subList" -> {
                val element = key.substringAfter('|')
                val others = s.categorySubLists.filterNot { it.element == element }
                s.copy(categorySubLists = if (value == null) others else others + org.example.project.scheduler.domain.CategorySubListMember(element, value))
            }
            "graphRule" -> {
                val id = key.substringAfter('|')
                val others = s.graphRules.filterNot { it.id == id }
                val row = value?.split('\n')?.takeIf { it.size == 3 }?.let { PersistedGraphRule(it[1], it[0], it[2]).toGraphRule() }
                s.copy(graphRules = if (row == null) others else others + row)
            }
            "elementPriority" ->
                org.example.project.scheduler.domain.ElementPriorities.with(s, listOf(key.substringAfter('|')), value?.toDoubleOrNull())
            "categoryPriority" ->
                org.example.project.scheduler.domain.CategoryPriority(TaskId(parts[1]), TaskId(parts[2]), value?.toDoubleOrNull() ?: 0.0).let { row ->
                    val others = s.categoryPriorities.filterNot { it.id == row.id }
                    s.copy(categoryPriorities = if (value == null) others else others + row)
                }
            "sleepingUntilMillis" -> s.copy(sleepingUntilMillis = value?.toLong())
            "sleepingSinceMillis" -> s.copy(sleepingSinceMillis = value?.toLong())
            "eyeGoals" -> s.copy(eyeGoals = value?.let { json.decodeFromString(PersistedEyeGoals.serializer(), it).goals.toEyeGoals() })
            "blinkGoal" -> s.copy(blinkGoal = value?.let { json.decodeFromString(PersistedBlinkGoal.serializer(), it).toBlinkGoal() } ?: BlinkGoal())
            "mode" -> LineMode.entries.firstOrNull { it.name == parts[1] }?.let { s.copy(modeSwitches = LineModes.withText(s.modeSwitches, it, value)) } ?: s
            "modeAction" -> key.substringAfter('|').let { s.copy(modeActions = if (value == null) s.modeActions - it else s.modeActions + (it to value)) }
            else -> if (value == null) s else withScalar(s, key, value)
        }
    }

    private fun withScalar(s: SchedulerState, key: String, value: String): SchedulerState =
        when (key) {
            "automaticSchedule" -> s.copy(automaticSchedule = value.toBoolean())
            "soundVolume" -> s.copy(soundVolume = value.toDouble())
            "minimumTimeWeight" -> s.copy(minimumTimeWeight = value.toDouble())
            "userRules" -> s.copy(userRules = value)
            "serverDatabaseLimitBytes" ->
                s.copy(serverDatabaseLimitBytes = org.example.project.scheduler.domain.ServerBudget.serverLimitOf(value.toLong()))
            "deviceDatabaseLimitBytes" ->
                s.copy(deviceDatabaseLimitBytes = org.example.project.scheduler.domain.ServerBudget.deviceLimitOf(value.toLong()))
            "soundMuted" -> s.copy(soundMuted = value.toBoolean())
            "popupsFarFromBottomRight" -> s.copy(popupsFarFromBottomRight = value.toBoolean())
            "planResources" -> s.copy(planResources = value?.toDoubleOrNull()?.takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0))
            "showScreenBreaks" -> s.copy(showScreenBreaks = value.toBoolean())
            "showReminders" -> s.copy(showReminders = value.toBoolean())
            "calendarDayMode" -> s.copy(calendarDayMode = value.toBoolean())
            "defaultSubtreeEnabled" -> s.copy(defaultSubtreeEnabled = value.toBoolean())
            "bedtimeDevices" -> s.copy(bedtimeDevices = bedtimeDevicesNamed(value))
            "deepCopyMaxDepth" -> s.copy(deepCopyMaxDepth = value.toInt())
            "deepCopyUnlimited" -> s.copy(deepCopyUnlimited = value.toBoolean())
            "copyIncludeIds" -> s.copy(copyIncludeIds = value.toBoolean())
            "copyPriorityTables" -> s.copy(copyPriorityTables = value.toBoolean())
            "copyIncludeText" -> s.copy(copyIncludeText = value.toBoolean())
            "copyIncludePriorityPercentages" -> s.copy(copyIncludePriorityPercentages = value.toBoolean())
            "copyIncludeMinimumTime" -> s.copy(copyIncludeMinimumTime = value.toBoolean())
            "copyIncludeTitles" -> s.copy(copyIncludeTitles = value.toBoolean())
            "copyExcludeTitle" -> s.copy(copyExcludeTitle = value)
            "newAlarmDefaults" -> s.copy(newAlarmDefaults = json.decodeFromString(PersistedAlarm.serializer(), value).toAlarmEntry())
            "newTimerDefaults" -> s.copy(newTimerDefaults = json.decodeFromString(PersistedTimer.serializer(), value).toTimerEntry())
            "newQuotaDefaults" -> s.copy(newQuotaDefaults = json.decodeFromString(PersistedQuota.serializer(), value).toQuotaEntry())
            "newWorkplaceDefaults" -> s.copy(newWorkplaceDefaults = json.decodeFromString(PersistedWorkplaceSetup.serializer(), value).toWorkplaceSetup())
            "newReminderDefaults" -> s.copy(newReminderDefaults = json.decodeFromString(PersistedChoreEntry.serializer(), value).toChoreEntry())
            "newAlarmTimes" -> s.copy(newAlarmTimes = json.decodeFromString(PersistedNewElementTimes.serializer(), value).toNewElementTimes())
            "newReminderTimes" -> s.copy(newReminderTimes = json.decodeFromString(PersistedNewElementTimes.serializer(), value).toNewElementTimes())
            "newTaskDefaults" -> s.copy(newTaskDefaults = json.decodeFromString(PersistedNewTaskDefaults.serializer(), value).toNewTaskDefaults())
            "appSeeded" -> s.copy(appSeeded = value.split(',').filter { it.isNotBlank() }.toSet())
            else -> s
        }
}
