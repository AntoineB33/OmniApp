# Does the app satisfy `docs/scheduler/`? — the ledger

**What this file is.** Written by AI agents (`docs/AGENTS.md`): it is not a requirement and adds none. It maps every
non-empty line of `docs/scheduler/` to whether the app satisfies it and what shows it. A verdict rests on the line's own
text, read with the other lines of `docs/scheduler/`, and on a test or a code path named here. Nothing else — a sentence
from a chat, a reading an agent wrote, another doc of `docs/` — is a condition. (Rewritten 2026-12-10: the previous
version had turned a chat sentence into a condition on R75/R76 and kept ❌ on rows fixed since.)

**Out of date since 2026-12-12:** the user rewrote the default rules on "exhausting the eyes" and "user action". The rows
that name a mode, a lock, "no screen", "I'm away", `DefaultRulesOracle` or a test that is gone describe the former rules.
Since 2026-12-22 the app holds the generated script in force and runs the schedulers when it asks (ADR 0018 § *the script
in force*); the rows on it (R73–R83) are judged again, the others that name what is gone are not. Until they are, read
`EyesRulesOracle` for the rules and ADR 0018 for what is left.

**Numbering:** a row is a line number. **R** `scheduler_requirements.md`, **D** `default_scheduler_rules.md`, **C**
`consequences.md`, **K** `calendar_requirements.md`, as the files stand at `5cd538a9` (2026-12-08). After the user edits
one of them, check the numbers again (`git diff` of the file).

**Status:** ✅ test — a named test holds it · ✅ read — the code was read, no test holds it · ✅ drawn — what the calendar
draws obeys it (`DefaultRulesOracle`, an independent checker: `DefaultRulesFuzzTest`, `DefaultRulesOnDefaultAccountTest`,
`StartStateTest`, `:shared:specCheck` on a copy of the release DB) · ❌ not satisfied · ⏳ not judged.

**Not covered here:** `docs/general/window_row.md`, which `docs/AGENTS.md` also requires to be fully satisfied.

## Lines of `docs/scheduler/` an agent wrote

`git blame`, 2026-12-10: these lines were last written by commits co-authored by Claude (2026-11-29 → 2026-12-05), not
by the user. They stand as part of `docs/scheduler/` (the user, 2026-12-10, will not review them), and the verdicts that
rest on them are marked †: R35–R49 (the formal syntax), R91, R123, R124, D3, C4, C9, C14, C15, C20, and line 31 of
`default_scheduler_rules_english_draft.md`.

## `scheduler_requirements.md`

