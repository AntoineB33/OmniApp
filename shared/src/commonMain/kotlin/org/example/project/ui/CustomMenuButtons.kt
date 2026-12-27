package org.example.project.ui

import org.example.project.scheduler.domain.SearchDomain
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.example.project.scheduler.ui.contextMenuModifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.zIndex

/**
 * PRD §7 *Lateral menu*: a button the user made at the bottom of the lateral menu from ONE window's ☆. Like
 * every button of the menu it asks for **one exact window**: of the kind [windowId] names (the frame id it was
 * made from, `Search` / `Search#2`, or a per-object window's [ObjectWindowKey]), with the configuration that
 * window had when the ☆ was pressed ([config]) — so a Search window's query, types, filters and sorting can be
 * kept as a button. That window is brought back when it is open, and opened anew otherwise.
 *
 * **Local-only view state**, kept by `App` in the window-placement store under [CustomMenuButtons.PLACEMENT_ID]:
 * a button names a window of THIS device, so it is not a fact about the account.
 */
@Serializable
data class CustomMenuButton(
    val id: String,
    @SerialName("window") val windowId: String,
    val title: String,
    /**
     * The window's configuration as its ☆ saved it, in the window's own stored form (a Search window's
     * `SearchDomain.Config.encode()`), or null for a window that has none. Absent from a button made before
     * 2026-09-26, which is given its window's configuration once, at load ([CustomMenuButtons.withConfigsFrozen]).
     */
    val config: String? = null,
    /**
     * User rule 2026-10-07: where the window stood and how its sections were shared when the button was made or last
     * UPDATED ([WindowLayout], [CustomMenuButtons.encodeLayout]) — the window the button opens is put back so. Null on
     * a button made before, which opens its window wherever a window of its kind opens.
     */
    val layout: String? = null,
    /**
     * User rule 2026-10-08: the menu holds **any kind of control**, not only windows' buttons. Set, this item IS that
     * control of the app ([MenuControl], by name) — a switch, a field, a button that acts — drawn in the menu by the
     * one code that draws it where it lives; [windowId] is then empty and [title] is the name the user gave it, blank
     * for the control's own. Null: a window's button, as every item was before.
     */
    val control: String? = null,
    /**
     * User rule 2026-10-08: set, this item is **an action of the Search window on the elements it was added with** —
     * a `SearchDomain.AddedAction` by name (Duplicate, Start, a field of theirs…), [config] being that Search
     * window's configuration then, its added elements included. Drawn by the action's own editor; greyed while none
     * of those elements is left for it to act on. [windowId] is then empty.
     */
    val action: String? = null,
    /**
     * User rule 2026-10-18 (*"the right-click menu should have an option to set the field global or not. If it is
     * global, then the button also appears on any feature page"*): the item stands in the menu of EVERY page, the
     * global items in the same order on all of them, each page's own items between them where that page has them
     * ([CustomMenuButtons.withGlobalsPropagated]). Its id is unique across the pages ([CustomMenuButtons.withGlobal]).
     */
    val global: Boolean = false,
    /**
     * User rule 2026-11-01: this item is **a folder** of the items that name it as their [parent]: one made by dropping
     * one button on another ([CustomMenuButtons.grouped]). It has an expansion arrow; a press on it presses every window
     * button in it, at any depth ([CustomMenuButtons.windowButtonsIn]). [windowId] is then empty.
     */
    val folder: Boolean = false,
    /**
     * The folder this item stands in, by id; null at the top of the menu, as is an item whose folder is not on this page
     * (a global one, seen from another). **The list stays flat, in tree order**: a folder is followed by its own items.
     */
    val parent: String? = null,
    /** A folder retracted by its arrow: its items are not drawn. */
    val collapsed: Boolean = false,
    /**
     * The page a global item was made global FROM ([CustomMenuButtons.withGlobal]): where it goes back to, alone, when it
     * is made its page's own again — from whichever page that is asked (anomaly 2026-10-18: made global on the logs page,
     * un-set on the scheduler's, it stayed on the scheduler's only). Null for an item global from the start.
     */
    val homePage: String? = null,
    /**
     * User rule 2026-11-05: **"match the whole state"** — on, the button brings back only a window whose WHOLE state is
     * the one it keeps: its configuration with its added elements (told apart by their ids) and its actions' state, where
     * it stands, its sections and its lists' scrolls ([CustomMenuButtons.isSameWindow]); off, a window of the same search
     * configurations, whatever was added to it, scrolled or moved. Kept either way, and "Update" offered either way when
     * the window changed. Null: its default — on for a button the user made, off for a default one ([wholeStateOn]).
     */
    val wholeState: Boolean? = null,
    /**
     * User rule 2026-11-19: **the rows a Search window this button opens has open** ([SearchSplits]' expanded sets), put
     * back on a window it opens anew. Kept up to date as they are opened and closed while the window's configuration says so
     * ([org.example.project.scheduler.domain.SearchDomain.Config.buttonFollowsExpansion]). Null: none, as before.
     */
    val expandedRows: ButtonExpandedRows? = null,
    /**
     * User 2026-12-01 (*"a button in the left-side menu of the Task scheduler page that creates a new task, and opens a
     * window showing only the action section, and has only the new task element in the added elements list section"*):
     * set, **each press makes a new element of this kind** (a `SearchDomain.Kind` by name, made as that kind's "New"
     * makes it) and opens a NEW window of [config] with it alone added. Null: the button only opens its window.
     */
    val creates: String? = null,
    /**
     * User 2026-12-01: **the sections a new Search window this button opens shows, while it keeps no layout of its own**
     * ([layout]) - [SECTIONS_ACTIONS] (its actions alone) or [SECTIONS_RESULTS] (its results alone); null: all three.
     */
    val sections: String? = null,
)

/** [CustomMenuButton.sections]: the actions section alone (`SearchSplits.actionsOnly`). */
const val SECTIONS_ACTIONS: String = "actions"

/** [CustomMenuButton.sections]: the search results alone (`SearchSplits.resultsOnly`). */
const val SECTIONS_RESULTS: String = "results"


/** User rule 2026-11-19: a Search window's open rows as a menu button keeps them ([CustomMenuButton.expandedRows]). */
@Serializable
data class ButtonExpandedRows(
    val results: List<String> = emptyList(),
    val added: List<String> = emptyList(),
    val elements: List<String> = emptyList(),
    /** The cells open in its sub-trees (anomaly 2026-11-19), absent from what was kept before. */
    val cells: List<String> = emptyList(),
) {
    /** [splits] with these rows open, and no other. */
    fun applyTo(splits: SearchSplits): SearchSplits =
        splits.copy(
            expandedResults = results.toSet(), expandedAdded = added.toSet(), expandedElements = elements.toSet(), expandedCells = cells.toSet(),
        )

    companion object {
        fun of(splits: SearchSplits): ButtonExpandedRows =
            ButtonExpandedRows(
                splits.expandedResults.sorted(), splits.expandedAdded.sorted(), splits.expandedElements.sorted(), splits.expandedCells.sorted(),
            )
    }
}

/**
 * User rule 2026-10-08: **a control of the app that can stand in the lateral menu** — *"There can be any kind of button
 * in it, like switch buttons or fields."* Each is one thing the app already draws somewhere (the menu itself, the
 * calendar's configuration, an app setting's actions); in the menu it is drawn by that same code
 * (`MenuControlItem`). Named by [name] in a stored item, so an entry is never renamed; a new control is one more
 * entry here, a branch of `MenuControlItem`, and a [MenuAddable] round it where it lives.
 */
enum class MenuControl(val title: String, val mode: org.example.project.scheduler.domain.LineMode? = null) {
    Voice("Voice"),
    Notifications("Notifications"),
    LookAwayNow("Look away now"),
    SwitchTask("Switch task"),
    SleepWork("Sleep / Work"),
    /** (Stored by its name: "I'm away" until 2026-12-12.) */
    Away("Ping this time"),
    Online("Online"),
    AutoSchedule("Auto schedule"),
    Reminders("Reminders"),
    ScreenBreaks("Screen breaks"),
    CalendarDisplay("Display"),
    PlanTimeLimit("Allocated resources (q)"),
    MinimumTimeWeight("Minimum time weight"),
    /** The user's rules in the formal syntax (`UserRules`): a text, applied with its button, refused with a notice. */
    UserRules("Rules"),
    /** The generated script in force (`docs/scheduler/scheduler requirements.md`), in words, which the user may edit. */
    GeneratedScript("Generated script"),
    SleepSchedule("Sleep"),
    SoundVolume("Global volume"),
    /** Where the Claude Code logs are read from (user rule 2026-10-18) — the Claude Code logs page's menu has it. */
    ClaudeLogsDirectory("Claude Code logs directory"),

    /** User rule 2026-11-01: how loud Claude Code's own sounds are ([org.example.project.claudelogs.readClaudeSoundsVolume]). */
    ClaudeSoundsVolume("Claude Code sounds"),
    /** User rule 2026-10-18: every sound of the app off on this device — in every page's menu by default. */
    MuteAll("Mute all sound"),

    /** docs/general/window_row.md § *caller*: whether pop-ups keep away from the bottom right — the scheduler's menu has it. */
    PopupsFarFromBottomRight("Pop-ups far from the bottom right"),

    /** User rule 2026-11-03: the Supabase free tier's usage, with a refresh button — the settings page's menu has it. */
    SupabaseUsage("Supabase free tier"),

