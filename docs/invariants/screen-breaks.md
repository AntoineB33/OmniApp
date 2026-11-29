# Screen breaks, cues and notifications

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `CLAUDE.md`.

---

## The break rules are also asked at random

`BreakMachineFuzzTest` (2026-10-10, in `:shared:jvmTest`): the now line moved by random amounts and its mode switched
at random between the three, 300 seeds of 400 steps, and every break the line leaves behind checked against
`docs/scheduler/scheduler_requirements.md` § *screen breaks* — it lasts as long as its name implies; no two overlap; after a
break of a label has ended, none of that label inside its bar; the line is never in mode 1 during a 20 s break; no
20 s break starts under a mode-2 line; the events say what the state holds. `BreakMachineTest` pins each rule on the
case that shows it; this asks them of whatever sequence the seeds reach.

- **What it does not ask**, so a green run says nothing about it: the pull to the start of a known "no screen" period
  (the one rule the requirements let contradict the others — there is no such period on its timeline), a break a hand
  placed, and the bars a STRETCH away from a screen sets (the machine reads *"after a 15 minute 'no screen'"* as
  after the stretch has ended, so a 5min break 45 minutes after a 15min one, the line still away, is taken there).
- **What it found**: two breaks can TOUCH — a 20 s break starting at the very instant a pose ends — when the mode
  switches to 1 at that exact millisecond with a 20 s break owed since before the pose. In continuous time that has
  no length, and a second later it is the requirements' own rule (the end of a pose bars no 20 s break), so the test
  asks "never overlap" and the machine is unchanged. Read strictly, the chain rule would make them one break.

---

## Screen breaks — the three dynamic restrictive periods

