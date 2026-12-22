package org.example.project.ui

import androidx.compose.foundation.layout.Arrangement
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.platform.Diagnostics
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.state.CellEditMode
import org.example.project.scheduler.state.EditExitNavigation
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.cellEditModeOptions

/** The rectangle's size, or the room there is. Wide enough for a Search section ([COMPACT_SECTION_MIN_WIDTH]). */
// User rule 2026-11-16 (*"the pop-up windows are a little too wide"*): 560 until then.

/**
 * User rule 2026-11-02: where the rectangle of a cell in Edit Mode stands, all in the same coordinates: **below** the
 * cell, else **above** it, each where it fits whole in [room].
 *
 * User rule 2026-11-13: *"the search window that pop-ups when entering edit mode must never hide the cross button and
 * down arrow"* — they stand on the cell's line, beside it. So the rectangle NEVER stands on that line: it stood at the
 * cell's left or right where neither below nor above fitted, and over the cell where nothing did. Fitting neither
 * below nor above, it takes the larger of the two rooms and is as tall as that room.
 */
internal fun cellEditPopupBounds(anchor: Rect, popup: IntSize, room: IntSize): androidx.compose.ui.unit.IntRect {
    val width = popup.width
    val height = popup.height
    val x = anchor.left.toInt().coerceIn(0, (room.width - width).coerceAtLeast(0))
    val top = anchor.top.toInt().coerceIn(0, room.height)
    val bottom = anchor.bottom.toInt().coerceIn(0, room.height)
    val below = room.height - bottom
    return when {
        height <= below -> androidx.compose.ui.unit.IntRect(x, bottom, x + width, bottom + height)
        height <= top -> androidx.compose.ui.unit.IntRect(x, top - height, x + width, top)
        below >= top -> androidx.compose.ui.unit.IntRect(x, bottom, x + width, room.height)
        else -> androidx.compose.ui.unit.IntRect(x, 0, x + width, top)
    }
}

/**
 * **Where a field's window stands** ([FieldSearchPopup]): the pop-ups' one placing ([popupFit], user rule 2026-12-16),
 * stuck to the row of the field as the [list] it is a row of shows it, inside the app's content area ([room]).
 */
internal fun fieldPopupBounds(
    anchor: Rect,
    list: Rect?,
    popup: IntSize,
    room: IntSize,
    rows: List<LeveledRow> = emptyList(),
    /** The least it is shrunk to, in the room's pixels ([popupLeast]). */
    least: IntSize = POPUP_LEAST,
): androidx.compose.ui.unit.IntRect {
    fun Rect.int() = androidx.compose.ui.unit.IntRect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
    val area = androidx.compose.ui.unit.IntRect(0, 0, room.width, room.height)
    // User rule 2026-11-27 (*"Make sure the window appears only stuck to the caller"*): the pop-ups' one placing and sizing,
    // [popupFit] since 2026-12-16 — the spot pushed back into the room afterwards used to leave the field.
    val fit = popupFit(anchor.int(), popup, area, list?.int(), rows, least = least)
    return androidx.compose.ui.unit.IntRect(fit.at.x, fit.at.y, fit.at.x + fit.size.width, fit.at.y + fit.size.height)
}

/**
 * One cell in Edit Mode, as its row told it ([PublishCellEditPopup]). [state] is the DRAWN state, the one holding the
 * edit session (a projection in the §4 template and a Search sub-tree) and the one [onIntent] speaks to; [namingSource]
 * is the account's, which the Search section looks through.
 */
internal data class CellEditPopupRequest(
    val state: SchedulerState,
    val namingSource: SchedulerState,
    /** The cell edited; null for a task row out of the tree ([rename]). */
    val cellId: CellId?,
    val onIntent: (SchedulerIntent) -> Unit,
    val refocusField: () -> Unit,
    /** The cell's field in the window, read at layout: the rectangle follows a scrolled tree, nothing recomposes. */
    val anchor: () -> Rect?,
    /** The cell's edit: a press in the rectangle is a press in it (`rememberOutsidePressEditor`). */
    val region: OutsidePressEditor,
    /**
     * Anomaly 2026-11-11: a task row of a Search window's result list in Edit Mode shows the rectangle too, as a tree
     * cell does. Its edit is the window's own, not the state's session, and stuck to Rename: its draft is told here.
     */
    val rename: RowRename? = null,
)

