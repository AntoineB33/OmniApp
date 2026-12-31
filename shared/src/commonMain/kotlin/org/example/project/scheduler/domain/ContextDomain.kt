package org.example.project.scheduler.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.example.project.scheduler.state.SchedulerState

/**
 * User rule 2026-11-25: **a context's default, as the user changed it** — the configuration a place of the app opens its
 * rows with ([ContextDomain.SearchContext]), stored whole ([SearchDomain.Config.encode]). Authoritative, persisted and
 * synced, one row per context (`persistence.md`); a context the user never changed has none, its default being the code's.
 */
data class ContextDefault(val id: String, val config: String)

/**
 * User rule 2026-11-25: *"It is only search configuration elements that define what row is shown in a window. What is
 * built in code is the default values of context-values of search configuration elements."* **The contexts** — the places
 * of the app that show rows, each with its default configuration written here, the one place defaults are built — and
 * each search configuration's **state in each context**, grouped by state ([groups]).
 */
object ContextDomain {
    /** One context: its [id] (its element's), what it is called, and the configuration the code gives it. */
    data class SearchContext(val id: String, val title: String, val default: SearchDomain.Config)

    /** A Search window opened on nothing. */
    const val SEARCH_WINDOW: String = "search-window"

    /** The system tray's window: a Search window whose one row is the window bar (`WindowBar`). */
    const val WINDOW_BAR: String = "window-bar"

    /** A drop-down's list no context of its own names ([menuContextId]). */
    const val DROP_DOWN: String = "drop-down"

    /** What a right-click menu's context id starts with, before its name. */
    private const val MENU_PREFIX: String = "menu:"

    /**
     * The right-click menus, by the name each is drawn under (`ActionMenu`'s first argument) and what the user calls it.
     * A menu missing here opens with [DROP_DOWN]'s configuration (`ContextCatalogTest` lists them all).
     */
    val RIGHT_CLICK_MENUS: List<Pair<String, String>> = listOf(
        "task cell menu" to "a task cell",
        "ItemResultRow" to "an element row",
        "ElementChildren" to "a child row",
        "ElementChildren blank" to "the blank row ending children",
        "TaskPathBox" to "a task row's path",
        "TaskPathBox#2" to "a line of a task row's paths",
        "TaskIdentityRow" to "a task row of an Edit Mode menu",
        "EditMenuRow" to "a row of an Edit Mode menu",

        "calendar grid menu" to "the calendar",
        "calendar held drag menu" to "a block held on the calendar",
        "LateralMenu" to "the background of the left-side menu",
        "lateral menu button menu" to "a button of the left-side menu",
        "MenuAddableBox" to "a box the left-side menu can add",
        "HeadMenu" to "a window (its header, its background)",
        "window bar menu" to "the window bar",
        "WindowBarMoreButton" to "the window bar's more button",
        "priority column menu" to "the priority percentage",
        "priority weight column menu" to "a weight table's percentage",
        "RelativePriorityWindow" to "a relative priority row",
        "NudgeMenu" to "a time nudge button",
        TEXT_FIELD_MENU to "a text field",
        "md edit menu" to "an md element being edited",
        "TreeRowMenu" to "a row of the configurations tree",
    )

    /** The entries laying an element's action rows out, in their own menu ([ElementActionRows]). */
    const val HIDE_ROW_ENTRY: String = "hide this row"
    const val MOVE_UP_ENTRY: String = "move this row up"
    const val MOVE_DOWN_ENTRY: String = "move this row down"
    const val SHOW_ROWS_ENTRY: String = "show the hidden rows"
    private val ACTION_ROW_ENTRIES: Set<String> get() = setOf(HIDE_ROW_ENTRY, MOVE_UP_ENTRY, MOVE_DOWN_ENTRY, SHOW_ROWS_ENTRY)

    /**
     * User rule 2026-11-25 (*"for the right-click menu of a task element, there would be a search configuration that is on
     * in this context and that says put 'add', then 'add and remove', then…"*): **the entries of a row's menu, by id, in
     * their order** — the default "Entries, in order" of every row menu ([ROW_MENUS]). The code gives each entry its id
     * (`MenuAction.id`); which are listed, and where, is this.
     */
    val ROW_MENU_ENTRIES: List<String> = listOf(
        "start this task now", "add", "add and remove the others", "remove", "remove the others", "remove from", "show only its actions", "pin",
        // User 2026-12-16: what a value or an action offers for other elements, rows of the menu (no point on the row).
        "every element's value", "on other elements",
        // User 2026-12-16: a value's default, this value made it, and back to it ([DefaultLevels]).
        "its default value", "make it its default value", "back to its default value",
        // Laying the action rows out: after what is done with their values, which is asked for more often.
        HIDE_ROW_ENTRY, MOVE_UP_ENTRY, MOVE_DOWN_ENTRY, SHOW_ROWS_ENTRY,
        DAG_ROUND_ENTRY, "check only this", "open in Task relations", "open in Keyboard shortcuts", "show window", "create", "apply",
        "rename (enter)", "add a sub-task", ONE_AT_A_TIME_ENTRY, "remove from this list (del)", "edit task", "copy id (ctrl c)", "copy path", "deep copy", "collapse",
    )

    /** [ROW_MENU_ENTRIES] as each earlier build gave them, the three of 2026-12-29 apart: [healedMenuEntries]. */
    private val ROW_ENTRIES_BEFORE: Set<List<String>> get() = (ROW_MENU_ENTRIES - ACTION_ROW_ENTRIES)
        .let { setOf(it, it - DAG_ROUND_ENTRY, it - setOf(ONE_AT_A_TIME_ENTRY, DAG_ROUND_ENTRY)) }

    /** The right-click menus that are a row's: they list [ROW_MENU_ENTRIES] by default. */
    val ROW_MENUS: Set<String> = setOf(
        "task cell menu", "ItemResultRow", "ElementChildren", "ElementChildren blank", "TaskPathBox",
        "TaskIdentityRow", "EditMenuRow",
    )

    /** What a named drop-down's context id starts with, before its name ([DROP_DOWNS]). */
    const val DROP_DOWN_PREFIX: String = "drop-down:"

