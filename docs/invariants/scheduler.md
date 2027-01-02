# Scheduler

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `AGENTS.md`.
The requirements are `docs/scheduler/scheduler requirements.md` (user-owned — never edit it); the score its two optimization
criteria are measured by is defined in `docs/scheduler_score.md`.

---

## Scheduler

→ ADR 0001 §11. The requirements are `docs/scheduler/scheduler requirements.md`; their two optimization
criteria are one score, defined in `docs/scheduler_score.md`. `SchedulerDomain.fillSchedule` is a driver over it.

- **The score is the ONLY copy of the scheduling rules.** `ScoreModel` (`ScheduleScore.kt`) evaluates it;
  `ScheduleOptimizer` and `ScheduleImprover` search for its best continuation; `ScheduleFill` maps OmniApp's world
  onto its inputs. Nothing else decides which task runs or for how long — a rule that wants to change the schedule
  changes the score (and `docs/scheduler_score.md` with it), never a special case beside the search.
- **Everything the score measures is on the SCHEDULABLE clock** — time at which at least one task may run. A
  stretch nobody may run in (a night, a 20 s look-away) neither separates a panel, nor discounts, nor forgets, nor
  creates any compensation. Do not reintroduce wall-time distances anywhere in it.
- **How far back the frozen past is replayed is measured in `Θ`, on the SCHEDULABLE clock**
  (`ScheduleFill.pastLookbackMillis`; four windows, floored at 168 h and capped at 90 days). Since 2026-12-19 the past
  decides where the result without it joins the line (`docs/scheduler_score.md` § *The past: the join*); it must still
  reach back far enough to decide that as the whole history would — `τ_i = max(M_i, 1min)/π_i` grows without bound as a
  task gets rarer. The flat 168 h of WALL time that shipped once hid a three-day pre-placed block ending nine days ago,
  and the task was laid at the line instead of not for weeks (`SchedulePastLookbackTest`). Do not put a wall-time span
  back in, and do not raise the cap without bounding what a fill then costs.
- **No past is caught up** (`docs/scheduler/scheduler requirements.md` § *expected result from a specific example*): a
  fill plans the result without the past and places its `[x, ∞)` at the line, `x` decided by the past through every
  window. A re-plan joins at the line; an extension joins where the plan in force was made (`GeneratedScript.plannedFromMillis`)
  and carries on everything since — deciding `x` again at every extension reset a task due every day or two before it
  was ever due.
- **A task's lag depends on its own service and its own target alone.** Both the optimizer's per-decision
  baselines and the improver's per-task terms rest on it; a coupling between tasks' lags would silently make both
  wrong.
- **Criterion 2 costs from the first minute missed and is scaled by `τ_i`** (`ScoreModel.shortfallCost` =
  `τ_i·s·(2M_i + s)`). A squared shortfall made the first minutes free and the improver trimmed a minute or two
  off most panels; scaled by `M_i` alone it grew cheaper against the lag as tasks were added. Both regressions are
  pinned by `ScheduleImproverTest`.
- **The improver may only lower the score of the WHOLE continuation.** A move is kept only when `J` of the whole
  continuation goes down; a search that judged each decision over its own window was tried and made `J` worse
  (2026-09-16). It never touches a pre-placed run, never puts a task where it may not run, and never changes a
  first run that §7 or §13 decided.
- **Nothing requires two devices to reach the same rules** (user rule, 2026-09-17). The step-bounded passes
  (rollout, seeds, improver) always run; what a fill is given WALL TIME for is reaching the best score (§ *The best
  score* below). Where two devices' plans differ, the score decides (§ *One device plans*). The user took "deterministic" out of
  their document on 2026-12-30. Do not reintroduce
  "every device must land on the same answer" as a reason to refuse a solver or a wall-time budget.
- **BOTH switch chords lay an ENTRY at the now-line and re-plan around it** (`SchedulerReducer.placeSwitchEntry`). It
  is an ordinary user-authored panel — `auto = false`, existence pin, built through the same two helpers the calendar's
  own "add" uses — so it is a fixed obstacle the fill plans around (`isSchedulerFixed`), it is a Calendar history unit,
  and it draws with the blue outline without the calendar knowing a chord exists (`calendar.md`).
  - `Ctrl+Shift+Alt+T` names the task; its entry is EPSILON long (`SchedulerDomain.SWITCH_ENTRY_MILLIS` = 1 s) and
    states *which task and when*, **nothing about how long**: the length is the scheduler's answer (below).
  - `Ctrl+Shift+Alt+Z` (and PRD §7's "Switch task") lays the **alternative** the rules name at the line on
    `[now line, now line + d]` with `d` fixed beforehand (`SchedulerDomain.ALTERNATIVE_SCHEDULE_MILLIS`, 10 min) — and runs the scheduler again with it.
    The engine hands the reducer the alternative its runtime cursor holds (`SchedulerIntent.ForceTaskSwitch.rules`,
    `RuleProgram.Cursor.alternative`) rather than letting it search the plan; a reducer with no engine reads the
    panels (`alternativeTaskAt`). Where the rules name nobody, the press falls back to the refusal below.
- **The seed does NOT grow; the request that rides with it is what makes the panel a usable length.** Without a
  `ForcedTaskStart` the seed is only a pre-placed block, and the best continuation after a block need not be the
  same task. With it, the seed and the first run after it are ONE panel on the score's clock, so criterion 2
  charges its shortfall until the task reaches its minimum — the soft *Minimum Execution Time* goal, yielding as
  ever to whatever the timeline restricts.
- **Where the rules name no alternative, PRD §7 "Switch task" constrains the FIRST RUN, not the task.** The press
  records a `ForcedTaskSwitch(task, at)` and the fill hands it to the search as `refusedFirst`: the first run may not be
  that task while anybody else may run, so the refused task keeps its lag and its share and is an ordinary
  candidate again from the second run — and a task nothing can replace still runs. Do not give it a rule of its
  own, and do not put it in `schedulingSignature`: the press re-plans inside its own reducer, or dropping the spent
  marker would fire a second, un-refused re-plan. It stays live until **another task has actually been served past
  `at`** (`liveForcedSwitchTask`, read off the recorded past); the advance tick drops it then.
- **PRD §13 "start this task now" is the SAME lever from the other end.** The task cell's menu — and PRD §7's
  task picker (`Ctrl+Shift+Alt+T`, `shortcuts.md`), which is a second way of naming the task and not a second
  lever — records a `ForcedTaskStart(task, at)` and the fill hands it to the search as `forcedFirst`: the **first run it
  places** is that task — served like any other run, so only that run is the user's answer. Same liveness predicate as the refusal
  (`liveForcedStartTask`: outstanding until another task has been served past `at`), same reason it is not in
  `schedulingSignature`, same drop by the advance tick. Offered on a **placeable** task only — a leaf still in
  the tree, `SchedulerDomain.isPlaceableTask`, which is the one predicate the reducer and every menu raising
  this intent ask; asking for a task clears an outstanding refusal *of that same task*.
- **EVERY rule the fill makes also names WHO RUNS INSTEAD** (`TaskPanel.alternativeTaskId` +
  `alternativeSpans`, `SchedulerDomain.alternativeTaskAt`). *"The returned set of rules must also give for every $now line$ the task that must be scheduled if
  the task scheduled by the scheduler can't be scheduled now."* The answer is the next-best first run of the
  decision asked where the run starts (`ScheduleOptimizer.Evaluation.alternativeTo`), and where it changes inside
  the run, the instant it changes (bisection to a second, `alternativeSpans`; the probes look one run deep — probes
  as deep as the decision nearly doubled a week's fill, 103 → 182 ms in `PerfBenchmarkTest`) — named on the FINAL runs, after the
  improver. Three more things it is: **null where there is nobody** — a stretch only one task was allowed in, "the
  same task again" being no answer at all; **derived, never persisted and never synced**, recomputed in full by
  every fill exactly as the panel is; and read at an instant, never per panel.
- **PRD §7's refusal IS the requirements' use of that answer**, not a second mechanism. *"A program would simply
  read the rules, set this new task starting at $now line$, and run the scheduler again."* Both come out of one
  ranking of first runs (`Evaluation`): `choose(refused = …)` and `alternativeTo(…)`. Do not let the two drift
  into two answers.
- **Do not answer a break by re-planning per tick.** What a run gives up to one is read by the one rules-reading funnel
  (`SchedulerDomain.atLine`, its overload taking the breaks ahead of the line): a run does not hold where a break
  ahead **refuses** its task — not where one merely covers it. The break is a rule parameterized by the line
  (`]line, line + d]`), so it is read with the rules, wherever it stands when asked; the stretches the fill itself
  placed under a break are `heldAtLine` on the run (below). The plan itself is built around the breaks of the line's PROBABLE path (`breaksTheLineWillMeet` —
  the breaks the calendar draws, `screen-breaks.md`, user rule 2026-12-01).

### The rules are read by a forward cursor

→ ADR 0017.

- **The runtime never scans, sorts or searches the timeline.** As the line moves, the one interpreter
  (`SchedulerEngine.interpretTo`, called by the advance tick, by the cue sweep at the instant it armed itself for,
  and at every journey step) compares the line with the next armed trigger and does nothing before it. Two parts:
  - **the task side is compiled** into sequential branches with their trigger boundaries (`RuleProgram` — the work
    panel holding each piece of the timeline, the alternative the rules name there, where a plan panel ends, the
    wind-downs, the reminder tags) whenever the scheduler returns a new set of rules (a new panel list), and read by a
    forward cursor (`RuleProgram.Cursor`) that only ever steps forward;
  - **the three screen breaks are a state machine** (`BreakMachine`, `screen-breaks.md`): its next transition is the
    trigger, and a mode edge and a history rewrite are triggers of their own.
  Compiling is the scheduler's side, done when the rules change, never on a tick. **Do not add a per-tick reading of
  `state.panels`, of the pause history or of the environment to the runtime**; a question the line asks goes to the
  cursor or the machine.
- **The set of rules output is WRITTEN the way it is read** (`SchedulerDomain.describeScheduleRules`,
  `ScheduleRulesOutputTest`; 2026-10-08, after an outside reader took the first wording for four violations of the
  requirements). The pieces of the main plan are **sequential and never overlap** (what is laid over it is said in the same piece: "and with
it, run …") — the timeline cut at every edge of a run, of a
  break and of a change of alternative, the cuts the two cursors make; inside a break that refuses the run's task the
  piece is the break alone. The head states the **line's** mode: "on a break" while it stands in a break, whichever
  at-screen mode the class is named by. Offsets are **floored on both sides** of the line, so twenty seconds read
  twenty. A title two named tasks share carries the task's id. It is a rendering: nothing the runtime reads.
- **What ran is banked once a plan panel has ENDED or the tree changed** (the cursor's armed trigger, acted on by the
  advance tick: `elapsePending`), never by an `AdvanceSchedule` at every tick. A tree edit is a trigger too: a task
  that left the tree may not go on holding a panel (PRD §9). Banking stays on the tick's cadence: banked at the cue
  sweep's exact instants, a record reached the wire on a different side of the sync throttle and the heavy hour of
  `ServerQuotaTest` gained a round trip.

### What reaches the scheduler

Only three things: **pre-placed tasks** (pinned/manual panels), **the frozen past** (records, past panels, the
kept head on an extension) and **restrictive periods**. Nothing else, by any other route.

- **What an extension keeps is replayed whole, its pre-placed tasks included** (2026-11-18, `ExtensionHeadBlocksTest`):
  the history a fill starts from is the past up to the line, then the kept head up to where the fill starts — the
  scheduler's runs AND the user's pre-placed blocks inside it, each served by its task. Replayed without the blocks, a
  block between the line and the fill's start read as its owner not served where its target is the whole of the time:
  the fill paid it back right after the head (a 0.7 % task given 125 min after its 117-min block), and the next fill,
  reading the block as served, found it as far ahead and left time to nobody to bring it back (136 min).


- **Pre-placed tasks and restrictive periods can repeat for ever** (`TaskPanel.repeat`, `PanelRepeat`; the user, 2026-09-27:
  *"can be in infinite patterns"*): every N days at the same local time, optionally until an instant. The occurrences
  (`repeat/{base}/{k}`) are derived by ONE funnel, `PanelRepeats.expand`, wherever they are asked for — the fill (over the
  lags' replay window and past its search horizon, keeping in its answer only those around the line), the break funnel (over
  the walk), the calendar (over the visible span) —, each less what newer blocks take of it. They are `isRegeneratedPanel`:
  never synced, never in the signature — the pattern is, on its panel. What an edit of one says, and how a pattern stands among the
  other blocks: `calendar.md` § *The timeline levels*. `RepeatingPanelsTest`, `spec/RepeatingBlocksTest`.

- **A pre-placed block counts towards its task's share, ahead of the line as behind it** (2026-12-29, `docs/scheduler_score.md`
  § *The target share*): it decides who runs, never the targets. It never keeps its task away
  for more than 8 h (`ScoreModel.countedOfBlock`; `longTest` is red without it, and with a bound that grows with the task's period). The task may run on into its block or out of it
  (`ScheduleImprover.besideFixed`), and where a block is in sight of a bare line the instantaneous scheduler compares the
  tasks that may open (`InstantSchedule.bestOpening`): its ten seconds are definitive, so a wrong one costs the whole plan.
  **What comes before a block is laid back from it** (`BlockRhythm`; `docs/scheduler_score.md` § *Criterion 1*): the search from the
  line alone cut the run before it short.
- **A pre-placed block is a block OWNED BY A TASK, and a period reaches the walk by its KIND** — the two
  slots are not interchangeable, and a panel must never take both. `isSchedulerFixed` (= `TaskPanel.pinned`)
  is what fills the first; `fillSchedule` keeps every `isRestrictivePeriod` panel whatever its pins, which is
  the second. So a hand-drawn period carries the calendar's **existence pin** (`pins.existence` —
  `calendar.md`) and **not** `pinned`: `SchedulerReducer.derivePinned`'s period-aware overload is the one
  place that says so, and without it a dragged no-screen period would enter the fill as a pre-placed block
  owned by nobody, on top of the period it already is.
- **A drag or a resize on the grid IS the existence pin** (`SchedulerDomain.pinsAfterHandPlacement`). The
  gesture is the user placing a block, and an unpinned block is not something the fill keeps — so without it
  the drag became a user-authored *unpinned* panel, exactly the shape the fill deletes, and the re-plan the
  edit itself triggers undid it. The edit window's **Existence** switch is the same field from the other
  side: unpinning is what
  makes the fill stop seeing a panel, and `pinned` being in `schedulingSignature` is what re-plans.

- **A task's set of tasks reaches the scheduler as the credits of its `PlanTask`** (`PlanTask.credits`, from
  `SchedulerDomain.fulfilmentCredits` — transitive, best product, cycles cut). It is in `treeSignature`, so editing a
  set re-plans. Every scoring path must count a run's credits: the lag of a task depends on the runs of every task
  whose set holds it, so an incremental re-score that recomputes only the moved runs' own tasks is wrong
  (`ScheduleImprover.affectedBy`; `docs/scheduler_score.md` § *Sets of tasks*).