/** The Edit Mode of a task row out of the tree ([CellEditPopupRequest.rename]): its draft, how it changes, how it is left. */
internal data class RowRename(
    val draft: String,
    val onDraft: (String) -> Unit,
    val onCancel: () -> Unit,
)

/** What the rows publish and the top layer draws: at most one edit session is on screen. */
internal class CellEditPopupHost {
    private var owner: Any? = null

    /**
     * User rule 2026-11-04: **the configuration of the Search window a cell's Edit Mode shows**, all of it but the text
     * (the cell's draft, [withDraft]) — set through the configurations arrow after the cell's cross, and kept from one
     * Edit Mode to the next for this run of the app, like a Search window's own. Its default lists the tasks by title.
     */
    var searchConfig: SearchDomain.Config
        get() = chosen ?: opened
        set(value) { chosen = value }
    private var chosen: SearchDomain.Config? by mutableStateOf(null)

    /** The account's context defaults (`App` keeps them current): what the Edit Mode's window opens with until changed. */
    var contextDefaults: List<org.example.project.scheduler.domain.ContextDefault> by mutableStateOf(emptyList())

    /** User rule 2026-11-27: its context's default as the account has it ([org.example.project.scheduler.domain.ContextDomain.opened]). */
    val opened: SearchDomain.Config
        get() = org.example.project.scheduler.domain.ContextDomain.opened(contextDefaults, DEFAULT_SEARCH)

    /**
     * User rule 2026-11-11: what that Search window shows of itself, kept from one Edit Mode to the next as its
     * configuration is. It opens on its search section alone ([PICKER_SPLITS]); its background menu shows the rest.
     */
    var splits: SearchSplits by mutableStateOf(PICKER_SPLITS)

    /** [searchConfig] searching [draft], the cell's text. */
    fun withDraft(draft: String): SearchDomain.Config = searchConfig.copy(query = draft)

    /** A change of the Edit Mode's search ([next]): its text is the cell's ([onDraft]), the rest is kept here. */
    fun change(next: SearchDomain.Config, draft: String, onDraft: (String) -> Unit) {
        searchConfig = next.copy(query = "")
        if (next.query != draft) onDraft(next.query)
    }

    companion object {
        val DEFAULT_SEARCH: SearchDomain.Config get() = SearchDomain.contextDefault(SearchDomain.TASK_PICKER_CONTEXT)

        /** The picker as it opens (user rule 2026-11-02): no head, no actions, no added elements — hidden, not retracted. */
        val PICKER_SPLITS: SearchSplits = SearchSplits(headerRemoved = true, actionsRemoved = true, addedRemoved = true)
    }
    var request: CellEditPopupRequest? by mutableStateOf(null)
        private set

    fun publish(from: Any, next: CellEditPopupRequest) {
        owner = from
        if (request != next) request = next
    }

    fun retract(from: Any) {
        if (owner !== from) return
        owner = null
        request = null
    }
}

internal val LocalCellEditPopupHost = staticCompositionLocalOf<CellEditPopupHost?> { null }

/** Tells the top layer about the cell this row is editing, for as long as it is composed. */
@Composable
internal fun PublishCellEditPopup(request: CellEditPopupRequest) {
    val host = LocalCellEditPopupHost.current ?: return
    val owner = remember { Any() }
    SideEffect { host.publish(owner, request) }
    DisposableEffect(host, owner) { onDispose { host.retract(owner) } }
}