    /** `calendar requirements.md` § *drag in the calendar*: the name P, the list of what a press could drag, is drawn under. */
    const val CALENDAR_DRAG_CHOICE: String = "calendar drag choice"
    const val MD_LINKS_MENU: String = "md links"

    /**
     * The name every hover bubble's list is drawn under (`HoverBubbleWindow`). docs/general/window_row.md § caller: *"The caller
     * defines the search configuration of the window it summons"*: a bubble's caller, the pointer, gives it no search bar
     * row (user 2026-12-20: an info bubble has no search bar at its top). The user may add it back.
     */
    const val BUBBLE: String = "bubble"
    private const val MD_LINKS_CONTEXT: String = DROP_DOWN_PREFIX + MD_LINKS_MENU

    /**
     * User rule 2026-11-27 (after *"Types › Types"*: one context for every drop-down could not turn a configuration on for
     * one of them): **the drop-downs, by the name each is drawn under** (`OptionSearchMenu`'s first argument, a search
     * configuration's own being its [SearchDomain.Setting] name) and what the user calls it. Each is a context of its own
     * whose default is [DROP_DOWN]'s as the account has it, what it changes laid over that ([configOf]). One missing here
     * opens with [DROP_DOWN]'s (`ContextCatalogTest` lists those named in the code).
     */
    val DROP_DOWNS: List<Pair<String, String>> by lazy {
        listOf(
            "PeriodSelectorField" to "a period selector field",
            "AddedElementsConfigurationWindow" to "the added elements configurations window's types",
            "workplace operating system" to "a workplace setup's operating system",
            "period drawing" to "a period's drawing",
            "pin when type" to "the type of a rule pinning an action row",
            "pin when action" to "the action a rule pins",
            "picked timers" to "the timers picked",
            "button of the row" to "what a click on a row's own button does",
            "picked chronos" to "the chronos picked",
            "ShortcutWindowEditor" to "a shortcut's window",
            "ResilienceEditor" to "a task's resilience",
            "NewElementTimesEditor" to "a new element's time",
            "NewElementTimesEditor#2" to "a new element's second time",
            "AlertSoundDropdown" to "an alert's sound",
            "calendar blocks" to "the calendar blocks",
            "dragged blocks" to "the dragged blocks",
            CALENDAR_DRAG_CHOICE to "what a press on the calendar could drag (P)",
            BUBBLE to "a hover bubble",
            "CalendarElementsWindow" to "the calendar elements window",
            "HistoryDropdownField" to "a history field",
            "RecurrenceUnitDropdown" to "a recurrence's unit",
            "PageNavButton" to "the page button",
            "CalendarElementDisplay" to "the calendar's displayed elements",
            "EditModeSelector" to "the edit mode",
            "LengthField" to "a length",
            "eye-strain" to "a kind of eye-strain",
            "day field" to "a day field (its weekday and its month's calendar)",
            "resilience values" to "a quota's resilience values",
            "ClaudeFilterEditor" to "a Claude Code logs filter",
            "sort by" to "the sorting methods",
            "row parts" to "a row's parts, whatever its type",
            "menu entries" to "a menu's entries",
            "SleepTimeChoice" to "a sleep time",
            "TaskCategoryCell" to "a task's categories",
            "TimeSimPanel" to "the time simulation",
            "constrained in" to "where a task is constrained",
            "task of the blocks" to "the task of the blocks",
            "categories of the blocks" to "the categories of the blocks",
            MD_LINKS_MENU to "an md element's links",
            "AddedIn windows" to "the windows \"Added in window\" reads",
        ) + DROP_DOWN_SETTINGS.map { it.name to "the \"${it.label}\" field (${it.section?.label ?: "every type"})" }
    }

    /** The search configurations whose control is a drop-down drawn under their own name (`SettingEditor`). */
    val DROP_DOWN_SETTINGS: List<SearchDomain.Setting> = listOf(
        SearchDomain.Setting.Types, SearchDomain.Setting.CompletionList, SearchDomain.Setting.CalendarAdd,
        SearchDomain.Setting.ExcludedElements, SearchDomain.Setting.IncludedElements, SearchDomain.Setting.ParentsOf,
        SearchDomain.Setting.InvolvementOf, SearchDomain.Setting.NoParentOfKinds, SearchDomain.Setting.PeriodDrawingSetting,
        SearchDomain.Setting.HistoryCategorySetting, SearchDomain.Setting.HistoryWindowSetting,
        SearchDomain.Setting.HistoryChangedKindsSetting, SearchDomain.Setting.NotificationSourceSetting,
        SearchDomain.Setting.RelationSectionSetting, SearchDomain.Setting.WindowListedKindsSetting,
        SearchDomain.Setting.WindowStatusSetting, SearchDomain.Setting.WindowDeviceSetting, SearchDomain.Setting.RowsListed, SearchDomain.Setting.ArrowCategory,
        SearchDomain.Setting.ChildrenOf, SearchDomain.Setting.HistoryWindowChangeSetting,
    )

    /**
     * User 2026-12-01 (*"there is a category called something like check box list, associated with several contexts"*, then,
     * the page selector left out: *"From my last prompt"*): **every drop-down of the code whose options have check boxes**,
     * by the name it is drawn under - a `CheckBoxDropDown` (and what draws one: `KindsDropDown`, `ElementsDropDown`) or an
     * `OptionSearchMenu` given `checked`, the one picked ticked included (the page selector). A list of choices with no box
     * (`ChoiceDropDown`, `EnumPicker`, `choiceOptions`) is none. What the app's "check box list" is given
     * ([APP_CATEGORIES]); `CheckBoxListTest` reads the code for one missing.
     */
    val CHECK_BOX_DROP_DOWNS: List<String> by lazy {
        listOf(
            "PeriodSelectorField", "AddedElementsConfigurationWindow", "picked timers", "picked chronos", "ShortcutWindowEditor",
            "calendar blocks", "dragged blocks", CALENDAR_DRAG_CHOICE, "PageNavButton", "CalendarElementDisplay", "sort by", "TaskCategoryCell",
            "AddedIn windows", "categories of the blocks",
        ) + listOf(
            SearchDomain.Setting.Types, SearchDomain.Setting.ExcludedElements, SearchDomain.Setting.IncludedElements,
            SearchDomain.Setting.ParentsOf, SearchDomain.Setting.ChildrenOf, SearchDomain.Setting.InvolvementOf,
            SearchDomain.Setting.NoParentOfKinds, SearchDomain.Setting.HistoryChangedKindsSetting,
            SearchDomain.Setting.HistoryWindowChangeSetting, SearchDomain.Setting.NotificationSourceSetting,
            SearchDomain.Setting.WindowListedKindsSetting, SearchDomain.Setting.ArrowCategory,
        ).map { it.name }
    }