### The frozen past includes the block the line is STANDING IN

→ `docs/scheduler_score.md` (the rule the removed `side-dev/README.md` § *frozen past* stated): *"the schedule at `t < now line` never changes as `now line`
increases."*

- **A re-plan cuts the TAIL of the straddling task panel and keeps its ELAPSED HEAD**, truncated at the line
  (`fillSchedule`'s `kept`). Cutting the whole panel is what shipped, and the head went nowhere: the advance
  banks a panel only once it has *wholly* elapsed (deliberately, so an in-progress one stays a panel), so work
  the app had told the user it was doing vanished from the timeline on every rule change — and, because
  `pastPeriodsForTask` reads those same panels, from the frozen past the lags are replayed from.
- **WHOEVER PLACED IT.** The branch reads *a task panel the cut is about to take*, never *an auto panel*: the
  other panel the cut takes is one the user has just UNPINNED (`calendar.md`), and that is the
  one gesture whose whole purpose is to ask for a re-plan. Qualifying the head on `auto` deleted its elapsed
  half — the frozen-past rule breaking on exactly the press that invokes it.
- **The head is an ordinary auto panel** from there on, however it started (`auto = true` on the kept copy):
  the next advance banks it, `mergeSameTaskPanels` fuses it back with the tail (so it is folded into the merge
  input, not appended beside it — and it has to carry the same `auto`/`pinned` to fuse at all), it is behind
  the line so it is served history, never a pre-placed block, and it is no longer something the user placed, so the
  calendar stops outlining it as one (`SchedulerDomain.isUserPlaced`).
- **The run the line is in the middle of CONTINUES; it is not re-picked, and it has no rule of its own.** The head
  is replayed as the run in progress (`ScoreCursor.run` / `runLen`), so a continuation that stops it short of its
  minimum pays its shortfall (criterion 2). **Both §7's refusal and §13's request override it**, because they
  decide the first run.
- PRD §10's continuous-effort credit (`scheduledSpanMinutes`) still answers for an effort the **records** alone
  carry; a resume never reaches it, so the two can never both shorten one slot.

### Resilience is the whole of "where may this task run"

→ `docs/scheduler_score.md` (the environment and its multipliers), `PeriodKinds`.

**A restrictive period is a start, an end and a KIND, and each task has a resilience to each kind: a
multiplier in `[0, 1]` on its priority percentage for as long as a period of that kind lasts.** `0` forbids
it there, `1` leaves it untouched, and anything between scales its share. Overlapping periods **multiply**,
so the strictest still forbids. There is no other mechanism, and adding a second one is the mistake this
model exists to prevent.

- **`Task.resilience` holds OVERRIDES ONLY.** An absent kind takes `PeriodKinds.defaultResilience`: `0`, except for the
  kinds that turn away only who needs the eyes — "no screen" and the layers, the break, and the kinds of the past ("looking 20 feet away", "no break") — which are `1`. Two things follow, and both are load-bearing: **a kind the
  user has just defined is added to every task at `0`** — a restrictive period restricts, so a new one turns
  everybody away until its own edit window hands somebody a value above zero, and it is why defining one
  still writes nothing to any task (absence *is* the default, which is also what makes a task created *later*
  carry the same answer) — and **"on screen" is not a flag**: it is exactly a `0` against `no screen`,
  read through the derived `Task.onScreen`, which is the one kind whose default has to be `1` or the
  off-screen task would be the one that has to say so. `doableDuringBreak` is gone: a break is a period of its own kind,
  like any other.
- **The built-in kinds** (`PeriodKinds.BUILT_IN`): `inactivity` and `sleep`; `no screen`, the app's name for `no "exhausting the
  eyes"`; `before bed`, titled "Relaxing without screen", which PRD §17's sleep schedule lays by itself (below); PRD §8's layer sentences `no computer
  unlocked`, `no phone unlocked` and the two said by hand; `looking 20 feet away` and `no break`, of
  the rules before 2026-12-27. The breaks are kinds beside them (`BREAK_KINDS`; one is laid, `screen-breaks.md`).
  **The stored name is the USER'S word**: the kinds were renamed out of the README's vocabulary so that the
  picker, the "edit…" chooser's row and the editor's heading are one word and cannot drift. The spellings a
  payload written before that holds are migrated on load, and the clipboard's are too
  (`PeriodKinds.migrateStoredKind`, the single reading of a stored kind name).
- **`inactivity` is the one kind a task has NO resilience to define**
  (`PeriodKinds.isResilienceEditable` — the single predicate, applied by the edit window's row loop and by
  nothing else). It accepts nobody by its own name, so its multiplier is always `0` and there is nothing
  there for a task to choose; the window shows
  no row for it and writes no override. That is a rule about the **window**, not about the model:
  `resilienceFor` still answers for it everywhere (that is how a grey period refuses everybody), and an
  override an older payload wrote is still honoured on decode, on the wire and in the walk.
- **A task a period leaves at `1` is UNAFFECTED by it, not confined to it.** The app used to confine an
  off-screen task to no-screen periods; a period can only multiply what it covers and says nothing about the
  timeline it does not, so the model cannot express that and no longer does.
- **`Task.DEFAULT_RESILIENCE` (a new task is on screen) is a default for a TASK; `defaultResilience` is a
  default for a KIND.** They are different questions. The clipboard writes the difference between the two,
  which is why an ordinary task's copy says nothing about a screen (ADR 0012).
- **The account's own kinds are `SchedulerState.periodKinds`**, defined by the **`+`** in the task edit
  window's resilience section **and by the calendar's add window** (`PeriodKindField`, same `AddPeriodKind`
  intent — a second door, not a second rule). The three built-ins are never in that list;
  `state.allPeriodKinds` is the one reading of "every kind a task can be resilient to". Removing a kind takes
  every task's override and every panel laid with it.
- **ONE INTENT LAYS A PERIOD OF ANY KIND** (`AddRestrictivePeriod(kind, start, end)`), reached from PRD §8's
  single "add…" entry. There is no per-kind intent and no per-kind menu entry: a kind the account defined is
  a period exactly as `no on-screen task` is, and two intents covering two of the kinds meant a third had no
  way onto the calendar and the two copies of the lay/trim/strip sequence were free to drift. Nothing in the
  reducer branches on the kind — the title is `PeriodKinds.periodTitle`, the two legacy flags are
  `PeriodKinds.legacyNoScreenFlag` / `legacyInactivityFlag` (written only for the two kinds that HAVE one:
  setting a flag that stands for another kind is a second, disagreeing statement of what the period is), and
  what the period DOES is its refusal (below).
- **"MAY THESE TWO SHARE A STRETCH" IS ONE QUESTION: does the period refuse the task** (`SchedulerDomain.periodRefuses`:
  resilience `0` to its kind, or to one it brings, `PeriodKindConfig.kindsOf`: the break turns away who needs the eyes through "no
  screen"). It is what `resolveScreenOverrides` trims by in both directions and what
  `stripRecordsUnderPeriod` clears the record by, so the four cases the code used to enumerate ("an on-screen
  task panel overrides no-screen periods", "a grey period overrides every task panel", …) are one sentence
  that also answers for the kinds that have no flag. Do not re-spell them.
- **`TaskPanel.periodKind` IS PERSISTED AND SYNCED** (`PersistedPanel.periodKind`). It is authoritative — the
  user chose it — and for a kind with no legacy flag it is the panel's ONLY statement of what it is, so a
  period of one written without it decoded as a block of **work**. A payload that predates the field decodes
  to blank and `restrictiveKind` heals it out of the flags exactly as before. It is in `schedulingSignature`
  too, in place of the two flags: read off those, re-kinding a period re-planned nothing.
- **What a device's lock or a mode changes is at the chip** (`PlanInEachModeTest`,
  `screen-breaks.md` § *The user's modes*). A night, the hour before bed and a "no screen" period stand whole over a line at a
  screen: a task that needs the eyes is neither planned, drawn nor recorded there. The plan is made as if the mode at the chip
  lasted (`SchedulerDomain.plannedWithoutEyes`): under one that asks for a kind of screen task, the tasks
  of that kind (`tasksOfMode`); with every screen off the planned task carries on. Gone since 2026-12-12
  and not to come back: the mode-1 retraction, the branch of runs held for a line reaching bedtime at a screen (`line/`
  panels, dropped by `decode`), the away cover, the policy laid at a flip.
  - **A rule-laid period does give way to a task panel the USER placed** that refuses it (`giveWayToPlacedTasks`).
  - **A run laid across a break that refuses its task stays ONE panel** (`TaskPanel.heldAtLine`): the fill records on it
    the stretches a break ahead refuses, and ONE funnel reads them — `SchedulerDomain.atLine` — for what is drawn and
    what the calendar locks on. Cutting the run into panels at every break fragmented the plan (a run through a 20 s
    look-away became three). Derived like every auto panel, persisted locally with the plan.
- **The period before bed is as long as the schedule says, and is TITLED "Relaxing without screen"** (the user's
  text of 2026-12-27; "No screen before bed" before; `SleepSchedule.beforeBedMinutes`, `SchedulerDomain.beforeBedMillis`, `SleepScheduleEditTest`). An hour
  by default, `0` lays none, half a day at most. The KIND keeps its name, `before bed`: resilience values, drawings
  and combination rules are stored under it, so only `PeriodKinds.periodTitle` changed — the places that show a
  kind's own name (a period's edit row, the resilience lists, the set of rules output) still read `before bed`.
  `BEFORE_BED_MILLIS` is the default length and nothing reads it as THE length any more.
- **The night's three times are ONE night said three ways** (user rule 2026-10-09; `SchedulerDomain.NightTime`,
  `minutesBeforeWake`, `SleepScheduleEditTest`): wake up, go to bed, stop screens — each the wake time less what
  precedes it. Stating any of them (`withNightTime`) moves the whole night; none changes the sleep time or the length
  of the period before bed, which have fields of their own. The goal the wake time drifts toward is said as the same
  time (`withGoalNightTime`). Stored still as `wakeMinutes` / `goalWakeMinutes` and the two lengths: nothing new.
- **The goal may have a DATE, and it is the day of ONE night said three ways too** (user rule 2026-10-13: *"If the
  user sets 13/10/2026 for go to sleep goal field which is at 22PM, and sleep time is 7h45min, then the date field of
  the wake up goal field is set to 14/10/2026"*; `SleepSchedule.goalWakeEpochDay`, `goalNightEpochDay`,
  `withGoalNightDay`, `SleepScheduleEditTest`). ONE day is stored — the goal night's WAKE day — and the field shows
  the day of whichever time is chosen; typing a goal time keeps the day beside it. **A dated goal is reached ON that
  day** (`effectiveWakeMinutes`): the wake time goes evenly from the anchor day's to the goal's, a whole minute at a
  time and never past it, the goal's from then on, and at once where the date is not after the anchor. **No date is
  the drift it always was** (15 min every 2 days) — a payload written before the field reads exactly as it did.
- **Editing the sleep schedule runs no fill in the reducer** (anomaly 2026-10-09: the fields froze under the hand).
  `reduceSetSleepSchedule` commits the edit and returns; the schedule is in `schedulingSignature`, so the engine runs
  from scratch for it off the UI thread after its debounce. It refilled in line until then — a fill with its search,
  once per text that read as a time — and the engine re-planned for the same change anyway. Do not put it back to make
  the night "take effect right away": the calendar keeps the previous set of rules until the scheduler has one.
- **PRD §17's wind-down is a KIND, not a rule: `before bed` (`PeriodKinds.BEFORE_BED`).** The hour before
  each §17 bedtime is covered by a period of it (`SchedulerDomain.beforeBedPanels`, derived from
  `sleepPanels` so the hour drifts with the wake time it is measured back from). The hour is empty for the
  one reason any period empties a stretch — every task's default resilience to the kind is `0` — and a task
  given a value above zero works through it. It used to be a hard-coded extension of the sleep obstacle,
  which is precisely the second mechanism this model exists to prevent; do not put one back. Three things
  it is not: it is **not** `no task allowed` (a task may be given a value for it, and the edit window offers
  a row); it is **not a no-screen period BY NAME** (`PeriodKinds.isLayerKind` is false, its default stays
  `0`); and it is **not** the
  user's, so it cannot be defined again or deleted (`isUserDefined` gates both, and an older payload's
  user-defined kind of that name collapses into it on decode, overrides intact).
- **THE BREAK BRINGS "no screen"; A NIGHT AND THE HOUR BEFORE IT BRING NOTHING** (the text of 2026-12-27: *"sleep" → no task*, and every
  task → no "relaxing without screen"). What a kind brings is a **COMPANION** — *"periods always present when this period is present"* — a combination rule (`PeriodKinds.DEFAULT_COMPANIONS`,
  `DEFAULT_COMBINATIONS`, read through `PeriodKindConfig`), transitive, editable. A list an older build saved is read with the
  rules of now where it held the defaults of then, and as it is where the user changed one (`PersistedPeriodCombinations.awayFromScreen`, `healedCombinations`,
  `PeriodCombinationsTest`). **`no screen` no longer carries the two layer periods** by default, so
  nothing hatches a layer unless the account says so. **Work is not recorded over a night or its hour** by a question of its own
  (`SchedulerReducer.nightsOf`): they no longer bring what did it. Companions reach everything
  through ONE funnel, `SchedulerDomain.companionPeriods`: the scheduler and the recurrence bars (via
  `restrictivePeriodsOf`, the fill's `dynamicBase`/`restrictions`), the record bank
  (`assertedNoScreenRanges`). Per kind it subtracts the spans a period of that very kind
  already covers, so a fractional resilience is never squared. Never lay a companion panel. **Whoever builds
  periods outside `state.panels` must hand them to `companionPeriods`/`restrictivePeriodsOf`/
  `projectedSleepPeriods`** — the fill's `dynamicBase` (the hours are laid by that very fill, not kept) and the
  calendar's display environment (projected past the horizon). Mapping a period to a `RestrictivePeriod` by
  hand drops its companions: that is exactly how the next wind-down hour once went un-rested.
- **A KIND may ask to be told of its periods AHEAD** (user rule 2026-10-15: *"Add configurations in the restrictive
  periods that allow the user to get a notification at x time before the period. By default, the 'hour before bed'
  period sends a notification 20min before and 1min before."*; `PeriodKindStyle.notices`, `PeriodNoticesTest`). Per
  kind, a list of leads (whole seconds, each once, in the user's order) beside its drawing: an override in
  `periodKindStyles`, so one sync row per kind and one `SettingsDelta` per edit (`SetPeriodNotices`), the default in
  `PeriodKinds.defaultStyle` — `before bed` 20 min and 1 min, an eye break 30 s (2026-12-30), every other kind none. A row written before the field
  reads as the kind's DEFAULT, never as none. Edited in the period's Search actions ("Notifications before"). The
  instants are compiled with the rules (`RuleProgram.noticesOf`, keyed on the panels AND on `periodKindStyles`, so a
  new lead re-arms without a re-plan): `start − lead` for the start of every STRETCH of the kind among the plan's
  periods — periods of one kind that touch are one stretch, or the second would be announced from inside the first.
  **An eye break the machine lays is in no plan**: the engine asks the machine for the next one (`SchedulerEngine.breakNoticesAhead`),
  tells nothing of one already due, and, a break being a cue about the screen, nothing on a locked device (`BreakWarningTest`). A
  period's own kind only: a companion it carries is not announced for it. The wind-down at the hour's own start stays
  as it was (next rule but one).
- **The wind-down periods are DERIVED, like the sleep windows they come from.** `before-bed/{wake day}`
  (`BEFORE_BED_PANEL_ID_PREFIX`) is cut and regenerated by every fill, is an `isRegeneratedPanel` (so it is
  out of the sync fingerprint and out of `schedulingSignature`), and the calendar draws it as a grey band
  with **no Edit and no Remove** — there is no object of its own behind it. The **cue keys on the period's
  own start** (`SchedulerEngine`'s `windDownInstants` reads the panels the fill laid, never a second reading
  of the sleep schedule), so the notification and the band cannot disagree.
- **A period is an OBJECT; what was its window is the Search window holding it** (user rule 2026-10-01: the period
  edit window was removed, `popups.md`). A resilience row's **✎** opens it — *one kind, every task*, where the row is
  *one task, every kind*. Its actions: its combinations, its drawing (one drop-down field, `ChoiceDropDown`),
  **Delete** (`RemovePeriodKind`, only for a user-defined kind — the one place a period is deleted, because it is the
  one place a period is an object) and **"Search its tasks"** (user rule 2026-10-01): it opens a Search
  window of the tasks alone, its "Schedulable" filter on yes, its actions' filter on the resilience action and that action's period field on this
  period (`SearchDomain.resilienceSearchConfig`, through `openNewWindow`, so asking twice brings the same window
  back). The list of every leaf with a check box and a percentage it replaced is the Search window's job now. The
  action writes the added **schedulable leaves** only (`SearchDomain.addedLeafIds` — a parent task is never placed,
  so a value on one is a number nothing reads) through the **one** intent `SetPeriodResilience`, so one value over
  twenty tasks is **one** history unit — never a fan-out of `SetTaskResilience`.
- **A panel's kind is `TaskPanel.restrictiveKind`**, the single reading of `periodKind` and the legacy
  `noScreen`/`inactivity`/`sleep`/`screenBreak` flags. A payload written before kinds existed is healed from
  those flags on decode. **Ask through it, never through the four flags**: a period of a kind that has no
  flag — `before bed`, or one of the account's own — is a period too, and spelling the flags out said so only
  for the four that have one (that is why the reducer's `isTaskPanel` is `!panel.isRestrictivePeriod`).
- The score reads each task's **multiplier** `μ_i(t)` — the product of its resilience to every kind covering
  `t` — and its local share is its priority times `μ_i` renormalized over whoever may run. That is what makes a
  multiplier mean "this fraction of the percentage for as long as the period lasts".
- A deprivation is **fractional**: a resilience of `0.4` deprives a task of `0.6` of its multiplier there, and the
  compensation it buys is that fraction of a flat refusal's.
- **The compensation fades over ONE constant length, `λ` = `ScoreModel.COMPENSATION_LENGTH_MILLIS` (4 h of
  schedulable time), never over `τ_i`.** `λ` sets both how far a blockage's repayment reaches and how much a long
  one can buy (`π_i(1−π_i)·λ` of extra presence per side), so a 48-hour blockage buys barely more than a 24-hour
  one. Tied to `τ_i`, it made the repayment depend on the minimum time and shrank it to minutes (2026-09-19).
- **NOBODY ONLY WHERE NO TASK MAY RUN** (user rule 2026-11-18: *"The deep search is worse than the instant schedule.
  Fix it."*; `ScoreModel.choicesAt`, `permitted`, the MIP's slot constraint). Until then (2026-09-29, when
  `docs/scheduler/scheduler requirements.md` dropped § *No idling*) nobody was a decision the score priced beside every task, and
  the search took it wherever every candidate would overshoot its own small lag by its minimum — 5 % of the simulations'
  time — while the instant schedule, which never does, divided the time better. Nobody is now what a stretch no task may
  run in holds, and nothing else: `ScoreModel.IDLE` is still a run (a stretch every task is barred from), reported as
  `ScheduleFill.Result.idle` → `SchedulerState.plannedIdle`, and a seed with a gap where a task may run is cut there
  (`legalPrefix`). `IdleDecisionFillTest`.
- The screen breaks and a period nobody may run in **suspend** a panel rather than cutting it (PRD §15/§17) — they are not on
  the schedulable clock — where a stretch somebody ELSE may run in cuts it. That is about the panel's length, never about
  whether anything is placed: who may be in a break is given it afterwards (`InTheBreaks`, `screen-breaks.md`).

### The plan is held to the rules, the task tree and the breaks

`fillSchedule` makes a plan, reads what it leads to, and makes it again until it stands. Nothing published breaks a rule.

- **What the plan is held to**: the user's rules read on the plan itself (`UserRules.outputs`, `heldToUserRules`; `docs/user-rules.md`),
  the breaks its runs give (`heldToItsBreaks`, `screen-breaks.md` § *The breaks and the plan read each other*), and the task tree
  (`TreeConstraints`; `docs/general/directed graph.md`: two of one category sub-list, a parent with one of its children, a task
  with one of its parents). Only an account that has such a thing pays for it: `UserRules.readTheLine`, `hasLeafOffScreen`.
- **A pass is a whole plan** (`Making.plan`). What the rules ask of the plan so far (`UserRules.Asks`: settled, taken, withdrawn) is
  given to the next one as periods; after a few passes the plan is held to what it was asked already (`USER_RULES_HOLD_FROM…`), so
  that two rules answering each other do not turn for ever. The number of passes is capped; a plan that did not settle is
  published with what it breaks left to nobody, and logged (`user rules: the plan did not settle`).
- **What was kept in passing is given back**: a plan settled with somebody held out of a stretch (`held`) is laid once more without,
  and that is kept where it settles with less against the rules, or as little and more at work. The passes go on as long as each
  settles the line further, up to a cap (`BREAKS_PASSES_MOST`).
- **`stands(plan)` is the one test**: the searched plan, the joined one, a peer's and the repaired one all pass it or are not used.
- **The breaks and the hour before bed are placed by the rules read without them** (`UserRules.Outputs.underTheBreaks`): what a rule
  demands keeps them out (`keptOut`), as a block placed by hand does, and what it asks because of a run of the plan never does — the run
  draws back (what is proposed for the goals is ignored there). A break whose own demand cannot be begins
  later (`unfit` → `PeriodKinds.breakNotFromKind` → `Spec.notFrom`, a mark that refuses the START only: the rest a break is moved back
  to goes through it); of two breaks, the later moves. Right after something is the next millisecond: from that very position on, it went
  back by one at each reading. And whom a break asks for AROUND it is no rest it could be put in (`breakPausedKind`), or it would follow
  its own demand from place to place; in its own place, they are a rest like any (2026-12-30, `RandomAccountsTest`).
- **Read once, told once**: a pass is no plan the app shows; the sinks (the run's report, `idleSink`) hear of the last one alone.
- **A rule that can never hold is refused when it is written** (R71, `UserRules.check`), and an edit whose rules cannot be read in
  time is refused with it (R96, `SchedulerDomain.userRulesComputeInTime`, `EditRefusal`).
- **Tests**: `spec/UserRulesTest`, `spec/RulesHoldOnThePlanTest`, `spec/RulesLeaveNoHoleTest`, `spec/EditsThroughTheRulesTest`,
  `spec/TasksThatNeedNoScreenTest`, `spec/TreeRulesInUserRulesTest`; and accounts drawn at random, with and without rules, each planned,
  drawn and held against the English text by a judge that shares no code with the app: `spec/RandomAccountsTest`
  (`-PaccountSeeds=<n>` for more, `-PaccountSeed=<seed>` for one, drawn).

### Tasks at the same time: the lanes

User 2026-12-28 (`docs/general/directed graph.md`; `TaskLanes`, `SchedulerDomain.laidOver`, `TaskLanesTest`).
- **The main plan is one task after another, and knows nothing of what is laid over it.** Its tasks are `mainLeaves`; everything that
  reads "the plan" reads `isPlanRun`. What is laid over it has ids `auto/over/…` (`isLaneRun`); a reader that wants every run the
  scheduler placed (the drawing, the past, the edits, the rules) reads `isScheduledRun`. A new reader picks one of the two.
- **A lane is laid again with every plan**, from it: only the main plan is handed on, adopted, searched and compared.
- **`DAG.md`'s priorities are read per sub-list**: the tasks of one keep each other out and share the time they are given, less what is pinned
  among them and under them (`Under.freeShare`, `neededBy`).
- **The graph with the fewest nodes says what time that is** (`docs/general/directed graph.md`; `TaskDag`, `TaskDagTest`). Of the groups of tasks under
  one parent, one is right under it. **A sub-list is on every branch from its parent** (user 2026-12-31: *"any branch from a node P has at one
  point this exact sub-list"*): each other one stands under every end of what is there (its hosts) and shares the whole of the parent's
  time, so the example's E is 0.5 (it was 0.2 while a sub-list stood under the fewest hosts that held it). Fewest rows first, then the
  highest priorities, the lowest first, then the lowest levels. It gives priorities and never constraints: D may still be on the line during C.
  A parent with one group is not in it, so it costs an ordinary account nothing. Its steps are counted (`CategoryDag.workFor`); "new
  calculation round of the category DAG" in the root row's menu gives it eight times more (`TaskDag.ROUND`, a row among the sub-lists that
  names no element).
  **Agent readings**: rows count, not elements; an element's children stand under each of its rows; tasks in no sub-list are one group, still
  share (user 2026-12-28) and are asked on no branch, so stand under the fewest hosts; a task with several groups of its own is an end, what
  stands under it being beside those; where no order is possible (the pinned priorities, the lists) each group stays right under the parent;
  ties go to the first by id.
- **What must not be above, below or between** (`GraphRules`, 2026-12-31): the "anti-category" and "anti-sub" lists of an element and the
  "forbidden mid-node" list of a sub-list, one synced `GraphRule` row each. An edit that puts an element under what a list keeps it from is
  refused (`GraphRules.settle`, the one place, after every edit); the graph chooses no order they refuse (`TaskDag.mayStand`).
- **A task whose formula says "or" is planned during either** (2027-01-02, `GraphFormulas`; `task-tree.md` § *The formula of an element*): its places are those of `Under.eachOf`, as for
  a sub-list of several nodes. `TaskLanesTest`.
- **A task allows no other descendants than those it must have, unless the user says so** (`docs/general/directed graph.md` § *Task trees default values*:
  "checked by default"; `GraphRule.Kind.AllowsOthers`, no row while checked; `Under.guestsFor`, the one place). Unchecked, it takes in every task
  that can stand right under it: its categories are all above it there, and a sub-list, a list of the graph or a loop does not keep it out. Each
  stands there **beside** where it was, shares the task's time with its other children, and one that is pinned keeps its priority.
  **Its characteristics** say which (`GraphRules.CHARACTERISTICS`, one row per element named): what a task must have, or not have, above it and
  below it, any elements, all of them holding. Read by where the task stands without the one that takes it in; kept, and without effect, while the option is
  checked. A task that comes in brings what is under it whatever that matches: it needs to be there.
  **Agent readings**: what stands under another it comes with is not repeated beside it; a task that holds a sub-list takes none in (*"with no
  other elements in the sub-list"*); of two that would take each other in, the highest does, then the first by id; a task that needs several
  categories at once stays where they meet. It says what time a task is given, never that it must run during the one that takes it in.
- **A list of the graph refuses what it describes as well as what it names** (*"a node can be referenced by elements, but can also have lists for
  ascendants or descendant it must or must not have"*; `GraphRules.described`: one description for each "never above", "never below" and "none in
  between" list, its characteristics the four of `CHARACTERISTICS`, all of them holding; none, and it refuses nothing). The tasks that match become named ones
  before the DAG reads the lists (`OfTasks`), so there is no second path; a match changes the plan's signature by the hosts it moves.
  **Agent readings**: **writing a description is never refused** — it is written one list at a time and says too much until the last — and what
  breaks it already is said beside it and left (`brokenOf`); an edit after it that puts there one more is refused, whether it moves the element or makes it match. The root
  of all trees is never described: it is above everything.
- **A sub-list's node P is a category all its members have** (`ElementCategories.associatedTo`), never stored beside them: what joins the
  sub-list gets it. The direct parents and children of an element are its places in the tree (`ElementTree`).
- **A sub-list of several nodes P is under each of them** (*"any branch from a node P has at one point this exact sub-list"*;
  `GraphRule.Kind.EachNode`, a row per node beside the category links; `Under.eachOf`, the one place). Its tasks are given a part by each node and
  are laid over ONE of them (`Lanes.needsOneOf`), where the categories given task by task are all there at once (user 2026-12-28), as they stay
  without those rows: an account written before is read as it was. A branch that has the sub-list by a lower node gets it once (`TaskDag.hasIt`), and what
  holds a sub-list never stands under it. **Agent readings**: another category of its tasks must be above a node for it to count; a pinned
  priority is shared evenly among the nodes; which of its tasks is during which node is the plan's to choose, the parts being priorities and no constraint. **Not held**: nodes in two sub-lists that must themselves stand one under the other stay side by side, the graph
  having one place for a group whatever the branch; nodes that are no tasks are drawn as categories are.
- **A task that arrives beside tasks of a sub-list joins it** (user 2026-12-29; `SiblingsAsSubLists.afterEdit`, run after every edit, undo
  and redo included, since a tree's undo says nothing of the sub-lists). An only child starts one; beside tasks the user took out of theirs it
  stays in none.
- **Only a category sub-list keeps tasks apart** (user 2026-12-28, of children in no sub-list: *"No, they can overlap"*;
  `TreeConstraints.apart` is the one answer): two of one sub-list, or under two of one. Those in none share their parent's time among
  themselves and are still planned one after another while their parts fit in it — nothing scores better — and the ones that do not fit go in
  a lane more (`beyond`). Their parent does not need them: the main lane is a sub-list's where there is one. A task under no root is kept
  from all others.
- **The sibling tasks of the tree make a sub-list of themselves, read off the tree and never stored** (user: *"Yes, convert them"*, 2026-12-29;
  `SiblingsAsSubLists`, `SiblingsAsSubListsTest`): an account written before has the calendar it had. Stored are the sub-lists the user made and
  the tasks they took out of one (`out/…`). Stored whole, every new task sent them all again and a heavy month was over the egress budget
  (`ServerQuotaTest`). The siblings of a task under several parents are all in one sub-list.
- **A task needs ALL its categories** (user 2026-12-28), and one of its direct parents. A category is planned itself, unless what is
  under it alone takes its whole time, or it is a tree's root (`Lanes.groupings`).
- **A task that needs the eyes is laid only over one of the plan's that does**: the breaks are placed on the main plan alone.
- **The user's rules hold on what is laid over**: the runs under a lane are read as there already (`UserRules.Item.laid`), and a run
  that makes a rule ask what cannot be leaves (`refusedWith`).
- **An account with no such category nor sub-list never enters this path** (`TaskLanes.any`).

### What a line crossed of a period, in an older build

Until 2026-12-12 a line at a screen took from a "no screen" period what it crossed of it, kept beside the stored panel
(`SchedulerState.periodCrossings`, local-only). Nobody writes one now; those an account holds are still read, wherever
periods are (`SchedulerDomain.afterCrossings` / `statedPanels`), so its past stays as it was drawn. A period stated again
starts afresh (`PeriodCrossing.sinceMillis`). `PeriodCrossingTest`.

### Simulations: the scheduler is tested on chaotic accounts, in two tiers

`shared/src/jvmTest/.../simulation/` (`ScheduleSimulation`, 2026-10-06). A scenario is a SEED: an account of N tasks
with random weights, minimum times and resiliences to K period kinds, a timeline crowded with periods, nights and
pre-placed panels, lived through for days through the app's own reducer (`RefreshSchedule`, then `AdvanceSchedule` +
`ExtendSchedule` step by step, a rule change being its intents and the re-plan they bring). What is asserted is
measured off the RECORDS the walk banked, against targets the harness computes from the requirements alone — never
off the scheduler's own score, so a fault in the score model cannot hide behind itself.

- **Two tiers, and which changes owe the long one.**
  - **Fast** — `ScheduleSimulationTest`, in every `:shared:jvmTest` (so in `checkChange`): ten tasks, a week, with and
    without rule changes. Seconds.
  - **Long** — `ScheduleSimulationLongTest`, `./gradlew :shared:longTest` only (its tests skip themselves anywhere
    else): 60 / 120 / 200 tasks, two to four weeks, unchanged / a minor change every week / an upheaval on the way.
    Minutes to hours. `-PlongScale=0.25` shrinks the accounts, `-PlongSeeds=1,2,3` lives each under several seeds.
    **Run it before reporting done any change to what the scheduler ANSWERS**: `ScheduleScore.kt`,
    `ScheduleOptimizer.kt`, `ScheduleImprover.kt`, `ScheduleSearch.kt`, `ScheduleFill.kt`, `MipScheduleSolver.kt`,
    the fill and the advance in `SchedulerDomain.kt` / `SchedulerReducer.kt`, `PeriodKinds.kt`'s multipliers, and
    the score's constants. A change to the UI, the sync or the break cues does not owe it.
- **Hard constraints have one level: none is ever broken.** No task ran in a period it has resilience 0 to, or inside
  another task's pre-placed panel; no two ran at once; no stretch of banked record was gone a step later (the frozen
  past). These hold today on every scenario run.
- **The division of the time has two levels** (`ScheduleSimulation.GOAL` / `TOLERATED`), and the gap between them is
  the scheduler's open debt.
  - **What the simulations found the day they were written, and what answered it.** The plan left 3 % to 31 % of the
    schedulable time to nobody on a ten-task account (15 % on eight tasks with nothing laid at all, one gap of three
    hours), and a task with a short minimum time and a large share got down to 0.63× its lower target — about half on
    a sixty-task account. Search time did not move it, nor the balance of the two criteria. The cause was in the
    score itself: a lag was counted in bare minutes, so the same relative miss cost 81 times less on a 5-minute task
    than on a 45-minute one. **A lag is now counted in the task's own minimum time** (`ScoreModel.lagWeight`,
    `docs/scheduler_score.md` § *Criterion 1*): the same accounts read 0 % to 5 % left to nobody and 0.88× at worst.
    That is a change of the DEFINITION, made because the definition was what missed the requirement — not a term
    added for the short tasks. Do not answer the next such finding with a floor, a boost or a special case for the
    tasks it names.
  - **Green at quarter scale since 2026-11-18** (user rule: *"The deep search is worse than the instant schedule. Fix
    it."*): nobody only where no task may run (`ScoreModel.choicesAt`), a lag remembered over `max(λ, τ_i)` and counted
    in `π_i·max(λ, τ_i)` (`ScoreModel.memory`, `docs/scheduler_score.md` § *Criterion 1*). 0 % left to nobody
    everywhere; least served task 60 tasks 0.94×, 120 tasks 0.77–0.89×, 200 tasks 0.77× / 0.54× (the ten days after the
    upheaval, tolerated 0.50×) / 0.82×; most served ≤ 1.22×. On one week filled in one fill the deep search now beats the
    instant schedule on two accounts of three (30 tasks 0.88× vs 0.82×, 50 tasks 0.81× vs 0.76×; 15 tasks 0.91× vs
    0.94×).
  - **Before that (history):** quarter scale (`-PlongScale=0.25`, seed 1) had never met `TOLERATED` on the 120- and 200-task scenarios (red on
    `ab3dd956`, the commit that wrote them: 0.73×). After the extension-head fix (2026-11-18) the week the first rules
    hold reads 0.74× (120 tasks, was 0.66×) and 0.69× (200 tasks, was 0.54×), 4.7–5 % left to nobody (was 6.4 %); the
    later weeks 6.6–11.8 % left to nobody. What remains, measured: the time left to nobody is chosen where every candidate
    would overshoot its own small lag by its minimum, and the short, high-share tasks it deprives forget the deficit
    within their own window (`τ_i` under an hour), so the score barely sees it — a question about the DEFINITION, open.
    A tried change that counted a panel holding a pre-placed block as whole (no shortfall) moved the figures both ways
    and was not kept.
  - **The search does worse than its own base policy** (2026-11-18, the 120-task scenario's week 1 filled in ONE fill,
    measured by the harness): the instant schedule (`InstantSchedule`, no search, 0.3 s) left 0 % to nobody with the least
    served task at 0.82×; the deep fill (30 s) left 5.1 % with 0.78×. What the search optimizes is not what the
    requirements measure — the score, not the search, is where the remaining gap lives.
  - **Tried and NOT kept (2026-11-18): remembering a lag over the compensation length `λ_i` instead of `τ_i`**, the lag
    counted in `π_i λ_i` (so a relative miss still costs δ² for every task). It removes the cause above — a lag no longer
    saturates at one minimum — and time left to nobody fell everywhere (0.3–8.9 %), the 60-task run and most later weeks
    divided better (0.84–0.89×), but the first weeks of the large accounts collapsed: 120 tasks week 1 0.74× → 0.62×,
    200 tasks days 0–20 0.69×/0.65× → 0.39×/0.34× (rare tasks remember an excess over `≈3τ_i` in a unit three times
    larger, so over-serving them became cheap). Counted in minimums instead, short-minimum tasks weighed up to
    `(λ_i/τ_i)² ≈ 30` times more and the long-minimum ones fell to 0.53×. A next attempt must keep the rare tasks'
    excess as costly as their deficit.
  - `TOLERATED` is today's behaviour with a margin: the tests fail past it, so nothing gets worse unnoticed, and
    every long run prints how far it is from `GOAL`. **Tighten `TOLERATED` when the scheduler improves; never loosen
    it to make a change pass.** A stretch that FOLLOWS a rule change is held to `TOLERATED_AFTER_CHANGE`: the
    the days after a change are divided away from the new shares (until 2026-12-19 a new rule state caught up on the
    past by design; it no longer does — tighten `TOLERATED_AFTER_CHANGE` once the long runs show the margin).
- **Two targets per task, and the truth between them**: its priority percentage of every instant it MAY run at
  (resilience applied — no deprivation repaid), and its percentage of all the time anybody may run in (every
  deprivation repaid). Compensation is bounded (`docs/scheduler_score.md`), so the service is owed between the two; a
  task whose lower target is under three of its minimum times over the stretch is not judged (one panel more or less
  IS the difference).
- **What the scenarios leave out**, so a green run says nothing about it: the sleep schedule (nights are laid as
  periods, so no time zone enters a seed), the three dynamic periods and the line's modes 2 and 3 (the walk is in
  mode 1 with no screen break), dated task trees, sets of tasks, quotas, and more than one level of tree.

### The best score, and what "as close as possible" means

→ `docs/scheduler_score.md` § *Degradation*, ADR 0001 § 12.

- **The passes over one score** (`ScheduleOptimizer.plan`): the rollout policy builds the continuation one decision
  at a time; the **seeds** compete (the plan being replaced, another device's plan — each cut to its legal prefix,
  completed, re-scored); `ScheduleImprover` lowers `J` of the whole continuation within `DEFAULT_IMPROVE_BUDGET`
  scored moves — of the **two** best continuations so far (`IMPROVED_CANDIDATES`), the lowest improved one kept:
  the best as it stands is not always the best improved (2026-11-28, the real account: the plan on screen won the
  seeds and lost improved, by 1.4 %; do not go back to improving one) — **and of the one fitted to the blocks ahead** (`BlockRhythm`,
  only where there is one), whatever it costs as it stands: taking its place among the two best made 15 accounts of 90 worse, by up to
  18 % (2026-12-30), and of what a held block's script says there (`Input.checked`), in nobody's place either; then, **only while
  the fill's `SearchBudget` lasts**, the exhaustive search and the platform solver;
  the alternatives are named on the result. No pass can move the plan away from the best score
  (`ScheduleImproverTest.the_improvement_never_worsens_the_score_and_keeps_every_constraint`,
  `ScheduleScoreTest.a_seed_that_scores_better_than_the_search_is_what_the_plan_returns`).
- **A move of the improver is not walked again** (2026-12-30): what a stretch of the timeline costs a task is a formula of the error
  it is entered with (`Stretch`, `ScoreModel.stretch`), so a move reads the stretches it leaves alone. Only a task with a goal of the
  user's, whose lag forgets, or one served by another's set is still walked (`hasStretches`). It changes no plan: the two are held
  equal by `ScheduleImproverTest.what_a_stretch_costs_is_what_walking_it_costs_whatever_it_is_entered_with`.
- **"If the best score is reachable in the time, it must be reached" is answered by `ScheduleOptimizer.certify`
  given wall time.** It starts from the best continuation so far and, when it finishes, the plan is **certified**
  (`Plan.certified`, `SearchReport`, shown on the History window's scheduler row as `SchedulerRunEntry.search`). On a
  real account it usually does not finish; the result is then the best found, and says so (`exhausted`).
- **The platform solver is resolved only for a fill given search time** (`ScheduleFill.run`): on the desktop that
  loads OR-Tools' native library, about a second once, which a display fill on the UI thread must never pay.
- **The platform solver runs only where the exhaustive search did not finish, and is never trusted.**
  `ExternalScheduleSolver` (desktop: `MipScheduleSolver`, OR-Tools SCIP over windows of the continuation) returns a
  continuation that `accepted` checks against every hard constraint and `score` re-scores over the whole
  continuation; it is kept only when `J` goes down. **SCIP does not stop at a small time limit** (a window given 1 ms
  took 0.7 s, 2026-11-21): a window is begun only while the budget can pay `MipScheduleSolver.windowFloorMillis`, what
  the windows that overran their limit cost on this device — else every step reaching it overran by most of a second. Measured 2026-09-17 (ADR 0001 § 12): it improves on the
  step-bounded passes only on small cases, where the exhaustive search finishes first anyway — keep it behind the
  exhaustive search, never in front of it.
- **The search never trusts a seed either.** A seed is a statement about OTHER rules or another environment: its
  prefix that breaks a hard constraint is cut (`legalPrefix`), and a seed whose first free run breaks §7/§13 is
  dropped whole.
- **`Fraction` → `Double` millis**, with the tie tolerance of `docs/scheduler_score.md` § *Ties*.
- **THE TARGETS ALONG THE TIMELINE ARE ONE EVOLUTION, MATCHED IN EVERY WINDOW** (2026-12-19;
  `docs/scheduler/scheduler requirements.md` § *expected result from a specific example*: the "presence ratio target
  evolution", matched "as much as possible in any windows"). `ScheduleFill.run` reads `ScheduleFill.RuleStates` as one
  `ScoreModel.Evolution` — every switch an edge, a moving stretch sampled in steps (`ScheduleFill.evolutionOf`) — and
  searches once under it: a window's target is the evolution integrated over it, so the plan before a switch already
  sees the windows crossing it. Each side of a switch matches its own targets clear of it, a new target is not caught
  up on the past, and inside a transition the shares follow the target integrated over each stretch
  (`RuleStateEvolutionTest`, `BreaksAndSlidingPrioritiesTest`). The model's tasks are the state at the start then any a
  later state adds; minimums and units are read at the start. Until 2026-12-19 each stretch was planned under the state
  in force there ALONE and a new state caught up on its frozen past (§ *Rule state input evolution*, removed from the
  requirements on 2026-11-12).
  - The timeline is **right-continuous** (`ScheduleFill.RuleStates`): of several keyframes on ONE date the
    last is in force from that instant — a discrete switch. Distinct dates blend linearly.

### One device plans

→ ADR 0015.

- **A RULE re-plan goes through `ScheduleCoordinator`, never straight to `dispatchProgressivePlan`**
  (`SchedulerEngine.replan`). The rule-change watcher, the task-tree boundary and the §7 switch turning on funnel
  there. Extensions (the horizon rolling, the calendar scrolling) stay local: they are cheap, and with a cycle they are
  an unroll. A journey unrolls the repetition of the rules held, and is planned by the instantaneous scheduler alone where
  what is planned reads the mode (`planJourney`, `screen-breaks.md`). A change of the mode asks for a run where who may be at the
  chip, or a break, changed (`answerModeChange`), or where a rule of the USER's reads it.
- **A run the program slept in RESUMES at the landing** (`docs/scheduler/scheduler requirements.md`: *"The rules
  generator must be able to resume its run after a program sleep"*, 2026-12-06). `reportTimeGap` first holds the run
  in flight (`holdRunThroughSleep`): it gets a new generation, so the step it was in — asked for a line the chip has
  since left — is abandoned by the reducer and writes nothing behind the chip, and it waits at `wakeGate`. At the
  landing (`resumeAfterSleep`) the run goes on: what it had placed is held to where the breaks are now
  (`StoredPlan.land`), it redoes the dropped step from the line and steps on at its pace, reach and work budget. Only a
  landing with no run in flight re-plans from scratch.
  `RunResumesAfterSleepTest`.
- **"Who is present" is asked when a re-plan is due, and at no other time.** No presence timer, no poll: the probe,
  the one-second reply window and the ten-second rules deadline are one-shot waits after that event. Adding a
  heartbeat to "know earlier" is the timer-driven traffic CLAUDE.md forbids, and it buys nothing the deadline does
  not already guarantee.
- **One decider per election.** The device that probes ranks the replies and announces; two probes for the same
  rules crossing resolve to the smaller election id. It announces to those who answered; when none did, to whoever does late. Never let each device rank on its own — they would hear
  different replies and elect different leaders.
- **The ranking is `PeerCapability.rank`**: present, kind, speed bucket, device id. A value that changes from second
  to second (CPU load) must not enter it, or the leader flaps between elections.
- **A device with no rules after `RULES_DEADLINE_MILLIS` (5 s) plans for itself**, and so does every device while
  the channel is not joined. No device is ever left without a plan because of another device. The deadline is sized
  to the requirements' pace: the engine's debounce (1 s), the probe window (1 s) and the deadline leave a first stage
  room inside the 10 s (`ScheduleCoordinatorTest.the_wait_for_a_leader_fits_inside_the_pace`); at 10 s the deadline
  alone used the whole pace.
- **A plan already held for these rules is DEFINITIVE as far as it is materialized** (requirements § *Progressive
  Calculation*, 2026-09-27). Rules taken in for the very rules a device already planned (it planned alone past the
  deadline, or took an earlier stage) keep its materialized head and are laid past it (`AdoptScheduleRules.keepHead`),
  and the leader answers a counter with an EXTENSION seeded with the other plan (`ExtendSchedule.seeds`), never a
  re-plan from the line: replacing either rewrote a schedule already published as definitive
  (`DefinitiveAcrossDevicesTest`).
- **The best score wins.** Plans made apart (offline, alone, past a deadline) need not agree. A device whose plan was
  made ALONE (`notePlannedLocally`, or `publish` with nobody to send to) answers the first rules of the next
  election with that plan (`PeerMessage.Counter`, once per election); the leader extends with it as a seed
  (`replanWithSeeds` → `ExtendSchedule.seeds`), so the two compete on the score under the rules in force NOW —
  after the merge, never each under its own pre-merge rules, whose scores are not comparable — and publishes the
  result, which every device takes in. A device that only took rules in never counters, so it cannot bounce
  (`ScheduleCoordinatorTest.a_plan_made_alone_competes_with_the_leaders_on_the_score_once`). The database merge is
  unchanged by this: which schedule won says nothing about whose EDITS win (`sync-and-accounts.md`).
- **Nobody else around, nothing sent** (`server-quota.md`). A device nobody is using plans for itself and tells no
  one. A device that has heard from no other device since its last unanswered probe leads alone: no probe, no
  announcement, no stages on the wire. A device announces itself (`RulesRequest`) when it becomes present AND
  whenever its channel (re)connects, and a present device with no rules to hand answers with a `Reply`, so the
  first re-plan after a device arrives is an election again. Whoever does not answer a probe is forgotten until
  it speaks.
- **A follower takes RUNS, never panels** (`AdoptScheduleRules` → `ScheduleFill.Input.adopted`): its own fill
  regenerates its sleep windows, breaks and periods and lays the runs through its own environment, so a stretch this
  device refuses is never given to a task. Rules are taken only for the follower's own `schedulingSignature`, and
  only when newer (`nowMillis`, then stage) than what it last took or planned.
- **A follower lays the leader's runs only when they are a legal continuation ON ITS OWN TIMELINE**
  (`ScheduleOptimizer.isLegalContinuation`, `SchedulerPeerProtocolTest`). The leader planned over its own
  environment: a period only the leader had leaves a hole in its runs that is no DECISION to leave the time to
  nobody — a peer's gap is ambiguous, so it is never laid (it is read as time left to nobody only as a seed, where the
  score judges it) — and a period only the follower has may refuse the task the leader put there (resilience `0`).
  Either way the follower plans for itself with the leader's runs as a seed — never lays them anyway.
- **The rules on the wire are derived and never stored**: a broadcast, not a row, and `AdoptScheduleRules` never
  pushes (`syncsToServer`). The channel is `realtime:scheduler:<userId>`, **private** — its RLS is migration
  20260916000000.
- **Not every step goes on the wire** (2026-11-18, `server-quota.md`): a run is about a thousand ten-minute steps to
  `now + 168 h`, and each message carries the whole plan, so a later one supersedes the earlier. A re-plan sends its
  first set at once, one once it reaches `PEER_RULES_REACH_MILLIS` (1 h) ahead of the line, one per
  `PEER_RULES_INTERVAL_MILLIS` (30 min) of wall time while it runs, and its last; an extension its last only
  (`SchedulerEngine.runProgressiveStages`, `publishStep`). A follower past what it was sent extends it itself, **at
  `q = 0`** (2026-11-30, `ScheduleCoordinator.following`: a device's `q` is spent only where the account elects it).
- **The in-reducer presses stay local** (§7 switch, §13 start, sleep-schedule edit, record removal).

### The rules are parameterized by the mode

`SchedulerReducer.tpMode` (`LineModes.atChip`: the switches that are on, and whether a device is unlocked) is given to every fill.
The default rules read it at the chip (`screen-breaks.md` § *The user's modes*); a rule the USER wrote may read it by name ("mode
rules", `domain/UserRules.kt`: the five switches, `1` a device unlocked, `"rest"` none). Of two that cannot both be, the one of the
mode switched on last holds. A plan is made as if the mode lasted.

### The rules repeat

→ `docs/scheduler_score.md` § *The rules repeat*, ADR 0009 § *Beyond the 168 h ceiling*.

- **A fill that settles returns a CYCLE** (`ScheduleFill.settle` → `SchedulerState.scheduleCycle`): the last of
  three identical copies of its task runs, over an environment uniform to the end. Its runs are on the
  **schedulable clock**, so a night or a break never shifts them. Compare **task runs**, never the raw
  `ScheduleOptimizer.Run`s — the alternative-schedule bisection splits a run at an instant that differs from copy
  to copy — and never compare calendar days: a 90-min rotation over a 15.5-h waking day repeats every 3 days in
  wall time, and never across the boundaries of a staged plan.
- **An EXTENSION unrolls the cycle instead of searching** (`ScheduleFill.unroll`), which is what makes the plan past
  the detection point the same as one long fill (`ScheduleCycleTest`) and a far week a walk rather than an
  optimization. It refuses — and the search runs — when the rule state is not the one the cycle was found under
  (`ruleStateHash`), when the environment from the anchor on is not the uniform one (`environmentHash`, a
  pre-placed task, a later edge), or on a re-plan (a forced start or refusal decides the first run).
- **The limit is the materialization ceiling.** The search stops at `now + SCHEDULE_HORIZON_MILLIS`
  (`ScheduleFill.Input.repeatBeyondMillis`); a fill reaching it without an exact repetition takes the closest
  approximate one (`exact = false`). Below the limit only an exact repetition is ever returned.
- **The cycle is derived and in memory only**: not in the codec, not in the sync fingerprint, not in
  `schedulingSignature`. Every reducer fill replaces it with what that fill returned, so a re-plan never carries an
  old one; a restart or a pull simply starts without one.

### Progressive Calculation

→ .

- **A RUN HAS NO FIXED END: IT STOPS AT THE STORED-RUN BUDGET, AND `q` PRICES ITS SEARCH** (requirements § *Two
  schedulers*, 2026-11-30: *"It works on the schedule from now to infinity, depending on q"*; `docs/scheduler_score.md`
  § *How far a run goes*; `RunReachTest`). $t_{goal}$ is a ceiling a year out (`scheduleGoalEndMillis`,
  `PLAN_REACH_CEILING_MILLIS`) that only an empty plan's doubling steps reach. A run from scratch stops once its
  steps have spent `q`'s work budget (`runWorkBudgetMillis`, `3 min · q/(1−q)` of wall time, counted from a day ahead,
  `PLAN_REACH_FLOOR_MILLIS`) — so cheap rules reach further — or once the plan holds
  `PLAN_RUN_BUDGET` (2 000) of its own runs ahead of the line (`planRunsAhead`) — the memory limit, the same number a
  set of rules sent to the peers may carry. Its last script says how far it placed (`GeneratedScript.reachMillis`) and
  where the generator runs again (§ *The script in force asks for the runs*); that run only restores the reach
  (`restoreTo`), it spends no budget. The work
  budget is wall time, so an engine applies it only when told (`planReachByWork`, both hosts and `startupCheck`); a
  test engine keeps the week. The time-granted search pauses after `⌈6q/(1−q)⌉` steps in a row that bought nothing
  and probes at doubling gaps (`BarrenSearchPause`; never at `q = 1`): measured 2026-11-30, at `q = 1` it spent ~6 s
  a step on 12- and 30-task trees and lowered the score at none of 37 steps. From 2026-11-18 a run went to
  `now + 168 h` whatever the rules and `q` were.
  Each step searches **`q` of what the ten-second pace leaves it** (`pacedStepSearchMillis`;
  `SchedulerState.planResources`, local-only, persisted, never synced, in [0, 1], automatic until the user sets one in
  the calendar's configuration section; read at every step): 0 searches nothing (the fastest run, the least CPU), 1
  every millisecond the pace leaves. The pace itself is never given up (`PlanResourcesTest`). **Since 2026-11-30 the
  field is null until the user sets one, and the `q` in force is `planQ()`: the device's automatic one**
  (`DevicePlanResources`, from its cores and kind; `docs/scheduler_score.md` § *Automatic q*). Never read the field.
  - **Below `q = 1` a step gives back the grant it is not using** (user request 2026-11-21, *"I don't want my fans to make
    a noise for hours with the default q value"*; `SearchBudget.paced`): the search stops once it has gone `q²` of its
    grant without lowering the score (`progressed`, called by every pass that does), so `pace · q³` at the least. Every
    step spending its whole grant made one run on a 12-task tree 31 min of wall time and 45 min of CPU at the default,
    started again at every rule change — for nothing: 140 step searches on three trees improved the plan once, by
    0.36 %, and a day planned at 0.25 measured like one planned at 0. Now 1.5 min, the same quality (`DefaultQCostTest`).
    **Never make the default spend its grant whole again without measuring what the search buys on a real tree.** Until then (2026-09-18 →
  2026-11-18) the goal was the latest of the week's end, the calendar's end and `now + 10 min`, the 168 h ceiling capped
  a far calendar, and a run stopped at a calculation time limit: all removed. Each extension keeps the head, so a run the line is in continues to its minimum
  across them.
- **The engine fills in TEN-MINUTE STEPS** (requirements § *Two paces*, user choice 2026-11-11;
  `SchedulerEngine.runProgressiveStages`, `progressiveStageCapMillis`): after the first 10 s (below), each step extends
  the definitive front by exactly `PROGRESSIVE_MIN_ADVANCE_MILLIS` (10 min), searching one decision window past it (the
  big picture, `ScheduleOptimizer.searchMarginMillis`, hours) with the whole pace, and emitting its ten minutes, up to
  the work budget or the stored-run limit (above) — on account 3 at the default `q`, 169 steps and 60 s (2026-11-30). An extension keeps
  everything materialized, so every published step is **definitive** until a rule change
  (`SchedulerFillTest.progressive_stages_never_rewrite_what_an_earlier_stage_made_definitive`).
  - **An extension steps on from the materialized front**, never from the line: from the line it walked the whole plan
    already held, ten minutes at a time, at every refill (hundreds of fills a minute, 2026-11-11).
  - **A step that placed nothing is certain**: the next reaches further (`emptySkip`, doubling while they stay empty),
    back to ten minutes as soon as one places a task. Without it, an account the plan cannot reach far walked every ten
    minutes to the goal at every refill.
  - **Past the front the calendar shows the instant schedule** (`display-hot-path.md`).
- **First 10 s: the instantaneous scheduler, at every run from scratch** (`docs/scheduler/scheduler requirements.md`,
  2026-12-06: *"$t_{def}$ is initialized to $t_{start}$ + 10s … The big scheduler doesn't change the schedule in [now;
  $t_{def}$]"* and *"As soon as $i_c$ has a schedule that is obviously wrong or doesn't satisfy docs\scheduler\, the
  instantaneous scheduler starts"*). The first act of every run from scratch is `RefreshSchedule(instant = true,
  keepPrevious = true)` capped at now + `FIRST_DEFINITIVE_MILLIS`: the plan in force is laid AS IT IS where it is still a
  legal continuation over those ten seconds under the rules now in force (`SchedulerDomain.planInForce` → the fill's
  `adoptedPlacements`), planned again by the instant policy where it is not; the rest of the old plan goes, so every
  calendar window past them shows the instant schedule under the new rules. The big scheduler's steps are
  `ExtendSchedule`s from there — the first reaching $t_{start}$ + 10 s + 10 min — and the plan replaced competes with
  the first one's search as a seed. **The same stage runs AT the change** on the device the change was made on
  (`SchedulerEngine.instantStageNow`, before the debounce and the election; it banks nothing, `bank = false`). **A
  device that RECEIVES the change lays nothing, and its $i_c$ is already right**: a pulled snapshot carries no
  generated plan (derived, stripped from the wire), so it holds nothing of the old rules' plan ahead of the line and
  every calendar window draws the instant schedule of the new rules from the line on (`instantDisplayPlan`, front =
  the line) until the elected device's rules arrive (`PulledChangeTest`). Laying ten seconds there too made each device
  bank a head the elected device's differed from, and send it: `ServerQuotaTest` at 526 MB of 512 (2026-12-06, and
  again 2026-12-07 with the answer asked only where the held plan was wrong, which never held one). Until 2026-12-06 only a fillable gap took the ten seconds, and a covered line went
  straight to a first step that re-planned from the line after a search of up to seven seconds: it rewrote
  [now, $t_{start}$ + 10 s] and the seconds the chip had lived during the search. `FirstTenSecondsTest`.
  **It repairs, it does not plan again** (R86: under 0.2 s; R96: *"The fewest older
  elements are changed"*). With a script in force (`adoptedPlacements`) and no total of time to count from the past,
  the instant fill is `InstantSchedule.repair`: the old runs laid as they are wherever the task is still permitted and
  no other task's pre-placed block is entered (`ScoreModel.runLimit`), the rest given by the instant schedule's ruled
  policy up to where the old script holds again, on a model from the fill's start: no past replayed, nothing scored.
  **Where the breaks have moved** (2026-12-30; *"Reach the minimum time targets as much as possible"*), a gap no longer than a
  break is where one was: it goes to the one of its two neighbours that has the less of its minimum, never to a run of its own. And
  a run a break has come over goes on for as long as that took, as far as its minimum and as the next run has more than its own
  (`ScheduleFill.wholeAgain`) — not at the user's own edit of the script, which ends where they wrote it (`asWritten`). `NoStrayPieceTest`.
  The replay of every task's past and the offsets `InstantSchedule.plan` scores per part were most of its cost (67–400
  ms on account 3). With quantities, or nothing in force, the instant schedule plans it as before. A warm-up of this code at launch was tried and dropped
  (2026-12-11): run beside the walk through the stretch the app was closed, it made the walk 3.5× slower for ~50 ms
  gained; the one kept (`InstantWarmUp`) runs on a made-up account while the account is read from disk, before that
  walk (`display-hot-path.md`). Timed step by step by `:shared:scriptsProbe` through `perf.InstantTrace`.
  `firstSecondsGapFillable` still decides whether the run starts at once on this device, without the debounce.
- **A task panel the USER placed is whole on the line, and a rule-laid period gives way to it** (anomaly
  2026-10-08; `PlacedTaskAtTheLineTest`). Two halves:
  - **Only a run the rules laid is held at the line.** `TaskPanel.heldAtLine` is a fill's; `reduceUpdateTaskPanel`
    drops it from a panel placed by hand, and `atLine` reads no placed panel by it (one stored before is healed
    there). A run laid at the line inside the Sleep window and dragged by hand kept those stretches — dragged back
    onto the line, it was cut at the line.
  - **The Sleep band (and every rule-laid period carrying "no screen") starts where a placed task panel it refuses
    ends** (`giveWayToPlacedTasks`): the panel is the user's word, the window is a rule's. A task
    given a resilience to the kind stands IN the band; a run the rules laid takes nothing from it. **It gives way
    where the panel STANDS, not over its stored span** (`placedTasksOutsideBreaks`): a screen break admits no task
    (the requirements), so a placed panel is retracted under one it has no resilience to — the calendar draws the
    hole — and behind that break the band still stands. Never exempt a placed panel from a break that is there: tried
    2026-10-08, it contradicted the requirements of the time and was withdrawn the same day. Since R42 (2026-12-03, *"R
    can be chosen … without removing what a generated script must not remove"*) a break is not CHOSEN inside a placed
    panel whose task refuses it — it starts at the panel's end (`screen-breaks.md` § *A break is not chosen inside a
    block the user placed*); the retraction still holds for a break that is there all the same (one the user conducted or
    moved, one banked before the block was placed).
- **THE INPUT CHANGES, THE SCHEDULER RUNS FROM SCRATCH — ONE RULE, ONE LOOP** (requirements § *Rule state input
  evolution*, *New Schedule*: *"Each time the user manually edits the timeline, changes the rule state inputs (with a
  debounce time for some cases) or switch to a new task at $now line$, it triggers a run"*; user, 2026-10-07: a
  dragged panel restarting the engine *"is only because each change of the input triggers a new run … not because
  the logic literally says each movement of the mouse triggers a rerun"*). Never write a rule about a gesture, a press
  or a kind of edit here: three were (a reducer that laid ten seconds for three intents, a restart per pointer
  movement, a quiet wait before a held plan) and all three are gone.
  - **Not every change of the input is a run — the engine decides, and it decides in ONE place**
    (`SchedulerDomain.schedulingSignature`). The same paragraph: a run at every move of the line *"would trigger a new
    run that has 0 calculation time because interrupted by the next run an infinitesimal time afterward"*, and a
    locked phone *"is constantly extending the 'no phone unlocked' period and shouldn't always trigger a new run"*.
    So what the line's passage changes (the line itself, a lock period growing with it, the past it banks) is
    answered by the rules already returned, read at the line (§ *The rules are read by a forward cursor*), never by
    a run; a change it should answer goes into the signature, not into a new dispatch site.
  - **One loop** (`SchedulerEngine.runProgressiveStages`) plans whatever input it is given (`PlanInput`): the ten
    definitive seconds first where the line is bare, then the stages of the pace, each extending the last.
  - **The stored state** (`StoredPlan`). At a change of the rules (`launchRuleChangeReschedule`) the run in flight
    is abandoned and the ten-second CHECK is made at once. **Where ten seconds are owed** (a gap a task can fill) and
    the change was made on THIS device, the run starts now, here: no wait and no election, either of which would
    spend the ten seconds the next ten minutes are owed in. The devices agree on who plans a second later, and the
    run is NOT started again for it (`runSignature`, `runLead`): it goes on and its stages are published from there.
  - **A held block is another input** (`HeldInput`, `planHeld`, `heldPlan`): the state its release would leave, as
    `App` makes it (`calendarMovePreview`, which plans nothing). `App` hands it over WHEN IT CHANGES; each change
    abandons the held run in flight (a negative `generation`) and starts one from scratch, at once. Its sets of
    rules go to a COPY through the reducer's own plan intents; nothing is saved — the stored state is what
    remembers what the held block removed. Local: no election, nothing published, no run recorded.
  - **A press that ANTICIPATES keeps its run, and the moves are answered by a script** (requirements § *anticipating
    changes* and its example, 2026-12-30: *"a generated script that guarantees the best possible schedule and doesn't call the
    schedulers as long as the user just keeps dragging the block"*; `SchedulerEngine.Anticipation`, `HeldScript`, `HeldScriptTest`).
    - **What it is**: a list of cases, each over a stretch of the hand's positions one schedule whose bounds are straight lines
      of the position, between the plans of both schedulers at two of them. Reading it is arithmetic: the calendar does so in the
      frame that draws the move (`heldAnswer`), and no scheduler is called.
    - **How it is made** (`HeldScriptMaker`): beside the press's run, around the hand and the nearest first, one plan of the state
      the hand would make (`SchedulerReducer.planOfHeld`) at a time. A line is kept where, at the plan it is held against, it costs no
      more than a run five seconds short of its minimum over it (`ScheduleFill.Result.over`); if not it is halved, down to ten
      seconds of the hand's way, where another schedule becomes the best one.
    - **It is held against the plan RETURNED, on that plan's own breaks** (`fillSchedule`'s `overSink`): where the breaks follow the
      rests or the user's rules read the line, that is not the plan the search found, and a plan given back as it is cost
      thousands over itself (`a_plan_given_back_costs_nothing_over_itself`).
    - **Where the hand went does not count** (2026-12-31): "no A" is left where the block was before the drag alone, so a position
      has one state, and a hand that turns back finds its cases. A schedule is the best one from where the chip was: it
      answers for ten seconds, and the next script is begun after seven.
    - **The next script keeps what was lived as it said** (2027-01-01, `HeldScript.keptAt`, `HeldScriptLastsTest`): what is left of a best
      schedule whose beginning was lived is the best one still, as for any plan (*time passing never re-plans*). Each case has the
      chip it was made at; no line goes between plans made at two. What is not kept (`HeldScriptMaker.lost`: the best schedule there
      changes task at the chip) is found again only within `REACH_AGAIN_MILLIS` of the hand. To judge a kept schedule,
      score it from where it was made: a plan made later joins the past elsewhere, and is scored on other targets.
    - **Its plans get no seed**: the search goes on from the best seed it is given, and from the press's plan it missed schedules
      that cost a run 3 min less.
    - **Where it does not answer**, the move is planned (`HeldScriptMaker.meet`) and the script made four steps ahead of there; a
      hand that rests meanwhile is answered first.
    - **It is only an option** (*"it must not be an excuse to increase the cpu usage for little gain"*; `easy`): made whatever it takes
      with `q ≥ ANTICIPATION_MIN_Q` (0.5, above every automatic `q`) on a device whose automatic `q` would be the highest;
      otherwise only while one plan takes 200 ms at most, and all of them no more than 500 ms past what the re-lays of the moves it
      answered would have taken, and twice `q` of the time the hand has held (half a processor at most, 4 s in all:
      `HELD_SCRIPT_GROWTH_MILLIS`, 2027-01-01, the script lasting as long as the press; with 500 ms alone it stayed a part at the default
      `q`, and the same positions were planned at each pass). On the user's account (141 tasks, a day shown) a plan takes 0.2 to 0.3 s: no script there.
  - **Two equal tasks and nothing else: the schedule is CALCULATED, and no scheduler is called for as long as the hand holds**
    (2026-12-31, the same example; `EqualTasks`, `SchedulerReducer.calculatedPlanOf`, `EqualTasksTest`,
    `HeldScriptTest.a_block_dragged_for_minutes_calls_no_scheduler`).
    - **Why**: the script above was renewed whole every seven seconds (until 2027-01-01): ten minutes of drag called
      the schedulers thousands of times.
    - **What it depends on**: where the blocks are, the "no A" (where the held block was, and any other), the chip, and what the
      past leads to (`ScheduleFill.joinedAtLine`). It is tried at every move, whatever `q` and the device's means; the press's run ends
      at its first plan. The calendar scrolled further is answered up to there (`Anticipation.shownFurther`).
    - **What it declines**, back to the script above: another number of tasks, other priorities or minimums, screen breaks, sleep, the
      user's rules, quantities, goals, periods that are not wholly yes or no (`SchedulerDomain.mayBeCalculated`,
      `EqualTasks.problemOf`). It must decline what it does not model, never approximate it.
    - **It looks to no end, the schedulers to a horizon**: judged on a horizon the two can differ. Known: one drag, block 90 min behind
      the line, planned 120 h ahead, where the score prefers the scheduler's plan; not at 96 h nor at 168 h.
    - `SchedulerEngine.calculatesHeld` turns it off, for the tests of the script above.
  - **Without a script, a press that anticipates keeps its run and lays it at every new position** (2026-12-20;
    `anticipatesHeldMoves`, `Anticipation.relay`): one fill of the state the hand now makes, the rules the press's run has found
    competing in it as a seed (`RefreshSchedule` with a negative `generation`: no granted search, nothing recorded or published,
    no alternative named, which nobody asks of a held block's plan and is half of what a plan costs with many tasks), up to the
    run's reach and no further than the calendar draws. Until 2026-12-29 those rules were laid as they were wherever they stayed
    legal, which is not the best schedule: a panel stretched for a block stayed so once the block had moved inside it. They still
    are after a fill that proved too costly on this device (`Anticipation.replans`). `HeldBlockBestScheduleTest` holds the
    requirements' example of two tasks to the best schedule at every position. The press's run is not abandoned by a move; its later stages
    are laid at the hand's position as they come. Re-lays are latest-wins, one fill at a time. **It is an option too**, decided after
    the press's first stage and again after every re-lay: a high `q` and high resources, as above, or a re-lay within
    `ANTICIPATION_EASY_RELAY_MILLIS` (the instantaneous scheduler's own burst, so it never costs more than the burst of runs it
    replaces). Otherwise a move starts a run from scratch. `FirstTenSecondsTest`. The release is not seeded with the press's
    rules: it re-plans as any edit.
  - **The limits, and whose they are** (§ *Strict Requirements*, exception 2). They are the SERVER's
    (`server-quota.md`; `ServerQuotaTest` measured each: a run at every change on every device put the month's egress over
    its 512 MB budget; as shipped 507.75, before these changes 496): (1) where the next ten seconds are COVERED nothing is owed "almost instantly" — *"the calendar stays
    with the previous set of rules, until the scheduler finds one"* — and the run waits `RESCHEDULE_DEBOUNCE_MILLIS`
    for the changes to stop, then ONE device of the account runs it (§ *One device plans*); (2) a change that
    ARRIVED from another device (`TaskSchedulerViewModel.remoteApplies`) is the elected device's to answer, never
    every device's. **The held state is NOT rounded**
    (it was, to the minute; user, 2026-10-07: *"pauses seeing the schedule updating, then moves a pixel, they will
    see the schedule update again"*): the block stands where the hand has it, as a release would put it, so a pixel
    of travel is another input and another run.
  - **A run of one task is banked once, when the RUN ends** (`advanceSchedule`'s `carried`): the rules come in
    stages, so one uninterrupted run is several plan panels end to end, and banking each as it elapsed wrote the
    task's record ten seconds after every run from scratch. **The breaks' dues are published when what places the
    breaks changed** (`breakInputsAt`), not each time the plan's panels were rewritten.
  - `FirstTenSecondsTest` (a tree edit, a dragged panel at night, a held block), `PlanOffTheFrameLoopTest`.
- **The pace binds every step** (`ProgressivePaceTest`): with the front at `t1` when a step is published, the next
  must be published within 10 s and reach `t1 + 10 min` — which a ten-minute step does by construction. (Until
  2026-11-11 the stages doubled, capped by what the device filled inside the pace: pure doubling had broken the pace
  at the long stages, a 64-h stage on a device filling an hour in 0.2 s being 12.8 s of work.)
- **A newer request cancels the stages the older one has not reached**, and the horizon watchers stand aside while
  a progressive fill is in flight (its own stages are not a gap).
- **A stage spends the pace it is not using on reaching the best score** (`SchedulerEngine.stageSearchMillis`): the
  requirement's pace is a stage within `PROGRESSIVE_PACE_MILLIS` (10 s) of the previous one, so a stage's search gets
  that minus `PROGRESSIVE_PACE_MARGIN_MILLIS` minus this device's measured cost of the stage's own passes, capped at
  `PROGRESSIVE_STAGE_SEARCH_MILLIS` (the pace less the margin: 7 s). Every step searches: the latch that stopped the
  later, LARGER stages of a fill from searching once one ran out went with the doubling, steps being all one size. The
  device's measured speed (`planHoursPerSecond`, which ranks it in elections) excludes the search time. Tests reduce
  on a virtual clock, so `SchedulerEngine.planSearch` is off unless a host turns it on (both do).
- **A stage searches one decision window past its horizon** (`ScheduleOptimizer.searchMarginMillis`,
  `ScheduleFill.Input.searchUntilMillis`) with the environment built that far, and emits only up to the horizon
  (`ProgressiveStageBoundaryTest`). The extension that keeps a stage's end as definitive keeps runs the stage's end
  did not bend.
- **The reducer's in-line re-plans are a first stage too** (`SchedulerReducer.reduceInlineReplan` for `ForceTaskSwitch`
  / `ForceTaskStart`): `PROGRESSIVE_FIRST_STAGE_MILLIS` ahead with `INLINE_REPLAN_SEARCH_MILLIS` of search, and the
  horizon watcher extends them in doubling stages. They answer a press synchronously, so they may not hold the thread
  for a whole fill.
- **An EDIT never plans inside its reducer** (anomalies 2026-10-09 and 2026-10-11: *"when I changed the starting time
  of the Sleep period, it froze a moment. Make sure the modification of the calendar doesn't freeze the user when they
  modify fields in the app"*). An edit is reduced on the thread the keystroke came in on, a time field writes every
  text that reads as a time, and `dispatch` re-reduces on a lost race with the engine's own run — so a fill there was
  0.4 s alone and 2.7 s beside a run on the release account. The plan is the engine's, off that thread: an edit that
  changes a rule moves `schedulingSignature`; one that only rewrites the RECORDS (`RemoveRecordPeriod`, work hidden
  under a period laid over the past or given back as it leaves — `commitPanels`, `stripRecords`) counts itself in
  `SchedulerState.recordRewrites` (in memory only, kept across a pull), which `launchRuleChangeReschedule` watches
  beside the signature. The calendar keeps the previous set of rules until the run has one.
  `CalendarEditNeverPlansInlineTest` reads the fill's own instrument (zero `scheduler.fillSchedule` while edits are
  reduced), `ScheduleStalenessRuleTest` that the engine still runs for a rewritten record, and `startupCheck` makes
  the edits — the typed start of a night included — on the copy of the release DB with the edit itself holding the UI thread ≤ 1 s (10–90 ms measured alone) and what it sets off ≤ 1.5 s afterwards.

### The run's snapshot

- **A RUN OF THE BIG SCHEDULER PLANS ON A SNAPSHOT; ITS STEPS ARE LAID ON THE LIVE STATE** (requirements, 2026-12-07:
  *"When the rules generator starts, it takes a snapshot of the current state of the line and the chip's position, and
  uses it to compute the generated script"* and *"when a new generated script is published, it is applied and doesn't
  revert the display"*; `RunSnapshotTest`). The instant scheduler's ten seconds are laid on the live state (an
  instantaneous calculation). Then `SchedulerEngine.StoredPlan.takeSnapshot` keeps the state, the chip (the clock
  then) and what the reducer's seams said of the line (`SchedulerIntent.PlanLine`: the live rest, the no-screen
  evidence, the banked breaks, the mode). Every step is an `ExtendSchedule` asked at that chip, with that line, reduced
  on the snapshot off the live state; what it changed of the generated panels (`isRegeneratedPanel`) is published by
  `SchedulerIntent.PublishPlanStep`: from the clock on only (a panel it took away keeps what the chip lived of it), never
  over a generated panel the live state keeps (cut around it), the cycle and idle stretches the step's. Records banked,
  device state and time passing during a run reach none of its steps; a change of the rules abandons the run.
  - **A program sleep takes the snapshot again** where the line lands (R81: the run resumes on the line it landed on).
  - **The held input** (a block held on the calendar) was already a copy, and is unchanged.
  - Until 2026-12-07 each step read `vm.state.value` and the clock, and was reduced against the live state inside the
    compare-and-set, so a lost race searched again against the newer state.

### The rule state is the question; the set of rules is the answer

`docs/scheduler/scheduler requirements.md` names two different things and they must never be reported under one name:

- the **rule state** is *"the set of tasks and their associated priority percentages, minimum execution time
  and resilience values"* — the scheduler's INPUT, authored by the user. `SchedulerDomain.describePlanRule`
  spells one line of it.
- the **set of rules** is what the scheduler RETURNS: instructions *"parameterized by $now line$ and $now
  line$ mode"* that give the future, each naming its § *Alternative Schedules* fallback.
  `SchedulerDomain.describeScheduleRules` spells it.

`fillSchedule`'s `rulesSink` reports both, as `SchedulerRunRules`, and the History window shows them as two
sections (`SchedulerRunEntry.ruleState` / `.rules`). Anything reporting a rule list must state the now-line
and the mode with it — the same instruction list read at another position of the line names another schedule,
so a list without its two parameters names none. That is why `SchedulerRunEntry` carries `nowMillis` and
`tpMode`, and why the returned rules are written as offsets from the line rather than as instants.

Only what the fill DECIDES is a returned rule: the picks (`TaskPanel.auto`) and the three dynamic periods it
placed (`screenBreak`). Pre-placed blocks, user-drawn periods and sleep windows are the § *Starting timeline*
— input, already in the rule state or authored by hand.

### The script in force asks for the runs

`docs/scheduler/scheduler requirements.md`: *"the current generated script will trigger less frequently a new rules
generator run"*; *"the generated script may react by triggering a new run of both schedulers"*.

- **`SchedulerState.script` is the generated script in force** (`domain/GeneratedScript.kt`, 2026-12-22): written by the
  reducer in the same reduction as the plan it places, saved with it, one per publication (every step of a run, its last
  one `EndPlanRun`, a peer's plan taken in, a repair). Never write the plan's panels ahead of the chip without it.
- **Its waiting instructions are the engine's only clock and only reason to run the generator again.** A new reason is an
  instruction (`ScriptOfPlan.standing`), not a loop of the engine:
  | the script says | read by |
  | --- | --- |
  | the chip is at or after X | `launchScriptRuns`, from the published script; X is `nextRunAfterMillis(covered, q)` on: `1 h / q`, at most 12 h and half of what is placed, never under ten seconds |
  | the user edits what the rules read | `launchRuleChangeReschedule` (`runsAgainOnEdit`) |
  | the chip is on UserAction and is on a break | `answerActionsInBreaks` (`runsAgainOnActionIn`) |
  | a mode transition happened | `turnMode` → `answerModeChange`, and `launchTpModeReschedule` where the user has rules that read it |
- **A script must ask for its next run in the future**, or the run it causes asks for the next at once: the 2026-07-28 hot
  loop, when the due instant was read off panels a refill could not always move (`NextRunRuleTest`). The one that asks at
  once is a run's that goes on (`runGoesOn`): the run itself answers it, and a program that stopped there resumes it.
- **At the absolute start it is `GeneratedScript.INITIAL`**, *"only an instruction to run the rules generator once as soon
  as possible"*. A payload with none decodes to it; one an older build wrote (`planBasis`) keeps its plan and asks at once.
- **A script with nothing left to place** (the user took out the line that asks) has the instantaneous scheduler answer
  ten seconds before its end: *"As soon as $i_c$ has a schedule that is obviously wrong …, the instantaneous scheduler
  starts"*.
- **An action in a break repairs the plan at once** (`RepairSchedule`: the instantaneous scheduler over the whole reach,
  what may still stand kept), at most every `REPAIR_INTERVAL_MILLIS` while the user goes on acting; the big scheduler runs
  once the break has ended. Until 2026-12-22 nothing answered before the break ended, which never came for a user working
  through it: the plan kept its runs under breaks that had moved, and holes where they had been.
- **A pull that changes no rule keeps the script and its plan** (`SchedulerDomain.withScriptOf`, `PulledChangeTest`).
- **The user edits it** (2026-12-23, `EditScript`, `ScriptEdit`; the words: `line.md` § *The script in the user's words*):
  what differs between the text they were shown and the one they apply is done on the script in force by then.
  - It is refused whole where the rules leave nothing of a line of it (`ScriptEdit.unmet`), through `EditRefusal`.
  - It stops the run in flight, asked again where the script still asks for one (`onScriptInForce`); a step or a last script
    of a run begun before it changes nothing (`GeneratedScript.editedSince`).
  - **What they emptied stays empty** (`leftEmpty`): every fill of the same rules, every repair and extension keeps it, and
    the front of the plan goes through it (`planFrontMillis`, never `firstFreeMoment`). A new plan forgets it.
  - **What they wrote for later** (`users`) is carried by every script published after (`GeneratedScript.carrying`: a new way
    to publish one goes through it), a pull and a restart included, and done by `RunScript`: at its instant
    (`launchScriptRuns` wakes for it), at an action in its break (`answerActionsInBreaks`), at a mode change.
- **What a calendar window shows past the plan is the script's** (`GeneratedScript.windows`, `PlaceInWindows`;
  `display-hot-path.md`): in memory alone, and no instruction a run waits for (`sameInstructions`).

### When the plan is recomputed

- **`SchedulerDomain.schedulingSignature(state)`** is everything the plan is a function of except `now`.
  `launchRuleChangeReschedule` watches it (1 s debounce) and is the only rule-watching dispatcher of
  `RefreshSchedule`.
- **A TITLE'S TEXT IS NOT A RULE, so a rename is not a re-plan.** Two things about a title reach the plan and
  both are in the signature: whether it is BLANK (a blank title deletes, `docs/invariants/task-tree.md`, so the
  task leaves the schedulable set) and the ORDER titles put the tasks in, which is the tie-break
  `docs/scheduler_score.md` § *Ties* names — "higher priority first, then title". The text itself is not, and
  hashing it made every keystroke of a rename a rule change: renaming a task re-planned the whole account once
  per letter for a plan that could not come out any different (2026-09-22; `RenameIsNotARuleTest`). What the
  rename DOES do is rename the task's panels, in its own reducer — so the schedule shows the new name at the
  keystroke instead of waiting for a fill that has no reason to run.
- **Anything new that wants to re-plan belongs in the signature** (or in `requestReschedule`), not in a fresh
  dispatch site.
- **Time passing must never re-plan.** The advance tick only banks records; horizon growth and calendar navigation
  dispatch progressive `ExtendSchedule` stages (keep the head, append the tail). A re-plan of rules that did not
  change can only rewrite a schedule § *Progressive Calculation* has made definitive — which is why the hourly
  "staleness bound" that did exactly that was removed (2026-09-17, `ScheduleStalenessRuleTest` now pins its absence).
- **A restart is not a rule change** (2026-10-03, `RestartKeepsPlanTest`). A script says which rules it was found for
  (`GeneratedScript.signature`), the store keeps it,
  and the rule-change watcher's FIRST value — the rules the app came up with — re-plans only when
  `SchedulerDomain.planHoldsAtLaunch` says it was not found for them (none, or the signature
  moved — a transition crossed while closed is no reason since 2026-10-04). Otherwise the script stays in force, its plan
  with it, and asks for its next run where it said it would.
  Every launch used to re-plan. This makes `schedulingSignature` a PERSISTED value: it may hash only
  process-stable values — never an enum, whose hash is its identity.
- **No exception.** The task-tree transition's re-plan at every run start the line reached (ADR 0008) was removed on 2026-10-04: the fill now decides every run of a transition under the rule state at its own
  instant ahead of time, so the re-plan could only rewrite a definitive schedule.
- The signature excludes the records and the modes deliberately: an edit of the records is counted
  (`SchedulerState.recordRewrites`), a mode switched is answered where the machine goes over to it (`launchModeSwitches`).
- **A RE-PLAN NOBODY IS WAITING FOR ANY MORE STOPS WHERE IT STANDS** (user rule, 2026-09-23: *"if the
  scheduler was already running, then it stops abruptly and runs again with the new data"*). A fill is
  straight-line CPU — tens of milliseconds on a small account, seconds on a real one — so `Job.cancel()`
  around it stops nothing: it ran to the end, published an answer about data nobody held any more, and (having
  lost the compare-and-set) started over. So every plan intent carries the **generation** it was asked under
  (`SchedulerIntent.RefreshSchedule.generation`), the engine answers whether that generation is still the one
  it wants (`SchedulerReducer.planAbandoned`), and the fill asks at the checkpoints it already has —
  `SearchBudget.checkAbandoned()` in the rollout, the improver, the exhaustive search and at every entry to
  `ScheduleFill.run`. An abandoned fill unwinds (`PlanAbandoned`) and the reducer hands back **the very state
  it was given**, so nothing half-planned is published and `dispatch` does not retry.
  - **Generation 0 can never be abandoned**, and the reducer holds that rule rather than the seam: it is what
    the in-reducer re-plans answering a press carry (`ForceTaskStart`, `ForceTaskSwitch`, a sleep edit), and a
    press must be in the state before it returns.
  - **The rules moving abandons at the EDGE, and the debounce only decides when to ask again.**
    `launchRuleChangeReschedule` stops the fill in flight the instant `schedulingSignature` moves, then waits
    out `RESCHEDULE_DEBOUNCE_MILLIS` before requesting the new one — which is what stops a typed title from
    leaving a fill per keystroke grinding in the background, each already stale. `PlanAbandonedTest`.
- **The engine's re-plans are dispatched ASYNCHRONOUSLY** (`SchedulerEngine.dispatchProgressivePlan` →
  `runPlan` → `planDispatcher`): the fill is 25-80 ms and the engine's scope is the main thread on both hosts. The rule
  does not move — same intent, same reducer — but nothing may read the new plan straight off
  `vm.state.value` after asking for one. The in-reducer re-plans (`ForceTaskSwitch`, `ForceTaskStart`) stay synchronous:
  they answer a press.
  **The big scheduler's steps run on `stepDispatcher`** (2026-12-11, R86): threads of a lower priority on the JVM and
  Android (`platform.bigSchedulerDispatcher`), so the instantaneous scheduler — a run's first act (an instant
  `RefreshSchedule`, kept on `planDispatcher` by `dispatcherFor`) and every calendar window's fill — wins the cores
  the big scheduler wants at the same moment. `display-hot-path.md` § the instant plan has the figures.
- **A SUPERSEDED FILL STOPS WHERE IT STANDS** (2026-09-22; `PlanAbandonedTest`). The user's rule: *"if the
  scheduler was already running, then it stops abruptly and runs again with the new data"*. A fill is
  straight-line CPU, so cancelling the coroutine around it stops nothing. Every engine re-plan carries a
  **generation** (`RefreshSchedule.generation` / `ExtendSchedule.generation`); the engine bumps it
  (`abandonRunningPlan`) at the signature EDGE — before the debounce — and on every new dispatch; the reducer asks
  `SchedulerReducer.planAbandoned`, and the fill asks at the checkpoints it already has
  (`SearchBudget.checkAbandoned`: every `ScheduleFill.run` entry, the rollout and search every 64 steps, the
  improver every 64 moves) and unwinds with `PlanAbandoned`. The reducer catches it and returns **the state it was
  given, the same instance**, so nothing half-planned is published. Generation **0** — the in-reducer re-plans
  answering a press — is never abandoned. Abandonment is not the budget expiring: an expired budget DEGRADES to
  the rollout; an abandoned one publishes nothing.
  See `docs/invariants/display-hot-path.md` for the compare-and-set this makes necessary.

---