/**
 * User rule 2026-11-02: **a task cell in Edit Mode shows a rectangle** ([cellEditPopupBounds]): one switch, "switch task"
 * on (the default) or "rename" off, over a Search window reduced to its search section ([SearchPicker]). The bar IS the
 * cell's draft, both ways, and starts with its completion list on the task titles.
 *
 * A layer of the content area and not a `Popup`: a non-focusable `Popup` cannot be typed in, and a focusable one eats the
 * outside press that §4's Forced Exit needs to go on and select the next cell. Being in the window, a press in it reaches
 * the root observer, so the rectangle is a part of the cell's edit ([outsidePressPart]). It also passes the content
 * area's own observer, which would drop the frame focus: it gives it back to the window the cell is in.
 */
@Composable
internal fun CellEditPopupLayer(
    host: CellEditPopupHost,
    modifier: Modifier = Modifier,
    /** The Search window, as `App` alone can build it ([SearchWindow] with its [SearchPicker]). */
    search: @Composable (config: SearchDomain.Config, onConfigChange: (SearchDomain.Config) -> Unit, picker: SearchPicker, modifier: Modifier) -> Unit,
) {
    val request = host.request ?: return
    val rename = request.rename
    val session = request.state.editSession
    if (rename == null && session == null) return
    val state = request.state
    val cellId = request.cellId
    // The draft and its writer: the cell's session, or the row's own edit ([CellEditPopupRequest.rename]).
    val draft = rename?.draft ?: session!!.draftText
    val onDraft: (String) -> Unit = rename?.onDraft ?: { request.onIntent(SchedulerIntent.UpdateEditText(it)) }
    val cancel: () -> Unit = rename?.onCancel ?: { request.onIntent(SchedulerIntent.CancelEdit) }
    val frames = LocalWindowFrameHost.current
    val cellWindow = remember(cellId) { frames?.focusedId }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // User rule 2026-11-27: the size it opens at is its context's ([contextSize]).
    val cellEditSize = contextSize("Cell edit")

    // Read once a session: the list's question does not change as the draft does, and it walks a sub-tree per task.
    // A row out of the tree changes no cell: every task is listed, to be looked through.
    val eligible = remember(cellId) { if (cellId == null) request.namingSource.tasks.keys else SchedulerDomain.assignableTaskIds(state, cellId) }
    val changing = rename == null && session?.mode == CellEditMode.ChangeTask
    val intent = request.onIntent
    val picker =
        SearchPicker(
            eligible = eligible,
            canPick = changing,
            onPick = { taskId ->
                intent(SchedulerIntent.PickTaskFromMenu(taskId))
                intent(SchedulerIntent.ExitEdit(EditExitNavigation.Stay))
            },
            // User rule 2026-11-04: the creation row stands first whenever the cell can change task.
            onNewTask = if (changing) {
                {
                    intent(SchedulerIntent.SelectCreateAssignTask)
                    intent(SchedulerIntent.ExitEdit(EditExitNavigation.Stay))
                }
            } else {
                null
            },
            onCancel = cancel,
        )
    val config = host.withDraft(draft)

    Layout(
        content = {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .outsidePressPart(request.region)
                    .raiseOnPress { cellWindow?.let { frames?.focus(it) } }
                    // The tree's Escape, which the caret being in the rectangle no longer reaches.
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                            cancel()
                            true
                        } else {
                            false
                        }
                    },
            ) {
                // It IS the Search window: it wears a window's surface itself ([LocalPopupChrome], [WindowSurface]), the
                // rename / switch task above its search, inside it.
                val top: @Composable () -> Unit = {
                    // A cell being created has one mode, and so no switch ([cellEditModeOptions]).
                    val modes = if (cellId == null) emptyList() else cellEditModeOptions(state, cellId, intent, request.refocusField)
                    if (modes.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Switch(
                                checked = changing,
                                onCheckedChange = { modes.first { option -> !option.selected }.onSelect() },
                                modifier = Modifier.scale(0.7f),
                            )
                            Text(
                                text = if (changing) "switch task" else "rename",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
                // A field's pop-up opened in it stands inside the cell's edit ([LocalEnclosingEdits]).
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalEnclosingEdits provides listOf(request.region),
                    LocalPopupChrome provides PopupChrome(top),
                ) {
                    search(
                        config,
                        { next -> host.change(next, draft, onDraft) },
                        picker,
                        Modifier.fillMaxSize(),
                    )
                }
            }
        },
        modifier = modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() },
    ) { measurables, constraints ->
        val (width, height) = fittedPx(cellEditSize, constraints.maxWidth, constraints.maxHeight)
        // Placed before it is measured: where it fits neither below nor above, it is as tall as the room it takes.
        val bounds = request.anchor()?.let {
            cellEditPopupBounds(it.translate(-origin), IntSize(width, height), IntSize(constraints.maxWidth, constraints.maxHeight))
        }
        val placeable = measurables.single().measure(Constraints.fixed(bounds?.width ?: width, bounds?.height ?: height))
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (bounds != null) placeable.place(bounds.topLeft)
        }
    }
}