    /** User 2026-12-28: a task row's entry that puts it in a category sub-list ([ElementCategories.oneAtATime]). */
    const val ONE_AT_A_TIME_ENTRY: String = "one at a time (category sub-list)"

    /** User 2026-12-29: the root row's entry for *"a new calculation round"* of the minimum-node DAG ([TaskDag]). */
    const val DAG_ROUND_ENTRY: String = "new calculation round of the category DAG"

    /** The head menu's entry writing the window's size as its context's ([withSize]). */
    const val USE_SIZE_ENTRY: String = "Use this size as the default here"

    /** A window's parts in its right-click menu ("Show / Hide the header"…), by id. */
    private val SEARCH_PARTS: List<String> =
        listOf("the header", "the search bar", "the search", "the actions", "the added elements", "the section headers", SEARCH_CONFIGURATION_ENTRY)

    /** User 2026-12-20: the background entry opening the window's search configuration window (its ▾'s). */
    const val SEARCH_CONFIGURATION_ENTRY: String = "the search configuration"

    /**
     * docs/general/window_row.md § *Right-click menus*: **a window's one right-click menu**, its header's and its background's
     * alike (`WindowMenu`).
     */
    const val WINDOW_MENU: String = "HeadMenu"

    /** The left-side menu's: it has no header and no sections, and so no option to show them. */
    const val LEFT_MENU: String = "LateralMenu"

    /** The tree of the windows of the window's other sections, in [WINDOW_MENU]: one group, its rows in the tree's order. */
    const val SECTION_WINDOWS_ENTRY: String = "the sections' windows"

    private const val SEPARATOR: String = "separator"

    /** [WINDOW_MENU]'s entries until 2026-12-22, the header's alone: [healedMenuEntries]. */
    private val HEAD_ENTRIES_BEFORE: List<String> = listOf(
        "Rename", "Copy id", "Remove from menu", "Copy all", "Add a button for this window to the left menu", "Duplicate",
        "Fill the width", "Fill the height", "Reduce", "Maximize", USE_SIZE_ENTRY, "Close",
    )

    /**
     * A menu's "Entries, in order" kept by an older build ([entries]) as the code gave them then, never touched by the
     * user: the code's of now — else the entries the menu gained since would be hidden.
     */
    fun healedMenuEntries(name: String, entries: List<String>): List<String> =
        if (entries.isNotEmpty() && entries in ENTRIES_BEFORE[name].orEmpty()) MENU_ENTRIES.getValue(name) else entries

    /** The entries the code gave each of these menus before the ones it has gained ([healedMenuEntries]). */
    private val ENTRIES_BEFORE: Map<String, Set<List<String>>> = ROW_MENUS.associateWith { ROW_ENTRIES_BEFORE } + mapOf(
        WINDOW_MENU to setOf(HEAD_ENTRIES_BEFORE),
        LEFT_MENU to setOf(listOf("Reset")),
        "calendar grid menu" to setOf(listOf("element here", "choices", "edit…", "move", "add…", "day…", "display…", "lock…")),
    )

    /** Anomaly 2026-12-10: **a text field's own right-click menu** (cut, copy, paste, select all) — a Search window as every menu. */
    const val TEXT_FIELD_MENU: String = "text field menu"

    /**
     * User rule 2026-11-25 (*"Make sure the logic is the same everywhere."*): **the default "Entries, in order" of every
     * right-click menu** — the row menus' [ROW_MENU_ENTRIES], and each other menu's own. A row that stands for data (a
     * task's paths, the time steps, the calendar's choices) has its group's id: the group stands where its id does.
     */
    val MENU_ENTRIES: Map<String, List<String>> by lazy {
        ROW_MENUS.associateWith { ROW_MENU_ENTRIES } + mapOf(
            "TaskPathBox#2" to listOf("paths"),

            "calendar grid menu" to listOf("element here", "choices", "edit…", "move", "add…", "day…", "display…", "lock…", "remove every past task"),
            "calendar held drag menu" to listOf("cancel", "resume drag"),
            LEFT_MENU to listOf("Reset", "the search bar", SEARCH_CONFIGURATION_ENTRY),
            "lateral menu button menu" to listOf("Update", "Rename", "all pages", "match the whole state", "Remove", "Reset"),
            "MenuAddableBox" to listOf("add in the left-side menu"),
            // What names the window, its parts and its sections' windows, then one entry per button of its header.
            WINDOW_MENU to HEAD_ENTRIES_BEFORE.take(2) + SEPARATOR + SEARCH_PARTS + SEPARATOR + SECTION_WINDOWS_ENTRY + SEPARATOR + HEAD_ENTRIES_BEFORE.drop(2),
            "window bar menu" to listOf("close selection", "minimize selection", "open selection", "global"),
            "WindowBarMoreButton" to listOf("undo", "redo"),
            "priority column menu" to listOf("relative priority", "priority weights"),
            "priority weight column menu" to listOf("Add column to the right", "Reset to default", "Delete column"),
            "RelativePriorityWindow" to listOf("relative to"),
            "NudgeMenu" to listOf("its default value", "make it its default value", "back to its default value", "every element's value", "on other elements", "time steps"),
            TEXT_FIELD_MENU to listOf("its default value", "make it its default value", "back to its default value", "every element's value", "on other elements", "Cut", "Copy", "Paste", "Select All"),
            "md edit menu" to listOf("Link an existing note", "Create a child note"),
            "TreeRowMenu" to listOf("add"),
        )
    }

