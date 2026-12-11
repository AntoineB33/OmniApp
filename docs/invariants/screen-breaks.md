# Screen breaks, cues and notifications

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `CLAUDE.md`.

---

## The break rules are also asked at random

`BreakMachineFuzzTest` (2026-10-10, rewritten 2026-11-29, in `:shared:jvmTest`): the now line moved by random amounts and
its mode switched at random between the three, 300 seeds of 400 steps, and every break the line leaves behind checked
against `docs/scheduler/default_scheduler_rules.md` — it lasts as long as its name implies; two breaks of one kind never
overlap nor touch (an element type cannot be present twice at one position; two kinds may overlap); 20s breaks are at
least 20 minutes apart; no 20s break starts under a mode-2 line; a line at a screen inside a break is covered; the events
say what the state holds. `BreakMachineTest` pins each rule on the case that shows it.

- **What it does not ask**: the pull to the start of a known all-shut period (no such period is on its timeline), a
  break a hand placed.

---

## Screen breaks — the three dynamic restrictive periods

→ ADR 0003, ADR 0017, . The three are the 20-s
look-away, the 5-min pose, the 15-min pose. Terminology: **"screen breaks"** everywhere — UI, docs, code identifiers,
persisted keys.

- **Each break's kind is the requirements' own** (`DynamicPeriods.breakKind`, 2026-09-29): the 20 s look-away is
  the kind **"20s screen break"** (`PeriodKinds.BREAK_20S`, user rule 2026-10-03: *"a 20s screen break is a restrictive
  period like any other"* — it was an `inactivity` period with no kind of its own, so nothing could name it), which
  *"allows no task"*: its resilience is 0 for everybody and not editable (`isResilienceEditable`, `resilienceFor`).
  Unlike the two poses it carries "no screen" by NO rule — a rule would make a line at a screen retract it
  (`retractedAtLineSpans`), where the line ENTERS a 20 s break — so its "no screen" is said where it is drawn; the 5-min pose is one minute of `no task allowed` then four minutes of the kind
  **"5min screen break"** (`PeriodKinds.BREAK_5MIN`); the 15-min pose is the kind **"15min screen break"**
  (`PeriodKinds.BREAK_15MIN`). Both new kinds start at resilience 0 for every task and are edited in the resilience
  editor like any other kind. There is no *doable during a screen break* switch and no per-break accepted set.

### The break machine is the one place the three are placed

→ ADR 0017.

- **Where they fall is `BreakMachine`, and nothing else** (2026-09-30). It is a forward state machine: a **bar** per
  break (the earliest instant the rules let it start), the break the line is **in**, the one it **drags**, and the
  **stretch of "no screen"** the line is in. The runtime moves it with the line (`SchedulerDomain.stepScreenBreaks`);
  every question about where the breaks fall AHEAD of the line runs the same step function forward from the state the
  line is in (`BreakMachine.predict`). Nothing re-derives the breaks from an origin: the walk that did
  (`DynamicPeriods.instances`) is gone, and with it every patch it grew to keep the past still (the drag "put down" at
  the first stretch the line was not at a screen for, the chain that "outlasted" a break, the day-quantized origin,
  the pull-back floor). Do not bring a walk back beside the machine — two placements of one break is the drift the
  due/place split, the banked record and the one cue sweep each existed to remove.
- **The rules, as transitions** (`docs/scheduler/default_scheduler_rules.md`, rewritten 2026-11-29 — the drag of a pose
  at a screen, the chain rule, the "teleport", the rested start and the removal of a pose a mode-1 line is inside are
  GONE: none is in the rules):
  - **A break comes after its intervals `i`, and after nothing else** (*"can't be placed by the scheduler outside of
    those rules"*). The `i` of the 20s break: every 20s break (20 minutes after it). Of the 5min break: every 5min break
    and every 15 minutes of continuous "no screen" (an hour). Of the 15min break: every 15 minutes of continuous "no
    screen" (**two hours**). A stretch is an `i` once it has ENDED; the three breaks induce "no screen", so a 15min break
    is one by itself and a break continues the stretch it touches (`BreakMachine.enter`, the resumed stretch).
  - **ONE break for all the past `i`** (user, 2026-11-29): `t` is at least the gap after every one of them, so after the
    latest — each label holds ONE due (`BreakMachine.State.dues`). Read as one break per `i`, the 5min breaks multiply
    until they fill most of the day (measured 2026-11-29: 155 a day at a screen).
  - **The 20s break's `i` is also −∞** (*"i is -infinity or …"*, 2026-12-02): with no 20s break known
    (`BreakMachine.historyDues`), one is due at the line and taken at the first position not all locked.
  - **The start state** (*"start: not user edit: 'no computer unlocked', 'no phone unlocked' … on (−∞, +∞)"*): with
    no record at all on the runtime's step (`frozen == null` in `stepScreenBreaks`, the record's one writer; a reader with no record — `breakMachineAt`, a test — seeds nothing, nor the 20s break of −∞), the line before its first moment is one
    stretch of "no screen" from `BreakMachine.START_OF_LINE`, every device locked: the machine starts there in mode 2
    and the step switches it to the line's mode, as at any return to a screen — so the 20s break of −∞ due at the first
    moment continues the stretch, which ends where that break ends (a 5min break an hour after it, a 15min one two hours
    after; until 2026-12-05 the stretch ended at the first moment, 20 s early, found by `DefaultRulesFuzzTest`); still
    going on away. A record that exists but holds no pose anchor makes no pose due.
  - *"as close as possible … to the 'now line' chip"*: a due is taken at `max(due, line)`. Breaks of different kinds may
    OVERLAP (`State.active` + `State.others`): a 5min and a 15min break due at one instant both start there. A due falling
    in a break of its own kind, or at its end, is met by it.
  - **The 20s break *"verifies not ('all computer shut' and 'all phone shut')"***: a mode-2 line holds it (`State.drag`,
    `]line; line + 20s]`) and takes it where the mode leaves 2.
    **A 5min or 15min break the line is in is Locked too** (user 2026-12-05: the generated script lays a no-screen
    period that is not a 20s break as "no computer unlocked" and "no phone unlocked", the or tie-breaker's leftmost
    operand): a 20s break due inside one falls due where the last of them ends (`BreakMachine.decide`), never drawn
    inside it.
  - **A pose falling due at a line at a screen is held at the line** (user 2026-12-05; the mode rules at the chip win:
    in mode 1 the chip has no "no screen", so a 5min or 15min break gives way): `Event.Owed`, kept in `State.moreDrags`
    as `]line; line + d]` while the base mode stays 1 and it is still due, announced once at its due (`cueCrossings`).
    Where the line leaves the screen (`switchMode` from 1, `takeHeldPoses`) the held pose is taken there; held together,
    the 15min one is taken and the 5min one is cancelled (*"a 5min break is cancelled if a 15min break is at p"*).
    `Policy.HOLD` is the line's own walk; the plan's probable path (`predictExpected`, `TAKE_POSES`) reads a held pose
    as taken right after the chip, and the fill holds a task at the line under it (below). A line entering a pose in an
    away mode, then unlocking inside it, stays in it (mode 3 by `BreakMachine.effectiveMode`) — not yet re-held.
    The pose window published to the server is the held one from its due, fixed (`poseWindowsBetween`), never moved
    per tick.
  - **A long "no screen" in the window places nothing** (R5/R6's left side, `no ("no screen" 100%, duration >= 15min)
    in (r, r + gap)`; `BreakMachine.placeOf`, 2026-11-30): a 5 or 15 minute break due inside a period of "no screen" of
    15 minutes or more — a known one ahead (the night), or a mode-2 stretch of the line — is NOT placed: that period is
    in its `i`'s window, and the period's own end anchors the next due. Decided where the line gets there (the due is
    still armed, `nextEventMillis`): a line still at a screen inside a known period has its "no screen" given way, and
    the break falls at `max(due, line)` — at its due, never pulled back to the period's start or to whatever instant
    the machine stepped at next (`placeOf`; account 3, 2026-11-30: a 15min break at the first 20s break inside the hour
    before bed, 42 minutes after the last one —
    `BreakMachineTest.a_line_staying_at_a_screen_into_a_long_no_screen_period_takes_each_pose_at_its_due`). A long
    period has no `taken` break: it never pulls one. Until 2026-11-30 the pull below put both poses at the start of
    every night.
    **Read on the line as lived** (2026-12-05, found by `DefaultRulesFuzzTest`): a mode-2 stretch starts where the line
    left the screen (`periodAt`), never at the start of a night the line was at a screen in (that part gave way); and a
    due it holds back is spent only once the line has LIVED 15 minutes of it (`Decision.pending` until then, kept by
    `prune`, which also runs at the end of every `advance` and at each boundary of a prediction): a lock shorter than
    that, the night ahead giving way to a return to a screen, leaves the due standing behind the chip — owed. A break
    running at the chip into a known period (a 20s break at the return, the night after it) carries the stretch on, so
    the due waits while it runs. **The window is closed at t**, `(i, i + gap]`: a period of 15 minutes or more starting
    exactly at t places nothing either (`start <= d`).
  - **Nor inside a running 15 minutes of breaks** (`placeOf`, 2026-11-30): a 5min break due while a 15min break runs
    (the line's stretch of breaks lasting 15 minutes) has that "no screen" in its window — none is placed; the
    stretch's end anchors the next. Two kinds still overlap where they fall due at ONE instant.
  - **The check to roll back** (`BreakMachine.decide`, `default_scheduler_rules.md` as of 2026-12-04): if L ("no
    computer unlocked" and "no phone unlocked") is **just before t** — a lock starting exactly at t leaves the break at
    t — the break starts at p = `max(period start, line)`, and nothing is checked again there (no window, no user
    edit). A 5min or 15min break the line is in is L too (user 2026-12-05): a pose due inside one rolls back to it, and a
    15min break rolled back into a 5min one does not cancel that 5min break (it is there through it — the rules read the
    line without what is there only because of a rule's own right side). A prediction switches the mode at a period's
    edge BEFORE firing what is due there: a 20s break due at the first instant of the hour before bed is not laid in it. A **5min** break is then cancelled only if a 15min break is at p, one already running there included
    (`fifteenAt`; user 2026-12-02: *"since the 15min break ends up at now line, the 5min break that also ends up at now
    line is canceled"*). One still locked just before p (the lock started behind the chip: due while already locked)
    is **not** cancelled: it starts at the line, the now line excluded from it (`consequences.md`; until 2026-12-04 it
    was cancelled). A 15min break is never cancelled by it. A cancel is final once the line reaches t
    (`Decision.spent`). History drops a due inside 15 minutes of observed "no screen" (the left side); one inside a
    shorter stretch that history did not bank starts at the line (`historyDues`). The all-shut periods are the known no-screen periods ahead (`chainsOf`, a prediction expects every
    device shut there: `expectedModeAt` is mode 2 in them) and a mode-2 stretch of the line. Every due of a kind falling
    in one period is met by the period's one break of that kind (`State.taken`) — in history too
    (`BreakMachine.historyDues`), or a re-run would bring a met due back at the wake.
  - **A re-run rebuilds the dues from history** (`BreakMachine.rebuildFromHistory`): the banked breaks, the conducted
    ones and the observed "no screen" — never the stretch the line is still in (it has not ended). A machine row an older
    build wrote (no `dues`) is not continued from: it is rebuilt from history (`SchedulerDomain.breakMachineAt`).
  - **The fill**: a 20s break gives nothing up to a line at a screen. Under every pose ahead, the mode-1 branch holds a
    task at the line (`lineBranchPanels(poses = …)`, `TaskPanel.heldAtLine`; *minimize "inactivity"*: the line at a
    screen is on a task wherever one can be) and lays nothing there (`LineBoundRunTest`). The spec checker asks it of
    the drawn line ("a line at a screen with no task", `DefaultRulesOracle`).
- **What is armed** (`BreakMachine.nextEventMillis`): the end of the break the line is in, each break's due, and — while
  a break is dragged — the instant each other break's due comes within its reach. The runtime compares the line with
  that one instant and does nothing before it. A mode edge and a history rewrite are triggers of their own.
- **Banked the moment the line enters it, and never moved** (`SchedulerDomain.stepScreenBreaks`, `FrozenScreenBreaks`,
  requirements § *frozen past*). `Event.Started` banks the whole break from its start. Nothing un-banks one (the removal of a
  pose a mode-1 line is inside, `Event.Removed`, went 2026-11-29 with the rules rewrite). **The calendar draws the past from this record and nothing
  else** (`takenScreenBreakPanels`, bisected to the visible window). A first banking invents no past: nothing is banked
  behind the line's first moment.
  - **The machine is persisted with the front** (`FrozenScreenBreaks.machine`, `screen_break_front.machine`, schema v17
    / `16.sqm`), so a restart continues from it. A row written before it (NULL) starts the machine rested at the line,
    its bars raised by the record. A record whose front is more than two days behind the line is not continued from
    (`FrozenScreenBreaks.STALE_AFTER_MILLIS`); a machine a hair AHEAD of the caller's instant (a clock read a few
    milliseconds apart) still is (`SchedulerDomain.breakMachineAt`), or every break would be placed a few milliseconds
    off the ones drawn and banked.
  - **LOCAL-ONLY, pruned at 90 days** (the requirements' exception 2): `screen_break_history` / `screen_break_front`. Local, but the
    same on every device of the account once they hold the same inputs: each derive of the account's pauses walks the
    record again from the first instant they changed, up to the line (`SchedulerDomain.replayScreenBreaks`, `BreakMachine.walk` — the
    loop the prediction uses — in the account's mode: every device locked inside a pause, else at a screen; periods
    from the state alone, no device's own lock log). Its events are history, never announced; computed off the UI
    thread (~35 ms for a week), applied only if it banks other breaks than the record holds (else nothing is touched or
    re-published) and the line did not move the record meanwhile (else the next derive does).
    The line between two derives still banks from this device's own mode (persistence.md § *The line's own past*).
    `lineMillis` beside the front is where the line last was: an engine that starts far past it walks the line there
    in mode 2 (below). The front is written on a 20-s real-time cadence (`persistFront`), a transition at once.
  - **A banked break and recorded work never overlap**: work is recorded minus every banked break refusing its task.
  - **A break the user placed** (2026-12-06, `docs/scheduler/calendar_requirements.md`: a drag *"removes A and place x
    where A no longer is, and places A in the new position"*; *"one line per account"*; `DraggedBreakTest`,
    `UserPlacedBreakTest`). A break dragged on the calendar — behind the line or ahead of it — or added from the Search
    window is the **user's period of the break's kind** (`calendarMoveOf` → `DragBlock(AddRestrictivePeriod)`), and the
    drag leaves "x -> no <break>" where it no longer is. Both are ordinary user edits: in the state, synced, one Undo
    unit, blue. The machine reads them through the one funnel of the markers (`SchedulerDomain.breakRefusals` →
    `dynamicPeriodSpecs`):
    - `Spec.placed` (`PeriodKinds.breakPlacedKind`): **the line enters the user's break at its start** whatever the
      rules say (`BreakMachine.placedAt`, armed by `nextEventMillis`, entered before a due at the same instant), so it
      meets its label's due (`no "5min break" … on (p, p + 1h]`) and its end anchors the next, as any break of the label.
      `Active.byUser` / `Event.Started.byUser`: never banked (the period is the record) and never drawn as the
      machine's (`predict` skips it). Behind the line, history reads it as a banked break (`withPlaced`, for
      `absorbHistory` and `rebuildFromHistory`).
    - `Spec.removed` (`PeriodKinds.breakRemovedKind`, from a removal of the break's own kind): a banked break there
      is no more — in the machine's history (`withPlaced`) and on the calendar (`takenScreenBreakPanels(panels)`), on
      every device whatever each banked. `Spec.refused` (the same removal) keeps the machine from laying one there.
    - The break the line is in, or holds at itself, is the line's own: its band is not `movable`.
    - The work recorded under a break put over the past is cut where it refuses the task, in the drag's unit
      (`stripRecordsUnderPeriod`, one Ctrl+Z gives it back). Nothing fills the place it left.
    - Gone with it (2026-12-06): `SchedulerDomain.placeBreakByHand`, `SchedulerEngine.placeBreakByHand`,
      `SettleWorkUnderMovedBreak`, the machine's reading of `State.placed` (`BreakMachine.HandPlaced` is kept so an
      older row decodes, and read no more). A break banked `byHand` by an older build is still drawn blue.
- **History rewritten behind the line is a trigger, never a tick** (`SchedulerEngine.absorbBreakHistory`): a pause the
  devices observed late (`noScreenEvidence`, the swept cover of a wake) raises the bars the machine carries where it
  stands — it never MOVES the machine (moving it to the clock before a journey made the journey's steps all fall
  behind it, and the whole walk was skipped: start-up of account 3, 2026-09-30). Bars only rise.
- **A re-run of the scheduler drops what was deduced and not saved in history** (requirements § *Use of the set of rules
  output*; `SchedulerEngine.rebuildBreaksFromHistory`, after every set of rules the scheduler FINDS — `RefreshSchedule`,
  `ExtendSchedule`, `AdoptScheduleRules`; not `SwitchTpMode`, which lays a plan already held). The machine's bars are
  deduced, so they are REBUILT from history (`BreakMachine.rebuildFromHistory`) — and may go down: the banked breaks, the
  conducted breaks, the "no screen" observed (`noScreenEvidence`) and the stretches the line itself lived through in
  this process (`lineStretches`, in memory only, so a restart does not carry a mode a previous process deduced). A label
  history says nothing about keeps its carried bar (the rested start — rebuilding it would push it one cadence on at
  every re-run). A drag history still owes keeps its due, so an owed pose is announced once — and what it still owes is
  re-derived under the restrictive periods at the line (`BreakMachine.stillOwed`: `dueOf` with the pull, then the drag's
  reach), never read off a bar alone. A pose the pull brought in has its bar AHEAD of the line; reading "bar ≤ line"
  dropped it at every re-run and the next step pulled it back in, re-announced at every progressive stage (account 3,
  2026-09-30). **The rebuild moves the line to the clock under the OLD bars first, then takes the step it arms AT
  ONCE** (`breakMachineRearmed` wakes the cue sweep, which steps and announces; `RebuiltBarStepsAtOnceTest`). The
  machine does not move while nothing is armed, so it may stand well behind the line: a bar the rebuild dropped into the
  past was entered where the machine stood — a break started in the past and its cue swallowed as stale — and, with
  nothing woken, only when some other trigger came (account 3, 2026-10-03: the plan's 20 s gap sat on the calendar for
  20 s before the look-away was entered and spoken). The plan itself was already found from the line the run started at
  and published by compare-and-set; the calendar keeps the previous rules until then.
  - Drop the line's own stretches from the history and `ServerQuotaTest` goes over budget (≈ +3 MB of egress a
    month): in its scenario, as on a peer, a lock the OS log does not show is a stretch only the line saw, and dropping
    its bar re-publishes the pose windows.
- **A materialized break is never an input to its own placement.** `restrictivePeriodsOf` drops `screenBreak` panels.

### A break is not chosen inside a block the user placed that refuses it

- `docs/scheduler/scheduler_requirements.md` R42 (user, 2026-12-03): *"first x … for R"* takes only an R that *"can be
  chosen"* — *"without removing what a generated script must not remove"* — and R78: a generated script never removes
  what the user added. So a break due inside a block the user placed (`SchedulerDomain.isUserPlaced`) of a task whose
  tree rules refuse it (resilience `0` to the break's kind or to "no screen"; the 20s break's kind is not editable, so
  every task refuses it) starts where the block ends — after the breaks it is in, for a 20s break; at the first position
  past the block from the lock's start, for a rolled-back 5min or 15min break (2026-12-06).
- **One funnel**: `SchedulerDomain.breakEnvironment` lays a marker period of `PeriodKinds.breakRefusedKind(label)` over
  each such block (`breakRefusals`); `dynamicPeriodSpecs(screenBreaks, periods)` reads them into `DynamicPeriods.Spec.refused`,
  so every caller that hands the machine its periods hands it the refusals too. The markers cover no "no screen" (the
  pull ignores them) and nothing else reads them. The engine's compiled inputs are re-made when the tasks change (a
  resilience edit changes what a block refuses).
- **A 5min break cancelled by a 15min break stays pending until that 15min break has STARTED** — ahead of the line, and
  at the line too, before the mode there is read: the 15min break may place nothing after all (its window holds a lock's
  start: a night resuming at the block's end), and then the 5min break stands
  (`DefaultRulesOnDefaultAccountTest.a_users_block_inside_the_night_has_the_5min_break_at_its_end`).
- **A 15min break moved to p removes any 5min break at p** (`consequences.md`): where a block moves both to its end, the
  5min break gives way (`BreakMachine.fifteenMovedTo`: the 15min break's due is before p, a span refusing it ends at p).
- **The night gives way to the block** (R96; `SchedulerDomain.placedRefusing`): the sleep window and the hour before bed
  ahead of the line are cut where a block the user placed refuses them (`projectedSleepPeriods`), so the machine anchors
  on the night as drawn; where the night resumes after the block, its hour before bed is laid before it, where possible
  (`beforeBedPanels(state, …)`). `a_users_block_across_bedtime_has_the_night_start_at_its_end`.
- **A block the user set repeating is theirs on every occurrence** (R78): `SchedulerDomain.isUsersEdit` — what the
  rules give way to and choose no break inside — reads the occurrences ([`PanelRepeats`]) as the user's; `isUserPlaced`
  stays the outline's and the pin box's question.

### The modes

- **The `t_p` mode is TWO QUESTIONS, asked in order, and BOTH are about the ACCOUNT** (`SchedulerDomain.tpMode`, the
  one place it is decided). **Which devices are unlocked** — mode 1 while any device of the account is,
  `anyDeviceUnlockedAt` reading the input once off the **account-wide pause the calendar already draws**
  (`displayInactivityGaps`), so the mode and the Inactivity band can never disagree. And, where none is, **has a device
  SAID it is away**: mode 3 if at least one has the "I'm away" button on, mode 2 if none has. "I'm away" is the
  requirements' *"not on a computer"* (or phone) period, which *"can't be with 'no computer unlocked'"*: a
  device's flag cannot stand while that device is really locked (below), so mode 2 is every device really locked and
  mode 3 at least one device away at an unlocked screen. The engine reads it
  through a cache held on its inputs (`SchedulerEngine.baseTpMode`): for the same inputs the answer only changes where
  the line crosses an edge they hold, so it is not re-derived from the pause history at every move of the line.
- **The away flag LEAVES the device it was pressed on, or the second question is unanswerable**
  (`PauseCueGateway.syncDeviceAway` → `device_away`, migration 20260904000000). The engine's reading is
  `own || account`: the `or` makes the button take effect at the press, offline or before the round trip lands. **The
  display reads the same two facts** (`App.kt`: `userAway || accountAway`, off `SchedulerEngine.accountAway`).
- **A mode-3 stretch is drawn as one** (ADR 0002, `docs/invariants/calendar.md`): every device's layer covers it and
  the calendar hatches BOTH — which by the layers' own identity makes it a no-screen period. The away device is the half
  the OS cannot report, so the button feeds that layer itself (`SchedulerDomain.declaredAwayRegions`).
- **What is held at the line**: the 20s break in mode 2 (*"verifies not ('all computer shut' and 'all phone shut')"*),
  a pose in mode 1 (since 2026-12-05; from 2026-11-29 to then a mode-1 line entered a pose where it fell, and the plan
  drew inactivity at the chip). A held break is `]now line; now line + d]` — in discrete time `[t_p + 1, t_p + d + 1)`
  (`BreakMachine.Placed.coveredFromMillis`). `BreakMachine.keepDrag` is the one predicate.
- **A mode-1 line ENTERS the look-away and is in mode 3 until it leaves it** (`BreakMachine.effectiveMode`, read by the
  engine and the calendar through `SchedulerDomain.effectiveTpMode`; *"can't go in mode 1 during a '20s screen
  break'"*). "It" is the break the line entered: grown into a pose by the chain rule, the hold lasts to its end. Mode 2
  is never held. The plan is NOT redone for those twenty seconds.
- **Mode 2 is not mode 3: they differ by the look-away's drag and by the CUE.** The CUE is
  `DynamicPeriods.breaksAreNotifiedAt`, read in exactly one place (`SchedulerDomain.cueCrossings`): **in mode 2 a
  screen break is never announced**. The break is still placed and banked. The wind-down is not a screen break and is
  unaffected. Every machine transition is queued with the mode it happened in (`BreakStep.advancedMode` /
  `switchedMode`), so a flip inside a scan window still announces what the earlier mode crossed.
- **A period the line DRAGS obstructs nothing** (`SchedulerDomain.isDraggedScreenBreak`, the ONE reading; the mark rides
  the panel id, `DRAGGED_BREAK_ID_SUFFIX`). No instant of the timeline is ever inside it. Both answers about **what
  restricts the timeline** — `fillSchedule`'s `restrictions` and `SchedulerDomain.restrictiveKindsAt` — ask the predicate.
- **The plan is built around the breaks of the PROBABLE path, the ones the calendar draws** (user rule 2026-12-01:
  *"use the scenarios that are probable to happen to stay efficient"*; `SchedulerDomain.breaksTheLineWillMeet` =
  `screenBreakPanels` less the 20s break mode 2 holds at the line): every break, the poses included, obstructs the plan
  where it falls. Until 2026-12-01 it was the machine with the mode HELD — a line at a screen through every night
  ahead — so the big scheduler spent its work on a path the first lock threw away, and split each night's mode-1
  branch at every pose: on account 3 (q = 0.35) one run of the same ~130 s CPU now reaches 101 h ahead instead of
  36 h. The at-screen answer inside a night stays where it was: the mode-1 branch and the machine at the line.
- **What is DRAWN ahead is the machine for a line that follows the app** (`SchedulerDomain.screenBreakPanels` —
  `BreakMachine.predictExpected`): a line at a screen stays there to the next edge of a known no-screen period, then
  takes each break where it falls and is away in every known no-screen period; away, it goes on away. **Strictly inside
  one, it is at a screen at the chip only** (2026-12-05): the period ahead of the chip is the generated script's, Locked
  (the mode rules act at the chip alone). Held at a screen to the period's end, it drew 20s breaks and poses all through
  a night and moved the next day's breaks (`DefaultRulesOnDefaultAccountTest`). No task is laid under a break ahead of the line: the runs the rules name there hold at the line
  (`TaskPanel.heldAtLine`), and `SchedulerDomain.atLine` reads the breaks drawn ahead with the rules, so a pose ahead
  reads as the period it is (`scheduler.md` § *Across a retracted span…*).
- **A break is never STRETCHED to keep covering the line; the gap behind it is covered instead** — the derived
  **Inactivity** band, or **Sleep** inside a §17 window; the oblique layers hatch it by their own rule.
- **Modes 2 and 3: `t_p` is covered**, and the fill covers the WHOLE continuation, `[now, searchEnd]`, as an environment
  period — never a panel (a synthetic "Away" band shipped once and was reverted, 2026-08-31). A resilient task fills the
  away plan; with nobody resilient nothing is planned. A flip back to mode 1 lays the at-screen plan already found.
- **The now-line NEVER JUMPS — a distant position is a JOURNEY, walked in mode 2 except where the account was in MODE 3**
  (`SchedulerEngine.sweepNowLineTo`, one `SchedulerDomain.sweepStepMillis` at a time). A step never straddles an away
  span's bound; the swept stretch is covered as "no screen" (`noteSweptNoScreen`) — a history rewrite, not a move.
  **The journey walks the rules ALREADY HELD for its mode and searches nothing** (user rule 2026-09-30; requirements §
  *Progressive Calculation*: *"similar to a case where no CPU were available … the current set of rules output … is used
  to define the schedule as the $now line$ does its fast move"*): the plan found for its mode class with the last plan
  is laid (`layHeldModePlan` → `SwitchTpMode`), past the plan's front the rules' repetition is unrolled
  (`ExtendSchedule(unrollOnly = true)`, `ScheduleFill.Input.unrollOnly`) and where no rule reaches, nothing is placed.
  The landing re-plans. An engine that starts far past where the line last was walks the line there the same way
  (`catchUpAfterNotRunning`); the account's declared-away spans are asked of the server (`awaySpansFor`).
- **An app that was not RUNNING is not a device asleep** (`catchUpAfterNotRunning`, 2026-09-30): the requirements' mode-2
  fast move is for a device put to sleep. For a stretch the app was closed, the OS lock history of it is asked first
  (`lockedIntervalsQuery`, the reader the no-screen evidence uses, off the start path, bounded by
  `CATCH_UP_LOCK_QUERY_MILLIS`): the parts the device was UNLOCKED for are walked in **mode 1** and are no "no screen"
  (`reportTimeGap`'s `atScreenSpans`); only the rest is mode 2 and noted as swept. A history that cannot be read walks it
  all in mode 2. Walking an unlocked stretch in mode 2 barred the 5-min break for the hour after every restart (account
  3). Nothing that can bank is launched until the walk has landed (`start` → `startRunning`).
- **That walk is a calculation BEHIND THE DISPLAY** (`catchUpBehindTheDisplay`, 2026-12-11; `docs/scheduler/` l. 3, 86,
  114, 126). The instantaneous scheduler's ten seconds are laid first, on the line as loaded, with no rebuild of the
  breaks from the history (the walk sets out from the machine where the line stopped); then the window is held on that
  line (`TaskSchedulerViewModel.holdDisplay`: the calendar goes on with the clock from it, the breaks it held), the walk
  runs OFF the main thread (`planDispatcher`, `Dispatchers.Default` in both apps; a host passing none walks on the
  engine's scope, as the tests' virtual time needs; its landing's run is asked back on the engine's scope,
  `landingOwed`), the line it lands on gets its ten seconds, and only then are the intents dispatched meanwhile reduced
  (`dispatch` holds them; the engine's own go through `dispatchNow`) and the window shows the result, at once. It ran on
  the main thread before and never yielded: the window froze for the whole walk (7.5 s on a copy of the release account)
  and the ten seconds came at its end. `LaunchBehindTheDisplayTest`.
- **A mode flip applies the plan for the new mode CLASS, at once and on this device** (`launchTpModeReschedule` →
  `switchTpModePlan`), and moves the break machine at the edge (`advanceBreaks`), not at the next tick.
- **The SCHEDULER RETURNS A SET OF RULES, and that set is the whole of what the server is told about where breaks fall**
  (`SchedulerDomain.poseWindowsBetween` → `publish_break_rules` → `screen_break_rule`). The windows are the machine's
  drawn prediction (no pose is ever owed at the line since 2026-11-29: nothing drags one). The server never runs the scheduler.
- **"WHAT IS THE TASK TO DO NOW" IS ASKED WITH THE MODE** (`SchedulerDomain.currentPanelOf`, over the panel the runtime
  cursor holds): in either away mode an ON-SCREEN task is not at the line, whatever a plan built under mode 1 says.
- **That is NOT the away flag silencing the device** (`AwayVersusLockedCueTest`). A LOCK gates the OUTPUT
  (`deviceUnlocked`); "I'm away" gates nothing — it changes what is SCHEDULED. Neither suppression is marked delivered.
- **A LOCK ends "I'm away" — a level — and an UNLOCK clears it — an edge** (`SchedulerEngine.noteScreenSignal`, requirements
  2026-09-30: the fake period cannot be with the real one). The declared-away stretch closes at the lock; the OS lock
  history covers what follows. Both are read off the platform's own lock/unlock notification. **Never add a timer for
  it.**
- **A LOCK silences this device; "I'm away" does NOT.** `effectiveScreenActive()` answers *is anybody working here* (the
  away flag masks it); `deviceUnlocked()` answers *may this device say anything* (the raw lock). **Every §11/§15 output
  gates on `deviceUnlocked`**; a task switch and a pose due are suppressed, not spent. **An ALARM is the one deliberate
  exception** (ADR 0010).
- **"Look away now" is a conducted 20 s break started on the machine the line carries** (`SchedulerEngine.conductBreak`
  → `SchedulerDomain.conductScreenBreak` → `BreakMachine.conduct`): a look-away falling due while it runs joins it (the
  chain rule) and it bars the next one for twenty minutes. It is never banked; it is **recorded as a period**
  (`RecordConductedBreak`) **at the press**, on [press, press + 20 s], marked `TaskPanel.conductedBreak` — load-bearing,
  since the first bar keys on a dynamic PERIOD. The press is a user edit: only the user, the mode rules, the generated
  script and the memory limit managers modify the line (`docs/scheduler/`), so the engine never writes it into the past
  once it ended (2026-12-04). A newer press replaces the one it interrupts, whole (two touching 20 s breaks would be one
  stretch longer than 20 s); one the app stopped in stays. The press re-plans (`requestReschedule`).
- **A conducted look-away IS a 20 s screen break** (2026-10-03): its kind is "20s screen break" (`PeriodKinds.BREAK_20S`;
  one an older build recorded as `inactivity` is healed by `TaskPanel.restrictiveKind`), it lays its "no screen" — and
  through it the layers — like a drawn break (`SchedulerDomain.statedKindRegions`), and **no work is recorded inside it**:
  every banking cuts it out by `breakRefusedRanges`, exactly as it cuts the banked breaks (`appendRecordOutsideNoScreen`),
  and what was banked across it is cut when it is recorded (`SchedulerDomain.withWorkOutOfBreaks`, also the decode
  heal). Account 3 at 11:27:36 showed a task panel
  inside one, with no "no screen" and no layer (`ConductedBreakIsABreakTest`).
- **A look-away the conducted break makes vanish leaves its gap to the re-plan** (2026-12-04). The bridge that filled it
  with the task on both its sides (user spec 2026-09-27, `vanishedPastBreaks`) is gone: it banked task records behind
  the chip, a writer `docs/scheduler/` does not allow, and ahead of the chip it was a second copy of the generator.
- **The idle check at the line REPORTS, it never re-plans** (`SchedulerDomain.planMismatchAtLine`,
  `SchedulerEngine.guardPlanAtLine`), and runs only at an armed trigger (a machine transition, a plan panel's end).
- The **end** of a break is a notification, not only a voice cue (§ *The Notifications switch* below).
- A screen-break panel has **no Edit** (no editable object behind it). A sleep band's menu leads with Edit.

### Notification / voice-cue triggers

Must be **mathematically accurate** — a pure function of which boundary instants the line crossed (each fires exactly
once, in order), never of how a sweep/heartbeat happens to align with the calendar.

**Every break cue is a transition of the break machine** (`SchedulerDomain.cueCrossings` over `BreakMachine.Event`): a
look-away where the line ENTERS it (`Event.Started`, resumed at its end), a pose where it falls due — owed at a line that
drags it (`Event.Owed`, and the owed drag is a level offered at every sweep until announced), entered at one that does
not (`Event.Started`), or grown out of the break the line was in (`Event.Grew`). The runtime applies each transition at
the instant it was armed for however far one leap goes, and the cue sweep self-delays to the next armed trigger — the
machine's, the rule cursor's (a panel edge, a wind-down, a reminder), a look-away's resume. Nothing in the sweep asks
where a break falls. The pose de-dupe keys on the instant it fell due.

**The sweep also carries the periods' notices** (user rule 2026-10-15, `CueKind.PeriodNotice`, the rule cursor's
`notices`): "<the period's title> — Starts in 20 min, at 21:40", spoken "<title> in 20 minutes." A moment the user
asked to be told about, so it is a reminder's, not a break's: the alarms' lateness budget (`ALARM_FRESH_MILLIS`), no
lock gate, any `t_p` mode; de-duped on the notice's id (kind, period start, lead). `scheduler.md` § *A KIND may ask to
be told of its periods AHEAD*.

**A period's notifications may TELL THE TIMELINE** (user rule 2026-10-16, `PeriodKindStyle.tellsTimeline`, on by
default for the 5 and 15 minute breaks): the break's start notification and the kind's notices append, one line each,
what the timeline holds over the period and the first thing after it — "at 16h11, task A". One function,
`SchedulerDomain.periodTimelineLines` (asked through `notificationTimelineLines`, which reads the setting), over
`state.panels` with repeats expanded; never a screen break, an inactivity stretch or the period itself. The voice says
only the break.

**The sweep also carries the §14 reminder tags and the wind-down** (the rule cursor's crossings,
`RuleProgram.Cursor.moveTo`), for the same reason: a leap that crosses a reminder and a break must say them in the order
they were due. Their occurrence source is the tags themselves; they de-dupe on the tag's stable id —
`docs/invariants/alarms-and-timers.md` § *A reminder is announced by the SWEEP, never armed*.

**A break's start notification says what the break RUNS OUT INTO** — one function,
`SchedulerDomain.screenBreakStartNotificationMessage` over `screenBreakFollowOn`, so the cue sweep and the manual
"Look away now" cannot word one break two ways. The rule is a pair of coverage questions asked of `state.panels`: the
break's START is covered by no qualifying period and its END is (half-open, so a period beginning at the break's own end
instant IS what follows it). Qualifying is a period the **USER** drew (`ScreenBreakFollowOn.UserPeriod`) and §17's
**`before bed`** hour (`BeforeBed`). A dynamic period, a conducted break and a derived sleep window never qualify; a break
wholly inside a qualifying period says nothing.

Staleness is judged only by the crossing's REAL age (`BoundarySweep`, 2-s budget), never by sim distance or scan-window
position. The machine's transitions and the cursor's crossings are queued until the sweep announces them (bounded by
`PENDING_CUE_REACH_MILLIS`), so no crossing is clipped by a clock jump.

### A click on a notification

User rule 2026-10-03 (`NotificationClickTargetTest`):

- **Every click brings the app to the front; one about the schedule also opens the calendar** — or brings it back and
  focuses it, through the lateral menu's own `openNewWindow(Calendar)`. "About the schedule" is the task to do now and
  the screen breaks (a look-away's start and end, a pose, a "Look away now"): `NotificationTarget.Calendar`, passed at
  the `notifyUser` call. Everything else is `App`.
- **The target is decided where the notification is posted; the platforms only carry it** to `NotificationClicks`,
  the one channel `App` answers from — a pending click (a `StateFlow`), so a tap that launches Android's activity cold
  is still answered once `App` has composed. Desktop: the tray icon's action (a balloon click; a double-click on the icon
  too, so the last balloon's target is taken once and only within two minutes) raises the window through
  `DesktopAppWindow`, which `desktopApp`'s `main` fills in. Android: each notification's content intent brings the
  launch activity up with the target as an extra (`onCreate` / `onNewIntent`). iOS: a tap opens the app; the target
  rides in `userInfo`, not yet handed over (it needs the Swift notification-centre delegate).

### The Notifications switch silences the OUTPUT, never the record

The lateral menu's **Notifications** switch and `Ctrl+Shift+Alt+N` are one lever
(`SchedulerState.notificationsEnabled`, persisted + synced; an Undo/Redo unit since 2026-10-01 — `SettingsDelta`, as the
voice switch).

- **`SchedulerEngine.notifyUser` is the ONE funnel and the ONE place the switch is read.** Every notification
  the app posts goes through it — a break's start and end, "task to do now", the wind-down, an alarm, a
  chord's own receipt — so there is no exempt caller and no second gate. A mute with a list of exceptions is
  not a mute; never add the check anywhere else, and never post around it.
- **Every notification is SPOKEN from that same call.** A notification is written for a user who is not
  looking at OmniApp, so a silent one only reaches somebody already watching the corner it appears in. The
  funnel posts and speaks together, at one instant — which is what makes it impossible for a new notification
  site to be silent by forgetting to add a cue beside it. Never speak a notification anywhere but here.
- **What it SAYS is its own short sentence, not its text read out** (user spec 2026-09-26). The written half is
  read at leisure and may carry detail (a chord, a task's path, step deadlines); the spoken half is heard once,
  in passing, and says what just happened or what to do: a chord's receipt says what the press does ("I'm
  away" / "I'm back", never the chord), a task switch "Current task: <title>", a ring "Time's up: Tea". Every
  such sentence is built in ONE place (`engine/SpokenMessages.kt`, `SpokenMessagesTest`) and handed to
  `notifyUser(spoken = …)`; a call without one reads its text out (`spokenNotificationText`). The one silent
  notification is one whose consequence speaks at once after it (`SpokenMessages.SILENT`: "Look away now",
  whose look-away speaks its cue).
- **A phrase with a bundled recording is named, and everything else is synthesized from its own text.**
  `notifyUser`'s `cue` parameter is passed by exactly the two notifications §15 fixes word for word (the
  look-away's start and its resume), so those keep the shared Piper voice; every other phrase carries a task
  title, an alarm's label or a chord and cannot be pre-rendered, so it goes to the platform synthesizer
  ([`VoiceUtterance`], `spokenNotificationText`). Do **not** grow `VoiceCue` to try to cover them: an enum
  that cannot say a task's name is not the funnel for a notification that must.
- **The mute silences BOTH halves; the voice switch silences the voice alone.** `notificationsEnabled` is
  "cancel every notification", and the loud half is not the one it may leave running. `notificationVoiceEnabled`
  (persisted under its original key `lookAwayVoiceEnabled`) is the switch for the spoken half — with it off
  the notifications still post, silently.
- **Turning the voice switch off cuts what is already queued** (user rule 2026-10-01;
  `SchedulerEngine.launchVoiceSwitchMute`): the phrase sounding and every one waiting behind it in the platform's
  queue (`stopSpeaking`), at the switch's on→off edge — whichever device flipped it, since it syncs. `notifyUser`'s
  gate stops the ones to come; this stops the ones handed over before the flip. Launched from `start()`, so it
  holds during a restart's catch-up too.
- **The ONE voice with no notification behind it** is the pause-over cue an OS alarm fires on a phone whose
  user has walked away from every screen (ADR 0006): there is nobody to read anything and the app is not even
  running. Every other phrase the app speaks is a notification.
- **The log is written BEFORE the platform call, muted or not.** The History window's **Notifications** source
  answers "what did the app decide to say", which is why it was never proof of delivery — and why the switch
  can silence the interruption without touching the record.
- **The log records the `cue` the notification was spoken with** (`NotificationLogEntry.cue`), and the History
  window replays a row through `NotificationLogEntry.utterance` = the same `VoiceUtterance.forNotification`
  call — and so does the sentence it said (`NotificationLogEntry.spoken`, persisted with the entry; an entry
  older than it reads its text out, as it was spoken then). Do not re-derive the cue from the text: a look-away's start and a rest pose's are both titled
  "Screen break" and only one plays the WAV. A new `notifyUser(…, cue)` needs nothing else.
- **Switching off also withdraws what the OS is still showing** (`cancelSystemNotifications`): a notification
  sits in Android's shade / iOS's Notification Centre until dismissed, so "cancel every notification" has to
  answer the pile already on screen too. The desktop actual is a deliberate no-op — a tray balloon cannot be
  recalled.
- **The CHORD switching back on posts one notification saying so, and that is load-bearing.** The chord's
  receipt is raised before the action, so on the un-mute press it is still muted and swallowed; this is that
  press's receipt, posted from the far side of the flip (`setNotificationsEnabled(fromChord = true)`). Turning
  them *off* announces nothing extra — the receipt for that press goes out normally, just before the mute takes
  hold. **The lateral menu's switch announces nothing either way** (user rule 2026-10-03): the user is looking at
  it, and its position and title already say it worked.
- **The LOCK gate is not a second mute, and that is why it is not here.** The switch answers *may the app
  speak at all*, which is one question with one funnel; `deviceUnlocked()` answers *is there anybody at this
  device to say it to*, which is asked per cue, before the funnel, and decides whether the cue happens — the
  look-away's start has always been asked it. Do not fold it into `notifyUser`: an alarm rings a locked
  machine on purpose (ADR 0010), and a funnel with an exception is what this section forbids.
- It says nothing about the **schedule**: a break still starts and ends where it did, silently.

---

