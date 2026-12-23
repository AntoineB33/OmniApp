package org.example.project.general

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * **`docs/general/window_row.md` § *caller*: no code path places a pop-up but the one funnel** (user 2026-12-18: *"Make sure no code
 * path can bypass these rules"*). Every pop-up a caller opens stands where `placeByGeneralMd` says — through `popupFit`
 * (a caller that is a rectangle) or `pointFit` (a point) — and the fuzz (`PopupPlacementFuzzTest`) proves that answer the
 * best by the doc's order. This gate keeps the funnel the only door, read off the sources:
 *
 * - every placement of a pop-up (`PopupPositionProvider`, `Popup(`, a dialog's `location =`) stands in a file named here,
 *   with what places it — a new one fails until it is routed through the funnel and named;
 * - the solver's inner pieces (`placeByGeneralMd`, `PlacementProblem`) are called only by `popupFit` / `pointFit`;
 * - no call site chooses sides any more (`LocalMenuSides`, `MenuSide`, `menuFit`, `menuSpot` are gone).
 * - every placing in the app names the least it shrinks a pop-up to, in its own units (`popupLeast`: 240 x 160 dp on every
 *   device — the default, in raw units, made a phone's pop-ups a third of the desktop's).
 */
class PopupPlacementFunnelTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
    private val sources =
        listOf("shared/src/commonMain", "shared/src/jvmMain", "shared/src/androidMain", "shared/src/iosMain", "shared/src/jsMain", "shared/src/wasmJsMain", "desktopApp/src", "androidApp/src", "webApp/src")
            .map { File(root, it) }.filter { it.isDirectory }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }

    private fun code(line: String) = line.trimStart().let { !it.startsWith("//") && !it.startsWith("*") && !it.startsWith("/*") }

    private fun hits(pattern: Regex, allowed: Set<String>): List<String> = sources.filter { it.name !in allowed }.flatMap { file ->
        file.readLines().mapIndexedNotNull { i, line -> "${file.relativeTo(root)}:${i + 1}: ${line.trim()}".takeIf { code(line) && pattern.containsMatchIn(line) } }
    }

    /** Where a pop-up is placed, and by what — each by the funnel, or not a caller's pop-up (said why). */
    private val placements = mapOf(
        // InWindowMenu: popupFit / pointFit in its PopupPositionProvider.
        "AppDropdownMenu.kt" to "popupFit / pointFit",
        // The desktop's menu window: menuPlacement → popupFit / pointFit; `location =` sets what it answered.
        "AppDropdownMenu.jvm.kt" to "popupFit / pointFit",
        // A field's window drawn in the app: popupFit.
        "CellEditPopup.kt" to "popupFit",
        // "Constrain to reminder": a window with its tab in the system tray (a frame), lifted out of its nesting — no pop-up.
        "CalendarUi.kt" to "a framed window, centred",
        // The global task picker: opened by a system-wide chord, at the pointer's position, outside the app: PickerPlace → pointFit.
        "TaskPickerOverlay.jvm.kt" to "pointFit",
    )

    @Test
    fun every_pop_up_is_placed_by_the_funnel_or_named_here() {
        val found = hits(Regex("""\bPopupPositionProvider\b|\bPopup\(|\.location = |\bsetLocation\("""), placements.keys + "MenuPlacement.kt")
        assertEquals(emptyList(), found, "pop-ups placed outside the funnel")
    }

    /**
     * A pop-up shows the app's one selection while it is open (anomaly 2026-11-16) and gives it back as it goes
     * ([org.example.project.ui.givesSelectionBack]): a host that did not would leave the rows it was opened from drawn unselected.
     */
    @Test
    fun every_pop_up_of_the_app_gives_the_selection_back() {
        val hosts = mapOf("AppDropdownMenu.kt" to 1, "AppDropdownMenu.jvm.kt" to 1, "CellEditPopup.kt" to 2)
        val found = sources.filter { it.name in hosts }.associate { file -> file.name to file.readLines().count { code(it) && "givesSelectionBack()" in it } }
        assertEquals(hosts, found, "a pop-up's host that keeps the selection it took")
        assertEquals(placements.keys - setOf("CalendarUi.kt", "TaskPickerOverlay.jvm.kt"), hosts.keys, "every host of a pop-up of the app")
    }

    @Test
    fun the_solver_is_reached_only_through_popup_fit_and_point_fit() {
        assertEquals(emptyList(), hits(Regex("""\bplaceByGeneralMd\(|\bPlacementProblem\("""), setOf("MenuPlacement.kt")), "the solver called around its two doors")
    }

    @Test
    fun no_call_site_chooses_where_its_pop_up_opens() {
        assertEquals(emptyList(), hits(Regex("""\bLocalMenuSides\b|\bMenuSide\b|\bmenuFit\(|\bmenuSpot\(|\barrowTreeSides\("""), emptySet()), "a call site choosing sides")
    }

    @Test
    fun every_placing_names_its_least_in_its_own_units() {
        val calls = hits(Regex("""(?<![\w.])(popupFit|pointFit|fieldPopupBounds)\("""), setOf("MenuPlacement.kt"))
        assertEquals(emptyList(), calls.filterNot { "least = popupLeast(" in it || "fun " in it || "least = least)" in it }, "placings shrinking to a least not scaled to the device")
        kotlin.test.assertTrue(calls.size >= 5, "the gate looked at the placings: $calls")
        assertEquals(androidx.compose.ui.unit.IntSize(720, 480), org.example.project.ui.popupLeast(3f), "240 x 160 dp at 3 px a dp")
        assertEquals(org.example.project.ui.POPUP_LEAST, org.example.project.ui.popupLeast(1f))
    }
}