→ ADR 0003, ADR 0017, `docs/scheduler/scheduler_requirements.md` § *Default restrictive periods*. The three are the 20-s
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
- **The rules, as transitions:**
  - *As early as possible*: a break falls due when the line reaches its bar. A machine with nothing to continue from
    starts **rested**: each bar is what the past it can see sets (the banked record, the conducted breaks, the
    stretches of "no screen" behind the line — `BreakMachine.absorbHistory`), and a break that past says nothing
    about is barred one cadence from the line.
  - *"After the end of a 20s break, no 20s break in the next 20 minutes"* and each break's own recurrence
    (`ScreenBreak.intervalMillis`) are set when a break ENDS. **Only a 20 s break bars the next 20 s break**
    (requirements 2026-10-05; it was "a screen break", any of the three): the end of a pose bars none, unless a 20 s
    break was of its chain.
  - *"After … a 15 minute 'no screen'"* (`docs/scheduler/default_scheduler_rules.md`) is set when the line's stretch of
    "no screen" ENDS (a mode edge back to 1, or a break the line entered at a screen ending). **One threshold, 15
    minutes, for both**: it bars the 5 min break an hour and the 15 min break two; a shorter absence bars nothing
    (the 5 min break's other bar is a 5 min break, at its end) — until 2026-11-28 a 5-minute stretch barred the 5 min
    break, which is not the user's rule. It bars **never the
    20 s break** (the ≥15-minute clause that did was dropped the same day). The consequence is the requirements' own
    example: the 20 s break mode 2 drags through an absence — a night included — is entered where the line comes back
    to a screen. The poses that stretch took are barred from the line there (`switchMode`, and `absorbHistory` for a
    rest the line is still in), or they fall due again inside those twenty seconds and grow them into a pose that
    holds the line.
  - **A break is "no screen"** (user rule 2026-11-28: *"any screen break -> 'no screen'"*), so a break that starts
    where the last stretch ended CONTINUES it (`BreakMachine.enter`, `State.lastStretchEnd`): the 20 s break entered on
    return from a night ends the rest, and the 5-min and 15-min bars run from the end of that break, not of the night
    — as `absorbHistory` already read the record (breaks merged into the rests). Measured against the rule engine on
    the real account (`BreakRulesShadowTest`): 167 breaks over four nights, every one at the same instant.
  - **"No screen" itself** (user rule 2026-11-28): *("no computer unlocked" or "not on computer") and ("no phone
    unlocked" or "not on phone") -> "no screen"* — `RuleEngineBridge.BREAK_RULES` in the rule language.
  - **A journey tells the machine each stretch's mode where the stretch STARTS** (`sweepNowLineTo`). The machine
    walks in the mode it holds and takes a new one at the line; told by the step that ended a stretch, it walked every
    stretch in the mode of the one before. A break falling due INSIDE a stretch is taken there
    — the stretch bars what comes after it, never the break it is the taking of.
  - *The chain rule*: a break falling due while another is in progress (or touching its end) joins it; the break the
    line is in becomes the longest of them from the same start (`Event.Grew`), re-banked as that. A break falling due
    within the reach of a dragged one joins the drag; a longer one **teleports** onto the line
    (*"the 15min break teleports 5 minutes backward, starting right after $now line$, the 5min break is removed"*).
  - *"In a 'no screen' period, if t_b is the start of a screen break and $now line$ < t_b, the break starts at
    max($now line$, t_s)"* (`BreakMachine.dueOf`): a bar inside a known no-screen period ahead is pulled to its start,
    or to the line if the line is already in it (a mode-1 line retracts the period, so `t_s` is the line). **Once per
    continuous period and label** (`State.taken`): a later bar of that label inside the same period waits for its end.
    A continuous period includes the line's own stretch and the last one it ended (`State.lastStretchStart/End`), so a
    line that comes back to a screen inside the night it walked into while away owes nothing the night already took
    (start-up of account 3, 2026-09-30).
  - **The owed pose a prediction takes at the line takes its period's occurrence too** (`BreakMachine.predict`,
    `Policy.TAKE_POSES`, 2026-10-02): the calendar's look ahead enters the dragged pose by a shortcut, not through
    `enter`, and it left `State.taken` unset — so inside a known no-screen period (the hour before bed) the next
    bar of that label was pulled onto the pose's own end, and two 15-min breaks were drawn back to back right after
    the line. The shortcut now writes the same `taken` key `enter` does.
  - It reads **no task, no pre-placed block and no emptiness**: *"the three screen breaks are placed everywhere in
    the timeline as earliest as possible"*. The walk pushed a break out of any stretch nobody could run in, a rule
    the requirements do not have. The environment it reads is the no-screen periods (`BreakMachine.chainsOf`).
- **What is armed** (`BreakMachine.nextEventMillis`): the end of the break the line is in, each break's due, and — while
  a break is dragged — the instant each other break's due comes within its reach. The runtime compares the line with
  that one instant and does nothing before it. A mode edge and a history rewrite are triggers of their own.
- **Banked the moment the line enters it, and never moved** (`SchedulerDomain.stepScreenBreaks`, `FrozenScreenBreaks`,
  requirements § *frozen past*). `Event.Started` banks the whole break from its start; `Event.Grew` re-banks it as the
  longer one; the one removal is the requirements' own exception — a POSE a line switching to mode 1 is inside
  (`Event.Removed`): it is un-banked and owed again. **The calendar draws the past from this record and nothing
  else** (`takenScreenBreakPanels`, bisected to the visible window). A first banking invents no past: nothing is banked
  behind the line's first moment.
  - **The machine is persisted with the front** (`FrozenScreenBreaks.machine`, `screen_break_front.machine`, schema v17
    / `16.sqm`), so a restart continues from it. A row written before it (NULL) starts the machine rested at the line,
    its bars raised by the record. A record whose front is more than two days behind the line is not continued from
    (`FrozenScreenBreaks.STALE_AFTER_MILLIS`); a machine a hair AHEAD of the caller's instant (a clock read a few
    milliseconds apart) still is (`SchedulerDomain.breakMachineAt`), or every break would be placed a few milliseconds
    off the ones drawn and banked.
  - **LOCAL-ONLY, pruned at 90 days** (the requirements' exception 2): `screen_break_history` / `screen_break_front`.
    `lineMillis` beside the front is where the line last was: an engine that starts far past it walks the line there
    in mode 2 (below). The front is written on a 20-s real-time cadence (`persistFront`), a transition at once.
  - **A banked break and recorded work never overlap**: work is recorded minus every banked break refusing its task.
  - **A break is put by hand, behind the line or ahead of it** (anomaly 2026-10-06, user rule 2026-10-07 *"Any block
    can be dragged, it then gets a blue outline"*; requirements' exception 1 — *"When the user … wants to rewrite
    history"*; `SchedulerDomain.placeBreakByHand`, `SchedulerEngine.placeBreakByHand`, `MovedPastBreakTest`). ONE rule
    for both sides, and a break stays what it is — this device's break history and the machine the line carries,
    never a panel (a panel would sync to devices that each banked their own):
    - **put behind the line** it was taken there: banked `byHand` (`screen_break_history.by_hand`, schema v18 /
      `17.sqm`), whatever it was before; refused over another banked break. The work recorded under it goes
      (`ClearWorkUnderBankedBreak`, outside Undo/Redo like every record strip); where it USED to stand, what
      stands is chosen from the edges (`FillVacatedBreak`, `calendar.md` § *What stands where a dragged period
      was*): the task working on both sides gets the hole back;
    - **put ahead of the line** it is `BreakMachine.HandPlaced(label, from, to)` on the machine (`State.placed`,
      persisted with the front): `dueOf` reads it (`handDue`) — an occurrence due in `[from, to)` waits for `to`, one
      due in `]to, from]` is due at `to` — so the machine lays none of that role where it was picked up, and takes it
      where it was put (`Event.Started.byHand`, banked as the user's). Spent when an occurrence of the label starts.
      The pull, the chain rule and the modes apply to it as to any due: a line at a screen still drags a pose;
    - **put across the line** it stays on its side, against the line. The break the line is IN or DRAGS is the line's
      own and is never moved.
    The engine is still the record's one writer: it persists at once, rebuilds the bars from the history that leaves
    (`rebuildBreaksFromHistory` — a 15 min break moved an hour back is owed an hour sooner), re-arms the machine and
    asks for a re-plan through `requestReschedule`. **The blue outline rides the panel id** (`HAND_BREAK_ID_MARK`,
    `isHandPlacedScreenBreak`, read by `panelOutline`), for the reason the dragged mark does. Not an Undo unit: the
    record is local-only and outside the history — drag it back.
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
- **Who is dragged depends on the mode** (`DynamicPeriods.dragsAt(label, mode)`, the ONE predicate): the two poses in
  **mode 1** (*"$now line$ must not be covered by the period 'no screen'"*), the 20 s look-away in **mode 2** (*"the
  $now line$ must be in mode 1 or 3 before entering the 20s break"*). A dragged break is `]now line; now line + d]` —
  in discrete time `[t_p + 1, t_p + d + 1)` (`BreakMachine.Placed.coveredFromMillis`) — and never happens while the
  mode holds. A line that becomes covered (a lock, the away chord) ENTERS the pose it was dragging at that instant; a
  line switching to mode 1 inside a pose removes it and drags it again.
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
- **The plan is built around the breaks the line WILL MEET** (`SchedulerDomain.breaksTheLineWillMeet` —
  `BreakMachine.predict` with the mode held). At a screen a pose the line reaches is dragged, and every break falling
  due within its reach joins it, so only the look-aways before the first pose obstruct and the plan runs straight
  through the rest. A line away is covered from now on — one stretch of "no screen" — so it takes each break once.
- **What is DRAWN ahead is the machine for a line that follows the app** (`SchedulerDomain.screenBreakPanels` —
  `BreakMachine.predictExpected`): at a screen, it takes each break where it falls and is away in every known no-screen
  period; away, it goes on away (the plan's own breaks). No task is laid under a break ahead of the line: the runs the rules name there hold at the line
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
- **A mode flip applies the plan for the new mode CLASS, at once and on this device** (`launchTpModeReschedule` →
  `switchTpModePlan`), and moves the break machine at the edge (`advanceBreaks`), not at the next tick.
- **The SCHEDULER RETURNS A SET OF RULES, and that set is the whole of what the server is told about where breaks fall**
  (`SchedulerDomain.poseWindowsBetween` → `publish_break_rules` → `screen_break_rule`). The windows are the machine's
  drawn prediction; **a pose the line owes publishes its own window alone**, from its due and one length long — a fixed
  pair, so the rules do not move with the line at every beat (the breaks after it depend on when it is taken, and the
  line taking it is an edge that publishes again). The server never runs the scheduler.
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
  (`RecordConductedBreak`) once it completes, marked `TaskPanel.conductedBreak` — load-bearing, since the first bar keys
  on a dynamic PERIOD. A superseded one leaves no trace.
- **A conducted look-away IS a 20 s screen break** (2026-10-03): its kind is "20s screen break" (`PeriodKinds.BREAK_20S`;
  one an older build recorded as `inactivity` is healed by `TaskPanel.restrictiveKind`), it lays its "no screen" — and
  through it the layers — like a drawn break (`SchedulerDomain.statedKindRegions`), and **no work is recorded inside it**:
  every banking cuts it out by `breakRefusedRanges`, exactly as it cuts the banked breaks (`appendRecordOutsideNoScreen`),
  and what was banked across it before it ended is cut when it is recorded, AFTER the vanished look-away it replaced is
  bridged (`SchedulerDomain.withWorkOutOfBreaks`, also the decode heal). Account 3 at 11:27:36 showed a task panel
  inside one, with no "no screen" and no layer (`ConductedBreakIsABreakTest`).
- **A look-away the conducted break makes vanish is replaced by the task on both its sides** (user spec 2026-09-27): what
  vanished is a break the plan was cut around that STARTS between the press and its end, that the line did not bank and
  that the machine no longer places (`SchedulerDomain.vanishedPastBreaks`). When ONE task's boxes touch both edges, the
  task fills it, in the reduction of `RecordConductedBreak` and nowhere else. A break that began before the press happened.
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

