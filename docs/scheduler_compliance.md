# Does the app satisfy `docs/scheduler/`? — the ledger

Asked 2026-12-05 (*"Make sure docs\scheduler\ is guaranteed to be strictly and mathematically satisfied"*). Every
non-empty line of the three files is a row: **R** = `scheduler_requirements.md`, **D** = `default_scheduler_rules.md`,
**C** = `consequences.md`, numbered by line. `docs/scheduler/` itself is never edited here.

**How a row is judged** (user 2026-12-06: *"make sure they are not isolated from the context"*): rows are grouped by the
mechanism their sentences describe together. Each group lists the sentences that bound it (**read with**, from all
three files), and a row's verdict is for its sentence **as those bound it** (`C22`: *"Read the sentences of the
requirements together before calling one a flaw"*). A verdict says what would change it.

**Verdicts:** ✅ satisfied (evidence given) · ❌ broken (evidence given) · ⚠️ needs the user's reading (the question is
given; no smaller reading is chosen silently) · ⏳ not yet judged. Done = every row ✅.

**Status:** the counts this line gave on 2026-12-06 no longer match the tables below and are not kept; read each row's
verdict. Last updated 2026-12-10.

### Review of 2026-12-10 — the open rows taken up

Asked: *"Make sure docs\scheduler\ is fully satisfied"*, then *"Start open rows"*. Each verdict below rests on a test run
2026-12-10; the rows a section further down still lists as ⏳ and does not name here were not judged.

- **R96, the edit refused with a pop-up** ✅ (was a limit). An edit of what the user placed on the line, on an account
  with rules of its own, is reduced only if those rules give its result within half a second
  (`SchedulerDomain.EDIT_RULES_BUDGET`, `userRulesComputeInTime`); otherwise the line stays as it was and the notice says
  something is wrong with the rules. The formal engine stops at its time limit (`TimedTooSlow`). The default rules are
  hand-written and bounded, so an account without rules of its own never pays the check.
  `UserRulesTest.an_edit_whose_result_the_rules_cannot_compute_in_time_is_refused_with_a_notice`.
- **R91, the paces modified for a hard set** ✅. A step's search is granted what the ten-second pace leaves after the
  measured cost of its own passes, the user's rules included (`pacedStepSearchMillis`): a set whose step costs the pace
  or more searches nothing and steps at its own cost — the pace becomes that cost. `HardRulesPaceTest`. The default
  rules keep both paces on the real account: the instant script in 126 ms, then a ten-minute step every ~0.16 s
  (measured 2026-12-10 on a copy of the release DB, q = 0.35).
- **R75, R76, R79: the breaks drawn ahead are a script the line follows** ✅ for the breaks. Drawn at t₁, the line living
  exactly what was drawn to t₂ (away in the 5min/15min breaks and nights drawn, at a screen elsewhere), drawn again: the
  same breaks for the next 12 h. 150 random pasts, 5,061 breaks compared, 0 changed; living it wrongly (always at a
  screen) changes 146 of 150, so the check bites. `DrawnFutureIsStableTest`. The task plan is not covered by it.