    /** User rule 2026-11-03: the memory limits, the project database's and this device's — the settings page's menu has it. */
    MemoryLimits("Memory limits"),

    /** User rule 2026-11-04: the Supabase project this device syncs with (docs/SERVER_SETUP.md) — the settings page's menu has it. */
    Server("Server"),

    // The user's modes (`docs/scheduler/default constraints and optimization goals.md`), each a switch.
    ModeIntensiveWhenScreenOn("Mode \"intensive screen tasks when screen on\"", org.example.project.scheduler.domain.LineMode.IntensiveWhenScreenOn),
    ModeReadingABook("Mode \"reading a book\"", org.example.project.scheduler.domain.LineMode.ReadingABook),
    ModeLessIntensiveWhenScreenOn("Mode \"less intensive screen tasks when screen on\"", org.example.project.scheduler.domain.LineMode.LessIntensiveWhenScreenOn),
    ModeLessIntensive("Mode \"less intensive screen tasks\"", org.example.project.scheduler.domain.LineMode.LessIntensive),
    ModeInactivity("Mode \"inactivity\"", org.example.project.scheduler.domain.LineMode.Inactivity),
    ;

    companion object {
        fun of(name: String?): MenuControl? = entries.firstOrNull { it.name == name }
    }
}

/**
 * User rule 2026-10-08, the menu's **"Customize"**: while [active], a right-click on a control of the app that can
 * stand in the menu ([MenuAddable]) offers ONE thing — "add in the left-side menu" ([add]) — *"just like the star
 * button in the header of a window"*. Compose-only: a mode of the session, off at every start.
 */
class MenuCustomizer {
    var active: Boolean by mutableStateOf(false)
    var add: (MenuControl) -> Unit = {}

    /** "add in the left-side menu", for an action of a Search window: its name, a title, that window's configuration. */
    var addAction: (action: String, title: String, config: String) -> Unit = { _, _, _ -> }
}

val LocalMenuCustomizer = androidx.compose.runtime.staticCompositionLocalOf<MenuCustomizer?> { null }

/**
 * [content] is the control [control] where it LIVES in the app. Nothing changes of it until the menu is being
 * customized ([MenuCustomizer.active]): it is then outlined, and a right-click anywhere on it — taken before the
 * control itself, a text field's own menu included — opens the one-entry menu that adds it to the lateral menu.
 */
@Composable
fun MenuAddable(control: MenuControl, modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    MenuAddableBox(control, { it.add(control) }, modifier, content)

/**
 * [MenuAddable] for anything the menu can hold: [onAdd] says what "add in the left-side menu" adds (a control, or an
 * action of a Search window with the elements it acts on).
 */
@Composable
fun MenuAddableBox(key: Any?, onAdd: (MenuCustomizer) -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val customizer = LocalMenuCustomizer.current
    val active = customizer?.active == true
    var menuOpen by remember(key) { mutableStateOf(false) }
    Box(
        modifier
            .then(
                if (!active) Modifier
                else Modifier
                    .border(1.dp, CalColors.accent, RoundedCornerShape(6.dp))
                    .secondaryPressFirst(key) { menuOpen = true },
            ),
    ) {
        content()
        if (active) {
            // User rule 2026-11-12: the menu is a Search window of its entries.
            ActionMenu("MenuAddableBox",
                open = menuOpen,
                onDismiss = { menuOpen = false },
                actions = listOf(MenuAction("add in the left-side menu") { customizer?.let(onAdd) }),
                atPointer = true,
            )
        }
    }
}

/**
 * A menu item that can do nothing (user rule 2026-10-08: "the button is grayed"): drawn faint, and every press and
 * release of the left button swallowed before what is under it. The right button is left alone — its menu still opens.
 */
internal fun Modifier.greyedAndDeaf(disabled: Boolean): Modifier =
    if (!disabled) this
    else graphicsLayer { alpha = 0.38f }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                val pressOrRelease =
                    event.type == androidx.compose.ui.input.pointer.PointerEventType.Press ||
                        event.type == androidx.compose.ui.input.pointer.PointerEventType.Release
                if (pressOrRelease && !event.buttons.isSecondaryPressed) event.changes.forEach { it.consume() }
            }
        }
    }

/** Cut at its own bounds — an editor made for a wide section, shown in the narrow menu. */
internal fun Modifier.cutAtBounds(): Modifier = clipToBounds()

/** A right-click taken BEFORE whatever is under it (the Initial pass, consumed): a field's or a switch's own answer never runs. */
internal fun Modifier.secondaryPressFirst(key: Any?, onPress: () -> Unit): Modifier =
    pointerInput(key) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    onPress()
                }
            }
        }
    }

/**
 * **A window's place and the lines between its sections**, as a button keeps them: its offset and size in the app
 * ([WindowFrameState]), [splits] — the Search window's two shares (left, top right), the calendar's
 * configuration width in dp, nothing for a window with one section — and [hidden], which of its sections are
 * retracted to their arrow (anomaly 2026-10-08: a section hidden was no change, and "Update" was not offered), in
 * the window's own order: the Search window's search, actions, added elements; the calendar's grid, configuration.
 */
@Serializable
data class WindowLayout(
    val x: Float,
    val y: Float,
    val width: Float = 0f,
    val height: Float = 0f,
    val splits: List<Float> = emptyList(),
    val hidden: List<Boolean> = emptyList(),
    /**
     * User rule 2026-11-05: where the window's lists are scrolled, in its own order, each as its first row shown and how
     * far that row is scrolled under the top — the Search window's results, then its added elements. Absent from a layout
     * kept before: its lists at their top, where a window opens.
     */
    val scrolls: List<Int> = emptyList(),
) {
    /** The same layout to the eye: a pixel, and a thousandth of a share, are no change. */
    fun sameAs(other: WindowLayout?): Boolean =
        other != null &&
            sameScrolls(scrolls, other.scrolls) &&
            kotlin.math.abs(x - other.x) < 1f && kotlin.math.abs(y - other.y) < 1f &&
            kotlin.math.abs(width - other.width) < 1f && kotlin.math.abs(height - other.height) < 1f &&
            // A layout kept before the hidden sections were (none listed) hid none.
            // A flag one of them does not list (kept before it existed, as the Search window's removed sections) is off.
            (0 until maxOf(hidden.size, other.hidden.size)).all { hidden.getOrElse(it) { false } == other.hidden.getOrElse(it) { false } } &&
            splits.size == other.splits.size &&
            splits.indices.all { kotlin.math.abs(splits[it] - other.splits[it]) < if (splits[it] <= 1f && other.splits[it] <= 1f) 0.002f else 1f }
}

/** Two lists' scrolls ([WindowLayout.scrolls]); what is not said is a list at its top. A pixel is no change. */
internal fun sameScrolls(a: List<Int>, b: List<Int>): Boolean =
    (0 until maxOf(a.size, b.size)).all { i -> kotlin.math.abs(a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }) <= if (i % 2 == 0) 0 else 1 }

/**
 * One window's sections as it is looked at, in [WindowLayout]'s own terms: [splits] (the Search window's two shares,
 * the calendar's configuration width) and [hidden] (which sections are retracted). A Search window's rows that are
 * open too ([SearchSplits.expandedResults]), absent from what an older build wrote.
 */
@Serializable
data class WindowSections(
    val splits: List<Float> = emptyList(),
    val hidden: List<Boolean> = emptyList(),
    val expanded: List<String> = emptyList(),
    val expandedAdded: List<String> = emptyList(),
    /** The element rows that are open, of both lists ([SearchSplits.expandedElements]), absent from what an older build wrote. */
    val expandedElements: List<String> = emptyList(),
    /** The cells open in its sub-trees ([SearchSplits.expandedCells]), absent from what an older build wrote. */
    val expandedCells: List<String> = emptyList(),
    /** Where its lists are scrolled ([WindowLayout.scrolls]), absent from what an older build wrote. */
    val scrolls: List<Int> = emptyList(),
)

/** The list of [CustomMenuButton]s, in menu order, and the few things done to it. Pure. */
object CustomMenuButtons {
    /** The placement row the list is kept on — no window has this frame id. */
    const val PLACEMENT_ID: String = "LateralMenu"

    /**
     * [seeded]: whether the list already holds the menu's own items ([DEFAULTS]). A list written before the whole menu
     * was the user's (2026-10-08) held only the buttons they had made, under a fixed part: read, it is given that fixed
     * part ONCE, on top ([decode]) — and from then on the user's removals are final.
     */
    @Serializable
    private data class Stored(
        val buttons: List<CustomMenuButton> = emptyList(),
        val seeded: Boolean = false,
        /** Whether the list already holds the global Search button ([GLOBAL_SEARCH]) — given ONCE to a list made before. */
        val globalSeeded: Boolean = false,
        /** Whether the list already holds the mute switch ([GLOBAL_MUTE]) — given ONCE to a list made before. */
        val muteSeeded: Boolean = false,
        /** Whether a list of the logs page already had the slider of Claude Code's sounds ([CLAUDE_SOUNDS]) offered, ONCE. */
        val claudeSoundsSeeded: Boolean = false,
        /** Whether a list of the scheduler's menu already had its sound switches brought together ([withSoundsTogether]), ONCE. */
        val soundsTogether: Boolean = false,
        /** Whether a list of the settings page's menu was already given the usage and the memory limits ([SERVER_USAGE]), ONCE. */
        val usageSeeded: Boolean = false,
        /** Whether a list of the settings page's menu was already given the online button ([SETTINGS_ONLINE]), ONCE. */
        val onlineSeeded: Boolean = false,
        /** Whether a list of the settings page's menu was already given the server's fields ([SETTINGS_SERVER]), ONCE. */
        val serverSeeded: Boolean = false,
        /** Whether a list of the scheduler's menu was already given the global root's button ([ROOT_SEARCH]), ONCE. */
        val rootSeeded: Boolean = false,
        /** Whether a list of the scheduler's menu was already given the history units' and Life context's buttons, ONCE. */
        val historyMdSeeded: Boolean = false,
        /** Whether a list of the scheduler's menu was already given the New task and Token limits buttons, ONCE (2026-12-01). */
        val newTaskTokenSeeded: Boolean = false,
        /** Whether a list of the scheduler's menu was already given the pop-ups' switch ([POPUPS_SWITCH]), ONCE (2026-12-22). */
        val popupsSwitchSeeded: Boolean = false,
        /** Whether a list's Life context button, opening one md element until 2026-12-22, was already turned to the categories, ONCE. */
        val lifeContextByCategory: Boolean = false,
    )