    /** What a window's context id starts with, before its name ([FRAMES]). */
    const val FRAME_PREFIX: String = "window:"

    /**
     * User rule 2026-11-27 (*"For a context element, there should be a width and height values"*): **the windows drawn by
     * `AppWindowFrame`, by the name each opens its size under** — each a Search window of its rows since 2026-12-10
     * (docs/general/window_row.md, `WindowRows`: its context's configuration is a drop-down's, [SearchDomain.OPTION_SEARCH], at its size) (`AppWindowFrame`'s `sizeContext`, `contextSize`), what
     * the user calls it, and the size the code gives it ([SearchDomain.WindowSize]). Each is a context of its own, so its
     * size is set like any context's value ([sizeOf]). A Search window's is its own context's ([SEARCH_WINDOW]'s where
     * that sets none). `ContextCatalogTest` lists every name the code opens a window under.
     */
    val FRAMES: List<Triple<String, String, SearchDomain.WindowSize>> = listOf(
        Triple("Online", "the Online window", SearchDomain.WindowSize(420, 460)),
        Triple("Priority weights", "the priority weights window", SearchDomain.WindowSize(760, 600)),
        Triple("Relative priority", "a relative priority window", SearchDomain.WindowSize(520, 420)),
        Triple("Task", "a task's window", SearchDomain.WindowSize(360, 620)),
        Triple("Deep copy", "the deep copy window", SearchDomain.WindowSize(420, 380)),
        Triple("Added elements configurations", "the added elements configurations window", SearchDomain.WindowSize(520, 560)),
        Triple("Alarms", "the alarms window", SearchDomain.WindowSize(440, 560)),
        Triple("Calendar elements", "the calendar elements window", SearchDomain.WindowSize(400, 640)),
        Triple("Reminder", "a reminder's window", SearchDomain.WindowSize(560, 480)),
        Triple("History", "the History window", SearchDomain.WindowSize(980, 520)),
        Triple("History unit", "a history unit's window", SearchDomain.WindowSize(480, 420)),
        Triple("Edit task", "the calendar's edit task window", SearchDomain.WindowSize(320, 560)),
        Triple("Add reminder", "the add reminder window", SearchDomain.WindowSize(320, 480)),
        Triple("Constrain to reminder", "the constrain to reminder window", SearchDomain.WindowSize(320, 420)),
        Triple("Categories", "the categories window", SearchDomain.WindowSize(460, 520)),
        Triple("Category", "a category's window", SearchDomain.WindowSize(420, 620)),
        // The tree's column as `TREE_ROOT_POPUP_WIDTH` lays it (`ContextCatalogTest` holds the two together).
        Triple("Configurations tree", "the configurations tree window", SearchDomain.WindowSize(604, 600)),
        Triple("Default sub-tree", "the default sub-tree window", SearchDomain.WindowSize(560, 560)),
        Triple("Notice", "a notice", SearchDomain.WindowSize(420, 200)),
        Triple("Keyboard shortcuts", "the keyboard shortcuts window", SearchDomain.WindowSize(470, 620)),
        Triple("Sleep", "the sleep window", SearchDomain.WindowSize(320, 300)),
        Triple("Task relations", "the task relations window", SearchDomain.WindowSize(560, 520)),
        Triple("Cell edit", "a task cell's edit pop-up", SearchDomain.WindowSize(480, 440)),
        Triple("Field", "a field's pop-up window", SearchDomain.WindowSize(480, 440)),
        Triple("Children search", "the pop-up of an element's children", SearchDomain.WindowSize(760, 480)),
        Triple("Priority weights pop-up", "a task row's priority weights pop-up", SearchDomain.WindowSize(760, 480)),
        Triple("Task picker", "the task picker (choose the task to do now)", SearchDomain.WindowSize(460, 520)),
    )

    /** A Search window's size where its own context sets none: the code's ([SEARCH_WINDOW]'s default). */
    val SEARCH_WINDOW_SIZE: SearchDomain.WindowSize = SearchDomain.WindowSize(1040, 600)

    /** A window opened under a name no context has: what it opens at (`ContextCatalogTest` keeps it unused). */
    private val UNKNOWN_FRAME_SIZE: SearchDomain.WindowSize = SearchDomain.WindowSize(480, 480)

    /** The context of the window opened under [name] ([FRAMES]). */
    fun frameContextId(name: String): String = FRAME_PREFIX + name

    /** Every context, in the order the action lists them. */
    val CONTEXTS: List<SearchContext> by lazy {
        val listed = listOf(SearchContext(SEARCH_WINDOW, "default of a Search window", SearchDomain.Config())) +
            RIGHT_CLICK_MENUS.map { (name, what) ->
                SearchContext(MENU_PREFIX + name, "default of the right-click menu of $what", SearchDomain.OPTION_SEARCH.copy(entries = MENU_ENTRIES[name].orEmpty()))
            } +
            listOf(
                SearchContext(DROP_DOWN, "default of a drop-down", SearchDomain.OPTION_SEARCH),
                SearchContext("integers", "default of a list of integers", SearchDomain.INTEGER_SEARCH),
                // docs/general/window_row.md: *"The system tray in the app is actually a row in a window"* — its window lists that row alone,
                // no search bar row (`WindowBar`).
                SearchContext(WINDOW_BAR, "default of the system tray (the window bar)", SearchDomain.OPTION_SEARCH.copy(pinned = emptyList())),
            ) +
            DROP_DOWNS.map { (name, what) ->
                val config = when (name) {
                    MD_LINKS_MENU -> SearchDomain.MD_LINK_SEARCH
                    // calendar requirements.md § drag in the calendar: "The search configuration of P enables the display mode
                    // “user drag on calendar option”, so each row has a check box and an arrow."
                    CALENDAR_DRAG_CHOICE -> SearchDomain.OPTION_SEARCH.copy(userDragOnCalendarOption = true)
                    BUBBLE -> SearchDomain.OPTION_SEARCH.copy(pinned = emptyList())
                    else -> SearchDomain.OPTION_SEARCH
                }
                SearchContext(DROP_DOWN_PREFIX + name, "default of the drop-down of $what", config)
            } +
            SearchDomain.WINDOW_CONTEXTS.map { (id, title, config) -> SearchContext(id, title, config) } +
            // docs/general/window_row.md: a window's content is rows of a Search window ([WindowRows]) — its given parts, as a drop-down's.
            FRAMES.map { (name, what, size) -> SearchContext(frameContextId(name), "default of $what", SearchDomain.OPTION_SEARCH.copy(size = size)) }
        // User 2026-12-01 (*"A context element is associated to the context of apparition of a window"*): the ▾ of each
        // list is a context of its own, and the ▾ of that ▾ too, as deep as the arrows go ([ARROW_DEPTH]).
        val openers = listed.filter { it.id.startsWith(FRAME_PREFIX).not() && it.id.startsWith(MENU_PREFIX).not() }
        val arrows = generateSequence(openers.map(::arrowOf)) { level -> level.map(::arrowOf) }.take(ARROW_DEPTH).flatten().toList()
        listed + arrows
    }

