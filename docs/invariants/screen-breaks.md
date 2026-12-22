# Screen breaks, cues and notifications

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `AGENTS.md`.

---

## The break rules are asked at random

Three judges, none sharing code with the scheduler (`:shared:jvmTest`, package `spec`):

- `EyesRulesOracle` — `docs/scheduler/default_scheduler_rules.md` read rule by rule over a line handed to it. Its header
  states every reading the file leaves open; a reading the user overrules is changed there, never a check weakened.
- `EyeBreaksTest` — where the breaks fall ahead, over random pasts, against that judge. `BreakMachineFuzzTest` — the
  machine moved at random with the user acting here and there, against the WHOLE past: it keeps only what a rule can
  still read, and the breaks ahead must be those the past whole gives.
- `DefaultRulesOnDefaultAccountTest`, `StartStateTest`, `specCheck` — what the calendar DRAWS (`DrawnLine`), judged.
  `DrawnFutureIsStableTest` — a line that lives what was drawn draws the same future. `specCheck` first walks the
  copy's line from its record's front to the chip, as the app's catch-up does: judged half-walked (the future placed
  through a stretch the record does not hold), a closed app's line shows a break "due" that the app never draws
  (2026-12-17).

A test that moves a line uses `LivedLine`: the engine records each night once it is behind the line, and a line stepped
without that sees the night vanish at its end.

---

## Screen breaks — the three dynamic restrictive periods

→ ADR 0003, ADR 0017, ADR 0018. The three are the 20-s
look-away, the 5-min pose, the 15-min pose. Terminology: **"screen breaks"** everywhere — UI, docs, code identifiers,
persisted keys.