    /**
     * User rule 2026-10-18: *"By default, there is a Search button on the left-side menu for all pages."* A global item
     * opening the Search window of the page it is pressed on (`App`: the page's own configuration when the button keeps
     * one of another page's, or none).
     */
    val GLOBAL_SEARCH: CustomMenuButton = CustomMenuButton("g-search", "Search", "Search", global = true)

    /**
     * User rule 2026-11-19: *"By default, there is a button in the left-side menu of the 'task scheduler' feature page to show
     * the search window with only the global root task cell."* Its window keeps the button's open rows as they are opened and
     * closed ([SearchDomain.Config.buttonFollowsExpansion], on).
     */
    val ROOT_SEARCH: CustomMenuButton by lazy {
        CustomMenuButton(
            "d-root", "Search", org.example.project.scheduler.domain.SchedulerDomain.ROOT_TASK_TITLE,
            config = SearchDomain.rootSearchConfig().encode(),
        )
    }

    /**
     * User rule 2026-11-20: *"By default, in 'Task Scheduler', add two buttons in the left-side menu: one that opens a search
     * window showing all the history units"* ([HISTORY_SEARCH]), and Life context ([LIFE_CONTEXT_SEARCH]) — *"one single md
     * file"* until 2026-12-22, every md element by category since ([SearchDomain.lifeContextConfig]).
     */
    val HISTORY_SEARCH: CustomMenuButton by lazy {
        CustomMenuButton("d-history", "Search", "History units", config = SearchDomain.kindSearchConfig(SearchDomain.Kind.HistoryUnit).encode())
    }

    val LIFE_CONTEXT_SEARCH: CustomMenuButton by lazy {
        CustomMenuButton(
            "d-life-context", "Search", "Life context",
            config = SearchDomain.lifeContextConfig().encode(),
        )
    }

    /**
     * User 2026-12-01: *"Add a button in the left-side menu of the Task scheduler page that creates a new task, and opens a
     * window showing only the action section, and has only the new task element in the added elements list section."*
     */
    val NEW_TASK: CustomMenuButton by lazy {
        CustomMenuButton(
            "d-new-task", "Search", "New task",
            config = SearchDomain.pinnedElementConfig(emptyList(), setOf(SearchDomain.Kind.Task), null).encode(),
            creates = SearchDomain.Kind.Task.name,
            sections = SECTIONS_ACTIONS,
        )
    }

    /**
     * User 2026-12-01: *"By default there must be a button in the left-side menu of the task scheduler that opens a window
     * showing two rows. The first says 'Claude: [percentage]' and the second says 'Gemini: [percentage]'. Both have the
     * category 'token limits'."* - the quotas of that category, each row its title and its target progression.
     */
    val TOKEN_LIMITS_SEARCH: CustomMenuButton by lazy {
        CustomMenuButton("d-token-limits", "Search", "Token limits", config = SearchDomain.tokenLimitsConfig().encode(), sections = SECTIONS_RESULTS)
    }

    /** User rule 2026-10-18: *"add by default the switch button to remove all sound"* — in every page's menu. */
    val GLOBAL_MUTE: CustomMenuButton = CustomMenuButton("g-mute", "", "", control = MenuControl.MuteAll.name, global = true)

    /** docs/general/window_row.md § *caller*: *"a switch button by default in the left-side menu of "task scheduler""*. */
    val POPUPS_SWITCH: CustomMenuButton =
        CustomMenuButton("d-" + MenuControl.PopupsFarFromBottomRight.name, "", "", control = MenuControl.PopupsFarFromBottomRight.name)

    /** The slider of Claude Code's sounds, in the logs page's menu. */
    val CLAUDE_SOUNDS: CustomMenuButton =
        CustomMenuButton("d-" + MenuControl.ClaudeSoundsVolume.name, "", "", control = MenuControl.ClaudeSoundsVolume.name)

    /** The id of the logs page's own Search button before the global one existed: the global one takes its place. */
    private const val OLD_CLAUDE_SEARCH_ID = "d-claude-search"

    /**
     * User rule 2026-10-08: *"Make the entire left-side menu of the app customizable, except for the top button."*
     * **What the menu holds until the user changes it** — what its fixed part was, in its order: the two windows'
     * buttons, then the controls. Each an ordinary item: renamed, removed, added back like any other.
     */
    val DEFAULTS: List<CustomMenuButton> =
        listOf(
            GLOBAL_SEARCH,
            // The three sound switches together (user rule 2026-11-01).
            GLOBAL_MUTE,
            CustomMenuButton("d-" + MenuControl.Voice.name, "", "", control = MenuControl.Voice.name),
            CustomMenuButton("d-" + MenuControl.Notifications.name, "", "", control = MenuControl.Notifications.name),
            // The global root's Search window (user rule 2026-11-19), with the windows' buttons: the sound switches stay
            // just under the global Search button.
            ROOT_SEARCH,
            // Every history unit, and the Life context md element (user rule 2026-11-20).
            HISTORY_SEARCH,
            LIFE_CONTEXT_SEARCH,
            // A new task in a window of its actions, and the token limits (user 2026-12-01).
            NEW_TASK,
            TOKEN_LIMITS_SEARCH,
            CustomMenuButton("d-calendar", "Calendar", "Calendar"),
        ) + listOf(
            // The online button moved to the settings page's menu (user rule 2026-11-04, [SETTINGS_ONLINE]).
            MenuControl.LookAwayNow, MenuControl.SwitchTask, MenuControl.SleepWork, MenuControl.Away,
        ).map { CustomMenuButton("d-" + it.name, "", "", control = it.name) } + POPUPS_SWITCH

    /**
     * User rule 2026-10-18: **each feature page has its own menu**, the user's like the scheduler's. The Claude Code logs
     * page's is kept on this row, and holds until the user changes it a button opening a Search window on the logs and
     * the field of the directory they are read from.
     */
    const val CLAUDE_LOGS_PLACEMENT_ID: String = "LateralMenu/" + SearchDomain.CLAUDE_LOGS_PAGE

    val CLAUDE_LOGS_DEFAULTS: List<CustomMenuButton> by lazy {
        listOf(
            GLOBAL_SEARCH,
            GLOBAL_MUTE,
            CustomMenuButton("d-" + MenuControl.ClaudeLogsDirectory.name, "", "", control = MenuControl.ClaudeLogsDirectory.name),
            CLAUDE_SOUNDS,
        )
    }

    /** User rule 2026-11-01: the settings page's menu holds the Search button, the mute and the settings it opens on. */
    const val SETTINGS_PLACEMENT_ID: String = "LateralMenu/" + SearchDomain.SETTINGS_PAGE

    val SETTINGS_DEFAULTS: List<CustomMenuButton> by lazy {
        listOf(GLOBAL_SEARCH, GLOBAL_MUTE) +
            listOf(MenuControl.Voice, MenuControl.Notifications, MenuControl.SoundVolume)
                .map { CustomMenuButton("d-" + it.name, "", "", control = it.name) } +
            SETTINGS_ONLINE +
            SERVER_USAGE +
            SETTINGS_SERVER
    }

    /** User rule 2026-11-04: the server this device syncs with (docs/SERVER_SETUP.md), at the settings page's bottom. */
    val SETTINGS_SERVER: CustomMenuButton by lazy { CustomMenuButton("d-" + MenuControl.Server.name, "", "", control = MenuControl.Server.name) }

    /**
     * User rule 2026-11-04: the online / offline button is a default of the settings page's menu, just above the Supabase
     * free tier's usage it bears on (whose Refresh is sent even offline) — and no longer of the Task Scheduler's: a Reset
     * there leaves it out. A Task Scheduler menu stored before keeps it until the user resets or removes it.
     */
    val SETTINGS_ONLINE: CustomMenuButton by lazy { CustomMenuButton("d-" + MenuControl.Online.name, "", "", control = MenuControl.Online.name) }

    /** User rule 2026-11-03: the settings page's usage of the Supabase free tier and its memory limits, at its bottom. */
    val SERVER_USAGE: List<CustomMenuButton> by lazy {
        listOf(MenuControl.SupabaseUsage, MenuControl.MemoryLimits).map { CustomMenuButton("d-" + it.name, "", "", control = it.name) }
    }

    /** The feature pages that have a menu, by the name a Search configuration gives them (blank: the Task Scheduler). */
    val PAGES: List<String> by lazy { SearchDomain.FEATURE_PAGES.map { it.id } }