/**
 * User rule 2026-11-12: **a field whose Search window pops up under it** ("Add a parent", "List of parents" of the actions
 * section): where it stands, what bounds count as inside it, how `App` draws the window ([search], [LocalEmbeddedSearch]'s)
 * and what it asks of it.
 */
internal class FieldSearchPopupRequest(
    val anchor: () -> Rect?,
    val region: OutsidePressEditor,
    val search: @Composable (EmbeddedSearchRequest, Modifier) -> Unit,
    val embedded: EmbeddedSearchRequest,
    val onClose: () -> Unit,
    /**
     * Anomaly 2026-11-15 (*"show the actions … find the list of parents field, click it, but it doesn't open a window,
     * even though it should use the same code as the first list of parents field"*): **the composition locals where the
     * field stands**, its own ▾ id among them. The pop-up is drawn in the top layer, out of the window the field is in,
     * and lost what that window gives — the drawing of a field's Search window first: a field in it opened nothing. As a
     * desktop menu carries the locals of where it is declared.
     */
    val locals: androidx.compose.runtime.CompositionLocalContext? = null,
    /** The edits the field stands inside ([LocalEnclosingEdits]): a press in the pop-up is a press in them too. */
    val enclosing: List<OutsidePressEditor> = emptyList(),
    /** The list of rows the field is in ([LocalCallerList]), which its window must not hide (user rule 2026-11-16). */
    val list: () -> Rect? = { null },
    /** The rows of [list], each with its level ([LocalCallerRows]): which is the field's row, which are of its level. */
    val rows: CallerRows? = null,
)

/**
 * What the open fields publish and the top layer draws. A field in the pop-up of another field opens its own over it
 * (anomaly 2026-11-15): one pop-up per open field, in the order they opened — until then one at a time, the second
 * taking the first's place, and with it its own field.
 */
internal class FieldSearchPopupHost {
    private val owners = ArrayList<Any>()

    /** The open fields' pop-ups, the first opened first. */
    val requests = androidx.compose.runtime.mutableStateListOf<FieldSearchPopupRequest>()

    /** The pop-up last opened. */
    val request: FieldSearchPopupRequest? get() = requests.lastOrNull()

    fun publish(from: Any, next: FieldSearchPopupRequest) {
        val at = owners.indexOfFirst { it === from }
        if (at >= 0) {
            if (requests[at] !== next) requests[at] = next
        } else {
            owners += from
            requests += next
        }
    }

    fun retract(from: Any) {
        val at = owners.indexOfFirst { it === from }
        if (at < 0) return
        owners.removeAt(at)
        requests.removeAt(at)
    }
}

internal val LocalFieldSearchPopupHost = staticCompositionLocalOf<FieldSearchPopupHost?> { null }

/**
 * User rule 2026-11-21: **the caller of the fields drawn here** ([SearchDomain.fieldCallerOf]) — the elements of the group of
 * the actions section they stand in. A field's window keeps its added elements between closing and opening again while
 * its caller is the same ([SearchDomain.fieldWindowReopened]). "": no group, one caller.
 */
internal val LocalFieldCaller = androidx.compose.runtime.compositionLocalOf { "" }