- **R51, determinism** ✅ for the default rules: the same line drawn twice is the same (`DrawnFutureIsStableTest`).
  The search may use randomness (R51's exception).
- **R106–R111, a consequence leaves with its reason** ✅ one case: a "no screen" period the user draws moves the breaks
  after it; Ctrl+Z takes it back and the drawing is the one before it. `ConsequenceLeavesWithItsReasonTest`.
- **R129, the default q adjusted per device** ✅. `DevicePlanResources.of(cores, phone)`: 0.35 on this 22-thread
  machine, halved on a phone. `PlanResourcesTest`. Measured on the real account: a run from scratch costs ~88 s of CPU
  over 98 s (about one core of 22) for 100 h of plan; heap after a run 37 MB.
- **R78** ✅. The user answered (2026-12-10): *"Unpinning a block means the new published generated script can remove
  it."* — what the app does (`isPinnedByUser`; the fill cuts an unpinned block, `RemovalPeriodTest`). A pinned block the
  user placed outlives a re-plan: `EditOrderTest.a_pinned_block_the_user_placed_outlives_a_replan`.
- **R96–R100, the requirements' example** ✅ — after two fixes it exposed. `"A" → "B" or "C"` with "no B" on a part of
  A: B on the rest of A, C only there (the fewest older elements changed). `EditOrderTest`,
  `FormalRulesTest.an_edit_of_the_user_wins_where_the_or_places_both_operands`. **Fixed:** (1) the formal engine's "or"
  sweep had no boundary to stop at for a rule writing no distance, nor at the user's edits, and stepped ε at a time
  (10 min of CPU and counting on the example); (2) `UserRules` read only the scheduling rules' placements, so a rule
  written with no position (the requirements' own form) required nothing in the app. The engine's time limit (R96) is
  now also checked inside the sweep.
- **R103–R105, the other order** ✅: a "no screen" period (older), a block of a task refusing it placed over its middle
  hour (newer, wins there; the period kept elsewhere), the block taken back: the period applies again over its whole
  span. `EditOrderTest.a_period_cut_by_a_newer_block_applies_again_when_the_block_is_taken_back`, with
  `OlderEditAppliesAgainTest` for the first order.
- **R73, who writes the line** ✅ for the engine: every intent `scheduler/engine/` dispatches is classified as one of
  the five writers R73 allows, or as touching no element of the line; a new dispatch fails `LineWritersTest` until it is
  classified. The readings: plan runs, steps and the chip banking what it lived = the generated script; another
  device's rules adopted and the past sleep materialized from collected device data = syncing (R126); the devices'
  states at the chip, the mode flips, a device sleep found on wake = mode rules; presses, timers = the user.
- **R121–R124, the four elements at the chip** ✅. The app holds them as the chip's mode (`SchedulerDomain.tpMode`: 1 at a
  screen, 2 Locked, 3 "no screen" without Locked). Over every combination of two computers and two phones (each locked,
  in use, or unlocked and left by its user), with and without a 20s break at the chip — 312 cases — the mode is the one
  the four elements give through `default_scheduler_rules.md`'s first rule and `Locked`. `ElementsAtTheChipTest`. The
  inputs are taken as the engine makes them (read, not executed): a device whose user pressed "I'm away" has its
  session finalized, so it counts as not in use; the account's away flag is any device's; a lock clears a device's flag.
- **R126, syncing corrects the past** ✅. Its own example: the computer alone sees no screen from 10:00 to 12:30; the
  phone's session 10:30–11:30 arrives later; the account's pauses lose that hour and the past walked again has the
  look-aways of an hour at a screen there.
  `PastConvergesTest.a_phone_session_learned_late_takes_its_hour_out_of_the_no_screen_behind_the_line`, with the
  file's other cases (a pause learned late; two devices converging). The engine walks the past again at every sync
  moment (`refreshDerivedPausesNow` → `replayPastBreaks`).
- **D41, D42, the start state** ✅. A fresh account at its first moment, judged by the checker WITH the start state as
  its past (Locked on (−∞, now), no break taken): every rule holds over three days — the first 20s break at the chip
  (C11), the 5min and 15min breaks from the end of that endless "no screen" — in the morning, in the morning with a task
  (the plan takes the inactivity off every stretch a task may run in), and late in the evening; nothing of it is a user's
  edit (C18). `StartStateTest`.
- **R14–R23, percentages** ✅ under R71's allowance. The line the app holds has every element at 100 % or absent: the
  default rules ask nothing else (C9: the screen elements are always 100 %; the task tree's rules are 0 or 100 %
  resiliences). A rule of the user's placing an element at another percentage is now refused with a notice
  (`UserRules.check`; R71: *"Some possible sets of rules are refused too"*) — it was laid as a whole block. The formal
  engine reads and holds percentage rules (`FormalRulesTest.percentage_rules_are_read_and_held`). Changes if the user
  wants tasks shared at a percentage on the line.
- **R114, a slow edit shown as if instantaneous** ✅. A mode flip carries the instant of the change and the reducer reads
  no wall time for it: finished 40 s late, the line is the one an instantaneous flip gives, and the on-screen task the
  chip was pushing is cut at the flip, not where the calculation ended — R114's own example.
  `TpModeSwitchTest.a_flip_finished_late_is_the_line_of_an_instantaneous_one`. The flip is reduced on the plan
  dispatcher (`runPlan`), off the thread that draws, so the display goes on meanwhile (read, not measured). A user's
  edit is dated where the user made it (`statedAtMillis`).
- **R117, memory limits** ✅. Two managers, each forgetting the least useful first: this device's database from 90 % of
  its limit down to 70 %, the oldest history first and nothing touched in the last 30 days (`DeviceForgetting`,
  `DeviceForgettingTest`, `DeviceForgettingSyncTest`; the server's `forget_old_history` the same way); the edit replay
  (the undo history) capped per category, its oldest units dropped. No pop-up offers alternatives when the replay
  loses units: R117 says pop-ups *can* offer them, so none is required.
- **R1, the infinite line** ✅ by reading. Positions are milliseconds with `BreakMachine.START_OF_LINE` standing for −∞
  and the reach of a run for what lies past it; C30 allows a discrete optimizer wrapped in a real line, and C23 says
  what is left undefined limits nothing.
- **R3, the chip after a sleep** ✅. The line's walker carried over a stretch in one leap, as a wake carries it, leaves
  the breaks and the chip that moving a second at a time leaves: 24 random pasts, stretches up to 36 h, each mode, 882
  breaks compared. `ChipAfterSleepTest`. The leap is told the mode at the start of the stretch, as the wake's sweep
  tells it (`sweepNowLineTo`): a leap that is not walks the stretch in the mode before it — which the test caught
  while it was being written, so it bites.
- **R4, R6–R10, the elements** ✅ by reading. A state of the line is intervals of element types: the formal engine holds
  the line as a set of positions per kind (`ruleline/Timed.kt`), so one type is at most once at a position by
  construction; on the calendar two blocks of one kind over the same stretch are one element there (the lower hidden
  under the higher, `TimelineLevels`; `NoScreenPeriodUnifyTest`). Percentages: R14–R23 above.
- **R12, modes** ✅ by reading. One mode at the chip (`SchedulerDomain.tpMode`, `ElementsAtTheChipTest`); its
  transitions are the devices' lock and unlock events and the "I'm away" button — given externally, finitely many in
  any bounded stretch since each is an event of a device.
- **R92, "ultra optimized for the default rules"** ✅ by reading, with measurements. The default rules have their own
  engine (`BreakMachine`, hand-written, an armed trigger and nothing before it) beside the general one, and the release
  account's numbers this day: the instant script published 126 ms after the request, the final one after 97.6 s at
  q = 0.35, 22 MB of heap. "Ultra" is no measurable bar: tell me a number if you want one held by a test.
- **R77, the left of the chip** ✅. A plan made, the chip moved through it, a task changed, then a run of the generator
  from the chip and its extension: for every task the stretches it ran before the chip — its blocks cut at the chip and
  its record together, since an elapsed block is banked into the record — and every other block are what they were. 12
  random accounts. `ScriptKeepsTheLeftOfTheChipTest`. (Read on blocks alone it fails: a block ending at the chip moves
  into its task's record, which is the same line held elsewhere.)
- **R79** ✅. At the start a fresh account holds no plan made for known rules, so the generator runs at launch
  (`RestartKeepsPlanTest.a_state_with_no_basis_re_plans_at_launch`, `…_re_plans_at_launch`); the script changes only by
  a run or an edit (R75/R76's stability, `DrawnFutureIsStableTest`); every function launching a run cancels the run in
  flight first — the three launch sites, held by `OneRunAtATimeTest` — and the run cancelled changes nothing
  (`PlanAbandonedTest`, `AdoptionAbandonsTheRunInFlightTest`).
- **R83** ✅. A step searches q of what the pace leaves, all of it at 1 (`PlanResourcesTest`); the work budget and the
  patience grow with q, unbounded and never pausing at 1 (`RunReachTest`); a lower q runs the generator again later
  after a flip (`PlanResourcesTest`).
- **R75, R76** ✅, judged on their own text (corrected 2026-12-10). The earlier condition "reach for the goals nearly
  instantly" is in no file of `docs/scheduler/`: it was a sentence of the user's in chat (2026-12-05) that this ledger —
  written by agents, `docs/AGENTS.md` — turned into a condition. Dropped. R75: the script satisfies the constraints (the
  breaks and the plan drawn obey the default rules: `DefaultRulesFuzzTest`, `DefaultRulesOnDefaultAccountTest` with a
  task, `specCheck` on the release account) and solves the optimization problem by the score's search. R76's list: R77
  and R78, both ✅. The time the scripts take is bounded by the rows that speak of it: the instant scheduler publishes
  "almost instantly" (R86) — 126 ms on the release account at q = 0.35, which the user counts as nearly instant
  (2026-12-10); the big scheduler keeps the pace of R89 (ten more minutes of definitive plan every ten seconds) — its
  final script reached 100.5 h after 97.6 s, where that pace asks for no more than 100.5 h in 6,030 s.

### Lines of `docs/scheduler/` written by an agent, not by the user

Found 2026-12-10 by `git blame`: these lines were last written by a commit co-authored by Claude (2026-11-29 →
2026-12-05), and the user has not rewritten them since. Verdicts that rest on them are verdicts against an agent's text
until the user confirms it: **R35–R49** (the formal syntax: R43 rules read all at once, R44 `reserved:`, R45 `start:`,
R46 `given:`, R47 `minimize`, R49 `goals:`), **R91** (the paces modified for a difficult rule set), **R123, R124** (what
"not on computer" / "not on phone" mean: "the user left", a 20s break at the chip), **D3** (`given: SleepRules`),
**C4** ("almost instantly" imposes no time limit), **C9, C14, C15, C20**, and line 31 of the English draft. Judged on
them today: R121–R124 (`ElementsAtTheChipTest`), R91, D39 (on R44), R14–R23 (refusal cites R71, the user's).
- **D39's mechanism** stays ⏳: it reads `reserved:` (R44), a line an agent wrote (below), until the user confirms it.
- **D33–D39** ✅ on the drawing: `DefaultRulesOracle` checks "1h before bed" before each sleep where possible (D38),
  that no break or hour before bed is placed by no rule (D39), and that no run of a task refusing "no screen" lies in
  sleep, a break or the hour before bed (D33, D35–D37, with D34 read as the 20s break being "no screen").
  `DefaultRulesFuzzTest`, `specCheck` (2026-12-10: every rule holds over the next 48 h of the release account).

### Review of 2026-12-07 — what is not satisfied, and what turned out to be

Asked: *"an exhaustive list of things in docs\scheduler\ not satisfied … make sure you are not misinterpreting things or
get biased from other docs written by AI."* So every verdict below rests on **the four files of `docs/scheduler/`, the
code's behaviour and a test that was run**, never on a comment, an ADR, `docs/invariants/` or an earlier row of this
ledger (all written by agents). The ✅ rows of earlier dates were **not** re-checked by this review. It is not
exhaustive: the rows still ⏳ were not judged.

**Not satisfied** (both fixed later the same day, see below):

- **R94, the probability finder** ❌. *"The 'probability finder' program is used to find probability rules in the mode
  transitions pattern."* Nothing in the app learns from the mode transitions: the mode expected ahead is a fixed
  function of the known no-screen periods (`BreakMachine.expectedModeAt`: away inside them, at a screen elsewhere).
  `ruleline/Probability.kt` is a port no app code calls. C23 leaves what the finder finds unbounded ("probability rules"
  is not defined), not whether it exists. Changes if the user reads R94 as a description rather than a requirement.

- **R25–R49, R53–R61, R64, R66, R71, R91, R96's pop-up: the user cannot give a rule** ❌. The user answered the question
  of this review (2026-12-07): *"Any rule in syntax"* — the user must be able to give any rule written in R35–R49's
  syntax (`given: TreeRules, rules` in `default_scheduler_rules.md`, R91's *"when the user defines a set of rules"*).
  No path of the app takes a rule as text: the parsers (`ruleline/Timed.kt`: `parseFormal`, `parseDocument`,
  `parseTimedRule`) have no caller outside `ruleline/`, and the one bridge into `ruleline/`, `RuleEngineBridge`, builds
  a fixed rule set from the app's own data, as an optional seed that is off (`ScheduleFill.Input.ruleEngine = false`).
  The app runs the default rules hand-written (`BreakMachine`, the fill) and takes from the user only the forms its
  windows offer (task resiliences, category rules, period combinations). So, for a rule the user would write, none of
  these exist in the app: reading it (R35–R49), the "or" tie-breaker with ε/δ (R53–R61), the infinities (R64), a mode
  rule of the user's (R66), refusing an impossible set (R71; the app refuses only contradictory category rules), the
  paces adapting to a hard set (R91), and refusing an edit not computable in reasonable time with a pop-up (R96).
  C32 bounds what fixing it asks: the hand-written engine may stay for the default rules if an engine, unoptimized,
  runs the user's. `ruleline/` is a port of such an engine, held to the reference by golden tests. How much wiring it
  takes is not judged here (an estimate only: the app's line is stored panels, the engine's is the reduction of edits,
  so it likely touches what is persisted and synced).

**Fixed later on 2026-12-07:**

- **R117, this device's memory limit** ✅ (`073bdc81`, `DeviceForgettingTest`).
- **K3 + calendar line 8, the "look away now" press** ✅. The press adds a "20s break" on [press, press + 20 s], and
  only the user may place it there (R73), so it is the user's edit. The code already read it so (`isUsersEdit`), but it
  was drawn grey. It is now blue, and not blue once unpinned
  (`CalendarPanelOutlineTest.a_pressed_look_away_is_the_users_edit_and_blue`).

- **R25–R49, R53–R61, R64, R66, R71, the user can give a rule** ✅ with the limits below. The calendar's settings
  have a "Rules" field; a set is stored as an account setting (synced, undoable) only if the app takes it, else the
  notice of a refused edit says why (does not parse, names an element that is neither a task's title nor a period
  kind, or no line satisfies it: R71). Before every plan and for the break machine, the formal engine reads the rules
  on the line (the user's blocks and removals as claims, the periods, the planned runs, the chip and its mode), and what
  they require reaches the planner as periods, "no B" periods and pre-placed blocks; the fill reads them again on what it
  planned until it stops moving, three passes at most (R43). C32 allows the split: hand-written engine for the default
  rules, formal one for the user's. `UserRulesTest`. **Limits:** an element must exist in the app; R91 (the paces
  adapting to a hard set) is only the three passes; R96's pop-up for an edit that cannot be computed in reasonable time
  is not shown (an edit is never refused for its cost). Each changes if the user reads them as required.
- **R94, the probability finder** ✅. `ModeProbability` fits `ruleline.ProbabilityFinder` on the account's mode
  transitions (its no-screen stretches over a month) and learns each mode's usual length; after a flip, the re-plan
  waits `(1 − q)` of that length (at most two hours), so at a low `q` a line flipping back and forth costs one run
  (`SchedulerDomain.flipReplanDueMillis`). How the finder helps is not defined by R94 (C23). `ModeProbabilityTest`.

**Satisfied under one reading:**

- **R103, "minus those the user decided to permanently delete"** ✅. Undoing edits and then making a new one drops the
  undone edits for good (`SchedulerReducer.dropsRedoOf`): the line is computed without them, and nothing brings them
  back. Nothing in `docs/scheduler/` asks to delete an arbitrary older edit. This changes if the user reads R103 as
  requiring that.

**Found satisfied** (each was first reported as a gap on 2026-12-07, and the check below withdrew it):

- **R103–R105, one case** ✅. A block of a task refusing "no screen", then a "no screen" period drawn inside it (newer: the
  block gives way there), then the period removed (its "x -> no …" is newer still): the block applies again over its
  whole span. `OlderEditAppliesAgainTest`. Only this case is judged; the rest of R103–R105 stays ⏳.
- **R81** ✅ (the row below said ❌). Since `874b7cf6` a wake holds the run in flight and resumes it at the landing;
  `RunResumesAfterSleepTest` passes (run 2026-12-07).
- **R83, "the current generated script will trigger less frequently a new rules generator run"** ✅ as read in the code,
  not measured. The re-plan after a mode flip waits `flipReplanDelayMillis(q)` (5 min at `q = 0.5`, longer as `q`
  falls) and no sooner than the last run's work × `(1 − q)/q` (`flipReplanDueMillis`). The extension of the plan comes
  every `min(1 h, reach/2)` of the line (`horizonRefillDueMillis`), independent of `q` while a run reaches 2 h or more.
- **D12 (the ↔'s reverse) ahead of the chip** ✅ on behaviour. The app stores no "no computer unlocked" / "no phone
  unlocked" elements under the 5min and 15min breaks it plans, but what reads the line there treats it as Locked
  (`BreakMachine.expectedModeAt`: away inside every known no-screen period; the checker's reading, confirmed by the user
  2026-12-05). The reading taken: an element the app never stores is present when everything that reads the line
  answers as if it were. Changes if the user wants the elements themselves on the line.
- **D40, "inactivity" ↔ no Tasks** ✅ on behaviour, same reading. Behind the chip C25 settles it (the past always
  satisfies). Ahead, an "inactivity" period refuses every task, not editable (`PeriodKinds.resilienceFor`:
  `isResilienceEditable(INACTIVITY)` is false, so `0.0`); where no task is, the app stores no "inactivity" element, and
  the goal `minimize "inactivity"` is the fill leaving no schedulable time empty.

**Scope and method, corrected 2026-12-06** (user: *"I don't think check each sentence separately is a good idea"*, and
*"you didn't read docs\scheduler\consequences.md?"*): the scope is **all four files** of `docs/scheduler/` —
`default_scheduler_rules_english_draft.md` was missing from the rows below. They are read as one system, a mechanism at
a time; a disagreement with `consequences.md` means the reading of the other files is wrong (it adds no information).
The tables further down stay as the coverage index; the verdicts are given per mechanism, in the sections that follow.

### The rule language (requirements 35–49, the default rules) — engine, 2026-12-06

`ruleline/Timed.kt` (port of `C:\code\line_manager\scripts\timed.py`) reads every line of the rules file. Fixed in the
reference, then the port (`CHANGELOG.md` 2026-12-06): the rules read all at once (C13, and its reverse through other
rules), "where possible" and "first x … R can be chosen" against every rule. **The app does not run this engine**: what
the calendar draws is still judged by the hand-copied `spec/DefaultRulesOracle.kt`. Open: whether the sleep formula fits
the syntax; whether `BreakMachine` handles C13, "where possible" and the tree rules as the engine now does; the user's
edits as edits (order, newer wins, an older one applying again — requirements 103–105) are not modelled by the engine.

### The generated script (requirements 73–81, read with 83–92, 96–106, 114–115) — 2026-12-06

The model in the app: **the line** = the calendar's panels and records, and the breaks banked; **the generator** = a plan
run (`SchedulerEngine.runProgressiveStages`), publishing stage by stage; **the generated script** = the stored plan (with
its repeating part, `ScheduleCycle`), and the breaks recomputed from the line at each draw (the user's reading of
R75/R76: a pure function of the line counts, *"if it is the generated script that satisfies all the constraints and
reach for the optimization goals nearly instantly"*).

| What | Verdict | Evidence / question |
| --- | --- | --- |
| R79 "the previous run is cancelled" — another device's rules taken in | ✅ fixed 2026-12-06 | `adoptRules` cancelled the run's job without abandoning its generation: a fill inside its reduction lost the compare-and-set to the adopted rules and the view model reduced it again, on them — a re-plan over the rules just taken in. Now `abandonRunningPlan()`. `AdoptionAbandonsTheRunInFlightTest` fails without the fix (`run Replan` twice after the adoption), passes with it |
| R79 — every other launch | ✅ | `dispatchProgressivePlan` and `planHeld` cancel first; the calendar-horizon watcher starts nothing while a run is active |
| R79 the start state: "run the generator once as soon as possible" | ✅ | a fresh account runs at once where the next 10 s hold a fillable gap, else after the 2 s debounce (server quota) |
| R77 never change the left of the chip | ✅ (read) | `fillScheduleUninstrumented` keeps every panel ended at the line; a panel the line is inside keeps its elapsed head, only the tail is re-planned |
| R73 who writes the line | ✅ (read) | plan runs, adopted rules, the unrolled cycle = the script; presses, timers, edits = the user; mode switches and screen-state records = mode rules; a run cut at a device sleep found on wake = what the chip met moving continuously (R3); the server's Inactivity bands = syncing (R126). No other writer found |
| R81 resume a run after a program sleep | ✅ 2026-12-07 (was ❌ / ⚠️: fixed by `874b7cf6`, `RunResumesAfterSleepTest`; the text after this is the old finding) | at every wake the engine walks the line over the sleep and then asks a new plan from scratch (`sweepNowLineTo` → `requestReschedule`), cancelling the run in flight. R79 allows a restart when the generator is called again — but it is called at every wake, so nothing ever resumes. **Question:** must the run in flight resume (and be restarted only when the wake changed what it plans for)? |
| R115 the run's snapshot of the line and the chip | ✅ | since 2026-12-07 a run takes a snapshot (state, chip, the line's seams) once the instant ten seconds are laid, plans every step on it and publishes what each step changed from the chip on (`PublishPlanStep`). `RunSnapshotTest`; `docs/invariants/scheduler.md` § *The run's snapshot* |
| R78 never remove an element the user added | ✅ (user 2026-12-10: unpinning lets the script remove it) | blocks the user places are pinned; one the user UNPINS is cut by the next re-plan (`fillScheduleUninstrumented`: "unpinning is what makes the scheduler stop seeing it"). **Question:** is unpinning the user's edit removing it, or must it stay? |
| R75/R76 the breaks drawn ahead are a script | ✅ breaks (review of 2026-12-10) | the stability property — drawn at t₁, lived as drawn to t₂, drawn again: the same after t₂ — is not tested yet |

---

## A. The line, its elements, the chip

Rows: R1, R3, R4, R6–R10, R12, R14, R16–R23 · **Read with:** R39 (±∞), R64, C23 (undefined concepts limit nothing),
C30 (a discrete optimizer wrapped in a real line is allowed), C17.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R1 | ✅ by reading (review of 2026-12-10) | |
| R3 | ✅ (review of 2026-12-10, `ChipAfterSleepTest`) | the continuous chip after a sleep: `FrozenScreenBreaks.lineMillis`, `catchUpAfterNotRunning` to read |
| R4, R6–R10 | ✅ by reading (review of 2026-12-10) | element types, percentages, one type once per position |
| R12 | ✅ by reading (review of 2026-12-10) | modes, finitely many transitions, given externally |
| R14, R16–R23 | ✅ 100 % or absent; other percentages refused (review of 2026-12-10) | percentage rules: where (if anywhere) the app has them |

## B. The rule language and how a set of rules is read

Rows: R25–R27, R29–R33, R35–R49, R53, R54, R56, R57, R59, R61, R64, R71 · **Read with:** C6, C20, C22, C23, C26, C27,
C32 (an ultra-fast engine for the default rules and an unoptimized one for user rules satisfies the requirements),
D1–D42 (the one rule set the app must run fast).

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R25–R49 | ❌ (review of 2026-12-07: the user cannot give a rule) | the app's default-rule engine is hand-written (`BreakMachine`, the fill); `scheduler/ruleline/` is the formal engine, not run by the app (only an optional seed, `RuleEngineBridge.search`, off by default). C32 allows the split only if the formal one runs user rules at all |
| R43 | ⏳ | rules read all at once, each without its own placement: the checker's reading (`DefaultRulesOracle` header) |
| R44 | ⏳ | `reserved:` is about the generated script: depends on F |
| R53–R61 | ❌ | or tie-breaker, ε / δ: not for a rule of the user's (review of 2026-12-07) |
| R64, R71 | ❌ | infinities; refusing an unsatisfiable rule set: not for a rule of the user's (review of 2026-12-07) |

## C. Determinism

Rows: R51 · **Read with:** R83 (q), R89, C24, `docs/invariants/scheduler.md` § *The best score* ("plans may differ per
device").

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R51 | ✅ default rules (review of 2026-12-10) | same input + logic + resources ⇒ same result, randomness only in optimization |

## D. Modes and the mode rules at the chip

Rows: R66, R68, R69, R121–R124, R127 · **Read with:** D9, D10, D12, D34, C5, C9, C19, C28 (the mode can combine every
device), R96 (mode switches are user edits that win), R114.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R66, R68, R69 | ❌ R66 for a mode rule of the user's · ⏳ the rest | a mode rule acts only at the chip (review of 2026-12-07) |
| R121–R124 | ✅ (review of 2026-12-10, `ElementsAtTheChipTest`) | the four elements at the chip, from every logged-in device |
| R127 | ⏳ | |

## E. Who writes the line

Rows: R73, R77, R78 · **Read with:** R66 (mode rules: at the chip only), R75, R79, R96, R103–R106 (the user's edits),
R114 (calculations are instantaneous), R115, R117 (memory managers), R126 (syncing may correct the past), C25 (the past
always satisfies), C27 (user edit, mode rule or generated script let the element rules act), C34.

Writers found so far (2026-12-06; to be classified against the five R73 allows, as bounded above):

- the engine's own dispatches (`SchedulerEngine.kt`): `RefreshSchedule`, `ExtendSchedule`, `AdoptScheduleRules`
  (publish a plan), `SwitchTpMode` (on a mode change), `AdvanceSchedule` (banks elapsed runs as records),
  `ReportDeviceSleep` (cuts the run in progress at a sleep found on wake), `MaterializePastSleep` (keeps the planned
  sleep the away line passed through), `RecordAtScreenCrossing` (a period given way to a line at a screen),
  `RecordConductedBreak` (at the user's press),
  `ForceTaskSwitch` / `RulesAlternative` (the user's press), `TimerRang`, `MadeIn`, `RecordNotification`;
- the break machine's banked record (`SchedulerDomain.stepScreenBreaks`), written as the line moves;
- the server's `derive_pauses` (past Inactivity bands, from every device's sessions) — R73's "syncing between devices"
  and R126 likely allow it;
- the breaks ahead are computed when the calendar draws (`App.kt` → `SchedulerDomain.screenBreakPanels` →
  `BreakMachine.predictExpected`), not stored: see F.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R73 | ✅ the engine's writers (review of 2026-12-10, `LineWritersTest`) | classify every writer above |
| R77 | ✅ (review of 2026-12-10, `ScriptKeepsTheLeftOfTheChipTest`) | the fill keeps what is behind the chip? (`fillScheduleUninstrumented`, `isRegeneratedPanel`) |
| R78 | ✅ (review of 2026-12-10) | user elements never removed: `isRegeneratedPanel` (`SchedulerDomain.kt:5582`) keeps non-auto panels; a break the user drags is their period of its kind (`DragBlock`, 2026-12-06), synced, read by the machine as that break |

## F. The generated script and the rules generator

Rows: R75, R76, R79, R81, R83, R115 · **Read with:** R44, R73, R77, R78, R86–R92 (the two schedulers are generators,
C29), R114, C3, C4, C24, C25, C33.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R75, R76 | ✅ on their own text (review of 2026-12-10; the "nearly instantly" condition was the ledger's, dropped) | **The user's reading (2026-12-06):** what the app computes from the line, the mode and the rules — the breaks recomputed at each draw (R114: an instantaneous calculation), the fill's stored plan for the tasks — counts as the generated script, *"of course if it is the generated script that satisfies all the constraints and reach for the optimization goals nearly instantly"*. So these rows are ✅ only when both hold, for the breaks AND the plan: (1) every constraint (groups L, E, I) and (2) the goals (D7) reached for nearly instantly (C4: no fixed limit, but the display must not wait on it). Evidence so far: (1) for the breaks drawn, `DefaultRulesFuzzTest` / `specCheck`; (2) not measured yet. |
| R79 | ✅ (review of 2026-12-10, `OneRunAtATimeTest`, `PlanAbandonedTest`, `RestartKeepsPlanTest`) | first part: the start state as one instruction to run the generator — to read. "If the generator is called to run again while it is already running, the previous run is cancelled and the new one starts": ✅ candidate — `SchedulerEngine.kt` `abandonRunningPlan()` cancels the run in flight before each launch (`runProgressiveStages`); to confirm every launch path goes through it |
| R81 | ✅ | review of 2026-12-07: the run in flight resumes at the landing (`874b7cf6`, `RunResumesAfterSleepTest`) |
| R83 | ✅ (review of 2026-12-10: `PlanResourcesTest`, `RunReachTest`; the trigger frequency read, not measured) | review of 2026-12-07 |
| R115 | ✅ | the run's snapshot (`StoredPlan.takeSnapshot`) and the publish from the chip on (`PublishPlanStep`); `RunSnapshotTest` |

## G. The two schedulers and their paces

Rows: R85–R87, R89, R91, R92 · **Read with:** R83, C4 ("almost instantly" has no time limit), C24, C29, C32, C33.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R85–R87 | ✅ | the instantaneous scheduler answers a change of the rules at once on the device it was made on (`instantStageNow`: the ten seconds kept where legal, the rest of the old plan let go, so every open window past them draws the instant schedule of the new rules); a device the change arrives at holds no plan of the old rules (stripped from the wire) and draws the same from the line (`PulledChangeTest`); time passing, a flip (`SwitchTpMode`) and the windows opened change no rule. The big scheduler runs to the stored-run budget (`RunReachTest`). `FirstTenSecondsTest` |
| R89 | ✅ | every run from scratch starts with the instant ten seconds; the big scheduler's steps are extensions from there (never [now, t_def]), the first reaching t_start + 10 s + 10 min, each step's search paced to the ten seconds (`pacedStepSearchMillis`). `FirstTenSecondsTest`, `RunSnapshotTest`, `SchedulerFillTest.progressive_stages_never_rewrite_what_an_earlier_stage_made_definitive` |
| R91, R92 | ✅ (review of 2026-12-10; R92 by reading, with measurements) | the default rules keep both paces; "ultra optimized"; R91: no rule set of the user's to adapt to (review of 2026-12-07) |

## H. The probability finder

Rows: R94 · **Read with:** R83, C3.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R94 | ❌ | review of 2026-12-07: no probability finder in the app |

## I. The user's edits

Rows: R96–R100, R103–R111 · **Read with:** R73, R78, R114, D41, D42, C7, C13, C18 (the start state is not a user edit),
C27.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R96–R100 | ✅ the example and the pop-up (review of 2026-12-10) | edits win; fewest older elements changed; refused with a pop-up when not computable in reasonable time (the pop-up: review of 2026-12-07) |
| R103–R105 | ✅ both orders (`OlderEditAppliesAgainTest`, `EditOrderTest`) | the line from every edit in order; newer wins; an older edit applies again when the contradiction goes |
| R106–R111 | ✅ one case (review of 2026-12-10) · ⏳ the rest | a rule's consequence of an edit leaves with its reason |

## J. Instantaneous calculation, and memory

Rows: R114, R115 (also F), R117 · **Read with:** R73, R89, C24.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R114 | ✅ (review of 2026-12-10, `TpModeSwitchTest`) | a slow edit shown as if instantaneous, the display going on meanwhile |
| R117 | ✅ oldest first; no pop-up of alternatives (review of 2026-12-10) | deteriorating the least useful data first; pop-ups offering alternatives |

## K. Syncing and collected information

Rows: R126, R127 · **Read with:** R73, C28, C34.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| R126 | ✅ (review of 2026-12-10, `PastConvergesTest`) | retroactive correction from another device's data |

## L. The default rules

Rows: D1–D5, D7, D9, D10, D12–D42 · **Read with:** R36–R49 (how they are read), R66, R121–R124, C5–C21, C34; F (who
places a reserved element).

What is established (2026-12-05): the breaks, the periods and the plan the calendar DRAWS satisfy D12–D39 as the
independent checker reads them (`spec/DefaultRulesOracle.kt`, its readings in its header): 10,000 random pasts
(`DefaultRulesFuzzTest`), four fixed cases (`DefaultRulesOnDefaultAccountTest`), the release account over 48 h
(`:shared:specCheck`). That is about the drawing only — not who wrote it (E, F), not D39's "the generated script places
E only where …" (F), not the goals beyond "a line at a screen is on a task".

**Resolved, 2026-12-06 — the `specCheck` red at 12:00:40.** The next 20s break was judged 14 s late (due 12:20:33, drawn
12:20:47). The drawing was right: a 20s break ran at the chip, from 12:00:27, and `DrawnLine` dropped every break started
before the chip, so the checker read `end of ("20s break" for ≥ 20s)` on a line cut at now and anchored the chain on now.
The line runs from −∞, its past included: a break running at the chip is now handed in whole (`DrawnLine`, the
checker's header). `DefaultRulesOnDefaultAccountTest.from_inside_a_{20s,5min,15min}_break` reproduce it (the first two
failed on the old checker).

**Done 2026-12-06 — "can be chosen" against the user's blocks (R42, R78).** The checker reads, for each task run, whether
the user placed it and which breaks its task refuses (`DrawnLine`, its header), and every `first x … for R` of the three
break rules moves past such a block. It found the calendar putting breaks inside the user's blocks (the machine read no
block); `BreakMachine` now does the same (`Spec.refused`, `chosenFrom`; `screen-breaks.md`). Cases:
`DefaultRulesOnDefaultAccountTest.a_users_block_across_*`, `a_users_block_into_the_night_keeps_the_5min_break_at_its_end`,
and `DefaultRulesFuzzTest` places 1–3 blocks in a third of the pasts with a task (72 of 500).

**Done 2026-12-06 — R96 against the night the rules laid.** A block the user places into the night has the sleep
window, the hour before bed and their "no screen" cut where it stands, ahead of the line too
(`SchedulerDomain.placedRefusing` → `projectedSleepPeriods`, the machine's environment); where the night resumes, its
hour before bed is laid before it where possible. With it: C13 (*"A 15min break moved to p removes any 5min break at
p"*) in the machine and the checker, and a 5min break cancelled by a 15min break only once that one has started. The fuzz
places blocks in the nights (92 of 500 pasts). **Still open:** a block over a "no screen" period the user drew, or one a
past left ahead — two user edits, so R103–R105's order (§ I). A block the user set repeating is theirs on every
occurrence (`SchedulerDomain.isUsersEdit`; `a_users_repeating_block_is_theirs_on_every_day`).

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| D1–D5 | ⏳ | the givens: tasks, tree rules, sleep formula, presence ratios, minimum times |
| D7 | ⏳ | goals: `minimize "inactivity"` ≫ (presence ratios, minimum times) — the score (`docs/scheduler_score.md`) |
| D9, D10, D12 | ✅ D12's reverse ahead, on behaviour · ⏳ the rest | Locked; the chip; "no screen" ↔ … (review of 2026-12-07) |
| D13–D32 | ✅ on the drawing (D16–D32 as read by the checker) · ⏳ on the mechanism (F) | `DefaultRulesFuzzTest`, `specCheck`; the readings in `DefaultRulesOracle`'s header are the user's to overrule |
| D33–D37 | ✅ on the drawing (review of 2026-12-10) | implications to "no screen" / "not on …" |
| D38 | ✅ on the drawing (review of 2026-12-10) | "1h before bed" before each sleep "where possible" — checked on the drawing |
| D39 | ✅ on the drawing (review of 2026-12-10) · ⏳ on the mechanism | reserved — depends on F |
| D40 | ✅ on behaviour | "inactivity" ↔ no Tasks (review of 2026-12-07) |
| D41, D42 | ✅ (review of 2026-12-10, `StartStateTest`) | the start state: Locked and inactivity on (−∞, +∞), not a user edit — the fresh-start fix of 2026-12-05 |

## N. `calendar_requirements.md` (added by the user 2026-12-06)

Rows: K1–K3 · **Read with:** R73, R78, R96, R103–R106, C18. Asked: *"If I choose anything from docs\scheduler\ …"*; the
user answered the R78 question (unpinned blocks) by writing this file.

R106's *"Now the line is empty again"* is read as being about the elements the edits and the rules placed (A and its
consequence B): the period x is how the edit "remove A" is held, not an element a rule placed.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| K1 the user adds A: a user edit, blue, never removed by the script | ✅ | `isUserPlaced` + pinned → blue (`panelOutline`); the fill keeps pinned panels; the rules give way to it (§ L, `isUsersEdit`) |
| K2 removing B places a blue period x "x -> no B", never removed by the script | ✅ 2026-12-06 | `SchedulerReducer.removalPeriods`: a period of `PeriodKinds.noTaskKind(B)` over B's span, in the removal's own undo unit; B's resilience to it is `0`, every other task's `1`; the fill keeps every period. `RemovalPeriodTest`; `DefaultRulesFuzzTest` removes blocks in a quarter of the pasts with a task (364 of 3000), and the checker reads `x -> no B`. Applies to a task block; removing a period, a reminder tag or a record places none (open: what "no" a period's removal would state) |
| K3 an unpinned blue block is not blue, and the script can remove it | ✅ | `isPinnedByUser`: a task block unpinned is not blue and not the user's edit, and the fill cuts it. A period's pin is `periodUnpinned` (persisted, missing = pinned); unpinned, the fill cuts it ahead of the line (`isUnpinnedUsersPeriod`). `RemovalPeriodTest` |

## M. `consequences.md`

C1–C34 are answers the requirements already imply (C1): each is read with the group named here and judged by it, never
as an extra rule. C3, C4, C22–C24, C30–C33: reading rules, applied to every group. C5–C21, C34: L. C25, C27: E. C28: D.
C29: F, G.

| Row | Verdict | Evidence / question |
| --- | --- | --- |
| C1–C34 | ⏳ | judged with their group |