    @Serializable
    private data class StoredPages(val pages: Map<String, String> = emptyMap())

    /** Every page's menu as ONE text ([encode] of each) — what a History Unit of the menus holds, all pages at once. */
    fun encodePages(lists: Map<String, List<CustomMenuButton>>): String =
        json.encodeToString(StoredPages.serializer(), StoredPages(lists.mapValues { encode(it.value) }))

    /** [encodePages]' reverse; null for nothing readable. */
    fun decodePages(text: String?): Map<String, List<CustomMenuButton>>? =
        text?.let { runCatching { json.decodeFromString(StoredPages.serializer(), it).pages }.getOrNull() }
            ?.mapValues { (page, list) -> decode(list, defaultsOf(page)) }

    /** The row the menu of the page [page] (a Search configuration's page name, blank for the scheduler) is kept on. */
    fun placementIdOf(page: String): String =
        when (page) {
            SearchDomain.CLAUDE_LOGS_PAGE -> CLAUDE_LOGS_PLACEMENT_ID
            SearchDomain.SETTINGS_PAGE -> SETTINGS_PLACEMENT_ID
            else -> PLACEMENT_ID
        }

    /** What the menu of the page [page] holds until the user changes it. */
    fun defaultsOf(page: String): List<CustomMenuButton> =
        when (page) {
            SearchDomain.CLAUDE_LOGS_PAGE -> CLAUDE_LOGS_DEFAULTS
            SearchDomain.SETTINGS_PAGE -> SETTINGS_DEFAULTS
            else -> DEFAULTS
        }

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(buttons: List<CustomMenuButton>): String =
        json.encodeToString(Stored.serializer(), Stored(buttons, seeded = true, globalSeeded = true, muteSeeded = true, claudeSoundsSeeded = true, soundsTogether = true, usageSeeded = true, onlineSeeded = true, serverSeeded = true, rootSeeded = true, historyMdSeeded = true, newTaskTokenSeeded = true, popupsSwitchSeeded = true, lifeContextByCategory = true))

    /**
     * User rule 2026-10-18: **every page's menu once the menu of [page] became [list]** — its global items written to
     * every other page ([lists], page → list): the same items (a rename, an update, a removal reaching them all), in the
     * order [page] has them, each page keeping its own items where they stand among them; one that was global and is no
     * more leaves the others, and one that became global joins them at their end.
     */
    fun withGlobalsPropagated(
        lists: Map<String, List<CustomMenuButton>>,
        page: String,
        list: List<CustomMenuButton>,
    ): Map<String, List<CustomMenuButton>> {
        val globals = list.filter { it.global }
        val ids = globals.mapTo(HashSet()) { it.id }
        return (lists + (page to list)).mapValues { (other, items) ->
            if (other == page) return@mapValues list
            val kept = items.filterNot { it.global && it.id !in ids }
            val present = kept.filter { it.global }.mapTo(HashSet()) { it.id }
            var next = 0
            (kept + globals.filter { it.id !in present }).map { if (it.global) globals[next++] else it }
        }
    }

    /**
     * The item [id] of [page]'s menu made global ([on]) or its page's own again, and every page's menu after it
     * ([withGlobalsPropagated]), with the item's id — made unique across the pages as it becomes global, since each
     * page mints its own ids.
     */
    fun withGlobal(lists: Map<String, List<CustomMenuButton>>, page: String, id: String, on: Boolean): Pair<Map<String, List<CustomMenuButton>>, String> {
        val list = lists[page].orEmpty()
        val item = list.firstOrNull { it.id == id } ?: return lists to id
        if (item.global == on) return lists to id
        if (!on) {
            // Back to the page it was made global from, alone — whichever page this is asked from; one global from the
            // start stays on this page.
            val home = item.homePage?.takeIf { it in lists } ?: page
            return lists.mapValues { (p, items) ->
                if (p == home) items.map { if (it.id == id) it.copy(global = false, homePage = null) else it }
                else items.filterNot { it.id == id }
            } to id
        }
        val used = lists.values.flatten().mapTo(HashSet()) { it.id }
        val newId = generateSequence(1) { it + 1 }.map { "g$it" }.first { it !in used }
        // Its new id says nothing of where it came from: "match the whole state" is said, so a default stays off.
        val next = list.map { if (it.id == id) it.copy(id = newId, global = true, homePage = page, wholeState = wholeStateOn(it)) else it }
        return withGlobalsPropagated(lists, page, next) to newId
    }

    /**
     * The menu's right-click **"Reset"**: every page's menu once [page]'s is back to its defaults ([defaultsOf]). The other
     * pages lose nothing of their own: a global item the defaults do not hold leaves [page] by [withGlobal] — back to the
     * page it was made global from, as that page's own — and the defaults' global items, the same on every page, come
     * back to all of them, in the place of one left there as that page's own.
     */
    fun withPageReset(lists: Map<String, List<CustomMenuButton>>, page: String): Map<String, List<CustomMenuButton>> {
        val defaults = defaultsOf(page)
        val defaultIds = defaults.mapTo(HashSet()) { it.id }
        val backHome =
            lists[page].orEmpty().filter { it.global && it.id !in defaultIds }
                .fold(lists) { out, item -> withGlobal(out, page, item.id, on = false).first }
        val defaultGlobals = defaults.filter { it.global }.associateBy { it.id }
        return withGlobalsPropagated(backHome.mapValues { (_, items) -> items.map { defaultGlobals[it.id] ?: it } }, page, defaults)
    }

    /**
     * The placement row the window bar's tab names are kept on ([WindowFrameHost.tabTitles]) — frame id → the name
     * of the button that created that window. No window has this frame id.
     */
    const val TAB_TITLES_PLACEMENT_ID: String = "TabTitles"

    @Serializable
    private data class StoredTabTitles(val titles: Map<String, String> = emptyMap())

    fun encodeTabTitles(titles: Map<String, String>): String =
        json.encodeToString(StoredTabTitles.serializer(), StoredTabTitles(titles))

    /** [encodeTabTitles]' reverse; nothing stored, or nothing readable, is no name. */
    fun decodeTabTitles(text: String?): Map<String, String> =
        text?.let { runCatching { json.decodeFromString(StoredTabTitles.serializer(), it).titles }.getOrNull() }.orEmpty()

    /**
     * The placement row the open windows' colours are kept on ([WindowFrameHost.colors]) — frame id → `0xRRGGBB` — so
     * a window that comes back after a restart comes back in its colour. No window has this frame id.
     */
    const val WINDOW_COLORS_PLACEMENT_ID: String = "WindowColors"

    @Serializable
    private data class StoredWindowColors(val colors: Map<String, Int> = emptyMap())

    fun encodeWindowColors(colors: Map<String, Int>): String =
        json.encodeToString(StoredWindowColors.serializer(), StoredWindowColors(colors))

    /** [encodeWindowColors]' reverse; nothing stored, or nothing readable, is no colour. */
    fun decodeWindowColors(text: String?): Map<String, Int> =
        text?.let { runCatching { json.decodeFromString(StoredWindowColors.serializer(), it).colors }.getOrNull() }.orEmpty()

    /**
     * The placement row the open windows' SECTIONS are kept on ([WindowSections]) — frame id → the lines between its
     * sections and which are retracted — so a window that comes back after a restart comes back as it was looked at
     * (anomaly 2026-10-08: they lived in memory only, a restart put every line back in the middle, and a button's
     * "Update" then kept the middle). No window has this frame id.
     */
    const val WINDOW_SECTIONS_PLACEMENT_ID: String = "WindowSections"

    @Serializable
    private data class StoredWindowSections(val sections: Map<String, WindowSections> = emptyMap())

    fun encodeWindowSections(sections: Map<String, WindowSections>): String =
        json.encodeToString(StoredWindowSections.serializer(), StoredWindowSections(sections))

    /** [encodeWindowSections]' reverse; nothing stored, or nothing readable, is every window as it opens. */
    fun decodeWindowSections(text: String?): Map<String, WindowSections> =
        text?.let { runCatching { json.decodeFromString(StoredWindowSections.serializer(), it).sections }.getOrNull() }.orEmpty()

    /**
     * [encode]'s reverse. Nothing stored, or nothing readable, is the menu's own items ([DEFAULTS]); a list written
     * before those were items is given them on top, once ([Stored.seeded]).
     */
    fun decode(text: String?, defaults: List<CustomMenuButton> = DEFAULTS): List<CustomMenuButton> =
        // User rule 2026-11-11: there is no task tree window any more — a button a list kept for it is gone; and none of
        // the Life plan's (user rule 2026-11-19: the Life plan is removed).
        decodeKept(text, defaults).filterNot { it.windowId.substringBefore('#') in REMOVED_WINDOWS }

    /** The frame ids of windows since removed: the task tree's (user rule 2026-11-11), the Life plan's (2026-11-19). */
    private val REMOVED_WINDOWS = setOf("TaskTree", "LifePlan")