    /** What a context id of a ▾ starts with, before the id of the context of the list it opens from ([arrowContextId]). */
    const val ARROW_PREFIX: String = "arrow:"

    /** How many ▾ deep a context is kept: a ▾ in a ▾ window opens one more level, as far as the tree's arrows go. */
    const val ARROW_DEPTH: Int = 3

    private fun arrowOf(opener: SearchContext) = SearchContext(
        ARROW_PREFIX + opener.id,
        "default of the down arrow (▾) of " + opener.title.removePrefix("default of "),
        SearchDomain.CONFIGURATION_SEARCH.copy(context = ARROW_PREFIX + opener.id),
    )

    /**
     * User 2026-12-01: **the context of the ▾ of a list in the context [opener]** — its own, so what the ▾ of one list opens
     * with is set apart from another's; one the catalog does not keep (deeper than [ARROW_DEPTH], a list in no context)
     * opens in the configurations tree's own.
     */
    fun arrowContextId(opener: String?): String =
        opener?.let { ARROW_PREFIX + it }?.takeIf { it in byId } ?: SearchDomain.CONFIGURATION_TREE_CONTEXT

    /**
     * User 2026-12-01 (*"the context is associated to window B, which opens from the down arrow of window A"*): **the
     * context of the list a ▾ context opens from** — its parent in the element tree ([ElementTree.parentsOf]); null for
     * any other context.
     */
    fun openerOf(id: String): String? = id.takeIf { it.startsWith(ARROW_PREFIX) }?.removePrefix(ARROW_PREFIX)?.takeIf { it in byId }

    /** The ▾ contexts opening from [id] ([openerOf]'s reverse): one, or none where the catalog keeps none. */
    fun arrowsOf(id: String): List<String> = listOfNotNull((ARROW_PREFIX + id).takeIf { it in byId })

    private val byId: Map<String, SearchContext> by lazy { CONTEXTS.associateBy { it.id } }

    fun context(id: String): SearchContext? = byId[id]

    /** The context a menu drawn under [name] opens in: its own, a right-click menu's or a drop-down's, else a drop-down's. */
    fun menuContextId(name: String, rightClick: Boolean): String =
        if (rightClick) (MENU_PREFIX + name).takeIf { it in byId } ?: DROP_DOWN
        else (DROP_DOWN_PREFIX + name).takeIf { it in byId } ?: DROP_DOWN

    /** The context whose default [id]'s is, as the account has it: a named drop-down's is [DROP_DOWN]'s. */
    fun parentOf(id: String): String? = when {
        id.startsWith(DROP_DOWN_PREFIX) -> DROP_DOWN
        // User 2026-12-01: every ▾'s context opens with the configurations tree's as the account has it, its own laid over.
        id.startsWith(ARROW_PREFIX) -> SearchDomain.CONFIGURATION_TREE_CONTEXT
        else -> null
    }

    /** The key of a context's element ([SearchDomain.Kind.Context]). */
    fun keyOf(id: String): String = SearchDomain.Kind.Context.name + "/" + id

    /**
     * **What a context opens with** — the user's default where they changed it ([ContextDefault]), else the code's; in
     * between, what each category it is given sets ([categories]: the context's id to its categories' ids, user
     * 2026-12-01). The app reads it through [effectiveDefaults], which has the categories laid in.
     */
    fun configOf(defaults: List<ContextDefault>, id: String, categories: Map<String, List<String>> = emptyMap()): SearchDomain.Config {
        val code = context(id)?.default ?: SearchDomain.Config()
        val base = migrateMdLinkKinds(id, "", categoryLayered(defaults, inheritedOf(defaults, id, categories), categories[id].orEmpty()))
        // Healed (2026-11-29): an added elements list's default the account saved before its rows came from "Added in
        // window" takes the code's three (`SearchDomain.healedAddedList`), or its change would take them away.
        val stored = defaults.firstOrNull { it.id == id }?.let { d ->
            SearchDomain.Config.decode(d.config)?.let { migrateMdLinkKinds(id, d.config, SearchDomain.healedAddedList(d.config, it, code)) }
                // Healed (2026-12-18): a ▾ context's default saved before the ▾ listed "Children of" its root.
                ?.let { SearchDomain.healedTreeParent(it, code) }
                ?.let { if (id.startsWith(MENU_PREFIX)) it.copy(entries = healedMenuEntries(id.removePrefix(MENU_PREFIX), it.entries)) else it }
        }
            ?: return base
        return if (base === code) stored else withChange(base, code, stored)
    }

    /**
     * The md link picker as an older build stored it: "Types: option" (read since 2026-12-09 as every type, its entries
     * its field's, [SearchDomain.Config.decode]) or option beside others — its types are the md link picker's. Only a
     * configuration written before "Entries of its field" was stored ([raw] without it): a later one is the user's.
     */
    private fun migrateMdLinkKinds(id: String, raw: String, config: SearchDomain.Config): SearchDomain.Config =
        if (id != MD_LINKS_CONTEXT || "\"optionsOf\"" in raw || SearchDomain.Kind.Option !in config.kinds) config
        else if (config.kinds == SearchDomain.Kind.entries.toSet()) config.copy(kinds = SearchDomain.MD_LINK_SEARCH.kinds)
        else config.copy(kinds = (config.kinds - SearchDomain.Kind.Option) + SearchDomain.MD_LINK_SEARCH.kinds)