| Row | Status | Evidence |
| --- | --- | --- |
| R1 the infinite line | ✅ read | positions are milliseconds, `BreakMachine.START_OF_LINE` for −∞; C30 allows a discrete line |
| R3 the chip after a program sleep | ✅ test | `ChipAfterSleepTest`: one leap over up to 36 h leaves the breaks and the chip a second-by-second walk leaves, each mode |
| R4, R6–R10 elements, one type once per position | ✅ read | the formal engine holds a set of positions per type (`ruleline/Timed.kt`); two blocks of one kind over a stretch are one element there (`TimelineLevels`, `NoScreenPeriodUnifyTest`) |
| R12 modes | ✅ read | one mode at the chip (`SchedulerDomain.tpMode`), changed only by device lock/unlock and "I'm away" |
| R14, R16–R23 percentage rules | ✅ test | the formal engine reads and holds them (`FormalRulesTest.percentage_rules_are_read_and_held`); the app's line holds 100 % or nothing, so a user's rule placing another percentage is refused (`UserRulesTest`; R71) |
| R25–R33 element rules, examples | ✅ test | the user writes rules in the calendar's Rules field; the formal engine evaluates them and the plan obeys them (`UserRulesTest`, `FormalRulesTest`, `EditOrderTest`) |
| R35–R42, R45–R49 the formal syntax † | ✅ test | parsed and evaluated by `ruleline/Timed.kt` (`FormalRulesTest`, `UserRulesTest`); the default rules parse (`FormalRulesTest.the_default_rules_are_accepted`) |
| R43 the rules hold all at once † | ✅ test within the rules · ✅ probed with the plan, not proven | Within one reading: the engine sweeps, reads the whole line again and vetoes what is there only because of its own right side until it settles (`FormalRulesTest`). With the plan: `RulesHoldOnThePlanTest`, 40 random sets of refusals between two tasks, 0 of 1,259 readings broken (2026-12-10: 216 of 550 broken before; each pass now keeps the refusals read on the plans before it, 16 passes at most). Not shown to settle in general: a plan that does not settle returns its last plan that meets its own reading, else logs it |
| R44 `reserved:` † | ✅ test | `UserRulesTest.a_reserved_task_is_placed_only_where_a_rule_requires_it`, `…a_reserved_task_is_no_reason_for_itself` (2026-12-10: a reserved task was laid anywhere it could run; now refused outside what the rules require). A reserved period kind: the plan lays a period only where a rule or the user does |
| R51 determinism | ✅ test | `DrawnFutureIsStableTest` (default rules; 150 random pasts) |
| R53–R61 the "or" tie-breaker | ✅ test | `FormalRulesTest.the_or_tie_breaker_example`, `the_leftmost_operand_where_it_can_be_chosen`, `an_edit_of_the_user_wins_where_the_or_places_both_operands` |
| R64 infinities | ✅ test | `FormalRulesTest.an_interval_to_plus_infinity_placed_at_minus_infinity_is_the_whole_line` |
| R66, R68, R69 mode rules | ✅ test | `FormalRulesTest.a_mode_rule_acts_at_the_chip_only` (R69's example) |
| R71 an impossible set is refused | ✅ test | `FormalRulesTest.an_impossible_set_is_refused`, `UserRulesTest` |
| R73 who writes the line | ✅ test | `LineWritersTest`: every intent the engine dispatches, classified as one of the five writers; what the script writes is the script in force, held in the state (`GeneratedScriptTest`: executed, it puts the plan there is), a calendar window far ahead included (`EditedScriptTest.what_a_calendar_window_shows_past_the_plan_is_in_the_script_too`) |
| R75 the rules generator | ✅ test | it takes the line, the script in force and the chip, and publishes a script (`GeneratedScriptTest`); its scripts obey the default rules (✅ drawn) and the user's (`UserRulesTest`), found by the score's search |
| R76–R77 never change the left of the chip | ✅ test | `ScriptKeepsTheLeftOfTheChipTest`: a run and its extension from the chip leave every task's past (blocks and records) as it was |
| R78 never remove the user's elements | ✅ test | `EditOrderTest` (a pinned block survives a run); K3–K5 below |
| R79 the start; changed only by the generator or the user; one run at a time | ✅ test | `GeneratedScript.INITIAL` is one instruction, "run the generator once, as soon as possible" (`RestartKeepsPlanTest`); nothing replaces the script in force before it asks (`NextRunRuleTest`), a pull that changes no rule included (`PulledChangeTest`); the user edits it (`EditedScriptTest`, `EditedScriptInTheEngineTest`, `GeneratedScriptFieldTest`); every launch cancels the run in flight (`OneRunAtATimeTest`, `PlanAbandonedTest`, `AdoptionAbandonsTheRunInFlightTest`) |
| R81 resume after a program sleep | ✅ test | `RunResumesAfterSleepTest`; a run the program was closed in goes on from the script it had published (`RestartKeepsPlanTest`) |
| R83 q | ✅ test | `PlanResourcesTest` (a step searches q of the pace; re-plan after a flip sooner with a higher q), `NextRunRuleTest` (the lower q, the less often the script asks for a run), `RunReachTest` (budget and patience grow with q, unbounded at 1) |
| R85–R87 the two schedulers | ✅ measure (`:shared:scriptsProbe`) and test | R86 bounds "almost instantly": a script making $i_r$ — the next 10 s AND every open calendar window — satisfy docs/scheduler, in less than 0.2 s from the moment the instantaneous scheduler starts (user 2026-12-11: *"It starts when the instantaneous scheduler starts"*; only a zoom too wide or a user-made rule set may miss it; the app holds itself to the 0.1 s the line said until 2026-12-22). What a window shows is published as the script's (`GeneratedScript.windows`, 2026-12-23). The instant fill REPAIRS the script in force (`InstantSchedule.repair`), the mode-1 branch's runs included; a calendar window repairs what it drew (`instantDisplayPlan(previous)`), the ruled policy alone where it drew nothing, made only to the first night after the window. **At a launch** (l. 3, 86, 114, 126): the chip is at the clock; the instantaneous scheduler's ten seconds are laid first, on the line as loaded; the walk through the stretch the app was closed is a calculation behind the display — off the main thread, the window held on the line it began from (`TaskSchedulerViewModel.holdDisplay`), an intent dispatched meanwhile reduced when it ends — and its result is shown at once (`SchedulerEngine.catchUpBehindTheDisplay`, `LaunchBehindTheDisplayTest`). Until 2026-12-11 that walk ran first, on the main thread: the window froze for all of it and the ten seconds came at its end, 8 s after the engine started on a copy of the release account (26 h closed, five stretches unlocked), behind a 3–5 s `powershell` read of the lock history (now in-process, ~0.3 s, `NativePowerLog`). Off the critical path: `InstantWarmUp` (the window's fill and the reducer's instant act, on a made-up account, while the account is read from disk), the big scheduler's steps on lower-priority threads, the History window's wording of a run's rules done when it is read (`LazyLines`). Measured on the release account, q = 0.35, this device's real lock history, the probe JVM as a foreground app (`ProbeForeground`), 2026-12-11: **at a launch** the 10-s script 68–93 ms after the instantaneous scheduler started (92–139 ms after `engine.start`; five launches), the walk behind the display 1.8–2.0 s more, the main thread's longest wait meanwhile 15–47 ms; **after an edit** 12–38 ms from the keypress; **the week a calendar draws** 26–47 ms first, a week three weeks out 19–33 ms. Not covered: a window wider than a week, a user-made rule set, a slower device. The big scheduler (R87, R89): `FirstTenSecondsTest`, `PulledChangeTest`, `RunReachTest`; 116–119 h in 98 s, 0 publications behind the pace |
| R89 the progressive pace | ✅ test | `FirstTenSecondsTest`, `RunSnapshotTest`, `SchedulerFillTest.progressive_stages_never_rewrite_what_an_earlier_stage_made_definitive`; release account: 100.5 h of plan in 97.6 s, where the pace asks 100.5 h within 6,030 s; `:shared:scriptsProbe` (2026-12-11): 81–105 h in 93–96 s, no publication behind the pace |
| R91 the paces under a hard rule set † | ✅ test | `HardRulesPaceTest` (default rules on the release account: a step every ~0.16 s, measured 2026-12-10) |
| R92 ultra optimized for the default rules | ✅ read | the default rules have a hand-written engine (`BreakMachine`) beside the formal one (C32); figures in R85–R89 |
| R94 the probability finder | ✅ test | `ruleline/Probability.kt`, used by `ModeProbability` to time the re-plan after a flip (`ModeProbabilityTest`) |
| R96–R100 the user's edits win; the example | ✅ test | `FormalRulesTest.an_edit_of_the_user_wins` (the example); an edit the rules cannot compute in time is refused with a notice (`UserRulesTest`) |
| R103–R105 edits in order | ✅ test | `OlderEditAppliesAgainTest`, `EditOrderTest` |
| R106–R111 a consequence leaves with its edit | ✅ test | `ConsequenceLeavesWithItsReasonTest`: the example, and 30 random edits of five kinds (a "no screen" period, a period of the user's own kind that two rules of theirs trigger on, the hour before bed, a night, a removal of a 5min break), each taken back: the line drawn ahead is the one before it (20 of 30 had moved it). The rules' outputs are laid again at every plan, never stored |
| R114 calculations are instantaneous | ✅ test | `TpModeSwitchTest.a_flip_finished_late_is_the_line_of_an_instantaneous_one` |
| R115 the run's snapshot | ✅ test | `RunSnapshotTest` |
| R117 memory limits | ✅ test | `DeviceForgettingTest`, `DeviceForgettingSyncTest` (oldest history first); the undo history capped, oldest first; no pop-up ("can") |
| R121–R124 the elements at the chip (123, 124 †) | ✅ test | `ElementsAtTheChipTest`: 312 combinations of devices |
| R126 syncing corrects the past | ✅ test | `PastConvergesTest` (R126's own example) |
| R127 info collected as best as it can | ✅ Windows, Android (with usage access), web · ⏳ iOS | Windows: session lock/unlock and the power log. Android: the screen and keyguard events the phone keeps (`UsageStatsManager`; `LockEventHistoryTest`), read once the user grants usage access, asked once at first launch (2026-12-10; before, the code said Android offers no history). Web: a page cannot read whether its computer is locked (a tab hidden or shown is not a lock), and R121–R124 ask only about computers and phones, so it reports nothing — the limit of the platform. iOS: not judged, no Mac here to build or run it (its seams answer "cannot tell") |
| R129 the default q per device | ✅ test | `PlanResourcesTest.the_automatic_q_follows_the_device` (0.35 on a 22-thread computer) |

## `default_scheduler_rules.md`

| Row | Status | Evidence |
| --- | --- | --- |
| D1 the tasks of the tree | ✅ read | the plan's tasks are the tree's leaf tasks (`planTasksOf`, `isLeafTask`) |
| D2 the tree's rules | ✅ drawn | each task's resilience to a period kind, its refusal of sleep and of breaks: the checker reads them per run; "A 100 % → no task B" holds by construction, one task at a position unless the user places two sharing (R96) |
| D3 the sleep formula † | ✅ drawn | `SleepSchedule` repeats without end (`sleepRegions`); every night drawn is checked |
| D4 presence ratios | ✅ test | criterion 1 of the score, the shares from the priorities (`ScheduleScoreTest.the_requirements_three_task_example_is_the_best_score`, `PresenceRatioFormulaTest`) |
| D5 minimum times | ✅ test | criterion 2 (`ScheduleScoreTest.two_50_percent_tasks_alternate_at_their_minimum_not_at_an_hour`, `MinimumTimeWeightTest`) |
| D7 the goals | ✅ test | "inactivity" first: nobody's time is legal only where no task may run (`ScoreModel.choicesAt`, `permitted`), so it is never traded for D4–D5 — `InactivityGoalFirstTest` (10 random accounts, minimums mostly longer than the stretches between breaks: no instant without a task outside a break); D4 and D5 are one tier, `J = J₁ + w·J₂` (`ScoreModel.minimumTierOffset` 0), their order not given |
| D9 Locked, D10 the chip | ✅ test | `ElementsAtTheChipTest` |
| D12–D38 | ✅ drawn | the checker's readings are in `DefaultRulesOracle`'s header |
| D39 | ✅ test | `DefaultRulesOracle` ("placed by no rule (reserved)" for each break and the hour before bed), `specCheck` |
| D40 inactivity | ✅ drawn | |
| D41, D42 the start state | ✅ test | `StartStateTest` |

## `consequences.md`

| Row | Status | Evidence |
| --- | --- | --- |
| C3, C4 †, C22, C23 undefined concepts, "almost instantly", how to read | — limits nothing, except C4 | C4 (agent-written) says "almost instantly" sets no time limit; since the user's R86 edit of 2026-12-11 the requirements give one (0.1 s) — R86 wins, C4 reads only where no figure is given |
| C5 a 20s break at the unlock | ✅ test | `ChipAfterSleepTest.the_20s_break_due_during_a_lock_is_taken_at_the_unlock` (locks of 25, 40, 90 min) |
| C6 and is not or | ✅ drawn | `DefaultRulesOracle` reads every and as and (`specCheck`, `DefaultRulesFuzzTest`) |
| C7 a user edit forbidding the 20s break ahead | ✅ test | `RemovalPeriodTest.a_user_edit_forbidding_the_20s_break_ahead_leaves_none` |
| C8 bed in 10 minutes | ✅ test | `SleepWindowNoIdlingTest` (the hour before bed laid whole ahead of the line) |
| C9 † shut = no … unlocked | ✅ test | `UserRulesTest.the_spec_names_of_the_screen_elements_are_the_apps_kinds`, `ElementsAtTheChipTest` |
| C10 a 5min break due behind the chip | ✅ test | `ScreenBreakChainPullBackTest` (placed at the right of the chip), `DefaultRulesOracle` |
| C11 the screen elements are 100% | ✅ test | `UserRulesTest` (a rule placing one at another percentage is refused) |
| C12 i = −∞ | ✅ test | `StartStateTest`, `DefaultRulesOracle` |
| C13 a 5min and a 15min break at one position | ✅ drawn | `DefaultRulesOracle` ("cancels"), `DefaultRulesOnDefaultAccountTest` |
| C14 †, C15 †, C20 † the check to roll back, done once | ✅ drawn · no case of their own | judged by `DefaultRulesOracle` over `DefaultRulesFuzzTest`'s random locks; `ScreenBreakChainPullBackTest`, `BreakMachineTest` hold the pulls |
| C16 the goals' grouping | ✅ test | `UserRulesTest.goals_are_refused_where_they_do_not_read` and `…a_goal_of_the_users_is_what_the_plan_minimizes` (the `≫` order the score is minimized in); the grouping of 2 and 3 is the formal goals line's own |
| C17 a 20s break is [t, t + 20s] | ✅ drawn | `DefaultRulesOracle` (each break its exact duration) |
| C18 the start state is no user edit | ✅ test | `StartStateTest` |
| C19 "usually" no computer / phone unlocked | ✅ drawn | `DefaultRulesOracle` (a no-screen period laid as both) |
| C21 locked when a 5min break falls due | ✅ test | `ScreenBreakChainPullBackTest` |
| C24 fast changes, no published run | — limits nothing | `OneRunAtATimeTest` holds the one run |
| C25 the past satisfies the constraints | ✅ test | `PastConvergesTest`, `DefaultRulesOracle` (nothing judged behind the chip) |
| C26 the choice order cannot get stuck | ✅ test within the rules | `FormalRulesTest` (the engine settles or reports it) |
| C27–C32 what may write the line, the mode at the chip, two generators, discrete points, more goals, two engines | — limits nothing | descriptions and permissions; C32 is used: the user's rules run on the plan without optimization (R43) |
| C33 the big scheduler's pace | ✅ test | `HardRulesPaceTest` |
| C34 a synced 5min break implies its no screen | ✅ | the companions are derived, never synced (`companionPeriods`; `persistence.md`) |

## `calendar_requirements.md`

| Row | Status | Evidence |
| --- | --- | --- |
| K1 an interval can have a category | ✅ test | `PanelCategoryTest`: a block, a period, a night of the Sleep schedule, a later occurrence of a repeating block, a past run of a task, a screen break the calendar draws (each taken as the user's where it stands, then labelled), found as the Search window finds a checked block (`SearchDomain.pickedBlocks`). An Inactivity band too: read off what the calendar draws on the days it shows (`drawnInactivityBands`, the one place bands are worked out is `App.kt`), it becomes the user's Inactivity period there. Not an open-ended band ("∞": its start is no instant) |
| K3 a user's addition: blue, never removed | ✅ test | pinned and the user's → blue (`panelOutline`); the fill keeps it (`EditOrderTest`) |
| K4 a removal places a blue "x → no B" | ✅ test | `RemovalPeriodTest`; `DefaultRulesFuzzTest` removes blocks |
| K5 unpinned: not blue, removable | ✅ test | `RemovalPeriodTest` |
| K6 a drag = remove + place | ✅ test | `DragLeavesNoATest` |
| K8 an edited interval becomes blue | ✅ test | `EditMakesBlueTest` (every edit the calendar and the Search window offer, on the script's blocks and on unpinned ones) |

### Added 2026-12-22 (sections of the file as it stands at `521af5b4`)

| Section | Status | Evidence |
| --- | --- | --- |
| width sharing: a task with children has no block | ✅ test | `WidthSharingTest` (`panelsWithABlock`) |
| width sharing: at most 100 % together, stacked from the left | ✅ test | `WidthSharingTest`, `OverlapLayoutTest` |
| width sharing: over 100 %, the smaller above; A 60 % [0, 30] and B 50 % [10, 20]; three of 50 % | ✅ test | `WidthSharingTest` |
| width sharing: opaque blocks | ✅ read | `CalendarBlockBody` |
| user actions of the account's devices, little lines on the left border | ✅ test for what reaches each device (`UserActionsSyncTest`, `UserActionsTest`) · ✅ read for the drawing | `calendar.md` § "USER ACTIONS"; what each platform can see: `PLATFORMS.md` |
| `scheduler_requirements.md`: no device of the account unlocked = no "exhausting the eyes" | ✅ test for the breaks, and for the record of a task that needs the eyes (user 2026-12-22) | `NoDeviceUnlockedIsARestTest`, `RecordedWorkTest`, `OsUnlocksAreActivityTest`; `calendar.md` § "What may be banked" |
| `default_scheduler_rules.md`, the 20s rule of `b8045d29`: "sleep" anchors and answers it, the break no longer waits for "exhausting the eyes" | ✅ test | `EyesRulesOracleTest`, `EyeBreaksTest`, `BreakMachineFuzzTest`, `StartStateTest`, `specCheck` |
| "Inactivity" is where there is no task, and nothing else | ✅ read | `PeriodKinds.coversNoScreen` |
| `scheduler_requirements.md`: a right side with percentages adding up (`p_b + p_a = 1`) | ✅ test | `FormalRulesTest.percentages_adding_up_to_one`, `UserRulesTest`; written `p("A") + p("B") = 1` |