    private fun decodeKept(text: String?, defaults: List<CustomMenuButton>): List<CustomMenuButton> {
        val stored = text?.let { runCatching { json.decodeFromString(Stored.serializer(), it) }.getOrNull() } ?: return defaults
        val buttons =
            if (stored.seeded) stored.buttons else defaults + stored.buttons.filterNot { button -> defaults.any { it.id == button.id } }
        val withSearch =
            if (stored.globalSeeded || buttons.any { it.id == GLOBAL_SEARCH.id }) buttons
            else {
                // A list made before the global Search button: given it ONCE, on top — in the place of the logs page's own
                // Search button where that one stands.
                val old = buttons.indexOfFirst { it.id == OLD_CLAUDE_SEARCH_ID }
                if (old >= 0) buttons.toMutableList().also { it[old] = GLOBAL_SEARCH } else listOf(GLOBAL_SEARCH) + buttons
            }
        // …and the mute switch, ONCE: just under the global Search button where it stands, else on top.
        val search = withSearch.indexOfFirst { it.id == GLOBAL_SEARCH.id }
        val withMute =
            if (stored.muteSeeded || withSearch.any { it.id == GLOBAL_MUTE.id }) withSearch
            else withSearch.toMutableList().also { it.add(search + 1, GLOBAL_MUTE) }
        // …and, on the page it is a default of, the slider of Claude Code's sounds, ONCE, at the bottom.
        val withSounds =
            if (stored.claudeSoundsSeeded || CLAUDE_SOUNDS !in defaults || withMute.any { it.id == CLAUDE_SOUNDS.id }) withMute
            else withMute + CLAUDE_SOUNDS
        val together0 = if (stored.soundsTogether) withSounds else withSoundsTogether(withSounds)
        // ...and, on the page they are defaults of, the usage and the memory limits, ONCE, at the bottom.
        val usage = SERVER_USAGE.filter { item -> item in defaults && together0.none { it.id == item.id } }
        val together1 = if (stored.usageSeeded) together0 else together0 + usage
        // ...and, on the settings page, the online button, ONCE: just above the usage where it stands, else at the bottom.
        val together2 =
            if (stored.onlineSeeded || defaults != SETTINGS_DEFAULTS || together1.any { it.control == MenuControl.Online.name }) together1
            else {
                val usageAt = together1.indexOfFirst { it.control == MenuControl.SupabaseUsage.name }
                if (usageAt < 0) together1 + SETTINGS_ONLINE
                else together1.toMutableList().also { it.add(usageAt, SETTINGS_ONLINE.copy(parent = together1[usageAt].parent)) }
            }
        // ...and, on the settings page, the server's fields, ONCE, at the bottom (user rule 2026-11-04).
        val seeded3 =
            if (stored.serverSeeded || defaults != SETTINGS_DEFAULTS || together2.any { it.control == MenuControl.Server.name }) together2
            else together2 + SETTINGS_SERVER
        // ...and, on the scheduler's page, the global root's button, ONCE: just above the calendar's where it stands, else at
        // the bottom. One given it under its first name, "Root", reads the root's name now (user rule 2026-11-19).
        val together3 = seeded3.map { if (it.id == ROOT_SEARCH.id && it.title == "Root") it.copy(title = ROOT_SEARCH.title) else it }
        val together4 = aboveCalendar(together3, listOf(ROOT_SEARCH).takeUnless { stored.rootSeeded || ROOT_SEARCH !in defaults }.orEmpty())
        // ...and, on the scheduler's page, the history units' and the Life context's buttons, ONCE, the same way (2026-11-20).
        val historyMd = listOf(HISTORY_SEARCH, LIFE_CONTEXT_SEARCH).filter { it in defaults }
        val together5 = aboveCalendar(together4, if (stored.historyMdSeeded) emptyList() else historyMd)
        // ...and, on the scheduler's page, the New task and Token limits buttons, ONCE, the same way (2026-12-01).
        val newTaskToken = listOf(NEW_TASK, TOKEN_LIMITS_SEARCH).filter { it in defaults }
        val together6 = aboveCalendar(together5, if (stored.newTaskTokenSeeded) emptyList() else newTaskToken)
        // ...and, on the scheduler's page, the pop-ups' switch, ONCE, at the bottom (2026-12-22).
        val together7 =
            if (stored.popupsSwitchSeeded || POPUPS_SWITCH !in defaults || together6.any { it.control == POPUPS_SWITCH.control }) together6
            else together6 + POPUPS_SWITCH
        // ...and the Life context button, still opening its one md element, opens what it does now, ONCE (2026-12-22); one
        // the user made open something else is theirs.
        return if (stored.lifeContextByCategory) together7 else together7.map { button ->
            val old = button.id == LIFE_CONTEXT_SEARCH.id &&
                SearchDomain.soleMdOf(SearchDomain.Config.decode(button.config)) == org.example.project.scheduler.domain.MdDomain.LIFE_CONTEXT_ID
            if (old) button.copy(config = LIFE_CONTEXT_SEARCH.config) else button
        }
    }

    /** [buttons] with those of [given] it lacks just above the calendar's button where it stands, else at the bottom. */
    private fun aboveCalendar(buttons: List<CustomMenuButton>, given: List<CustomMenuButton>): List<CustomMenuButton> {
        val missing = given.filter { item -> buttons.none { it.id == item.id } }
        if (missing.isEmpty()) return buttons
        val calendarAt = buttons.indexOfFirst { it.id == "d-calendar" }
        return if (calendarAt < 0) buttons + missing
        else buttons.toMutableList().also { list -> list.addAll(calendarAt, missing.map { it.copy(parent = buttons[calendarAt].parent) }) }
    }

    /**
     * [buttons] with the Voice and Notifications switches just under the mute switch (user rule 2026-11-01), once, in a list
     * made before: the menu that has all three at the same place of its tree. Left as it is otherwise: moved apart into
     * folders, or removed, they are the user's.
     */
    private fun withSoundsTogether(buttons: List<CustomMenuButton>): List<CustomMenuButton> {
        val mute = buttons.firstOrNull { it.id == GLOBAL_MUTE.id } ?: return buttons
        val rest = listOf(MenuControl.Voice, MenuControl.Notifications).map { c -> buttons.firstOrNull { it.control == c.name } ?: return buttons }
        if (rest.any { it.parent != mute.parent }) return buttons
        val others = buttons.filterNot { it in rest }
        val at = others.indexOf(mute) + 1
        return others.subList(0, at) + rest + others.subList(at, others.size)
    }

    /**
     * Anomaly 2026-11-19 (*"I set off 'Menu keeps open rows', then right-clicked the 'task trees' button, but I don't see
     * any 'Update' option"*): **the window each button opened, by button id → frame id**, kept across a restart. It was
     * found again by the window's tab name alone, which a renamed button no longer matches. Local-only view state.
     */
    const val BUTTON_WINDOWS_PLACEMENT_ID: String = "MenuButtonWindows"

    fun encodeButtonWindows(windows: Map<String, String>): String = encodeTabTitles(windows)

    fun decodeButtonWindows(text: String?): Map<String, String> = decodeTabTitles(text)

    /**
     * Anomaly 2026-11-19 (*"now i have the update option, even though i set the switch button back to on"*): **the layout
     * each button's window had when the button opened it** — what "Update" holds a button that keeps none against
     * ([needsUpdate]'s `opened`), kept across a restart with the link to the window ([BUTTON_WINDOWS_PLACEMENT_ID]). Without
     * it, a window that came back read as changed. Local-only view state.
     */
    const val BUTTON_OPENED_LAYOUTS_PLACEMENT_ID: String = "MenuButtonOpenedLayouts"

    fun encodeOpenedLayouts(layouts: Map<String, WindowLayout>): String = encodeTabTitles(layouts.mapValues { encodeLayout(it.value) })

    fun decodeOpenedLayouts(text: String?): Map<String, WindowLayout> =
        decodeTabTitles(text).mapNotNull { (id, layout) -> decodeLayout(layout)?.let { id to it } }.toMap()

    /** The order of the bar's tabs is kept on (user rule 2026-11-01): [encodeGlobalWindows]' shape. */
    const val TAB_ORDER_PLACEMENT_ID: String = "TabOrder"

    /** The placement row the windows set global are kept on (user rule 2026-10-18), in the order they were set so. */
    const val GLOBAL_WINDOWS_PLACEMENT_ID: String = "GlobalWindows"

    @Serializable
    private data class StoredGlobalWindows(val windows: List<String> = emptyList())

    fun encodeGlobalWindows(windows: List<String>): String = json.encodeToString(StoredGlobalWindows.serializer(), StoredGlobalWindows(windows))

    /** [encodeGlobalWindows]' reverse; nothing stored, or nothing readable, is no global window. */
    fun decodeGlobalWindows(text: String?): List<String> =
        text?.let { runCatching { json.decodeFromString(StoredGlobalWindows.serializer(), it).windows }.getOrNull() }.orEmpty()

    /**
     * [buttons] with the control [control] at the bottom, and its item's id — the one it already has when the menu
     * holds that control (a control stands in the menu once: two of one switch would be one switch twice).
     */
    fun addedControl(buttons: List<CustomMenuButton>, control: MenuControl): Pair<List<CustomMenuButton>, String> {
        buttons.firstOrNull { it.control == control.name }?.let { return buttons to it.id }
        val used = buttons.map { it.id }.toSet()
        val id = generateSequence(1) { it + 1 }.map { "c$it" }.first { it !in used }
        return buttons + CustomMenuButton(id, "", "", control = control.name) to id
    }

    /** [buttons] with a new one for [windowId] at the bottom, and its id — the first `b<n>` no button holds. */
    fun added(
        buttons: List<CustomMenuButton>,
        windowId: String,
        title: String,
        config: String? = null,
    ): Pair<List<CustomMenuButton>, String> {
        val used = buttons.map { it.id }.toSet()
        val id = generateSequence(1) { it + 1 }.map { "b$it" }.first { it !in used }
        return buttons + CustomMenuButton(id, windowId, title, config) to id
    }