/**
 * User rule 2026-11-12: **a field with its grey text ([placeholder]) that opens, on a click, a headless Search window under
 * it** — the Search window's search section alone, as a cell's Edit Mode shows it ([CellEditPopupLayer]): the field is its
 * search bar (its text is [config]'s query), with the bar's cross and configurations arrow. [picker]: its rows are picked
 * at a click ("Add a parent"), given what closes it. A press outside the field and the window, or Escape, closes it.
 */
@Composable
internal fun PopupSearchField(
    placeholder: String,
    state: SchedulerState,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    /** What the configurations tree's Reset goes back to. */
    openedConfig: SearchDomain.Config,
    modifier: Modifier = Modifier,
    picker: ((close: () -> Unit) -> SearchPicker)? = null,
    onDrop: ((SearchDomain.Result) -> Unit)? = null,
    canDrop: (SearchDomain.Result) -> Boolean = { true },
    /** What tells this field's window from the others of the window it stands in: its id ends with it. */
    fieldId: String = placeholder,
    /**
     * What its window shows of itself as it opens: its search section alone by default; user rule 2026-11-19, the
     * presence ratio target evolutions' window shows its added elements list too.
     */
    openedParts: SearchSplits = EMBEDDED_SEARCH_SPLITS,
    /** The rows selected in its window and shown in its added elements without being added (anomaly 2026-11-20). */
    onSelectedAdded: ((List<String>) -> Unit)? = null,
    /**
     * Who opens its window ([LocalFieldCaller]): its added elements come back while it is the same. "" for a field whose
     * added elements are its caller's own state (the tasks an evolution goes to), never the window's to keep or lose.
     */
    caller: String = LocalFieldCaller.current,
) {
    val search = LocalEmbeddedSearch.current
    val host = LocalFieldSearchPopupHost.current
    // Its window is its caller's ([SearchDomain.Config.addedFor]): what it holds comes back for that caller alone.
    val latestCaller by androidx.compose.runtime.rememberUpdatedState(caller)
    val latestChange by androidx.compose.runtime.rememberUpdatedState(onConfigChange)
    val onConfigChange: (SearchDomain.Config) -> Unit = remember {
        { next -> latestChange(next.copy(addedFor = latestCaller)) }
    }
    var open by remember { mutableStateOf(false) }
    // User rule 2026-11-13: the field's window has an id — the window's it stands in, and the field.
    val windowId = embeddedSearchId("field:$fieldId")
    // What the pop-up is drawn with in the top layer: the locals here, its ▾ windows named after it.
    var locals: androidx.compose.runtime.CompositionLocalContext? = null
    androidx.compose.runtime.CompositionLocalProvider(LocalArrowOwner provides windowId) {
        locals = androidx.compose.runtime.currentCompositionLocalContext
    }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val focusManager = LocalFocusManager.current
    val close = {
        if (open) Diagnostics.log("[field] close “$placeholder”")
        open = false
        focusManager.clearFocus()
    }
    val region = rememberOutsidePressEditor(active = open) { close() }
    // Anomaly 2026-11-15: left open, it is open again after a restart ([PopupMemory]); closed, it and every pop-up opened
    // inside it are forgotten. What its window shows of itself is kept by its id ([rememberKeptParts]).
    val memory = LocalPopupMemory.current
    var restored by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(windowId) {
        if (windowId != null && memory?.fieldOpen(windowId) == true) open = true
        restored = true
    }
    androidx.compose.runtime.LaunchedEffect(open, restored) {
        if (restored && windowId != null) memory?.setField(windowId, open)
    }
    var parts by rememberKeptParts(windowId, openedParts)
    // User request 2026-11-29: with what it shows of itself — whether its added elements are drawn is asked of it.
    RegisterEmbeddedSearch(windowId, placeholder, config, open = open, saved = config.copy(addedFor = null) != openedConfig.copy(addedFor = null), set = onConfigChange, parts = parts)
    // Anomaly 2026-11-15 (*"when I click on list of parents it must open the default window for this element"*): opened
    // by the user — a click, a letter typed — its window is its DEFAULT one: its configuration what it opens with
    // ([openedConfig]; what the bar holds kept), its parts the default ones, and nothing of what was opened inside it
    // before — the windows inside it, their parts, their pop-ups left open. Brought back after a restart ([PopupMemory]),
    // it is as it was left instead.
    // User rule 2026-11-27 (*"The added elements list, the position of the section separators, wether the
    // header/search/actions/added elements list is shown or not etc... is preserved if the caller is the same"*; 2026-11-21
    // said it of the added elements alone): opened again by the same caller, it is as it was left — its configuration,
    // its parts, its sections' own — but every pop-up that was open inside it was closed with it, and is another caller's
    // now (*"The caller is not the same if it is in a window that got closed"*). By another caller
    // ([SearchDomain.fieldWindowReopened]) — the field in the group of other elements — it is its default window.
    val registry = LocalArrowSearches.current
    val arrowRoot = LocalArrowRoot.current
    val partsStore = LocalSearchPartsStore.current
    fun openFresh(query: String) {
        val same = SearchDomain.sameFieldCaller(config, caller)
        onConfigChange(SearchDomain.fieldWindowReopened(config, openedConfig, caller, query))
        if (!same) parts = openedParts
        if (windowId != null) {
            if (registry != null && arrowRoot != null && windowId.startsWith(arrowRoot)) {
                registry.forgetInside(arrowRoot, windowId.removePrefix(arrowRoot), popupsOnly = same)
            }
            if (same) partsStore?.forgetPopupsInside(windowId) else partsStore?.forgetInside(windowId)
            memory?.setField(windowId, false)
        }
        open = true
    }
    // Anomaly 2026-11-13 (*"when I hover over the down arrow, the search bar looks different than the search bar of other
    // search windows"*): the very layout of the Search window's bar — the field named by its label (grey in the empty
    // field), its cross inside it, and the configurations arrow BESIDE it, outside the field.
    Row(
        // Anomaly 2026-11-16: its cross and ▾ stay in view in a narrow section ([fitsShownWidth]).
        modifier = modifier.fitsShownWidth().outsidePressPart(region).onGloballyPositioned { bounds = it.boundsInWindow() },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchBar(
            config.query,
            {
                // Typing opens the window — its default one; the cross empties the bar of one that is open already.
                if (it.isNotEmpty() && !open) openFresh(it) else onConfigChange(config.copy(query = it))
            },
            placeholder,
            // User rule 2026-11-13: the cross and the arrow show once the field is clicked, as a task cell's show in
            // its Edit Mode alone.
            cross = open,
            // Escape closes the window (below).
            escapeReverts = false,
            modifier = Modifier
                .weight(1f)
                // A click on it gives it the caret: that is what opens the window.
                .onFocusChanged {
                    if (it.isFocused && !open) {
                        openFresh(config.query)
                        Diagnostics.log("[field] open “$placeholder”")
                    }
                }
                .onPreviewKeyEvent { event ->
                    if (open && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        close()
                        true
                    } else {
                        false
                    }
                },
        )
        // Its ▾ window is its own, not the enclosing window's ([ArrowSearches]).
        if (open) androidx.compose.runtime.CompositionLocalProvider(LocalArrowOwner provides windowId) {
        ConfigurationTreeArrow(
            state = state,
            config = config,
            openedConfig = openedConfig,
            onConfigChange = onConfigChange,
            nowMillis = LocalAppNowMillis.current,
            windows = emptyList(),
            claudeLogs = org.example.project.claudelogs.ClaudeLogCatalog.EMPTY,
        )
        }
    }
    CallerMustBeInARow(open && search != null && host != null, "a field's window")
    if (!open || search == null || host == null) return
    val callerList = LocalCallerList.current
    val request =
        FieldSearchPopupRequest(
            anchor = { bounds },
            region = region,
            search = search,
            embedded = EmbeddedSearchRequest(
                config, onConfigChange, onDrop, canDrop, picker?.invoke(close), barOutside = true,
                splits = parts, onSplitsChange = { parts = it }, onSelectedAdded = onSelectedAdded,
            ),
            onClose = close,
            locals = locals,
            enclosing = LocalEnclosingEdits.current,
            list = callerList ?: { null },
            rows = LocalCallerRows.current,
        )
    val owner = remember { Any() }
    SideEffect { host.publish(owner, request) }
    DisposableEffect(host, owner) { onDispose { host.retract(owner) } }
}

