# Does the app satisfy the user's documents? — the ledger

Written by AI agents: no requirement, and it adds none. It says, for the texts the user wrote (`docs/general/`, `docs/scheduler/` but
`default constraints and optimization goals.md` and the formal syntax of `scheduler requirements.md`, and the first paragraph of `AGENTS.md`), what shows that
the app satisfies them and what does not. Rows go by what the text says, not by line numbers: those moved at every edit. Rewritten
2026-12-27 on the texts as they stood that day; `git diff` them before trusting a row.

A verdict rests on the user's text and on a test named here. **Read** means that only the code was read.

## `default constraints and optimization goals.md`

| What it says | What shows it |
| --- | --- |
| The two *"Screen breaks"* goals: the hours without a stretch, the least distance over | `spec/EyesRulesOracle` judges with none of the app's code; `EyeBreaksTest`, `BreakMachineFuzzTest`, `RandomAccountsTest` hold the app to it, `:shared:specCheck` on a copy of the release DB |
| "sleep", "relaxing without screen", no task in either | `BeforeBedPeriodTest`, `SchedulerSleepTest`, `TreeRulesInUserRulesTest`, the same judge |
| *""screen on" (but can be edited later by the user)"* | `ScreenOnEditsTest`, `ModesInTheEngineTest` |
| The five modes, their defaults | `LineModeSwitchTest`, `ModesInTheEngineTest`, `PlanInEachModeTest`, `EyesRulesOracleTest` |
| Least time with no task, then the presence ratios and minimum times | `RulesLeaveNoHoleTest`, `TasksThatNeedNoScreenTest`, `RandomAccountsTest`, `docs/scheduler_score.md` |

Readings the text leaves open are listed at the head of `spec/EyesRulesOracle.kt`, so that the user can overrule them.

## `scheduler requirements.md`

| What it says | What shows it |
| --- | --- |
| The rules hold all at once; "or"; mode rules; intervals and their open bounds | `ruleline/FormalRulesTest`, `UserRulesTest`, `TreeRulesInUserRulesTest`, `RulesHoldOnThePlanTest` |
| Edits kept in order, the newest wins, an older one applies again when the contradiction is gone | `NewestEditTest`, `RepeatingBlocksTest`, `RepeatingBlocksFuzzTest`, `TimelineLevelsFuzzTest`, `EditsThroughTheRulesTest` |
| An element at a single point | `PointElementTest` |
| Who may modify the line | `LineWritersTest` |
| The generated script: changed by the generator or the user alone, readable, editable; it runs the schedulers | `GeneratedScriptTest`, `EditedScriptTest`, `EditedScriptInTheEngineTest` |
| Edits on several devices; delays rewrite the past | `CalendarEditsOnTwoDevicesTest`, `TwoDevicesEditTest` |
| An impossible or too slow set of rules, or edit, is refused, with a message saying which rule goes wrong | `TreeRulesInUserRulesTest`, `UserRulesTest` |
| Algebraic constraints; "where it is possible" before the goals | `ruleline/FormalRulesTest`, `UserRulesTest` |
| The instantaneous scheduler's time, the big one's pace | `HardRulesPaceTest`, `:shared:longTest`; harsh rules of the user's own can take several seconds: **not always met** |
| The app asleep, then awake | `UserActionInTheEngineTest`, `PresenceTickTest` |

## `calendar requirements.md`

| What it says | What shows it |
| --- | --- |
| Blue and orange outlines, a removal as "x → no B", unpin, drag and back | `RemovalPeriodTest`, `EditOrderTest`, `NewestEditTest` |
| Sharing the width, opacity | `NewestEditTest`, `CalendarOverTaskColorsTest` |
| § Colors: the most readable colour over a task's | `CalendarOverTaskColorsTest` |
| The now-line eats a block its mode refuses; dragging what is left of it | `ModesOverBlocksTest`, `ModesInTheEngineTest` |
| Space locks the view on the now line; what a drag shows and does | `CalendarSpaceLocksToNowTest`, `AmbiguousDragTest`, the calendar's other scene tests |

## `docs/general/`

| What it says | What shows it |
| --- | --- |
| `window_row.md`: windows, sections, callers, pop-ups, selection, the info bubble | `GeneralMdOnTheAppTest`, `PopupsAreSearchWindowsTest`, `WindowsAreRowsTest`, `RowSelectionTest`, `RealWindowPopupsTest` (a desktop nobody sees; `popupScreenCheck`, on the real one, **not run since 2026-12**) |
| `defaults.md`: siblings, a parent with one of its children, a task with one of its parents | `TreeRulesInUserRulesTest`, `RulesLeaveNoHoleTest` |
| `window_row.md` § *Tree navigation*: the category DAG, its order, where a row expands | `CategoryDagTest`, `CategoryTreeTest`; the pop-up itself is **read**, not shown on a screen |
| `DAG.md`: any element as a category, category sub-lists, the tree of its example | `CategorySubListTest`; the two fields of the actions section are **read**, not shown on a screen |
| `md files.md` | `MdElementTest`, `MdLinkTest`, `MdFolderWriteTest`; the terminal on Windows alone, a web page keeps no folder, iOS written and never built |

## Not satisfied, or not shown

- **The schedule `DAG.md`'s example asks for** (2026-12-28): D during A, B or C, F during A and D. The plan's pieces are sequential
  and never overlap (`scheduler.md`), so no two tasks are planned at once; and a task's categories and sub-lists give no default
  constraint nor priority: those come from the task tree, whose list shares add up to 1 (A, B, C and D ask for 1.5).
- **A task's block hidden by a task it is a category of** (`calendar requirements.md` § *Width sharing*, as edited 2026-12-28): a task
  with sub-tasks is still the one that has none.
- **The category "task"** is every task's in the rules (`PointElementTest`), but is not shown among a task's categories nor can be taken off it.
- **What a rule puts at a single position away from its reason** (`"A" → "B" at l + 1h`) is dropped where it has no length.
- **"computer", "phone" and "screen on" in the user's own rules**: refused with the reason; the modes read them, these rules do not.
- **A lock while the app is closed**: Windows' record tells sleep and not Win+L; iOS and a web page tell no lock at all.
- **The category "light eye-strain"** is not made for the user: a task is of it once they create one of that very name.
- **"minimum window discrepancy criterion"** (*"All those optimization goals are using"* it, 2026-12-27) is defined in none of the user's
  documents. The presence ratios are judged over every window, by the sum of the squared errors (`docs/scheduler_score.md`), where the
  user's `schedule.py` reports the largest one. The break goals and the time with no task are judged as their own sentences say.
- **"computer" and "phone" elements** are drawn as the layers they always were; "screen on" is a device being unlocked,
  drawn only where the user said it.
- **The generated script during a lock** says what comes at the return, tasks and breaks alike: it is not made again as the lock goes on, so
  a break that begins in a lock can differ from the one it puts there. The line has the right one (`BreakMachine`).
- **A few accounts in a thousand** of `RandomAccountsTest`'s kind (tasks off the screen that refuse breaks, or a rule that asks for a task
  because of a break) get a plan whose breaks do not settle: 2 of 1,862 new ones, 2026-12-26.