    /** [buttons] with an item for the Search action [action] on the elements [config] holds, at the bottom, and its id. */
    fun addedAction(buttons: List<CustomMenuButton>, action: String, title: String, config: String): Pair<List<CustomMenuButton>, String> {
        val used = buttons.map { it.id }.toSet()
        val id = generateSequence(1) { it + 1 }.map { "a$it" }.first { it !in used }
        return buttons + CustomMenuButton(id, "", title, config, action = action) to id
    }

    /**
     * User rule 2026-10-08, the customization mode's drag: [buttons] with [id] moved to stand just before [beforeId] —
     * at the very end when that is null or names no item. Said by the item it lands before, never by an index: the
     * menu draws only the items it can ([shown]), and an index among those is not one in the list.
     */
    fun moved(buttons: List<CustomMenuButton>, id: String, beforeId: String?): List<CustomMenuButton> =
        // It lands in the folder of the item it lands before; at the very end, at the top of the menu.
        placed(buttons, id, beforeId, buttons.firstOrNull { it.id == beforeId }?.parent)

    /** [moved], in the folder [parent]: the depth a release chose between two rows ([dropPlace]). */
    fun placed(buttons: List<CustomMenuButton>, id: String, beforeId: String?, parent: String?): List<CustomMenuButton> {
        if (buttons.none { it.id == id }) return buttons
        val block = descendantIds(buttons, id) + id
        if (beforeId in block || parent in block) return buttons
        val rest = buttons.filterNot { it.id in block }
        val at = rest.indexOfFirst { it.id == beforeId }.takeIf { it >= 0 } ?: rest.size
        val carried = buttons.filter { it.id in block }.map { if (it.id == id) it.copy(parent = parent) else it }
        return withoutEmptyFolders(rest.subList(0, at) + carried + rest.subList(at, rest.size))
    }

    /** One line of the menu as drawn: an item, and how many folders it stands in. */
    data class MenuRow(val button: CustomMenuButton, val depth: Int)

    /** What a new folder is called until its title, in edit at once, is typed. */
    const val FOLDER_TITLE: String = "Folder"

    /** The folders [button] stands in, nearest first; one not in [byId] ends the chain, and a loop is cut. */
    private fun ancestorsOf(button: CustomMenuButton, byId: Map<String, CustomMenuButton>): List<CustomMenuButton> {
        val out = ArrayList<CustomMenuButton>()
        val seen = hashSetOf(button.id)
        var next = button.parent?.let(byId::get)
        while (next != null && seen.add(next.id)) {
            out += next
            next = next.parent?.let(byId::get)
        }
        return out
    }

    /** [buttons] as drawn: the items of a retracted folder are left out, each with its depth. */
    fun visibleRows(buttons: List<CustomMenuButton>): List<MenuRow> {
        val byId = buttons.associateBy { it.id }
        return buttons.mapNotNull { button ->
            val ancestors = ancestorsOf(button, byId)
            if (ancestors.any { it.collapsed }) null else MenuRow(button, ancestors.size)
        }
    }

    /** What an item is called: the name the user gave it, else its control's own. */
    fun titleOf(button: CustomMenuButton): String = button.title.ifBlank { MenuControl.of(button.control)?.title.orEmpty() }

    /**
     * User rule 2026-11-13, the left-side menu's search bar: [rows] it finds — those whose name holds [query], whatever
     * the case, where they stand, at their depth — and all of them while it is empty.
     */
    fun answering(rows: List<MenuRow>, query: String): List<MenuRow> {
        val needle = query.trim()
        return if (needle.isEmpty()) rows else rows.filter { titleOf(it.button).contains(needle, ignoreCase = true) }
    }

    /** The ids of everything inside the folder [id], at any depth. */
    fun descendantIds(buttons: List<CustomMenuButton>, id: String): Set<String> {
        val byId = buttons.associateBy { it.id }
        return buttons.filterTo(ArrayList()) { button -> ancestorsOf(button, byId).any { it.id == id } }.mapTo(LinkedHashSet()) { it.id }
    }

    /** The buttons a press on the folder [id] presses: those that open a window, at any depth, in the menu's order. */
    fun windowButtonsIn(buttons: List<CustomMenuButton>, id: String): List<CustomMenuButton> {
        val inside = descendantIds(buttons, id)
        return buttons.filter { it.id in inside && !it.folder && it.control == null && it.action == null }
    }

    /** [buttons] with the arrow of the folder [id] pressed. */
    fun toggled(buttons: List<CustomMenuButton>, id: String): List<CustomMenuButton> =
        buttons.map { if (it.id == id) it.copy(collapsed = !it.collapsed) else it }

    /** [buttons] without the folders nothing stands in any more: a folder is its items. */
    private fun withoutEmptyFolders(buttons: List<CustomMenuButton>): List<CustomMenuButton> {
        var list = buttons
        while (true) {
            val holding = list.mapNotNullTo(HashSet()) { it.parent }
            val kept = list.filter { !it.folder || it.id in holding }
            if (kept.size == list.size) return list
            list = kept
        }
    }

    /**
     * User rule 2026-11-01: the item [id] dropped ON the item [targetId]. On a folder it joins it, at its end, and the
     * folder opens. On anything else the two go into a new folder, standing where the target stood — its id, unique
     * among [usedIds], is the second of the pair: its title goes in edit at once. The item takes what is inside it along.
     */
    fun grouped(
        buttons: List<CustomMenuButton>,
        id: String,
        targetId: String,
        usedIds: Set<String>,
    ): Pair<List<CustomMenuButton>, String?> {
        val block = descendantIds(buttons, id) + id
        val target = buttons.firstOrNull { it.id == targetId }
        if (target == null || id !in buttons.map { it.id } || targetId in block) return buttons to null
        val carried = buttons.filter { it.id in block }.map { if (it.id == id) it.copy(parent = target.takeIf { t -> t.folder }?.id) else it }
        val rest = buttons.filterNot { it.id in block }
        if (target.folder) {
            val inside = descendantIds(rest, targetId)
            val at = rest.indexOfLast { it.id == targetId || it.id in inside } + 1
            val open = rest.map { if (it.id == targetId) it.copy(collapsed = false) else it }
            return withoutEmptyFolders(open.subList(0, at) + carried + open.subList(at, open.size)) to null
        }
        val folderId = generateSequence(1) { it + 1 }.map { "f$it" }.first { it !in usedIds }
        val folder = CustomMenuButton(folderId, "", FOLDER_TITLE, folder = true, parent = target.parent)
        val at = rest.indexOfFirst { it.id == targetId }
        val moved = carried.map { if (it.id == id) it.copy(parent = folderId) else it }
        val list =
            rest.subList(0, at) + folder + target.copy(parent = folderId) + moved + rest.subList(at + 1, rest.size)
        return withoutEmptyFolders(list) to folderId
    }

    /** A drawn row a drag can land on or by, the dragged item left out, top to bottom. */
    data class DropRow(val id: String, val parent: String?, val depth: Int, val top: Float, val height: Float)

    /**
     * Where a release between two rows would put the item: before [beforeId] (null: at the very end), in the folder
     * [parent], at [depth]. [lineBelow] / [lineAbove] are the rows the gap the line is drawn in lies between.
     */
    data class DropPlace(val beforeId: String?, val parent: String?, val depth: Int, val lineBelow: String?, val lineAbove: String?)

    /** The row whose middle half holds [draggedMiddle]: a release there is ON it. Null: between two, [dropPlace]. */
    fun dropOnto(others: List<DropRow>, draggedMiddle: Float): String? =
        others.firstOrNull { draggedMiddle >= it.top + it.height / 4f && draggedMiddle <= it.top + it.height * 3f / 4f }?.id

    /**
     * Where an item dragged among the menu's drawn items lands between two rows, by the middle of the rows and, where the
     * two stand at different depths, by which of them the item is closer to (user rule 2026-11-01): **it takes that one's
     * depth**, and the line, which starts at that depth, says so. Closer to the shallower row of the two is the next
     * item after it at its depth: past a folder's items, under a folder, or out of one.
     */
    fun dropPlace(others: List<DropRow>, draggedMiddle: Float): DropPlace {
        val at = others.indexOfFirst { it.top + it.height / 2f > draggedMiddle }.let { if (it < 0) others.size else it }
        val above = others.getOrNull(at - 1)
        val below = others.getOrNull(at)
        fun before(row: DropRow) = DropPlace(row.id, row.parent, row.depth, above?.id, row.id)
        if (above == null) return below?.let(::before) ?: DropPlace(null, null, 0, null, null)
        val bottom = above.top + above.height
        if (below == null) {
            val closer = draggedMiddle < bottom + above.height / 4f
            return if (closer) DropPlace(null, above.parent, above.depth, above.id, null) else DropPlace(null, null, 0, above.id, null)
        }
        val closerToAbove = draggedMiddle < (bottom + below.top) / 2f
        return when {
            !closerToAbove || above.depth == below.depth -> before(below)
            above.depth > below.depth -> DropPlace(below.id, above.parent, above.depth, above.id, below.id)
            // [above] is the folder [below] stands in: at its depth, the next thing after what is in it.
            else -> {
                val next = others.subList(at, others.size).firstOrNull { it.depth <= above.depth }
                DropPlace(next?.id, above.parent, above.depth, above.id, below.id)
            }
        }
    }