    /** What [id] opens with before its own change: its parent's as the account has it ([parentOf]), else the code's. */
    private fun inheritedOf(defaults: List<ContextDefault>, id: String, categories: Map<String, List<String>> = emptyMap()): SearchDomain.Config {
        val code = context(id)?.default ?: SearchDomain.Config()
        val parent = parentOf(id) ?: return code
        val inherited = configOf(defaults, parent, categories)
        // Nothing changed above it: the code's own, the same object.
        return if (inherited.encode() == (context(parent)?.default ?: SearchDomain.Config()).encode()) code else inherited
    }

    /** What a category's configuration row is kept under among the [ContextDefault]s ([categorySettingsOf]). */
    const val CATEGORY_PREFIX: String = "category:"

    /** The [ContextDefault] id of the category [categoryId]'s own configuration. */
    fun categoryDefaultId(categoryId: String): String = CATEGORY_PREFIX + categoryId

    /**
     * User 2026-12-01 (*"This category defines that every context associated to it set to on the search configuration
     * element…"*): **what the category [categoryId] sets in every context it is given** — a configuration whose fields
     * that differ from a blank one ([SearchDomain.Config]'s defaults) are laid over each of its contexts' defaults, under
     * the context's own change. Kept as a [ContextDefault] row ([categoryDefaultId]): authoritative, synced; none, nothing.
     */
    fun categorySettingsOf(defaults: List<ContextDefault>, categoryId: String): SearchDomain.Config? =
        defaults.firstOrNull { it.id == categoryDefaultId(categoryId) }?.let { SearchDomain.Config.decode(it.config) }

    /** [base] with what each of [categoryIds] sets laid over it, in their order. */
    private fun categoryLayered(defaults: List<ContextDefault>, base: SearchDomain.Config, categoryIds: List<String>): SearchDomain.Config =
        categoryIds.fold(base) { acc, category ->
            categorySettingsOf(defaults, category)?.takeIf { it.encode() != BLANK.encode() }?.let { withChange(acc, BLANK, it) } ?: acc
        }

    private val BLANK = SearchDomain.Config()

    /** The defaults once the category [categoryId] sets [config] in its contexts; a blank one keeps its row, saying "nothing". */
    fun withCategorySettings(defaults: List<ContextDefault>, categoryId: String, config: SearchDomain.Config): List<ContextDefault> {
        val id = categoryDefaultId(categoryId)
        val row = ContextDefault(id, config.copy(context = null).encode())
        val at = defaults.indexOfFirst { it.id == id }
        return if (at < 0) defaults + row else defaults.toMutableList().apply { set(at, row) }
    }

    /**
     * **The categories each context is given**, by context id: a link from a category to a context
     * ([SchedulerState.elementLinks]), in the links' order.
     */
    fun categoriesByContext(links: List<ElementLink>): Map<String, List<String>> {
        val categoryPrefix = SearchDomain.Kind.Category.name + "/"
        val contextPrefix = SearchDomain.Kind.Context.name + "/"
        val out = LinkedHashMap<String, MutableList<String>>()
        for (link in links) {
            if (!link.parent.startsWith(categoryPrefix) || !link.child.startsWith(contextPrefix)) continue
            out.getOrPut(link.child.removePrefix(contextPrefix), ::ArrayList).add(link.parent.removePrefix(categoryPrefix))
        }
        return out
    }

    /**
     * User 2026-12-01: **the account's defaults with what the categories set laid in** — the list every place of the app
     * reads a context's default from ([configOf], `LocalContextDefaults`): a context a category of which sets something
     * gets a row holding the whole of what it opens with. What is WRITTEN is always the account's own rows
     * ([SchedulerState.contextDefaults]), never this. Kept for the last lists it was asked of.
     */
    fun effectiveDefaults(defaults: List<ContextDefault>, links: List<ElementLink>): List<ContextDefault> {
        effectiveMemo?.let { (d, l, out) -> if (d === defaults && l === links) return out }
        val categories = categoriesByContext(links).filterValues { ids ->
            ids.any { id -> categorySettingsOf(defaults, id)?.let { it.encode() != BLANK.encode() } == true }
        }
        val out = if (categories.isEmpty()) {
            defaults
        } else {
            // The contexts the categories reach: their own, and those inheriting from them ([parentOf]).
            val reached = CONTEXTS.map { it.id }.filter { id -> id in categories || parentOf(id) in categories }
            val rows = reached.map { id -> ContextDefault(id, configOf(defaults, id, categories).encode()) }
            val ids = rows.mapTo(HashSet()) { it.id }
            defaults.filterNot { it.id in ids } + rows
        }
        effectiveMemo = Triple(defaults, links, out)
        return out
    }

    fun effectiveDefaults(state: SchedulerState): List<ContextDefault> = effectiveDefaults(state.contextDefaults, state.elementLinks)

    @kotlin.concurrent.Volatile
    private var effectiveMemo: Triple<List<ContextDefault>, List<ElementLink>, List<ContextDefault>>? = null

    /**
     * User 2026-12-01 (*"By default, there is a category called something like check box list, associated with several
     * contexts in the app. This category defines that every context associated to it set to on the search configuration
     * element that makes the right-click select the check box and deselect every other"*): **the categories the app ships**,
     * each with its fixed id, title, what it sets and the contexts it is given. Put in an account once ([withAppCategories]).
     */
    data class AppCategory(val id: String, val title: String, val settings: SearchDomain.Config, val contexts: List<String>)

    /** The id of the app's "check box list" category. */
    const val CHECK_BOX_LIST_CATEGORY: String = "category/app/check-box-list"

    val APP_CATEGORIES: List<AppCategory> by lazy {
        listOf(
            AppCategory(
                CHECK_BOX_LIST_CATEGORY, "check box list",
                SearchDomain.Config(rightClickChecksAlone = true),
                CHECK_BOX_DROP_DOWNS.map { DROP_DOWN_PREFIX + it },
            ),
        )
    }