/**
 * The windows the [PopupSearchField]s open, drawn over every window as the cell's Edit Mode rectangle is (a layer of the
 * content area, no `Popup`: the field keeps the caret), placed by the same rule ([cellEditPopupBounds]) — each with the
 * locals of its field ([FieldSearchPopupRequest.locals]), a press in one counting as a press in the edits its field
 * stands in ([FieldSearchPopupRequest.enclosing]: the pop-up of the field it was opened from, a cell's Edit Mode).
 *
 * User rule 2026-11-15: its head, shown, is a window's ([LocalSearchPopupWindow], [PopupWindowHeadBar]): dragged, it
 * follows the hand, the pop-ups over it closing; let go, or asked by a window button, it becomes a Search window of the
 * app where it stood ([PopupDetacher.detachSearch]). Not a picker's ("Add a parent"): its rows pick for its field.
 */
@Composable
internal fun FieldSearchPopupLayer(host: FieldSearchPopupHost, modifier: Modifier = Modifier) {
    val requests = host.requests.toList()
    val detacher = LocalPopupDetacher.current
    for ((index, request) in requests.withIndex()) {
        androidx.compose.runtime.key(request.region) {
            val regions = request.enclosing + request.region
            val closeAbove = { requests.drop(index + 1).forEach { it.onClose() } }
            val locals = request.locals
            if (locals != null) {
                androidx.compose.runtime.CompositionLocalProvider(locals) {
                    FieldSearchPopup(request, regions, modifier, detacher, closeAbove)
                }
            } else {
                FieldSearchPopup(request, regions, modifier, detacher, closeAbove)
            }
        }
    }
}

