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
| *""15 squeeze-blinks" … n=3 times"*, its sounds | `BlinkSetTest`, against every choice there is; `VoiceCueAssetTest`. Read so: `$p$` is `$e$`; "as distant as possible" is the least sum of squared distances |
| "sleep", "relaxing without screen", no task in either | `BeforeBedPeriodTest`, `SchedulerSleepTest`, `TreeRulesInUserRulesTest`, the same judge |
| *""screen on" (but can be edited later by the user)"* | `ScreenOnEditsTest`, `ModesInTheEngineTest` |
| The five modes, their defaults | `LineModeSwitchTest`, `ModesInTheEngineTest`, `PlanInEachModeTest`, `EyesRulesOracleTest` |
| Least time with no task, then the presence ratios and minimum times | `RulesLeaveNoHoleTest`, `TasksThatNeedNoScreenTest`, `RandomAccountsTest`, `docs/scheduler_score.md`; where the breaks move, `NoStrayPieceTest` |

Readings the text leaves open are listed at the head of `spec/EyesRulesOracle.kt`, so that the user can overrule them.

## `scheduler requirements.md`

| What it says | What shows it |
| --- | --- |
| The rules hold all at once; "or"; mode rules; intervals and their open bounds | `ruleline/FormalRulesTest`, `UserRulesTest`, `TreeRulesInUserRulesTest`, `RulesHoldOnThePlanTest` |
| Edits kept in order, the newest wins, an older one applies again when the contradiction is gone | `NewestEditTest`, `RepeatingBlocksTest`, `RepeatingBlocksFuzzTest`, `TimelineLevelsFuzzTest`, `EditsThroughTheRulesTest` |
| An element at a single point | `PointElementTest` |
| Who may modify the line | `LineWritersTest` |
| The generated script: changed by the generator or the user alone, readable, editable; it runs the schedulers | `GeneratedScriptTest`, `EditedScriptTest`, `EditedScriptInTheEngineTest` |
| Edits on several devices; delays rewrite the past; the conflict-resolution model | `CalendarEditsOnTwoDevicesTest`, `TwoDevicesEditTest`, `PastConvergesTest`; the model is in `invariants/sync-and-accounts.md` § *The conflict-resolution model*, with its known limit |
| *"add A at 1"*, then *"remove A at 1"*: the line only has a no A period | `EditsThroughTheRulesTest` |
| An impossible or too slow set of rules, or edit, is refused, with a message saying which rule goes wrong | `TreeRulesInUserRulesTest`, `UserRulesTest` |
| Algebraic constraints; "where it is possible" before the goals | `ruleline/FormalRulesTest`, `UserRulesTest` |
| The instantaneous scheduler's time, the big one's pace | `HardRulesPaceTest`, `:shared:longTest`; harsh rules of the user's own can take several seconds: **not always met** |
| § *Anticipating changes*, its example: the best schedule wherever the 1 h block of A is, without calling the schedulers while it is dragged | `EqualTasksTest`, `HeldBlockBestScheduleTest`, `HeldScriptTest`: the schedule of the example is calculated, "no A" left where the block was included; ten minutes of drag call no scheduler. With anything more than two equal tasks (a third one, breaks, sleep, a rule), a script made of the schedulers' plans: where the hand has been, two minutes of drag call no scheduler (`HeldScriptLastsTest`), but where the best schedule changes task at the chip, or where the script is not whole yet at a low `q`. Where a plan takes over 0.2 s (the user's account) no script is made and each move is planned: *"This is only an option when q is high …"* |
| The app asleep, then awake | `UserActionInTheEngineTest`, `PresenceTickTest` |

## `calendar requirements.md`

| What it says | What shows it |
| --- | --- |
| Blue and orange outlines, a removal as "x → no B", unpin, drag and back | `RemovalPeriodTest`, `EditOrderTest`, `NewestEditTest` |
| Sharing the width: a tie, below whose title, four halves | `WidthSharingTest`; opacity: `NewestEditTest`, `CalendarOverTaskColorsTest` |
| § Colors: the most readable colour over a task's | `CalendarOverTaskColorsTest` |
| The now-line eats a block its mode refuses; dragging what is left of it | `ModesOverBlocksTest`, `ModesInTheEngineTest` |
| Space locks the view on the now line; what a drag shows and does | `CalendarSpaceLocksToNowTest`, `AmbiguousDragTest`, the calendar's other scene tests |

## `docs/general/`

