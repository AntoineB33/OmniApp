# Does the app satisfy the user's documents? — the ledger

Written by AI agents: no requirement, and it adds none. It says, for the texts the user wrote (`docs/general/`, `docs/scheduler/` but
`default_scheduler_rules.md` and the formal syntax of `scheduler_requirements.md`, and the first paragraph of `AGENTS.md`), what shows that
the app satisfies them and what does not. Rows go by what the text says, not by line numbers: those moved at every edit. Rewritten
2026-12-25 on the texts as they stood that day; `git diff` them before trusting a row.

A verdict rests on the user's text and on a test named here. **Read** means that only the code was read.

## `default_scheduler_rules_english.md`

| What it says | What shows it |
| --- | --- |
| The three screen breaks: the smallest `s`, the roll back check, the tie-breakers, `s` excluded | `spec/EyesRulesOracle` runs the text to the letter with none of the app's code; `EyeBreaksTest`, `BreakMachineFuzzTest`, `RandomAccountsTest` hold the app to it, `:shared:specCheck` on a copy of the release DB |
| The formal version of the same rules | `FormalDefaultRulesTest`, against the same judge |
| "1h before bed", "sleep" kept | `BeforeBedPeriodTest`, `TreeRulesInUserRulesTest`, the same judge |
| The five modes, their defaults, the two device elements | `ModesInTheEngineTest`, `PlanInEachModeTest`, `EyesRulesOracleTest` |
| Tree constraints; "inactivity" where there is no task; least "inactivity" first | `RulesLeaveNoHoleTest`, `TasksThatNeedNoScreenTest`, `RandomAccountsTest` |

Readings the text leaves open are listed at the head of `spec/EyesRulesOracle.kt`, so that the user can overrule them.

## `scheduler_requirements.md`

| What it says | What shows it |
| --- | --- |
| The rules hold all at once; "or"; mode rules; intervals and their open bounds | `ruleline/FormalRulesTest`, `UserRulesTest`, `TreeRulesInUserRulesTest`, `RulesHoldOnThePlanTest` |
| Edits kept in order, the newest wins, an older one applies again when the contradiction is gone | `NewestEditTest`, `RepeatingBlocksTest`, `RepeatingBlocksFuzzTest`, `TimelineLevelsFuzzTest`, `EditsThroughTheRulesTest` |
| Who may modify the line | `LineWritersTest` |
| The generated script: changed by the generator or the user alone, readable, editable; it runs the schedulers | `GeneratedScriptTest`, `EditedScriptTest`, `EditedScriptInTheEngineTest` |
| Edits on several devices; delays rewrite the past | `CalendarEditsOnTwoDevicesTest`, `TwoDevicesEditTest` |
| An impossible or too slow set of rules, or edit, is refused | `TreeRulesInUserRulesTest`, `UserRulesTest` |
| The instantaneous scheduler's time, the big one's pace | `HardRulesPaceTest`, `:shared:longTest`; harsh rules of the user's own can take several seconds: **not always met** |
| The app asleep, then awake | `UserActionInTheEngineTest`, `PresenceTickTest` |

## `calendar_requirements.md`

| What it says | What shows it |
| --- | --- |
| Blue and orange outlines, a removal as "x → no B", unpin, drag and back | `RemovalPeriodTest`, `EditOrderTest`, `NewestEditTest` |
| Sharing the width, opacity | `NewestEditTest`, `CalendarOverTaskColorsTest` |
| § Colors: the most readable colour over a task's | `CalendarOverTaskColorsTest` |
| Space locks the view on the now line; what a drag shows and does | `CalendarSpaceLocksToNowTest`, `AmbiguousDragTest`, the calendar's other scene tests |

## `docs/general/`

| What it says | What shows it |
| --- | --- |
| `window_row.md`: windows, sections, callers, pop-ups, selection, the info bubble | `GeneralMdOnTheAppTest`, `PopupsAreSearchWindowsTest`, `WindowsAreRowsTest`, `RowSelectionTest`, `RealWindowPopupsTest` (a desktop nobody sees; `popupScreenCheck`, on the real one, **not run since 2026-12**) |
| `default behaviors.md`: siblings, a parent with one of its children, a task with one of its parents | `TreeRulesInUserRulesTest`, `RulesLeaveNoHoleTest` |
| `md files.md` | `MdFolderWriteTest`; the terminal on Windows alone, a web page keeps no folder, iOS written and never built |

## Not satisfied, or not shown

- **"computer" and "phone" in the user's own rules**: refused with the reason; the modes read them, these rules do not.
- **A lock while the app is closed**: Windows' record tells sleep and not Win+L; iOS and a web page tell no lock at all.
- **"Mode rules win over user edits"** (2026-12-26): done for the breaks the user placed, for mode "inactivity" and for the mode
  rules of the user's own rules (`ModesInTheEngineTest`, `BreakMachineTest`, `LineModeSwitchTest`). Not done: a block they placed of a task that
  needs a screen stays on the calendar while "resting when locked" leaves no "exhausting the eyes" (its work there is not recorded).
- **The generated script during a lock** says what comes at the return, tasks and breaks alike: it is not made again as the lock goes on, so
  a break that begins in a lock can differ from the one it puts there. The line has the right one (`BreakMachine`).
- **`consequences.md`** is judged by the user's rule: it must only state what the others imply. As of 2026-12-26 one is not
  quite: *"… the scheduler doesn't add more screen breaks than necessary to reduce "inactivity""*. An early 5min break in a short block off the
  screen can spare one that would leave nobody. The app follows the line as written.
- **A few accounts in a thousand** of `RandomAccountsTest`'s kind (tasks off the screen that refuse breaks, or a rule that asks for a task
  because of a break) get a plan whose breaks do not settle: 2 of 1,862 new ones, 2026-12-26.