@Composable
private fun FieldSearchPopup(
    request: FieldSearchPopupRequest,
    regions: List<OutsidePressEditor>,
    modifier: Modifier,
    detacher: PopupDetacher?,
    closeAbove: () -> Unit,
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    // User rule 2026-11-27: the size it opens at is its context's ([contextSize]).
    val fieldSize = contextSize("Field")
    var shownAt by remember { mutableStateOf<Rect?>(null) }
    // Its head dragged: it is its window already ([DetachedDrag]), and stays only to finish the drag, unseen.
    var drag by remember { mutableStateOf<DetachedDrag?>(null) }
    val latestRequest by androidx.compose.runtime.rememberUpdatedState(request)
    val latestCloseAbove by androidx.compose.runtime.rememberUpdatedState(closeAbove)
    val picks = request.embedded.picker != null
    val head = remember(detacher, picks) {
        if (detacher == null || picks) null
        else PopupWindowHead(
            windowId = "Search",
            onDragStart = { name, travelled ->
                latestCloseAbove()
                drag = shownAt?.let { at -> detacher.detachSearch(latestRequest.embedded.config, at, DetachedAs.Moved, name, null) }
                    ?.also { it.moveBy(travelled) }
            },
            onDrag = { delta -> drag?.moveBy?.invoke(delta) },
            onDragEnd = {
                drag?.done?.invoke()
                drag = null
                latestRequest.onClose()
            },
            detach = { how, name ->
                val at = shownAt
                val asked = latestRequest
                asked.onClose()
                if (at != null) detacher.detachSearch(asked.embedded.config, at, how, name, null)
            },
            // docs/general/window_row.md (*"Every window is resizable"*): its edge on its caller dragged — its window, resized by it.
            resizeDetach = { _ ->
                latestCloseAbove()
                shownAt?.let { at -> detacher.detachSearch(latestRequest.embedded.config, at, DetachedAs.Moved, null, null) }?.let { made ->
                    drag = made
                    DetachedDrag(
                        moveBy = made.moveBy,
                        done = {
                            made.done()
                            drag = null
                            latestRequest.onClose()
                        },
                        resizeBy = made.resizeBy,
                    )
                }
            },
        )
    }
    // docs/general/window_row.md (*"Every window is resizable"*): where the user's hand left it by a far edge, in the layer's pixels;
    // null: placed by its caller ([fieldPopupBounds]). The last place it was given, and its caller's row there.
    var handBounds by remember { mutableStateOf<androidx.compose.ui.unit.IntRect?>(null) }
    val lastBounds = remember { arrayOfNulls<androidx.compose.ui.unit.IntRect>(2) }
    val resizer = remember {
        object : PopupResizer {
            override fun stuckEdges(): Set<PopupEdge> {
                val shown = lastBounds[0] ?: return emptySet()
                val row = lastBounds[1] ?: return emptySet()
                fun near(a: Int, b: Int) = kotlin.math.abs(a - b) <= 1
                val acrossX = shown.left <= row.right && row.left <= shown.right
                val acrossY = shown.top <= row.bottom && row.top <= shown.bottom
                return buildSet {
                    if (acrossX && near(shown.bottom, row.top)) add(PopupEdge.Bottom)
                    if (acrossX && near(shown.top, row.bottom)) add(PopupEdge.Top)
                    if (acrossY && near(shown.right, row.left)) add(PopupEdge.Right)
                    if (acrossY && near(shown.left, row.right)) add(PopupEdge.Left)
                }
            }

            override fun resizeBy(edge: PopupEdge, delta: Offset) {
                val b = handBounds ?: lastBounds[0] ?: return
                val dx = delta.x.toInt()
                val dy = delta.y.toInt()
                handBounds = when (edge) {
                    PopupEdge.Left -> b.copy(left = minOf(b.left + dx, b.right - 120))
                    PopupEdge.Top -> b.copy(top = minOf(b.top + dy, b.bottom - 80))
                    PopupEdge.Right -> b.copy(right = maxOf(b.right + dx, b.left + 120))
                    PopupEdge.Bottom -> b.copy(bottom = maxOf(b.bottom + dy, b.top + 80))
                }
            }
        }
    }
    Layout(
        content = {
            androidx.compose.foundation.layout.Box(
                modifier = regions
                    .fold(Modifier as Modifier) { chain, region -> chain.outsidePressPart(region) }
                    .then(if (drag != null) Modifier.alpha(0f) else Modifier)
                    .onGloballyPositioned { shownAt = it.boundsInWindow() }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                            request.onClose()
                            true
                        } else {
                            false
                        }
                    },
            ) {
                // It IS the Search window: it wears a window's surface itself ([LocalPopupChrome], [WindowSurface]).
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalSearchPopupWindow provides head,
                    LocalInCallerRow provides false,
                    LocalEnclosingEdits provides regions,
                    LocalPopupChrome provides PopupChrome(),
                    LocalPopupResizer provides resizer,
                ) {
                    request.search(request.embedded, Modifier.fillMaxSize())
                }
            }
        },
        modifier = modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() },
    ) { measurables, constraints ->
        val (width, height) = fittedPx(fieldSize, constraints.maxWidth, constraints.maxHeight)
        fun Rect.int() = androidx.compose.ui.unit.IntRect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
        val rowsHere = request.rows?.shown { r -> r.translate(-origin).int() }.orEmpty()
        val bounds = handBounds ?: request.anchor()?.let {
            val anchorHere = it.translate(-origin)
            val listHere = request.list()?.translate(-origin)
            lastBounds[1] = callerRowOf(anchorHere.int(), listHere?.int(), rowsHere)
            fieldPopupBounds(anchorHere, listHere, IntSize(width, height), IntSize(constraints.maxWidth, constraints.maxHeight), rowsHere, least = popupLeast(density))
        }
        lastBounds[0] = bounds
        val placeable = measurables.single().measure(Constraints.fixed(bounds?.width ?: width, bounds?.height ?: height))
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (bounds != null) placeable.place(bounds.topLeft)
        }
    }
}