| What it says | What shows it |
| --- | --- |
| `window_row.md`: windows, sections, callers, pop-ups, selection, the info bubble | `GeneralMdOnTheAppTest`, `PopupsAreSearchWindowsTest`, `WindowsAreRowsTest`, `RowSelectionTest`, `RealWindowPopupsTest` (a desktop nobody sees; `popupScreenCheck`, on the real one, **not run since 2026-12**) |
| `DAG.md` § *Default values*: 0 with no parent, what the children share, a priority relative to an ascendant over every path | `DefaultBehaviorsTest`, `RelativePriorityTest`, `TaskDagTest`; of a task put under itself, `TaskTreeCyclesTest` |
| `window_row.md` § *Caller* and `directed graph.md`: the category DAG, its order, where a row expands; every arrow opening on that graph, in the task tree, a window's rows and the pop-ups | `CategoryDagTest`, `CategoryTreeTest`, `ElementsCustomizedTest`, `ElementGraphTest`; the pop-up itself is **read**, not shown on a screen |
| `window_row.md` § *Caller*: the window a row opens, set in the row's actions | `ElementsCustomizedTest`, `ActionContextsTest`: the arrow, the percentage, the blank row under the children and the button of a row; the windows opened by fields and buttons elsewhere in the app are **not** set this way |
| `window_row.md` § *Elements*: the associations of an element and those that have it in theirs, lists of elements with any title, the elements of a category, a priority and timers on any element, its action rows laid out from themselves | `AssociationsTest`, `ElementListsTest`, `ElementsCustomizedTest`, `RowSelectionTest` (the menu), `ActionContextsTest` |
| `directed graph.md` § *Definition*: an element's formula, "and", "or" and "no" on what is above, below, right above, right below and beside it, and where it puts the element | `GraphFormulasTest`, `FormulaFieldTest`, `TaskLanesTest` |
| `directed graph.md` § *Definition*: a child quickly added to any element has the formula "direct parent" it, and joins its siblings' sub-list unless told not to | `GraphFormulasTest` |
| `directed graph.md`: the "direct parents" of an element that is no task, in the tree and in the md files | `DirectParentsTest` |
| `directed graph.md`: any element as a category, under all its categories and what those are in, category sub-lists, the tree and the schedule of its example | `CategoryDagTest`, `CategorySubListTest`, `TaskLanesTest`, `CategoryPriorityRowsTest`; the three fields of the actions section are **read**, not shown on a screen |
| `md files.md`: its six lists, siblings, children and parents being those of the category DAG | `MdElementTest`, `MdLinkTest`, `MdFolderWriteTest`; the terminal on Windows alone, a web page keeps no folder, iOS written and never built |

## Not satisfied, or not shown

- **Any change of the default rules and goals** (`default constraints and optimization goals.md`, its opening, 2026-12-31): sleep, the modes,
  the task order (`goals:`), rules of the user's own and the *"Eye breaks"* goals (their figures, more of them, fewer; the squeeze-blinks' times and
  distance: `EyeGoalsTest`, `EyeBreaksTest` over random goals) can change. A goal of that form about any task or category is a line of the rules
  (`docs/user-rules.md` § *How often a task comes back*, `WindowGoalsInTheSearchTest`). What cannot: the 15 blinks and their 90 s, an "or" in such a line
  about a task, and one in a `goals:` line. Several goals of ONE kind that crowd each other: 7 random lines of 1,000 lack a
  break one of them could have had, and a break may be placed that a later one makes needless.
- **`directed graph.md`, rewritten 2026-12-31**, for elements that are no task (**read**, 2027-01-01): "allows no other descendants" cannot be unchecked
  for them (*"Default values"*: any element); of two graphs with as few nodes, the category more elements have is the higher, not the graph of the highest
  priorities, then the lowest levels; the tree is worked out anew at each change, so the current one is not kept on a tie nor while a change would show
  in an open window. A task given a parent that is no task ("Parents") is not placed under it. A "direct children" list and a "sub" list of their own are not looked for here.
- **Tasks planned at the same time** (`DAG.md`, 2026-12-28), what is not done: one that needs the eyes is not laid over one that does not;
  tasks in no sub-list that share a category never overlap; no "do this now" cue tells of a change of what is laid over the plan; a
  hand edit of the generated script places the plan's own tasks alone.
- **The priority of an element that is no task** (`ElementPriorities`) is shown, sorted by and shared among a category's elements; the scheduler
  plans tasks alone and does not read it, nor does the minimum-node DAG of the tasks.
- **The category "task"** is every task's in the rules (`PointElementTest`), but is not shown among a task's categories nor can be taken off it.
- **What a rule puts at a single position away from its reason** (`"A" → "B" at l + 1h`) is dropped where it has no length.
- **Elements each a category of the other**: no DAG can have each above the other, as `DAG.md` asks. The app keeps the first above.
- **"15 squeeze-blinks"** is not in the generated script, and the user's own rules cannot name it.
- **"computer", "phone" and "screen on" in the user's own rules**: refused with the reason; the modes read them, these rules do not.
- **A lock while the app is closed**: Windows' record tells sleep and not Win+L; iOS and a web page tell no lock at all.
- **The category "light eye-strain"** is not made for the user: a task is of it once they create one of that very name.
- **"minimum window discrepancy criterion"** (*"All those optimization goals are using"* it, 2026-12-27) is defined in none of the user's
  documents. The presence ratios are judged over every window, by the sum of the squared errors (`docs/scheduler_score.md`), where the
  user's `schedule.py` reports the largest one. The break goals and the time with no task are judged as their own sentences say.
- **"screen on", "computer" and "phone"** are drawn where a device recorded its screen on (`ScreenElements`), one element per kind of device
  and not per device; nothing where the platform tells nothing of it.
- **The generated script during a lock** says what comes at the return, tasks and breaks alike: it is not made again as the lock goes on, so
  a break that begins in a lock can differ from the one it puts there. The line has the right one (`BreakMachine`).
- **A few accounts in a hundred whose own rules ask for a task because of a break** have a line that is wrong somewhere, planned at once
  (`RandomAccountsTest`'s kind, 2026-12-30): 12 of 493. In 7 nobody is there where a task may be — in those read, the rule asks in the break for a
  task whose settings refuse breaks; in 5 the rule leaves an evening no place for a break. Of 500 where a rule or a setting refuses a task, 2. None of
  323 others. All of them settle.
- **Runs shorter than their minimum**, on 240 accounts of that kind without rules: one a plan of two days, beside a night or where nobody may be, and
  0.1 elsewhere. The big scheduler weighs them against the presence ratios (`docs/scheduler_score.md`).