    /**
     * User rule 2026-11-04: **only a window's button is renamed** — a control or an action of the menu is named after
     * what it is (its action in the Search window, `MenuControlsAreActionsTest`). A folder, which is no button but the
     * group the user named, keeps its name to give.
     */
    fun canRename(button: CustomMenuButton): Boolean = button.folder || (button.control == null && button.action == null)

    /** [buttons] with [id] renamed — a blank title keeps the one it had, and an item that is no window's keeps its own ([canRename]). */
    fun renamed(buttons: List<CustomMenuButton>, id: String, title: String): List<CustomMenuButton> =
        if (title.isBlank()) buttons else buttons.map { if (it.id == id && canRename(it)) it.copy(title = title.trim()) else it }

    /** [buttons] without [id] and, a folder, what stands in it. */
    fun removed(buttons: List<CustomMenuButton>, id: String): List<CustomMenuButton> {
        val gone = descendantIds(buttons, id) + id
        return withoutEmptyFolders(buttons.filterNot { it.id in gone })
    }

    fun encodeLayout(layout: WindowLayout): String = json.encodeToString(WindowLayout.serializer(), layout)

    /**
     * Whether [button] is "match the whole state" ([CustomMenuButton.wholeState]): as set, else on for a button the user
     * made and off for one of the menu's defaults ([DEFAULTS], the global Search and sound buttons, `d-…` ids).
     */
    fun wholeStateOn(button: CustomMenuButton): Boolean = button.wholeState ?: !isDefault(button)

    private fun isDefault(button: CustomMenuButton): Boolean =
        button.id.startsWith("d-") || button.id == GLOBAL_SEARCH.id || button.id == GLOBAL_MUTE.id || DEFAULTS.any { it.id == button.id }

    /** [buttons] with [id]'s "match the whole state" set to [on]. */
    fun withWholeState(buttons: List<CustomMenuButton>, id: String, on: Boolean): List<CustomMenuButton> =
        buttons.map { if (it.id == id) it.copy(wholeState = on) else it }

    /**
     * User rule 2026-11-05: **whether the open window is the one [button] keeps** — what "Update" is offered on (not the
     * same) and, for a button that "matches the whole state", what it brings back (the same). [sameState]: the window's
     * configuration is the one the button keeps, the window's own say ([org.example.project.scheduler.domain.SearchDomain.sameSearchWindowState]
     * for a Search window: added elements and actions included). [layout] is the window's now, [opened] what it was
     * when this button opened it: a window put back as far as the app lets it (a size cut to the screen) is still the
     * button's. A button that keeps no layout is about the configuration alone.
     */
    fun isSameWindow(button: CustomMenuButton, sameState: Boolean, layout: WindowLayout?, opened: WindowLayout?): Boolean {
        if (!sameState) return false
        val reference = decodeLayout(button.layout) ?: opened ?: return true
        return layout != null && (layout.sameAs(reference) || layout.sameAs(opened))
    }

    /** [encodeLayout]'s reverse; nothing stored, or nothing readable, is no layout. */
    fun decodeLayout(text: String?): WindowLayout? =
        text?.let { runCatching { json.decodeFromString(WindowLayout.serializer(), it) }.getOrNull() }

    /**
     * User rule 2026-10-07, the button menu's **"Update"**: whether the window the button opened is no longer what
     * the button holds — its configuration ([config], as the window holds it now, against [savedConfig], the
     * button's read the same way) or its layout ([layout] against the button's own, or — for a button that never
     * kept one — against [opened], the layout its window had when the button opened it). No window: nothing to say.
     */
    fun needsUpdate(button: CustomMenuButton, savedConfig: String?, config: String?, layout: WindowLayout?, opened: WindowLayout?): Boolean {
        if (layout == null) return false
        // A button that never kept a layout, about a window it is not known to have opened so (one that came back
        // at a restart): there is a state to save, and saving it is what ends the question.
        if (decodeLayout(button.layout) == null && opened == null) return true
        return !isSameWindow(button, config == savedConfig, layout, opened)
    }

    /** [buttons] with [id] holding its window's state as it stands: [config] and [layout]. */
    fun updated(
        buttons: List<CustomMenuButton>,
        id: String,
        config: String?,
        layout: WindowLayout?,
        expandedRows: ButtonExpandedRows? = null,
    ): List<CustomMenuButton> =
        buttons.map {
            if (it.id != id) it
            else it.copy(config = config ?: it.config, layout = layout?.let(::encodeLayout) ?: it.layout, expandedRows = expandedRows ?: it.expandedRows)
        }

    /**
     * User rule 2026-11-19: every page's menu with the buttons [ids] keeping [rows] as their window's open rows: what a window
     * whose configuration follows its button's expansion writes as its rows are opened and closed. Unchanged where they hold them.
     */
    fun withExpandedRows(lists: Map<String, List<CustomMenuButton>>, ids: Set<String>, rows: ButtonExpandedRows): Map<String, List<CustomMenuButton>> =
        lists.mapValues { (_, list) -> list.map { if (it.id in ids && it.expandedRows != rows) it.copy(expandedRows = rows) else it } }

    /**
     * [buttons] with every button that has no [CustomMenuButton.config] given [configOf] its window — once, when the
     * list is loaded: a button made before the snapshot existed then keeps ONE configuration, instead of following
     * whatever its window becomes. A window with no configuration answers null and leaves the button as it is.
     * Never a GLOBAL button (anomaly 2026-10-18: the global Search button was given the scheduler's Search window's
     * configuration at the first start, and opened an alarm's search instead of each page's own): it is every page's,
     * and with none it opens the Search window of the page it is pressed on.
     */
    /**
     * **The configuration a GLOBAL button's Search window opens with on the page [page]** it is pressed on. A Search
     * window is drawn on its configuration's page alone (`SearchDomain.Config.page`), so a configuration kept on another
     * page would open a window there, out of sight (anomaly 2026-11-04: "Gemini quota", set on all pages from the Task
     * Scheduler, opened nothing on the Claude Code logs page). It opens on this page, as it is otherwise. The global
     * Search button ([GLOBAL_SEARCH]) opens each page's own Search window (user rule 2026-10-18) where it keeps none of
     * this page's.
     */
    fun globalSearchConfig(button: CustomMenuButton, page: String): String {
        val kept = SearchDomain.Config.decode(button.config)
        if (kept?.page == page) return button.config!!
        if (button.id == GLOBAL_SEARCH.id || kept == null) return SearchDomain.pageDefaultConfig(page).encode()
        return kept.copy(page = page).encode()
    }

    fun withConfigsFrozen(buttons: List<CustomMenuButton>, configOf: (windowId: String) -> String?): List<CustomMenuButton> =
        buttons.map { button ->
            if (button.config != null || button.global) button else configOf(button.windowId)?.let { button.copy(config = it) } ?: button
        }
}

/**
 * User rule 2026-10-08: **the lateral menu, all of it but the page button** — every item the user's
 * ([CustomMenuButton]): a window's button, or a control of the app ([MenuControl], drawn by [controlContent]). They
 * all have the SAME right-click menu: Update (a window's button whose window changed), Rename, Remove and Reset
 * ([onReset]) — Reset also works from the empty menu background, so a
 * menu emptied of everything can still be filled again.
 *
 * User rule 2026-11-01: **an item dropped on another makes a folder of the two** ([onGroup], [CustomMenuButton.folder]),
 * dropped on a folder it joins it. A folder has an arrow ([onToggleFolder]). A thin vertical line per level shows the
 * tree; a row is indented and lined for its [MAX_MENU_LEVELS] deepest levels alone, the ones above hidden to the left.
 *
 * [editingId]'s title is an edit field instead, opened with the whole title selected — so typing replaces it and
 * Enter keeps it. Enter or leaving the field commits ([onRename]; a blank title keeps the old one), Escape keeps
 * the title it had. A right-click offers Rename (the same field) and Remove — and **Update** (user rule 2026-10-07)
 * while the window the button opened is open and is no longer what the button holds ([canUpdate], asked when the menu
 * opens): the button then keeps that window's state as it stands ([onUpdate]).
 *
 * Since 2026-11-14 (*"I do shift+click to select several rows, but it doesn't work"*) the menu draws no list of its own:
 * **its items are rows of the Search window it is** ([MenuSearchRows]), which selects them (Ctrl, Shift), walks them by
 * the keyboard and drags them while "Arrange by dragging" is on ([customizing]: then an item activates nothing). This
 * gives the rows the bar keeps ([query]), how each is drawn, and what a drag does to them: [onMove] each before the row
 * the line stood above, in its folder; [onGroup] each onto the row under them.
 */