- **Each break's kind is the requirements' own** (`DynamicPeriods.breakKind`, 2026-09-29): the 20 s look-away is
  the kind **"20s screen break"** (`PeriodKinds.BREAK_20S`, user rule 2026-10-03: *"a 20s screen break is a restrictive
  period like any other"* — it was an `inactivity` period with no kind of its own, so nothing could name it), which
  *"allows no task"*: its resilience is 0 for everybody and not editable (`isResilienceEditable`, `resilienceFor`).
  It carries "no screen" where it is drawn, like the other two; the 5-min pose is one minute of `no task allowed` then four minutes of the kind
  **"5min screen break"** (`PeriodKinds.BREAK_5MIN`); the 15-min pose is the kind **"15min screen break"**
  (`PeriodKinds.BREAK_15MIN`). Both new kinds start at resilience 0 for every task and are edited in the resilience
  editor like any other kind. There is no *doable during a screen break* switch and no per-break accepted set.

### One element, one calculation, one machine

→ ADR 0018 § *2026-12-12 (later)*. Rules: `docs/scheduler/default_scheduler_rules.md` (the user's), as rewritten
2026-12-12 on **"exhausting the eyes"**.

- **Resting = no "exhausting the eyes"**: inside a break, "sleep" and "1h before bed", and where no device of the account
  was unlocked, less the points of the user's actions. No mode is in the rules. In the app's model a period that is or
  carries "no screen" (`PeriodKinds.coversNoScreen`) is where the eyes rest, one the user drew included. "Inactivity" is
  not (2026-12-22): it is where there is no task.
- **Where no device was unlocked** (`scheduler_requirements.md`, the user 2026-12-19; read by the rules since 2026-12-22;
  `NoDeviceUnlockedIsARestTest`): the engine derives those stretches with the account's pauses
  (`DeviceAssociation.awayStretches`), holds them beside the record (`FrozenScreenBreaks.away`, never persisted) and
  `breakEnvironment` gives them to every reader as "no screen" periods. A phone's app sessions alone say nothing of locks,
  so they make none; nor does a stretch the derive's window starts inside with nothing known before it. They are read
  when a device is back (`advanceActiveSession`) or a reconcile brings a peer's rows, never on a timer: the past is walked
  again from there, a break due in a short lock moves back to the lock's start, and the plan is laid again only where a
  5min or 15min break ahead moved. **While every device is still locked the line goes on as if one were not**; nobody
  sees it, no break is announced then, and the return sets it right.
- **Where the breaks fall is `EyeBreaks.ahead`, and nothing else**: from what is behind the chip — the breaks lived, the
  action points, the rests known — and what the user placed, removed or refuses. Pure; no state of its own.
- **`BreakMachine` moves the line over it**: the breaks the line is in, the ones lived as far back as a rule can read, the
  actions that can still change an answer. Nothing deduced (a due, a bar, a drag) is carried, so nothing is re-derived
  when history is rewritten. Do not add a deduced field beside `lived` and `actions`.
- **A 20s break falls where it is due, the eyes at rest there or not, and "sleep" stands for one** (the user 2026-12-22,
  *default_scheduler_rules_english.md*; `Spec.sameAs`, given by `dynamicPeriodSpecs` from the "sleep" periods, so every
  caller must hand it the environment's). So there are 20s breaks in the hour before bed and inside the 5min and 15min
  breaks, and the first one of the day is 20 minutes after the night. One wholly inside a longer break is banked and drawn
  but not announced (`Event.Started.inLonger`): "resume work" 20 s into a pose would be wrong.
- **A "user action" is a point** (`BreakMachine.act`): inside a rest it puts "exhausting the eyes" there, so it cuts the
  break it falls in (`Event.Cut`), and the rule places the break again right of it. Elsewhere it changes nothing. The
  user accepted (2026-12-12) that, working through a due break, the line reads "break" between two keystrokes.
- **A cut piece is dropped only when it lies between two actions.** The first piece after a rest goes on from it: the
  rest ends where that piece was cut, and an hour later so does the 5min break (found by `BreakMachineFuzzTest`, 11 s).
- **What is armed** (`BreakMachine.nextEventMillis`): the end of the break the line is in, the next break's start, a break
  the user placed. The runtime compares the line with that one instant and does nothing before it.
- **No mode moves a break or a plan.** The devices' mode (below) is shown, asked by the cues, and read by the user's own
  mode rules. What a lock does change is the rest it leaves behind (above). `DevicesChangeNoPlanTest`, `ChipAfterSleepTest`.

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
- **A break the user placed** (`docs/scheduler/calendar_requirements.md`; `DraggedBreakTest`): dragged on the calendar or
  added from the Search window, it is the **user's period of the break's kind**, and a drag leaves "x -> no <break>" where
  it no longer is. Both are ordinary edits: in the state, synced, one Undo unit, blue. The machine reads them through the
  one funnel of the markers (`SchedulerDomain.breakRefusals` → `dynamicPeriodSpecs`):
  - `Spec.placed`: the line enters it at its start whatever the rules say. `byUser`: never banked (the period is the
    record), never drawn as the machine's, never cut by an action (the action is a point taken out of it).
  - `Spec.removed`: a banked break there is no more, on every device. `Spec.refused`: none is laid there.
  - The work recorded under a break put over the past is cut where it refuses the task, in the drag's unit
    (`stripRecordsUnderPeriod`).
- **A removal of a "no screen" period refuses all three breaks** there, and the night and its hour (`breakRefusals`,
  2026-12-12): each is a rest, and the user said there is none.
- **A materialized break is never an input to its own placement.** `restrictivePeriodsOf` drops `screenBreak` panels.

### A break is not chosen inside a block the user placed that refuses it

- *"first x … for R"* takes only an R that can be chosen, and a generated script never removes what the user added. So a
  break due inside a block the user placed (`SchedulerDomain.isUserPlaced`) of a task whose tree rules refuse it
  (resilience `0` to the break's kind or to "no screen"; the 20s break's kind is not editable, so every task refuses it)
  starts where the block ends.
- **One funnel**: `SchedulerDomain.breakEnvironment` lays a marker period of `PeriodKinds.breakRefusedKind(label)` over
  each such block (`breakRefusals`); `dynamicPeriodSpecs(screenBreaks, periods)` reads them into `Spec.refused`, so every
  caller that hands the machine its periods hands it the refusals too. Nothing else reads them.
- **The night gives way to the block** (`SchedulerDomain.placedRefusing`): the sleep window and the hour before bed ahead
  of the line are cut where a block the user placed refuses them (`projectedSleepPeriods`); where the night resumes
  after the block, its hour before bed is laid before it, where possible (`beforeBedPanels(state, …)`).
- **A block the user set repeating is theirs on every occurrence**: `SchedulerDomain.isUsersEdit` reads the occurrences
  (`PanelRepeats`) as the user's; `isUserPlaced` stays the outline's and the pin box's question.

### The devices' mode: shown, and asked by the cues

- **`SchedulerDomain.tpMode` is the one place it is decided**: at a screen while any device of the account is unlocked,
  every device locked otherwise, read off the account-wide pause the calendar already draws (`displayInactivityGaps`).
  Inside a break it reads "on a break" (`BreakMachine.effectiveMode`). "I'm away" is gone (2026-12-12): "Ping this
  time" took its button and its chord. A spell an older build declared is still drawn.
- **With every device locked a break is never announced** (`DynamicPeriods.breaksAreNotifiedAt`, read once, in
  `SchedulerDomain.cueCrossings`): nobody is there to be told. It is placed and banked all the same.
- **A LOCK silences this device** (`deviceUnlocked()`): every §11/§15 output gates on it; a task switch and a break due
  are suppressed, not spent. **An ALARM is the one deliberate exception** (ADR 0010). `LockedDeviceIsSilentTest`.
- **The plan is built around the breaks drawn** (`SchedulerDomain.breaksTheLineWillMeet`), the three of them, where they
  fall. A task needing the eyes is on the line in none of them, nor in a night, whatever the devices do; work goes on
  being planned and recorded while every device is locked.
- **The now-line NEVER JUMPS**: a distant position is a JOURNEY (`SchedulerEngine.sweepNowLineTo`, one `sweepStepMillis`
  at a time) which walks the plan ALREADY HELD and searches nothing; past its front the repetition is unrolled
  (`ExtendSchedule(unrollOnly = true)`). The landing re-plans. An app that was not running walks the same way
  (`catchUpAfterNotRunning`), and nothing that can bank is launched until the walk has landed.
- **That walk is a calculation BEHIND THE DISPLAY** (`catchUpBehindTheDisplay`, 2026-12-11): the instantaneous
  scheduler's ten seconds are laid first on the line as loaded; the window is held on that line
  (`TaskSchedulerViewModel.holdDisplay`), the walk runs OFF the main thread (`planDispatcher`), the line it lands on gets
  its ten seconds, and only then are the intents dispatched meanwhile reduced. On the main thread it froze the window
  7.5 s on a copy of the release account. `LaunchBehindTheDisplayTest`.
- **The server is told the two poses' dues and never runs the scheduler** (`restPoseDueMillisByKey` →
  `publish_next_break`), when what places them changed. The windows an older build published (`publish_break_rules`) had
  one reader, the mode-3 pass of the cron, gone with "I'm away".
- **"Look away now" is a conducted 20 s break started on the machine the line carries** (`SchedulerEngine.conductBreak`
  → `BreakMachine.conduct`). Never banked: **recorded as a period** (`RecordConductedBreak`) **at the press**, on
  [press, press + 20 s], marked `TaskPanel.conductedBreak` — load-bearing: it anchors the next 20s break. A newer press
  replaces the one it interrupts; one the app stopped in stays. The press re-plans.
- **A conducted look-away IS a 20 s screen break**: its kind is `PeriodKinds.BREAK_20S` (one an older build recorded as
  `inactivity` is healed by `TaskPanel.restrictiveKind`), and **no work is recorded inside it** (`breakRefusedRanges`,
  `SchedulerDomain.withWorkOutOfBreaks`, also the decode heal). `ConductedBreakIsABreakTest`.
- **The idle check at the line REPORTS, it never re-plans** (`SchedulerDomain.planMismatchAtLine`,
  `SchedulerEngine.guardPlanAtLine`), and runs only at an armed trigger.
- The **end** of a break is a notification, not only a voice cue (§ *The Notifications switch* below).
- A screen-break panel has **no Edit** (no editable object behind it). A sleep band's menu leads with Edit.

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

