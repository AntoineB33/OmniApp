# Screen breaks, modes, cues and notifications

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `AGENTS.md`.

---

## The break rules are asked at random

The judges share no code with the scheduler (`:shared:jvmTest`, package `spec`):

- `EyesRulesOracle` — the two goals under *"Screen breaks"* of `docs/scheduler/default constraints and optimization goals.md` (the user's) as code, and
  what the modes ask of the chip, written from that text alone. Its header states every reading the text leaves open; a reading
  the user overrules is changed there, never a check weakened.
- `EyeBreaksTest` — where the breaks fall ahead, over random lines, against that judge. `BreakMachineFuzzTest` — the
  machine moved at random with the user acting and switching modes here and there, against the WHOLE past: it keeps only
  what a rule can still read, and the breaks ahead must be those the past whole gives.
- `DefaultRulesOnDefaultAccountTest`, `StartStateTest`, `TasksThatNeedNoScreenTest`, `specCheck` — what the calendar DRAWS
  (`DrawnLine`), judged. `DrawnFutureIsStableTest` — a line that lives what was drawn draws the same future. `specCheck`
  first walks the copy's line from its record's front to the chip, as the app's catch-up does: judged half-walked, a closed
  app's line shows a break "due" that the app never draws (2026-12-17).

`-Domniapp.specSeeds=<n>` runs more seeds, `-Domniapp.specSeed=<s>` one. A test that moves a line uses `LivedLine`: the engine
records each night once it is behind the line, and a line stepped without that sees the night vanish at its end.

---

## Screen breaks — "eye rest and moving"

→ ADR 0003, ADR 0017, ADR 0018 (the 20 s and 15 min breaks they speak of went 2026-12-27). There is ONE break: 5 minutes of
*"eye rest and moving"*. Terminology: the user reads **"eye breaks"** since 2026-12-27; the code
identifiers and persisted keys say "screen break", and "less intensive" for "light eye-strain". **A name of before is still read**: in a rule
(`UserRules.FORMER_NAMES`, `LineModes.FORMER_TITLES`), as a category's title (`SchedulerDomain.isLightEyeStrain`), as a stored title
(`PeriodKinds.migrateStoredTitle`, `NotificationSource.of`); `FormerElementNamesTest`. Its kind keeps
the name it was stored under, `PeriodKinds.BREAK_5MIN` ("5min screen break"), titled as the user's text names it. `BREAK_20S` and
`BREAK_15MIN` are kinds of the past: what holds one is still read and drawn, and nothing lays one, but "Look away now" its 20 s.

### One element, one calculation, one machine

- **What the breaks are for is an `s` with "high eye-strain" or "light eye-strain"**: a task that needs the eyes (the
  first, unless it is of the category "light eye-strain"), a "user action" point, a mode. In the app's model a period that is or
  carries "no screen" (`PeriodKinds.coversNoScreen`) has neither.
- **What counts as a stretch is "eye rest and moving" or "sleep"**, 5 minutes of it. "Relaxing without screen", a lock, a task that
  needs no screen or an empty plan is none: leaving early is a break only once "eye rest and moving" is placed.
- **Where the breaks fall is `EyeBreaks`, and nothing else**: read from what is on the line — the breaks lived, the action points, what the
  user placed, removed or refuses, the modes gone through. Pure; no state of its own.
  - After an intensive `s`, one stretch that touches the hour from it: a break begins an hour at most after the first such `s` past the last
    stretch. After a less intensive one, one of 15 minutes or two of 5 apart in the TWO hours from it: two, evenly apart
    (57 min 30 s of work between them), which leave less time without a task. One that is there already is one of the two.
  - As late as that allows, for the fewest of them; earlier where it costs no task any time.
  - Refused there, it comes right before; where it cannot, after. An hour that has none already: at once (*"the necessary distance to extend
    i must be as low as possible"*).
  - **What a break asks around it, by the user's rules, holds from the step it is put at** (`Spec.keeps`, `UserRules.KeptAround`).
  - Less than a second is no place for a break, nor for a piece of one.
- **A break comes before the goals** (*"absolute priority over the next ones"*): what the scheduler placed never
  keeps one from being placed, or moved back; only what the user placed, their rules and the nights do.
- **`BreakMachine` moves the line over it**: the breaks the line is in, the ones lived as far back as a rule can read, the
  actions that can still change an answer, the modes the line went through (`State.rests`). Nothing deduced (a due, a bar, a
  drag) is carried, so nothing is re-derived when history is rewritten. Do not add a deduced field beside them.
- **A break the line entered stays for its whole nominal length** until an action, a mode or an edit refuses it where the line
  is. What is ahead is then read again: a break that was not whole is no stretch, so it is asked again.
- **A "user action" is a point** (`BreakMachine.act`): in a rest it puts "high eye-strain" there, so it cuts the break it
  falls in (`Event.Cut`). Elsewhere it changes nothing while the work around it is there; where that work is later removed the
  points still say the eyes were used (`BreakMachine.knowingActions`). **A mode wins over it**: where the chip went in a "light
  eye-strain" mode, the point is less intensive like the rest (`EyeBreaks.Walk.less`).
- **What is armed** (`BreakMachine.nextEventMillis`): the end of the break the line is in, the next break's start, where the mode
  changes what is ahead. The runtime compares the line with that one instant and does nothing before it.
- **One list of what can move a break**: `SchedulerDomain.breaksReadOf(state)`, the key of the calendar's own reading and of the
  engine's (`BreakInputs.holdsFor`). What `breakEnvironment` starts to read is added there, or one of the two goes stale.

### The breaks and the plan read each other

A run of a task that needs no screen, or what the plan leaves empty, has no `s`: the hours start after it. And a break turns away who
needs the eyes.

- **The plan is built around the breaks, and the breaks around the plan, until both hold** (`fillSchedule` →
  `heldToItsBreaks`, `heldToUserRules`), only where an account has a task that needs no screen (`hasLeafOffScreen`): with
  none, no plan moves a break. `stands(plan)` is the test a plan must pass, the searched and the joined ones too;
  `keptForDrawn` says who is kept out of where so that the breaks a plan was made for are those it draws.
- **What the plan leaves empty** is kept in memory (`state.plannedIdle`), never stored: `breakEnvironment` reads it with the
  user's removals (`script.leftEmpty`) and the last plan's own gaps.
- **Who is in a break** (`InTheBreaks`): whoever may be there by its resilience, the task whose run it touches — of two, the
  one that has the less of its minimum —, else the one furthest under its share. On the calendar it is a run like any other.
  What they have there counts for the rest of the plan (`ScoreModel`'s `given`).
- **Who is there for a break alone is in no run of the plan** (2026-12-30; `auto/break/`, `isBreakFiller`): they go with the
  break, wherever it goes. No plan is made of them (`placementsOf`), none is sent to another device with them; the breaks read
  them like the rest of the plan (`eyesRests`). Kept as a run they stayed where the break had been: 5 minutes of a task in the
  middle of another one's run, against *"Reach the minimum time targets as much as possible"*. `NoStrayPieceTest`.
- **A break that keeps turning as the plan is laid again leaves a rest in its place**, whether it is there or not
  (`keptAsRest`): one due for the few minutes before a block of the user's, say, is no longer once who rests the eyes is there.
- **A pause of one run at a break is part of that run's rest** (`underPauses`, `breakPausedKind`).
- **Where the user's rules and the breaks turn in circles** (a rule that empties the time before the very break it reads), the
  break's own time is left without screen tasks (`BreakEnvironment.paused`).

### The user's modes

`LineMode` (five switches), `LineModes.atChip`, `ChipMode`; `LineModeSwitchTest`, `ModesInTheEngineTest`, `PlanInEachModeTest`.

- **What a mode asks is asked of the chip alone**, by whether a device of the account is unlocked there. `LineModes.atChip` is
  the one place it is decided, for every combination: of two that contradict each other the one switched on last is, and of
  the others what it leaves possible. **"High eye-strain when screen on" is on by default**; "reading a book", "light
  eye-strain when screen on", "light eye-strain" and "inactivity" are off.
- **Some combinations are impossible** (user 2026-12-27; `LineModes.impossible`): one that asks for "high eye-strain" and one for
  "less intensive". **Switching a mode switches others with it** (`LineModes.actionOf`, one action for on, one for off): by default, on
  switches off those it cannot be with; a less intensive one off gives "high eye-strain when screen on" back. The user changes each
  under the mode's switch (`LineModeField`; `SchedulerState.modeActions` keeps only what is not the default). A switch that would end on a
  NEW impossible pair is refused (`EditRefusal`), and an action that is one in itself says so in red. Two devices' switches merged can still
  make one: it is shown in red, and the one switched on last is.
- **So with a screen on, a break due waits ahead of the chip** (*"eye rest and moving" → no "high eye-strain"*): told once,
  where it fell due (`SchedulerEngine.tellDue`), and taken when the screen goes off. With every screen off, or that mode off, it is entered
  where it falls.
- **A mode asking for a kind of screen task plans the tasks of it** (`SchedulerDomain.tasksOfMode`): under an intensive one no task of the
  category "light eye-strain", under a less intensive one those alone, and no difference where the account has none.
- **Every stretch with the screens off is remembered** (`ChipMode.remembered`), by the machine and by what the pauses are derived into
  (`LineModes.passed`) alike: a break begun there was told to nobody. It is NOT a `ChipMode.leaves`: that wakes the machine at each turn.
- **What the user says of the screens behind the chip wins over the devices** (*""screen on" (but can be edited later by the user)"*,
  2026-12-27; `ScreenOnEdits`): a "screen on" period, or "no screen" and the four layer kinds, the newest first. It corrects the
  stretches with every screen off that `LineModes.passed` reads, so the breaks behind the chip are walked again. Only what was behind
  the chip when it was said: one laid ahead is a plan, and at the chip the devices alone are read. What the devices recorded is never changed,
  nor are the "Inactivity" bands and the layers drawn from it. `ScreenOnEditsTest`, `ModesInTheEngineTest`.
- **A mode wins over what the user placed** (*"Mode rules win over user edits"*, 2026-12-26): a break of theirs is not where a mode
  refuses it, neither entered nor counted, and goes on when the mode ends. With the default mode and a screen on, "eye rest and moving" dropped over the now-line is eaten by it. Mode "inactivity" switched off
  leaves "inactivity" over all they had put there by then. A mode rule of THEIR rules wins over
  their blocks too. Both by one mechanism, `ModesOverBlocks`: what the mode refuses of the blocks AT THE CHIP is under a "no B" laid from
  there to the block's end, and cut where the mode, the block or the rule ends. A block ahead is not touched before the chip is there. **The line eats the block as it goes** (`calendar requirements.md`): the calendar draws what is left ahead of
  the chip (`ModesOverBlocks.asSeen`, ids ending `/ahead`), and an edit of that piece is the block's (`SchedulerReducer.asSeen`). It is
  in no history (an undo reads the block from the edits still made). **A device answers its own changes alone** (mode, blocks, rules), never
  a "no B" that arrived: two that see different locks would lay and cut it in turn for ever, a push each time. `ModesInTheEngineTest`.
- **Where the modes say nothing of the eyes**, a device unlocked leaves them to who is there; none unlocked says nothing either.
- **The switches are the user's state** (`SchedulerState.modeSwitches`: mode, on, since when), synced, one history unit each; kept
  for 15 days once another replaced them. Mode "inactivity" switched off leaves its "inactivity" behind it as a period.
- **A mode switched, or a device locked or unlocked, is on the line from that instant** (`turnMode`): the machine goes over to it
  there, a break it refuses ends there or is pushed along, and the plan is made again only where who may be at the chip, or a
  long break, changed (`answerModeChange`). Another device's switch, or one undone, is behind the line: the past is walked again.
- **The plan is made as if the mode lasted**, and again at each change. With no task that needs no screen, a lock re-plans
  nothing.
- **Ask `ChipMode`'s questions, never compare a code.** The codes are in the stored machine (`screen_break_front.machine`,
  local): never renumber one a release wrote.

### Asleep, closed, locked

- **The chip is where it would have been had it moved on** (`scheduler requirements.md`): a stretch the program did not run in is
  walked with what the OS recorded of this device's locks, the modes that were on, and the instantaneous scheduler where a
  task that needs no screen may be there (`planJourney`; at most 3 s of planning per stretch, `JOURNEY_PLANS_COST_MILLIS`).
- **The lock records make rests behind the line, whatever the switches** (*"If the app looks at the records of locks and unlocks
  of the device …"*): `DeviceAssociation.awayStretches` over the account's sessions, held beside the record
  (`FrozenScreenBreaks.away`, never persisted). They are read at the start, when a device is back or when a reconcile brings
  a peer's rows, never on a timer. This device's own OS record is read only for the time the app did not run
  (`osUnlocksToRead`); where the OS cannot tell (iOS, the web) nothing is assumed before the first run, and the time the app
  was closed counts as locked. Windows' record knows sleep and shutdown, not Win+L.
- **An unlock is an action at the lock's last instant.**
- **A break due at the launch is announced** (`BoundarySweep.startAt`).

### User actions

- **Where they come from**: Windows input (`InputActivityRecorder`: the time of the last input, never which key) and
  Android usage access (`SleepHistory.android.kt`, asked on the first launch; *not* an accessibility service — user
  2026-12-12). Only the TIME is kept. "Ping this time" — the button and its chord — places one by hand.
- They reach the machine as they come; only one that cuts a break changes anything, and only that one re-plans.
- **They are the ACCOUNT's** (2026-12-22; `UserActions`, `UserActionsTest`, `UserActionsSyncTest`). Each second acted in is
  noted (`SchedulerEngine.userActions`) and kept as rows of up to twenty minutes, one bit a second, under
  `<device id>/act` in the table of the activity sessions. A row starts and ends at its first second: it is no stretch
  of activity. It goes with a reconcile once its twenty minutes are over, sealed (`E2ee.userActionsPlace`), once
  (`pushUserActions`); the server keeps a week, each device 90 days. No timer sends or asks for one.
- **A peer's action that falls in a rest walks the past again from there** (`firstInARest`, `replayPastBreaks`,
  `PastConvergesTest`): *"Delays in syncing between devices can modify data retroactively."* Elsewhere it changes nothing,
  and costs a look. So two devices agree up to the last rows they exchanged, not to the second.
- **On Android the phone's own history is read with them** (`actionHistory`), at most every ten minutes, from the last row
  on: a stretch the app was closed for has its actions from the first derive. The web keeps no sessions, hence no rows.

### The record

- **Banked the moment the line enters it** (`SchedulerDomain.stepScreenBreaks`, `actScreenBreaks`; `FrozenScreenBreaks`):
  whole, from its start; one cut by an action ends there. A break cut and started again is ONE band on the calendar (the
  pieces touch) and is announced once (`Started.again`). **The calendar draws the past from this record and nothing else**
  (`takenScreenBreakPanels`, bisected to the visible window). Nothing is banked behind the line's first moment.
- **The machine is persisted with the front** (`FrozenScreenBreaks.machine`, `screen_break_front.machine`). A row an
  older build wrote decodes with `lived = null`: not continued from, made again of the record. One more than two days
  behind the line is not continued from either (`STALE_AFTER_MILLIS`); one a hair AHEAD of the caller's instant is.
- **LOCAL-ONLY, pruned at 90 days.** The front is written on a 20-s real-time cadence (`persistFront`), a transition at
  once. When the account's pauses are derived again the record is walked again from what every device shares
  (`replayScreenBreaks`): history, never announced, off the UI thread, applied only if it banks other breaks.
- **A banked break and recorded work never overlap**: work is recorded minus every banked break refusing its task.
- **A leap meets the nights it crosses** (`SchedulerDomain.breakEnvironment` projects the sleep schedule from where the
  machine stands, not from the clock): projected from the clock, a line landing after a night found breaks inside it and
  inside its hour before bed. Once behind the line a night is the record's (`MaterializePastSleep`).
- **A break the user placed** (`docs/scheduler/calendar requirements.md`; `DraggedBreakTest`): dragged on the calendar or
  added from the Search window, it is the **user's period of the break's kind**, and a drag leaves "x -> no <break>" where
  it no longer is. Both are ordinary edits: in the state, synced, one Undo unit, blue. The machine reads them through the
  one funnel of the markers (`SchedulerDomain.breakRefusals` → `dynamicPeriodSpecs`):
  - `Spec.placed`: the line enters it at its start whatever the rules say. `byUser`: never banked (the period is the
    record), never drawn as the machine's, never cut by an action (the action is a point taken out of it).
  - `Spec.refused`: what the user, or a rule of theirs, keeps a break out of. `Spec.pausing`: a break that is part of the rest of
    the run around it.
  - `Spec.removed`: a banked break there is no more, on every device.
  - The work recorded under a break put over the past is cut where it refuses the task, in the drag's unit
    (`stripRecordsUnderPeriod`).
- **A removal of a "no screen" period refuses the break** there (`breakRefusals`): the break brings it. The night and its hour bring none
  since 2026-12-27, so they stay.
- **A materialized break is never an input to its own placement.** `restrictivePeriodsOf` drops `screenBreak` panels.

### A break is not chosen inside a block the user placed that refuses it

- *"first x … for R"* takes only an R that can be chosen, and a generated script never removes what the user added. So a
  break due inside a block the user placed (`SchedulerDomain.isUserPlaced`) of a task whose tree rules refuse it
  (`SchedulerDomain.periodRefuses`: resilience `0` to the break's kind, or to what it brings, "looking 20 feet away" and "no
  screen") starts where the block ends.
- **One funnel**: `SchedulerDomain.breakEnvironment` lays a marker period of `PeriodKinds.breakRefusedKind(label)` over
  each such block (`breakRefusals`); `dynamicPeriodSpecs(screenBreaks, periods)` reads them into `Spec.refused`, so every
  caller that hands the machine its periods hands it the refusals too. Nothing else reads them.
- **The night gives way to the block** (`SchedulerDomain.placedRefusing`): the sleep window and the hour before bed ahead
  of the line are cut where a block the user placed refuses them (`projectedSleepPeriods`); where the night resumes
  after the block, its hour before bed is laid before it, where possible (`beforeBedPanels(state, …)`).
- **A block the user set repeating is theirs on every occurrence**: `SchedulerDomain.isUsersEdit` reads the occurrences
  (`PanelRepeats`) as the user's; `isUserPlaced` stays the outline's and the pin box's question.

### At the line: what is shown, announced and planned

- **`SchedulerDomain.tpMode` is what the calendar and the cues read of the mode**: `LineModes.atChip` of the switches that are on
  and of whether a device of the account is unlocked, read off the account-wide pause the calendar already draws
  (`displayInactivityGaps`). Inside a break it reads "on a break" (`BreakMachine.effectiveMode`). `ModeSwitch`es come from Search
  and the left-side menu (rows `Mode "…"`). A spell of "I'm away" an older build declared is still drawn.
- **With every device locked a break is never announced** (`DynamicPeriods.breaksAreNotifiedAt`, read once, in
  `SchedulerDomain.cueCrossings`): nobody is there to be told. One that began there and that the unlock cut starts again whole, and
  is announced then (`Started.untold`).
- **A LOCK silences this device** (`deviceUnlocked()`): every §11/§15 output gates on it; a task switch and a break due
  are suppressed, not spent. **An ALARM is the one deliberate exception** (ADR 0010). `LockedDeviceIsSilentTest`.
- **The plan is built around the breaks drawn** (`SchedulerDomain.breaksTheLineWillMeet`), where they fall. A task needing the eyes is on the line in none of them, nor in a night.
- **The now-line NEVER JUMPS**: a distant position is a JOURNEY (`SchedulerEngine.sweepNowLineTo`, one `sweepStepMillis`
  at a time) which walks the plan ALREADY HELD and searches nothing; past its front the repetition is unrolled
  (`ExtendSchedule(unrollOnly = true)`), and an account whose plan reads the mode is planned at each change of it
  (`planJourney`, § *Asleep, closed, locked*). The landing re-plans, or resumes the run the sleep interrupted
  (`resumeAfterSleep`). An app that was not running walks the same way (`catchUpAfterNotRunning`), and nothing that can bank is
  launched until the walk has landed.
- **That walk is a calculation BEHIND THE DISPLAY** (`catchUpBehindTheDisplay`, 2026-12-11): the instantaneous
  scheduler's ten seconds are laid first on the line as loaded; the window is held on that line
  (`TaskSchedulerViewModel.holdDisplay`), the walk runs OFF the main thread (`planDispatcher`), the line it lands on gets
  its ten seconds, and only then are the intents dispatched meanwhile reduced. On the main thread it froze the window
  7.5 s on a copy of the release account. `LaunchBehindTheDisplayTest`.
- **The server is told the break's due and never runs the scheduler** (`publish_next_break`), when what places them changed.
  What it is told is when the rest ends that a walk away from every device begins, by the modes that are on
  (`SchedulerEngine.restedAway`; `pause-cue.md`).
- **"Look away now" is a conducted 20 s break started on the machine the line carries** (`SchedulerEngine.conductBreak`
  → `BreakMachine.conduct`). Never banked: **recorded as a period** (`RecordConductedBreak`) **at the press**, on
  [press, press + 20 s], marked `TaskPanel.conductedBreak`. It bars no break and is asked for by none. A newer press
  replaces the one it interrupts; one the app stopped in stays. The press re-plans.
- **A conducted look-away IS a 20 s screen break**: its kind is `PeriodKinds.BREAK_20S` (one an older build recorded as
  `inactivity` is healed by `TaskPanel.restrictiveKind`), and **no work is recorded inside it** (`breakRefusedRanges`,
  `SchedulerDomain.withWorkOutOfBreaks`, also the decode heal). `ConductedBreakIsABreakTest`.
- **The idle check at the line REPORTS, it never re-plans** (`SchedulerDomain.planMismatchAtLine`,
  `SchedulerEngine.guardPlanAtLine`), and runs only at an armed trigger.
- The **end** of a break is a notification, not only a voice cue (§ *The Notifications switch* below).
- A screen-break panel has **no Edit** (no editable object behind it). A sleep band's menu leads with Edit.

### The goals are the account's

User 2026-12-31, of the default goals: *"Any change of those set of rules and goals … must naturally be included in what the two schedulers are able to
solve"*. `SchedulerState.eyeGoals` (`EyeGoal`: a kind of eye-strain, a time, and the ways to have it, so many rests of so long) and `blinkGoal`; synced,
one History Unit an edit, edited under the eye break's *"Optimization goals"* (`EyeGoalsEditor`), put back by "Reset the default periods".

- **One solver, the text's goals being its default**: nothing in `EyeBreaks` or `BreakMachine` holds a figure. Null is the text's; an empty list is
  "no eye break", a choice.
- **Read `state.eyeBreaks`, never `state.screenBreaks`**: the latter is the seed, without the account's goals.
- **What cannot be had is kept as typed and asks for nothing** (`EyeGoals.problemOf`, said in red under it): a field writes at each key.
- **A break is as long as the rest it is for**: a caller that needs one's end reads the break's, not `ScreenBreak.durationMillis` (the shortest).
- **A rest as long as all of a goal's take evenly spread, the work between them included, is all of them** (an agent's reading, said in the editor):
  else a goal of three rests would eat the evening before each night. The text's own goals never meet it.
- **An action in "light eye-strain" is remembered by the machine** like one in a rest: it is a point of the high one.
- **The server is told the length** (`break_config.length_ms`, by `publishBreakLength`) by an account with its own goals alone, when it changes.
- Judged with random goals: `EyeBreaksTest` (one of each kind: every line; several of a kind: 15 of 1,000 may lack one), `BreakMachineFuzzTest`.

### The guided blinks

*""15 squeeze-blinks""*, § *Eye breaks* of the user's default goals (2026-12-30; until later that day: at the first break 5 h after the last set).
`BlinkSet` says where the sets of a day are, `SchedulerEngine` rings them (`blinkSetsAhead`, `startBlinkSet`), `PeriodKindStyle.guidesBlinks` switches
them all (a period action of the eye breaks). `BlinkSetTest`.

- **A function of the line, stored nowhere but for the sets done**: the day between two nights, its first and last "eye-strain", the places where the
  eyes stop being used for 90 s (a break or not), read from what the breaks are placed by (`EyeBreaks.Around`). Three, or as near to it as leaves 3 to 8 h
  between each two (`blinkGoal`'s figures); the least sum of the squared distances. A day whose night is not known yet has none.
- **What is drawn is what rings**: the calendar draws the engine's list for the day the line is in, and asks `BlinkSet` for the days after it alone.
  Drawn as a layer (`PeriodKinds.DERIVED_KINDS`); one the user places or removes is their period, which `BlinkSet` reads.
- **At a break it is told with the break; elsewhere by itself**, on an unlocked device, and not twice for a rest that moved a little.
  **The line is woken for the second alone** (`blinkSetsAlone`): a break waiting at the chip is 1 ms ahead of it for as long as it waits, a wake-up each ms.
- **It starts from the ANNOUNCEMENT, not from where the break is entered**: in the default mode a break due at a screen is entered only once the screen is
  off, where the device says nothing.
- **The tones wait for 10 s without an action** (2 min at most): the announcement falls over a sentence being typed. An action or a lock stops them
  at once, and the set stays due for a later place of the day — a break an action pushed on is not announced again, nor are they.
- **A phone's screen going off does not stop them**: it goes off by itself before a set ends, and nothing tells that from the user's lock.
- **Only a set heard to its end counts** (`SchedulerState.blinkSets`, 15 days of them): not recomputable, so synced; two devices' are all kept; in no history.
- **The device last used guides, alone.** What the peers did is known as their rows arrive, so two devices used within one sync can both sound.
- **One clip a blink** (`VoiceCue.BlinkCycle`: open, close, close firmly; shorter than its 6 s cycle), then `BlinkOpen` at the end, asked for by the engine: the count and the stop are the engine's on every platform.
  Tones, not a phrase: the Notifications switch and the device's mute silence them, the voice switch does not.

### Notification / voice-cue triggers

Must be **mathematically accurate** — a pure function of which boundary instants the line crossed (each fires exactly
once, in order), never of how a sweep/heartbeat happens to align with the calendar.

**Every break cue is a transition of the break machine** (`SchedulerDomain.cueCrossings` over `BreakMachine.Event`): a
break is announced where the line ENTERS it (`Event.Started`), once, however often the user cuts it (`again`); "resume
work" at its end (`Event.Ended`), so only once it was really taken. The runtime applies each transition at the instant it
was armed for however far one leap goes, and the cue sweep self-delays to the next armed trigger. Nothing in the sweep
asks where a break falls.

**The sweep also carries the periods' notices** (user rule 2026-10-15, `CueKind.PeriodNotice`, the rule cursor's
`notices`): "<the period's title> — Starts in 20 min, at 21:40", spoken "<title> in 20 minutes." A moment the user
asked to be told about, so it is a reminder's, not a break's: the alarms' lateness budget (`ALARM_FRESH_MILLIS`), no
lock gate, whatever the mode; de-duped on the notice's id (kind, period start, lead). `scheduler.md` § *A KIND may ask to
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
  in passing, and says what just happened or what to do: a chord's receipt says what the press does (never
  the chord), a task switch "Current task: <title>", a ring "Time's up: Tea". Every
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