    /** The [ContextDefault] id of the contexts the app has given its category [categoryId] so far ([withAppCategories]). */
    fun appGivenId(categoryId: String): String = "app-given:$categoryId"

    /**
     * [state] with every [APP_CATEGORIES] category put in once, and given each context the app names for it that it was
     * never given (a later build naming more: the page selector, 2026-12-01). The row of what it sets says the category
     * was put in, and a row [appGivenId] keeps the contexts given (its `added`): a category the user deleted is not put
     * back, nor a context the user took off it given again.
     */
    fun withAppCategories(state: SchedulerState): SchedulerState {
        var links = state.elementLinks
        val categories = state.categories.toMutableList()
        var defaults = state.contextDefaults
        for (c in APP_CATEGORIES) {
            val id = org.example.project.scheduler.model.CategoryId(c.id)
            val parent = ElementTree.categoryKey(id)
            val putIn = defaults.any { it.id == categoryDefaultId(c.id) }
            if (putIn && categories.none { it.id == id }) continue
            if (!putIn) {
                if (categories.none { it.id == id }) categories += org.example.project.scheduler.model.Category(id = id, title = c.title)
                defaults = withCategorySettings(defaults, c.id, c.settings)
            }
            val givenRow = defaults.firstOrNull { it.id == appGivenId(c.id) }
            val wanted = c.contexts.map(::keyOf)
            // A category put in before the row was kept (the first build of 2026-12-01, an hour old): what it holds was
            // given, and a context that build gave it by mistake ("a row's parts", no check box) is taken off.
            if (putIn && givenRow == null) {
                links = links.filterNot { it.parent == parent && it.child !in wanted && it.child.startsWith(keyOf(DROP_DOWN_PREFIX)) }
            }
            val given = givenRow?.let { SearchDomain.Config.decode(it.config)?.added?.toSet() }
                ?: links.filter { it.parent == parent }.map { it.child }.toSet().takeIf { putIn }
                ?: emptySet()
            val giving = wanted.filter { it !in given }
            if (giving.isEmpty() && givenRow != null) continue
            for (child in giving) {
                if (links.none { it.parent == parent && it.child == child }) {
                    val rank = (links.filter { it.parent == parent }.maxOfOrNull { it.rank } ?: -1.0) + 1.0
                    links = links + ElementLink(ElementTree.linkId(parent, child), parent, child, rank)
                }
            }
            val row = ContextDefault(appGivenId(c.id), SearchDomain.Config(added = (given + giving).sorted()).encode())
            defaults = defaults.filterNot { it.id == row.id } + row
        }
        if (links === state.elementLinks && defaults === state.contextDefaults && categories == state.categories) return state
        return state.copy(categories = categories, contextDefaults = defaults, elementLinks = links)
    }

    /**
     * User rule 2026-11-27 (*"When a window opens, every search configuration element for this window gets the
     * corresponding value by default"*): **what a window [built] in a context opens with** — the one funnel every window
     * and field goes through as it opens. [built] is its context's code default ([SearchDomain.WINDOW_CONTEXTS]) with
     * what the opening says laid over it (the instant, the elements); here, what the account made of that context's
     * default is put under it, field by field ([withChange]). A configuration in no context, or in one the account never
     * changed, is opened as it is.
     */
    fun opened(defaults: List<ContextDefault>, built: SearchDomain.Config): SearchDomain.Config {
        val id = built.context ?: return built
        val code = context(id)?.default ?: return built
        val account = configOf(defaults, id)
        if (account === code) return built
        return withChange(account, code, built)
    }

    /** What [id] opens with in [state], its categories' settings laid in ([effectiveDefaults]). */
    fun configOf(state: SchedulerState, id: String): SearchDomain.Config = configOf(effectiveDefaults(state), id)

    /**
     * User rule 2026-11-27: **the size a window of the context [id] opens at** - the one funnel every window and sized
     * pop-up reads (`AppWindowFrame`, `contextSize`): the account's value of the context where it set one, else the
     * code's; a Search window's context setting none takes a Search window's ([SEARCH_WINDOW]). The size the user gave
     * a window on a device (`WindowPlacement`) stands over this one; this is where a window starts and what Reset gives.
     */
    fun sizeOf(defaults: List<ContextDefault>, id: String): SearchDomain.WindowSize =
        configOf(defaults, id).size
            // A row stored with no size (an older build's, or one cleared): the code's size of the context.
            ?: context(id)?.default?.size
            ?: UNKNOWN_FRAME_SIZE.takeIf { id.startsWith(FRAME_PREFIX) }
            ?: configOf(defaults, SEARCH_WINDOW).size
            ?: SEARCH_WINDOW_SIZE

    /**
     * **[size] in the room the app gives the window**, in dp: each side its own, cut to its share of the room (an unknown
     * room - not laid out yet, or unbounded - cuts nothing), never under [minDp]. What a window opens at.
     */
    fun fitted(size: SearchDomain.WindowSize, roomWidthDp: Float?, roomHeightDp: Float?, minDp: Float = 0f): Pair<Float, Float> {
        fun side(dp: Int, room: Float?, percent: Int): Float {
            val cap = room?.takeIf { it.isFinite() && it > 0f }?.let { it * percent / 100f } ?: Float.MAX_VALUE
            return minOf(dp.toFloat(), cap).coerceAtLeast(minDp)
        }
        return side(size.widthDp, roomWidthDp, size.maxWidthPercent) to side(size.heightDp, roomHeightDp, size.maxHeightPercent)
    }

    /**
     * User rule 2026-11-27, the head's "Use this size as the default here": **the defaults once the context [id] opens at
     * [widthDp] x [heightDp]**, its shares of the room kept - one History Unit like any change of a context's default.
     */
    fun withSize(defaults: List<ContextDefault>, id: String, widthDp: Int, heightDp: Int): List<ContextDefault> {
        val before = sizeOf(defaults, id)
        val size = SearchDomain.WindowSize.of(widthDp, heightDp, before.maxWidthPercent, before.maxHeightPercent) ?: return defaults
        return written(defaults, id, configOf(defaults, id).copy(size = size))
    }