internal fun customMenuRows(
    buttons: List<CustomMenuButton>,
    onClick: (CustomMenuButton) -> Unit,
    editingId: String?,
    onStartRename: (id: String) -> Unit,
    onRename: (id: String, title: String) -> Unit,
    onEditDone: () -> Unit,
    onRemove: (id: String) -> Unit,
    canUpdate: (CustomMenuButton) -> Boolean = { false },
    onUpdate: (CustomMenuButton) -> Unit = {},
    /** Draws the control an item is, under the name the user gave it (null: the control's own). */
    controlContent: @Composable (control: MenuControl, title: String?) -> Unit = { _, _ -> },
    /** The drag: the items [ids], in the menu's order, dropped just before [beforeId] (null: at the end), in the folder [parent]. */
    onMove: (ids: List<String>, beforeId: String?, parent: String?) -> Unit = { _, _, _ -> },
    /** Draws an item that is a Search action on its elements ([CustomMenuButton.action]). */
    actionContent: @Composable (CustomMenuButton) -> Unit = {},
    /** User rule 2026-10-18: the item [id] made global (it stands in the menu of every page) or its page's own again. */
    onSetGlobal: (id: String, global: Boolean) -> Unit = { _, _ -> },
    /** User rule 2026-11-05: the button's "match the whole state" set ([CustomMenuButton.wholeState]). */
    onSetWholeState: (id: String, on: Boolean) -> Unit = { _, _ -> },
    /** The page's menu back to its default items ([CustomMenuButtons.withPageReset]). */
    onReset: () -> Unit = {},
    /**
     * The drag: the items [ids] dropped on the item [targetId] — the first makes the folder (or joins it), the others
     * join that folder.
     */
    onGroup: (ids: List<String>, targetId: String) -> Unit = { _, _ -> },
    /** The arrow of the folder [id] pressed. */
    onToggleFolder: (id: String) -> Unit = {},
    /** User rule 2026-11-13: what the menu's search bar holds — the items it finds are drawn ([CustomMenuButtons.answering]). */
    query: String = "",
): MenuItemRows {
    val visible = CustomMenuButtons.answering(CustomMenuButtons.visibleRows(buttons), query)
    val byId = buttons.associateBy { it.id }
    val depthOf = visible.associate { it.button.id to it.depth }
    return MenuItemRows(
        rows = visible.map { (button, depth) -> GivenRow(button.id, CustomMenuButtons.titleOf(button), depth, button.parent) },
        row = { id, arranging ->
            val button = byId[id]
            if (button != null) {
                MenuItemRow(
                    button, depthOf[id] ?: 0, arranging, editingId, onClick, onStartRename, onRename, onEditDone, onRemove, canUpdate,
                    onUpdate, controlContent, actionContent, onSetGlobal, onSetWholeState, onReset, onToggleFolder,
                )
            }
        },
        onActivate = { id -> byId[id]?.let(onClick) },
        onArrange = onMove,
        onGroup = onGroup,
    )
}

/** What the menu's items give the Search window that draws them ([customMenuRows], [MenuSearchRows]). */
class MenuItemRows(
    val rows: List<GivenRow>,
    val row: @Composable (key: String, arranging: Boolean) -> Unit,
    val onActivate: (key: String) -> Unit,
    val onArrange: (keys: List<String>, beforeKey: String?, parent: String?) -> Unit,
    val onGroup: (keys: List<String>, ontoKey: String) -> Unit,
) {
    companion object {
        val NONE = MenuItemRows(emptyList(), { _, _ -> }, {}, { _, _, _ -> }, { _, _ -> })
    }
}

/** One item of the menu in its row: its folder lines and indent, its arrow, and the item — or its title's field. */
@Composable
private fun MenuItemRow(
    button: CustomMenuButton,
    depth: Int,
    arranging: Boolean,
    editingId: String?,
    onClick: (CustomMenuButton) -> Unit,
    onStartRename: (id: String) -> Unit,
    onRename: (id: String, title: String) -> Unit,
    onEditDone: () -> Unit,
    onRemove: (id: String) -> Unit,
    canUpdate: (CustomMenuButton) -> Boolean,
    onUpdate: (CustomMenuButton) -> Unit,
    controlContent: @Composable (control: MenuControl, title: String?) -> Unit,
    actionContent: @Composable (CustomMenuButton) -> Unit,
    onSetGlobal: (id: String, global: Boolean) -> Unit,
    onSetWholeState: (id: String, on: Boolean) -> Unit,
    onReset: () -> Unit,
    onToggleFolder: (id: String) -> Unit,
) {
    val levels = minOf(depth, MAX_MENU_LEVELS)
    androidx.compose.foundation.layout.Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            // One line per level, from the gap above the row to its bottom: with the next row's, a line that runs as long
            // as the folder does, and stops at its last item — under the folder's arrow, by the app's one drawing of them.
            .nestingGuideLines(levels, NESTING_STEP, MENU_ARROW_CENTER, above = MENU_ROW_GAP)
            .padding(start = NESTING_STEP * levels),
    ) {
        // While the menu is arranged the list takes every press first: the arrow too.
        if (button.folder) SectionArrow(button.collapsed) { onToggleFolder(button.id) }
        if (button.id == editingId) {
            Box(Modifier.weight(1f)) { CustomMenuTitleField(button, onRename, onEditDone) }
            return@Row
        }
        val control = MenuControl.of(button.control)
        var menuOpen by remember(button.id) { mutableStateOf(false) }
        Box(
            // A control answers a right-click itself (a field's own menu, a switch): the item's menu is asked first. A
            // window's button keeps the app's one right-click gesture.
            Modifier
                .weight(1f)
                .then(
                    if (control != null || button.action != null || arranging) Modifier.secondaryPressFirst(button.id) { menuOpen = true }
                    else Modifier,
                ),
        ) {
            if (button.action != null) {
                actionContent(button)
            } else if (control != null) {
                controlContent(control, button.title.takeIf { it.isNotBlank() })
            } else {
                MenuButton(
                    label = button.title,
                    active = false,
                    onClick = { onClick(button) },
                    modifier = contextMenuModifier(enabled = true, key = button.id) { menuOpen = true },
                )
            }
            // User rule 2026-11-12: the menu is a Search window of its entries.
            ActionMenu("lateral menu button menu",
                open = menuOpen,
                onDismiss = { menuOpen = false },
                actions = menuItemActions(button, canUpdate, onUpdate, onStartRename, onSetGlobal, onSetWholeState, onRemove, onReset),
            )
        }
    }
}

/**
 * **The right-click entries of an item of the left-side menu** — ONE list, every row of the menu's (anomaly 2026-11-19:
 * *"when I right-click on the feature page selector button, it gives me the options I should have if I right-click on the
 * background of the left-side menu"*). [button] null is the page selector: the one item that is not the user's, never
 * renamed, removed or made a page's own — those entries greyed, never absent — standing on every page.
 */
internal fun menuItemActions(
    button: CustomMenuButton?,
    canUpdate: (CustomMenuButton) -> Boolean = { false },
    onUpdate: (CustomMenuButton) -> Unit = {},
    onStartRename: (id: String) -> Unit = {},
    onSetGlobal: (id: String, global: Boolean) -> Unit = { _, _ -> },
    onSetWholeState: (id: String, on: Boolean) -> Unit = { _, _ -> },
    onRemove: (id: String) -> Unit = {},
    onReset: () -> Unit,
): List<MenuAction> =
    buildList {
        if (button == null) {
            add(MenuAction("Rename", enabled = false) {})
            add(MenuAction("✓ all pages", enabled = false, id = "all pages") {})
            add(MenuAction("Remove", enabled = false) {})
            add(MenuAction("Reset") { onReset() })
            return@buildList
        }
        if (!button.folder && canUpdate(button)) add(MenuAction("Update") { onUpdate(button) })
        if (CustomMenuButtons.canRename(button)) add(MenuAction("Rename") { onStartRename(button.id) })
        // Checked while the item stands in the menu of every page. A folder is its items, each global or not.
        // User rule 2026-11-04: named "all pages" (it was "Global").
        if (!button.folder) add(MenuAction((if (button.global) "✓ " else "") + "all pages", id = "all pages") { onSetGlobal(button.id, !button.global) })
        // User rule 2026-11-05: a window's button only — checked, it brings back its window only as it keeps it whole.
        if (!button.folder && button.control == null && button.action == null && button.windowId.isNotBlank()) {
            val on = CustomMenuButtons.wholeStateOn(button)
            add(MenuAction((if (on) "✓ " else "") + "match the whole state", id = "match the whole state") { onSetWholeState(button.id, !on) })
        }
        add(MenuAction("Remove") { onRemove(button.id) })
        add(MenuAction("Reset") { onReset() })
    }

/** The gap between two rows of the menu, which a level's line crosses. */
internal val MENU_ROW_GAP = 10.dp


/** Where a folder's arrow ([SectionArrow], 20 dp) has its middle, from the folder row's indent: its items' line. */
private val MENU_ARROW_CENTER = 10.dp

/** How many levels a row is indented for: there is no limit to the depth, and past this the levels above are out of view. */
internal const val MAX_MENU_LEVELS: Int = 6

@Composable
private fun CustomMenuTitleField(
    button: CustomMenuButton,
    onRename: (id: String, title: String) -> Unit,
    onEditDone: () -> Unit,
) {
    // The whole title selected: the first key typed replaces it, Enter keeps it. A control not renamed yet starts
    // from its own name.
    val shown = button.title.ifBlank { MenuControl.of(button.control)?.title.orEmpty() }
    var value by remember(button.id) { mutableStateOf(TextFieldValue(shown, TextRange(0, shown.length))) }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var done by remember(button.id) { mutableStateOf(false) }
    fun finish(commit: Boolean) {
        if (done) return
        done = true
        if (commit) onRename(button.id, value.text)
        onEditDone()
    }
    LaunchedEffect(button.id) { runCatching { focus.requestFocus() } }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, CalColors.accent, RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable { runCatching { focus.requestFocus() } }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = { value = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(CalColors.accent),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .onFocusChanged {
                    // Leaving the field commits, as Enter does — but only once it has held the focus.
                    if (focused && !it.isFocused) finish(commit = true)
                    focused = it.isFocused
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Enter, Key.NumPadEnter -> { finish(commit = true); true }
                        Key.Escape -> { finish(commit = false); true }
                        else -> false
                    }
                },
        )
    }
}