    /** One group of [groups]: whether [setting] is on in its [contexts]. */
    /** [value]: what the setting holds in these contexts where it is on ([SearchDomain.settingValue]) as text; null where none. */
    data class StateGroup(val on: Boolean, val contexts: List<SearchContext>, val value: String? = null)

    /**
     * User rule 2026-11-25: **a search configuration's state in each context, grouped by state** — the contexts where it is
     * on, then those where it is off; a group with no context is not listed. Off everywhere: one group. User rule
     * 2026-11-27: on, the contexts are also told apart **by the value it holds there** ([SearchDomain.settingValue]) — a
     * parent distance of 1 in one and 3 in another are two groups, never one showing the first one's value for both.
     */
    fun groups(defaults: List<ContextDefault>, setting: SearchDomain.Setting): List<StateGroup> {
        val configs = CONTEXTS.associate { it.id to configOf(defaults, it.id) }
        val (on, off) = CONTEXTS.partition { setting in SearchDomain.activeSettings(configs.getValue(it.id)) }
        val onGroups = on.groupBy { SearchDomain.settingValue(configs.getValue(it.id), setting) }
            .map { (value, contexts) -> StateGroup(true, contexts, value?.let(SearchDomain::valueText)) }
        return onGroups + listOfNotNull(StateGroup(false, off).takeIf { off.isNotEmpty() })
    }

    /**
     * User rule 2026-11-25: **an entry's default presences** — the contexts whose "Entries, in order" names [entryId]
     * ([listed]), those whose entries are set and do not ([unlisted], where it can be put), and those that set none and
     * list whatever their menu gives ([unset]).
     */
    data class Presences(val listed: List<SearchContext>, val unlisted: List<SearchContext>, val unset: List<SearchContext>)

    fun presences(defaults: List<ContextDefault>, entryId: String): Presences {
        val withEntries = CONTEXTS.map { it to configOf(defaults, it.id).entries }
        return Presences(
            listed = withEntries.filter { (_, entries) -> entryId in entries }.map { it.first },
            unlisted = withEntries.filter { (_, entries) -> entries.isNotEmpty() && entryId !in entries }.map { it.first },
            unset = withEntries.filter { (_, entries) -> entries.isEmpty() }.map { it.first },
        )
    }

    /** The defaults once [entryId] is listed in [contextIds] (at their end) or taken out of them ([on] false). */
    fun withEntry(defaults: List<ContextDefault>, contextIds: List<String>, entryId: String, on: Boolean): List<ContextDefault> =
        contextIds.fold(defaults) { acc, id ->
            val config = configOf(acc, id)
            val entries = if (on) (config.entries - entryId) + entryId else config.entries - entryId
            written(acc, id, config.copy(entries = entries))
        }

    /**
     * **[target] with what changed from [before] to [after]** — field by field, a filter's own fields one by one: the
     * change made on one context's configuration, made on another's, the rest of that one kept.
     */
    fun withChange(target: SearchDomain.Config, before: SearchDomain.Config, after: SearchDomain.Config): SearchDomain.Config {
        val t = json.parseToJsonElement(target.encode()) as JsonObject
        val b = json.parseToJsonElement(before.encode()) as JsonObject
        val a = json.parseToJsonElement(after.encode()) as JsonObject
        return SearchDomain.Config.decode(merged(t, b, a).toString()) ?: target
    }

    /**
     * What [withChanged] lays over a configuration to change it as [before] became [after], as text; null where nothing changed.
     * [had]: the change [before] already holds — what it set stays set, though this configuration says the same by itself.
     */
    fun changeOf(before: SearchDomain.Config, after: SearchDomain.Config, had: String? = null): String? {
        val old = had?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }?.get("before") as? JsonObject
        val oldAfter = had?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }?.get("after") as? JsonObject
        val b = json.parseToJsonElement(before.encode()) as JsonObject
        val a = json.parseToJsonElement(after.encode()) as JsonObject
        val known = old?.keys.orEmpty() + oldAfter?.keys.orEmpty()
        val from = LinkedHashMap<String, JsonElement>()
        val to = LinkedHashMap<String, JsonElement>()
        for (key in b.keys + a.keys + known) {
            val was = if (a[key] != b[key]) b[key] else if (key in known) old?.get(key) else continue
            if (was == a[key]) continue
            was?.let { from[key] = it }
            a[key]?.let { to[key] = it }
        }
        if (from.isEmpty() && to.isEmpty()) return null
        return JsonObject(mapOf("before" to JsonObject(from), "after" to JsonObject(to))).toString()
    }

    /** [target] with the change [text] says ([changeOf]); [target] where it says none. */
    fun withChanged(target: SearchDomain.Config, text: String): SearchDomain.Config {
        val change = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return target
        val before = change["before"] as? JsonObject ?: return target
        val after = change["after"] as? JsonObject ?: return target
        return SearchDomain.Config.decode(merged(json.parseToJsonElement(target.encode()) as JsonObject, before, after).toString()) ?: target
    }

    private fun merged(target: JsonObject, before: JsonObject, after: JsonObject): JsonObject {
        val keys = before.keys + after.keys
        val out = LinkedHashMap<String, JsonElement>(target)
        for (key in keys) {
            val b = before[key]
            val a = after[key]
            if (a == b) continue
            val t = target[key]
            if (a is JsonObject && b is JsonObject && t is JsonObject) out[key] = merged(t, b, a)
            else if (a == null) out.remove(key) else out[key] = a
        }
        return JsonObject(out)
    }

    /**
     * The account's [ContextDefault]s once the context [id] opens with [config]: its row written, or dropped where
     * [config] is the code's own default — nothing is stored that the code says already.
     */
    fun written(defaults: List<ContextDefault>, id: String, config: SearchDomain.Config): List<ContextDefault> {
        val rest = defaults.filterNot { it.id == id }
        // A named drop-down holding what its parent holds says nothing of its own.
        if (config.encode() == inheritedOf(rest, id).encode()) return rest
        val row = ContextDefault(id, config.encode())
        val at = defaults.indexOfFirst { it.id == id }
        return if (at < 0) rest + row else rest.toMutableList().apply { add(at, row) }
    }

    private val json = Json { ignoreUnknownKeys = true }
}
