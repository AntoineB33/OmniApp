# ADR 0003 — Screen breaks: the three dynamic restrictive periods

**Status:** active (rewritten 2026-08-27 to `side-dev/README.md` § *$t_p$ and 3 Dynamic Restrictive
Period*; the two `t_p` modes wired through 2026-08-28; the wake from device sleep made a mode-2 journey of the
line 2026-09-03). **The placement — the recurrence-bar walk this record describes — was replaced on 2026-09-30 by a
forward state machine ([ADR 0017](0017-rule-structure-break-machine-and-cursor.md)); what is said here about the walk
is history.** **On 2026-12-25 the user gave the breaks as a procedure (the smallest `s`, a roll back check, a cancelled break) and five
modes: `EyeBreaks` runs it, and the names below that the code no longer has belong to what it replaced.** **Invariant summary:** see `docs/invariants/screen-breaks.md`.

Terminology: the eye-care breaks are named **"screen breaks"** everywhere (PRD §15) — UI, docs, code
identifiers (`ScreenBreak`, `screenBreak*`, `showScreenBreaks`, `DEFAULT_SCREEN_BREAKS`, …) and persisted
JSON keys. The legacy "side task" names were fully renamed; see `CHANGELOG.md` for the mapping.

The three breaks: the **20-s look-away**, the **5-min pose**, the **15-min pose**.

---

## What they are

> **Superseded in part, 2026-09-29** — see § *Each break is its own kind again* at the end. The 5-min and 15-min
> poses are no longer `no task allowed` end to end; the rest of this section (no shape, no per-break accepted set)
> still holds.

**All three are restrictive periods of the kind `no task allowed`, end to end.** That is the README's own
sentence, and it settles what used to be three separate questions:

| Was | Is |
| --- | --- |
| the look-away accepted nobody | it accepts whoever is resilient to `no task allowed` — by default, nobody |
| the 5-min pose was a closed first minute, then the `doableDuringBreak` tasks | one span of one kind |
| the 15-min pose accepted every `!onScreen` task from its first second | the same one span of the same kind |

So there is no *shape* to read (`ScreenBreakPeriod` is gone, and with it
`screenBreakOpenStartMillis` and the "hollow tail" the calendar drew off it), and no `doableDuringBreak`
switch for a shape to read. A task works through a break exactly when it has been given a non-zero
resilience to `no task allowed` — the same sentence, and the same code path, as any other kind (ADR 0001).

**Do not reintroduce a per-break accepted set.** Every rule that needed one is now a resilience, and a
second mechanism for "where may this task run" is the thing the resilience model exists to prevent.

---

## Where they fall: the three recurrence bars

`DynamicPeriods` is the whole of it — a port of `side-dev/scheduler.py`'s `DynamicPlanner`.

- after **any** dynamic period, no 20 s period for **20 minutes**;
- after any **≥ 5-minute** stretch covered by "no on-screen task" *without any task*, no 5 min period for
  **1 hour**;
- after a **≥ 15-minute** such stretch, no 20 s period for **20 minutes** and no 15 min period for
  **2 hours**.

Where the bars would make two periods overlap — only the `t_p` drag can — **the whole chain is replaced by
its longest member starting at the chain's earliest point**. Touching counts as chaining: that is the
README's own example, a 20 s dragged until its end meets a 5 min is absorbed and the 5 min teleports 20
seconds backward.

### A rest stretch takes all three of its clauses

> **Superseded 2026-09-29**: clauses 1 and 2 are now one — a stretch of "no screen", whoever may run there. See the
> section at the end.

1. **covered by "no on-screen task"** — a period of that kind, or `no task allowed`, which turns the
   on-screen tasks away a fortiori. An emptiness of some *other* kind (a period nobody happens to be
   resilient to) is not one: the README names the kind, and only that kind rests eyes.
2. **without any task** — a period that still accepts somebody makes no stretch at all (the no-idling rule
   puts a task there), and neither does a pre-placed block: **a pre-placed task IS a task**, so an hour of
   maintenance bars nothing. The user was at the screen the whole time.
3. **a stretch, not a period** — two that abut make one (`growStretch`).

`blocked` and `rested` are deliberately two different sets. Everywhere nothing can be placed a dynamic
period is pointless and is pushed past (`blocked`); only the part of that which is a rest stretch bars what
comes after it (`rested`).

The timeline is taken to **start rested**, so the first 20 s may fall one bar after the origin, the first
5 min an hour after it and the first 15 min two hours after it.

---

## What this replaced, and why none of it comes back

The retired engine was a per-break `lastRest` anchor plus a grid simulation, carrying:

- a **cadence grid** per break, re-derived from its anchor;
- the **5↔15 merge** (the longer pose absorbs the shorter);
- **"a pause re-anchors shorter pauses"**, so a look-away always landed 20 min after a pose ended;
- **absorption** of an occurrence falling inside an already-placed longer one;
- a **decoupled-pose** special case for the fast-break debug shape, which could not self-recur;
- an explicit **cap** so a sub-minute interval could not flood the projection.

Every one of those is a way of saying *a rest bars the breaks that follow it*, which the bars say **once**.
The merge and the absorption are the chain rule; the re-anchoring and the decoupled pose are the rest-stretch
clause; the cap is the 20-minute bar, which no configuration can undercut.

It also makes the anchors **derived rather than stored** (CLAUDE.md's authoritative-vs-derived rule): the
placement reads the rest stretches out of the timeline itself, so the recorded past reaches it as periods and
a live pause reaches it as the period it is (`liveRestPeriod`) rather than as an overlay on every break's
anchor.

---

## A break has a DUE and a PLACE, and each of the three is announced from the run its own rule makes crossable

Two instants, and keeping them apart is the point:

- **The due** — where the recurrence bars put the period with nothing dragged. `screenBreakOccurrencesBetween`
  is the one reading of it (`dynamicPeriodPanels` with `atLine = false`), and the pause cue's
  `nextScreenBreakStartMillis` goes through it.
- **Where the period sits** — the due, unless the line is dragging it. `screenBreakPanels` /
  `takenScreenBreakPanels` (`atLine = true`) is that reading: it is what the calendar draws and what the fill
  treats as an obstacle.

Only a **pose** is subject to the mode-1 drag, and that is exactly why a pose's cue may not key on the second
one: a period the line is pushing is always "starting now", so it is never crossed, and a sweep keyed on it
would announce a break at every scan for as long as one is owed. (That is not hypothetical — it is the
2026-07-12 "spammed every frame" incident, from the era when breaks slid unconditionally.)

This is a **partial reversal** of the intermediate rule "nothing slides, so the cue may key on the drawn
start". Nothing slides *on its own* — the bars pin every due — but the README's mode 1 does slide the period
the line has reached, so the two questions came apart again and now have two functions instead of one flag.

### The look-away is announced from the AT-LINE run, and the two runs are not one run filtered

(Written under the rule "after the end of ANY screen break, no 20s break for 20 minutes". Since 2026-10-05 only the
end of a 20 s break bars the next one — `docs/invariants/screen-breaks.md`.)

Reading *both* halves off the due run was the natural next step and it is wrong, because the two runs are not
the same sequence of look-aways. The drag re-anchors the bar it fires on: an owed pose is a **placed dynamic
period** in the undragged run, so it bars the 20 s for twenty minutes after itself; at the line that same
pose has been dragged onto the now-line and bars nothing where it was owed. So the at-line run places
look-aways the due run has none of, and the due run has look-aways the at-line run bars.

Both directions are user-visible, and one of them was the report (account 3, 2026-09-04): the calendar drew a
20 s look-away at **12:52–12:53** whose cue never fired — the last notification logged being the 15-min pose
that had fallen due at **12:51** and was still owed, dragging at the line. The other direction is a cue for a
break the calendar never draws, which happens as soon as a dragged pose lands on the line and bars the 20 s
ahead of it.

The look-away is never dragged, so its **at-line start is already a fixed instant derived from the rules,
crossed once** — the boundary rule below is satisfied by it. So it is announced from the run that is actually
happening: the one the calendar draws and the fill obstructs on. `screenBreakCueOccurrencesBetween` is that
one reading — a pose's undragged due, a look-away's at-line placement — and both `cueCrossings` and the cue
sweep's own **self-delay** go through it, or the sweep sleeps past the instant it is waiting for.

Two things it must not become. It is **not** a filter over one run: both runs are asked with the whole break
list and the answer selected afterwards, because the chain merge collapses a look-away that touches a pose
into the pose, so a spec dropped from the list moves the starts of the ones left behind. And the sweep now
needs the **`t_p` mode** as well as the environment and the anchor, since half the reading is the at-line run.

The rule that survives every revision of this ADR, unchanged and load-bearing:

> **The boundary a trigger keys on must be a fixed instant derived from the rules** — never a position the
> placement recomputes every frame.

Two consequences the implementation must honour:

- **The sweep must be handed the same environment the fill was** — the standing restrictive periods and the
  tasks — and the same now-line anchor. Asked without them the bars answer a different timeline, and the app
  announces a break at an instant the calendar does not draw one at.
- **The sweep's self-delay reads the next placed start too.** Read off an anchor, it went looking for
  `lastRest + interval`, which the bars no longer put anything at: the sweep found no next boundary and
  stopped altogether.

### Who the cue is FOR: a locked device says nothing, an "away" one still speaks

The boundary decides *when*; whether anybody is there to hear it is a separate question, and the engine now
answers it with a separate reading of the screen.

- `effectiveScreenActive()` — **is anybody working at this device.** The active session, the `t_a` presence
  heartbeat, the no-screen evidence, and through them the `t_p` mode above. The "I'm away" button masks it;
  that is the whole of what the button does.
- `deviceUnlocked()` — **may this device say anything.** The raw platform lock alone. Every §11/§15 output
  gates on it: the task-switch notice, the look-away's start and its resume, a pose falling due, the
  wind-down.

Only the second one silences. A user at a lock screen can neither read a notification nor be spoken to —
which is the whole reason the break-over message for a locked device is the **server's** push (ADR 0006) and
not this device's sweep. The button is not that: its user is routinely still at the machine, having left it
unlocked so a program keeps running, and the "task to do now" notification is exactly what they are still
able to act on. Reading one flag for both questions took it away from them.

Two details that are rules:

- **Suppressed is not spent.** The task switch and a pose due are left unmarked when the device is locked
  (`lastNotifiedTaskId`, `sidePoseNotifiedDue` untouched), so what was owed is said at the unlock instead of
  being lost to a de-dupe nobody heard. The look-away start and the wind-down are marked either way: they are
  crossings worth nothing late.
- **An alarm has no such gate** (ADR 0010). A locked machine is the case an alarm is *for*, and that
  exception is about alarms, never about a cue.

A break due while the user is *away* is a different matter again, and it needs no gate: the pause covers the
line, so the bars place no period inside it — there is nothing to announce, by the placement rule and not by
a mute.

### The placement origin is anchored on the now-line

The bars are a walk from an origin forward, so the grid they produce is a **function of that origin**: two
questions asked with origins ten minutes apart get two different grids. The fill asks from `now`, the cue
sweep from its scan floor ten minutes behind it, the calendar from the visible span's start.

`dynamicPlacementOriginMillis` therefore quantizes to the start of the UTC day before **an anchor every
caller shares — the now-line**, not the window's own left edge. Quantizing each window separately puts them
in different days whenever one straddles a midnight, which is precisely when the two grids part company.

And a **materialized break is never an input to its own placement** (`restrictivePeriodsOf` drops
`screenBreak` panels): feeding last fill's output back in makes each break a blocked stretch that absorbs the
next, and the grid walks away from itself on every pass.

---

## The three `t_p` modes

**The mode is two questions asked in order, and both are about the ACCOUNT** — `SchedulerDomain.tpMode` is the
one place it is decided and `anyDeviceUnlockedAt` the one place the first input is read:

1. **is any device of the account unlocked?** If so, **mode 1**.
2. otherwise, **has at least one device said it is away?** If so, **mode 3**; if not, **mode 2**.

Read together those are the spec's own sentence: *mode 3 when and only when at least one device has the "I'm
away" button clicked and all the other devices are locked.* The away device drops out of question 1 by itself —
turning the button on stops its beat and finalizes its session — which is what makes the conjunction come out
right without a third question.

Mode 3 was added 2026-09-04, with the third mode in the spec. Question 2 is what it is for, and the difference
between the two answers is the difference between *no screen is in use* and *a break is being taken*. A locked
screen says only the first — the user may be reading at their desk, or the machine may have locked itself
while they thought — so **mode 2 goes on pushing an owed pose ahead of the line exactly as mode 1 does**, and
what makes that pose go away there is the ordinary bar rule (a locked stretch is a rest stretch, and a rest
stretch bars the breaks after it), never the line walking through it. Mode 3 is the account *saying* the break
is being taken, so the pose elapses under the line.

> **Superseded 2026-09-10** — see *Modes 2 and 3 are one placement; the difference is the cue* at the end of
> this ADR. The requirements were restated to give the two away modes one placement rule, and the paragraph
> above is kept for the reasoning it records, not as a current rule. Everywhere below that says mode 2 drags,
> or that mode 3 alone lets a dynamic period cover the line, reads the same way.

It is *not* the Sleep/Work toggle, which is what the code read until 2026-08-28 — that toggle says the user
has gone to bed, not that no screen is in use, and a machine left unlocked while its owner naps is squarely
mode 1. The "I'm away" button reaches **both** questions: it declares this device idle the way a lock does,
which is how it answers the first, and it *is* the second — so on a single-device account pressing it lands in
mode 3, and pressing it while a phone is still unlocked leaves the account in mode 1. An unlock clears it
(`SchedulerEngine.noteScreenSignal`), so the mode comes back on its own.

**The away flag has to LEAVE the device it was pressed on**, or question 2 is unanswerable: it quantifies over
the account, and a device reading only its own flag would put a merely-locked peer in mode 2 while the machine
the button was pressed on is in mode 3 — two devices placing the three dynamic periods differently, which is
the drift every other rule here exists to prevent. So each device writes its own flag and reads back one
boolean, "is any device of this account away" (`PauseCueGateway.syncDeviceAway` → `device_away`, ADR 0006), on
every away edge and every sync moment. It arrives with the same reconcile-bounded staleness that question 1's
input already carries. The engine's reading is `own || account`, and the `or` is not redundancy: the account's
answer includes this device only once the publish has landed, and the button must work at the press, offline.

**The display asks the same two questions.** `App.kt` derives its own `t_p` mode for the panels it draws, and
until 2026-09-05 it read this device's button alone — so a peer holding the account away left the calendar in
mode 2 dragging a pose the fill had let elapse. `SchedulerEngine.accountAway` is exposed for it and the
reading is the engine's own, `own || account`.

**And a mode-3 stretch has to be DRAWN as one.** It is a period where no computer and no phone of the account
is unlocked, so the calendar covers it with both layers — the identity ADR 0002 is built on. One half of it is
invisible to the OS: the away device stays unlocked, which is the whole point of the button, so the button
feeds its own layer (`SchedulerDomain.declaredAwayRegions`, ADR 0002 § *"I'm away" is a lock the OS cannot
see*). Mode 3 and "a stretch carrying both layers" are then the same set, which is what the spec asks for.

The server keeps the mode-3 episode log the same way — from the away flags and the presence beats, never from
a device's opinion of the mode — which is what a *waking* app reads back so its fast-forward move is walked in
mode 3 where the account really was in it (`SchedulerEngine.awaySpansFor`, and § *the line never jumps* below).
That is the only way a device that was asleep for a whole episode can learn it happened.

"Unlocked" is read off the **account-wide pause the calendar already draws** — `displayInactivityGaps`: the
derived gaps (the complement of every device's active intervals, this device's own rows plus the peers' the
last reconcile pulled) plus the live tail of the pause this device is observing now. The line being inside one
of those *is* "no device is unlocked". One reading, so the mode and the Inactivity band can never say
different things: **what the user sees is the mode.** The right edge is tested inclusively — an ongoing pause's
tail ends *at* the now-line, and a half-open test would report the device unlocked at the one instant being
asked about. Peers arrive with reconcile-bounded staleness and the live tail is a local presumption a later
derive shrinks; that is the same bound the band itself carries.

- **Modes 1 and 2 — the line may not be covered by a dynamic period.** Every **pose** whose slot the line has
  **swept** — travelled continuously through, from where its motion began up to here — is pushed onto the line
  and becomes the half-open `(t_p, t_p + duration]`. In the app's discrete millisecond time that is
  `[t_p + 1, t_p + duration + 1)`, which is how it becomes an ordinary `TaskPanel` with no extra field:
  `Instance.coveredFromMillis`. The line goes on delaying it: in mode 1 it places tasks where it stood, in
  mode 2 the away cover holds it, and either way a stretch crossed like that holds no pose. **The 20 s
  look-away is exempt in both** — see below. `DynamicPeriods.breaksAreTakenAt` is the ONE predicate that says
  which modes drag. *(Superseded 2026-09-10: mode 2 no longer drags, and the predicate is gone —
  `lineIsCoveredAt` is the one the placement reads.)*
- **Modes 2 and 3 — the line must be covered by `no on-screen task`.** The gap between the last such period's
  end and the line is covered as **`no on-screen task`** — not `no task allowed` — which is what the README's
  own example asks for: the gap is filled with the tasks resilient to that kind, and left empty if none are.
  `DynamicPeriods.awayCover` is the whole of it, built by `fillSchedule` straight into its restriction set.
  It is an **environment period, never a panel**, and the difference is why it went missing for two days: it
  shipped as an `Away` panel, the calendar drew a synthetic band nobody wanted, and the revert (2026-08-31)
  took the scheduling effect away with the band — mode 2's rule then reached nothing, and the fill started an
  on-screen task at the line while no device of the account was unlocked. `dynamicPeriodPanels` answers what
  the calendar draws; the cover is not that list's business.

  **"Nothing precedes" is not a reason to answer null.** Mode 2 drags the pose onto the line, which leaves
  `t_p` itself uncovered by construction, so there may be no earlier no-screen period at all to measure the
  gap from; the cover is then the line's own instant, `[t_p, t_p]`. That is not a degenerate case worth
  dropping — the fill re-expresses whatever comes back as `[now, now + 1)` regardless, so the reach behind the
  line is documentation and the *existence* of the answer is the rule.
- **Mode 3 alone lets a dynamic period cover the line.** Nothing is dragged: the pose is where the bars put
  it, the line walks through it, and behind the line it is an ordinary frozen fact that re-anchors the bars
  off itself like any other rest. That is also what makes the server's job possible. The scheduler returns a
  **set of rules** and the client publishes it (`SchedulerDomain.poseWindowsBetween` → `screen_break_rule`,
  ADR 0006); because nothing drags a pose in mode 3, each rule's window is where that break really happens, so
  the server's whole question is `start <= now < end`. It reads the rules; it never runs the scheduler, and
  `PlanWalk` stays the only copy of them.

Three things that fall out, and each is load-bearing:

- **The drag is bounded, and not by a special case.** Pushing a period onto the line re-anchors its own bar
  there, so at most one occurrence per bar can be swept; the chain merge then collapses what piled up into the
  longest of them. One period is owed at the line, never four hours of them. The earlier code passed
  `sweepFromMillis = t_p` — disabling the drag entirely — out of exactly that fear.
- **A drag is a move like any other.** It puts the period back through the loop, so the ordinary rules get
  their say at the new position: the line may be standing inside a stretch nobody can run in (a hand-drawn
  inactivity period, a night), and a period must no more fall inside one for having been dragged than for
  having been placed there.
- **The frozen past holds *because* of the drag, not despite it.** A dragged pose is ahead of the line at
  every position of the line, so the elapsed timeline never held it and nothing behind the line ever changes
  from a period into a task panel — it was a task panel all along. That is the README's "the passing of the
  `t_p` line creates task panels not covered by the period", read exactly.

### The look-away is assumed taken; only a pose is owed

> **Superseded in part 2026-09-29**: mode 2 now drags the look-away, and a mode-1 line that enters it switches to
> mode 3 for real (the engine's mode, not only the walk's). See the section at the end.

**The 20 s look-away is never dragged in any mode** (`DynamicPeriods.dragsAtLine` — the one predicate, keyed
on the positional bar label, never on a title). Everything above about modes 1 and 2 dragging is about the two
poses. Said the other way round, which is the spec's own wording: the line is in **mode 3** for the twenty
seconds it takes to cross a look-away, whatever mode it is in either side of it.

The reason is not a scheduling one, it is what the break *is*. Looking twenty feet away for twenty seconds
costs the user no working time and needs no decision: they are still at the desk, still on the same task, and
the app has already told them to do it. So the app assumes they are doing it. The occurrence stays exactly
where the recurrence bars put it, the now-line walks **through** it — covered by `no task allowed` for those
twenty seconds, which is mode 3's condition and precisely what modes 1 and 2 forbid of a pose — and comes out
the other side. Behind the line the break is still there, drawn where it happened.

A pose is the opposite case, and the contrast is the whole of the split: five or fifteen minutes away from the
screen is something the user has to actually *do*, so an untaken one is **owed**, not spent, and parks at the
line until a real rest discharges it.

Three consequences:

- **Its cue keys on its PLACE**, not on a due — the at-line run, the same one the calendar and the fill read,
  so those three cannot drift about it. That is not a licence to collapse the two readings: the split above is
  what keeps a *pose's* cue honest, and the two runs disagree about which look-aways exist at all.
- **It stays derived, never recorded.** `takenScreenBreakPanels` asks the same bars over the recorded past, so
  the past stays frozen for the reason it always did — the environment behind the line is a fact. Which is
  also why the past placement can still move when that environment does: press **Look away now** less than
  twenty minutes later and the 20 s bar re-anchors off the break actually taken (`RecordConductedBreak`, which
  reaches the bars as `RestrictivePeriod.dynamic`).
- **A break the app conducted still bars what follows it**, unchanged — the README's first bar keys on any
  dynamic restrictive period, and now the ones the line simply crossed are on the timeline too, firing it as
  the walk's own placements always did.

Where the app has live evidence that nobody is at a screen, that evidence *is* the away cover: an **ongoing**
pause is `closedEnd`, so `liveRestPeriod` covers the now-line and `awayCover` finds nothing left to do. A pause
the user has come back from stops at the return, exclusive, like every other period.

### The line never jumps, so waking from device sleep is a journey — walked in mode 2, or mode 3 where the account said so

The README's *Progressive Calculation* section states the consequence outright: *"If the device bearing the
running process is put to sleep, then when the program wakes up, the $now line$ does a fast move forward (in
epsilon time) in mode 2 to the current date. If the current date is beyond the definitive schedule, then it is
similar to a case where no CPU were available during this period and the current set of rules, parameterized by
$now line$ and $now line$ mode, is used to define the schedule as the $now line$ does its fast move, while no
better set of rules was found."*

The engine used to land instead of travel — `reportTimeGap` was one `advanceTo(sleepEnd)` — and three things
followed from that, of which only the first is about tidiness:

1. **A jump is not a motion the model admits.** Mode 1's whole rule is *what the line has swept*, so a line
   that can arrive without having swept is a line the drag cannot be defined against. The walk
   (`SchedulerEngine.sweepNowLineTo`) restores it, stepping by one minimum execution time
   (`SchedulerDomain.sweepStepMillis` — the reference's `Walk._sweep_step`, the finest thing the walk can place,
   so a line that never skips a whole minimum never skips a placement it should have entered). An ordinary tick
   is far inside the first step and costs exactly one commit, which is what keeps this off ADR 0009's budget;
   the cost is paid only where the line really does cover ground.
2. **The mode belongs to the journey, not to the arrival.** A machine that has just woken reports *unlocked*,
   so anything asking afterwards answers mode 1 — the one mode the suspension was not in. `sweepMode` holds the
   journey's mode for as long as the journey lasts and `tpModeNow` reads it, so the single reading of the mode
   stays single.

   Since 2026-09-04 the journey is not one mode throughout. The spec's own amendment: *"When the app wakes up,
   it asks the server for any changes. If there was a period of $now line$ mode 3, then the fast forward move
   … will get in mode 3 at those periods, instead of always mode 2."* So `sweepNowLineTo` takes the account's
   mode-3 stretches and switches `sweepMode` as it passes them, cutting a step at every one of their bounds —
   a step that straddled one would commit half a placement in a mode that did not hold for it. **The ask is
   the caller's**, not `reportTimeGap`'s: the tick loop that detects the wake is already a coroutine, so
   `awaySpansFor` is asked there and the journey itself stays the single synchronous walk it has always been.
   It merges two records because neither alone will do — this device's own (a journey the clock made while the
   app was running, i.e. a debug leap) and the server's (the app was asleep or dead for the whole episode,
   which is exactly the journey a wake has to walk). It is time-bounded and best-effort: a wake never waits on
   the network, and an unreachable server leaves the journey in mode 2 exactly as before.
3. **Mode 2's cover is a fact about the mode, not an observation to wait for.** Mode 2 says the line *is*
   covered by `no on-screen task`; a stretch swept in mode 2 is therefore covered by one, and
   `noteSweptNoScreen` says so at the instant of the wake — into the same `noScreenEvidence` funnel the OS lock
   scan publishes through (`publishNoScreenEvidence` publishes the union, so a scan that reads nothing cannot
   un-say the mode). Before this, the app learned about the night only when `launchNoScreenEvidenceScan` next
   ran: a **10-minute** bucket behind a process launch. A pause that has merely *ended* reaches the recurrence
   bars by no other route — `liveRestPeriod` holds only the pause this device is in the middle of — so for up to
   ten minutes after every wake the bars still counted from the last recorded break and the owed chain was
   dragging at the line, which is the user-visible half of this: a break falling due the instant you come back
   from a night's sleep.

The journey deliberately does **not** re-plan, and that is the README's own answer for a current date beyond
the definitive schedule: each step is an ordinary `AdvanceSchedule`, so the set of rules in force writes the
past the line passes, and the re-plan belongs to the landing (`requestReschedule`). The one approximation is
the stride widening that keeps a very long journey inside `MAX_SWEEP_STEPS` — the README's *"if exact schedules
cannot be found in time, approved approximation strategies must be used"* — logged when it bites.

`ProgressiveSchedule.advanceTo` has been the faithful port of the reference's own continuous walk since it was
written, and it is not what the app runs on: the live path is the engine's tick. A port nothing calls does not
satisfy anything.

### A dragged period obstructs nothing — 2026-09-05

The drag used to be an obstacle, and the consequence was written down here as deliberate: *while a device
stays unlocked and no rest happens, the owed chain parks at the now-line and the fill schedules no task under
it*. On account 3 that came out as a grey **"Inactivity" band growing behind the now-line** while the machine
was unlocked and every task was free to run — which `docs/scheduler/scheduler_requirements.md` § *No idling* forbids
outright, and which the mode-1 clause forbids by name: the line reaching a pose *"would continuously delay
that period (while creating task panels in its passing)"*.

The accepted consequence was not a reading of the requirements, it was a reading of the materialization. A
dragged pose is ahead of the line at **every** position of the line, so no instant of the timeline is ever
inside it — it is a statement that a break is OWED, not a stretch that is blocked. Planning around it as
though it were a fixed block meant:

- the half-open `(t_p, t_p + d]` left exactly `[t_p, t_p + 1)` free, so the fill placed **one millisecond** of
  work at the line and then idled for the pose's whole length; and
- every later re-plan regenerated the pose at the NEW line, so the whole stretch the line had swept since the
  pose fell due came out of the fill with no panel at all. The calendar draws whatever the past leaves
  uncovered as a derived grey band, so the anomaly grew at exactly the rate the line moved.

So the fill now **draws** the dragged instance and does not plan around it (`isDraggedScreenBreak`, marked on
the panel id because a dynamic period's panel is derived and cut-and-regenerated by every fill; only
`restrictions` loses it). The break is still announced on its due, still drawn at `(t_p, t_p + d]`, and still
re-anchors the recurrence bars off itself — the drag goes on saying "you owe a break". What changed is that
the plan underneath it is the plan the passing line will actually realize, which is what makes the swept
stretch come out as task panels.

**Modes 2 and 3 keep the drag as an obstacle**, each for its own reason. Mode 3 does not drag at all: the
account said the break is being taken, so the pose elapses under the line and really happens. Mode 2 drags
exactly as mode 1 does, but its rule is that `t_p` IS covered by "no on-screen task" — the passing there
creates COVERAGE, not task panels — so the grey band behind the line is what "no device of this account is
unlocked" is supposed to look like, and an on-screen task must not be planned into it. That is the one place
the two modes' answers to the drag differ, and `DraggedPoseNoIdlingTest` pins all three.

The owed chain still clears the way it always did: the app conducts a break and records it (a pre-placed
period, so never dragged), or the user actually goes away and the mode flips.

A **mode flip re-plans** (`SchedulerEngine.launchTpModeReschedule` → `requestReschedule`). That is not "time
passing re-plans": the flip is an edge the platform announces — a lock, an unlock, the button — and a mode that
does not change costs nothing. It cannot live in `schedulingSignature` instead, because the mode is not in
`SchedulerState`: it is a fact about the devices, not about the account's data, which is also why it is never
synced.

---

## The past is a recorded fact

A break the app **conducted** — only the 20-s look-away is ever conducted — is recorded as a period
(`SchedulerIntent.RecordConductedBreak`) where it happened. Until 2026-12-04 only on completion (a superseded or
stopped run left no trace); since then **at the press**, as the user edit it is — `docs/scheduler/` lets only the
user, the mode rules, the generated script and the memory limit managers modify the line, so the engine may not write
it behind the chip once it ended. A newer press replaces the one it interrupts.

Everything else in the past is simply the placement asked about a window that has already gone by — the bars
are deterministic over the recorded environment, so the past placement *is* the placement, asked **at the
line** (`takenScreenBreakPanels`, `atLine = true`) because that is where the two modes are read from. So a
stretch the line crossed in mode 1 holds none of the three, and a break shows in the past when it really was
one: the stretch was crossed in mode 2, or the app conducted it and recorded it as above.

---

## What is still true

- **Every break recurs after it ENDS**, not after it starts — the bars are all measured from a period's end.
- The **end** of a break is a notification, not only a voice cue.
- A screen-break panel has **no Edit** (there is no editable object behind it). A sleep band's menu leads
  with Edit.
- Staleness is judged only by a crossing's REAL age (`BoundarySweep`, 2-s budget), never by sim distance or
  scan-window position, and consecutive scans tile the timeline (`scanFloorMillis`) so no crossing can be
  clipped by a clock jump.
- A dynamic period **suspends** a chunk rather than cutting it (PRD §15), and does not count against "does
  the minimum fit?".

---

## Modes 2 and 3 are one placement; the difference is the cue — 2026-09-10

The user restated § *$now line$ and 3 Dynamic Restrictive Period* in `docs/scheduler/scheduler_requirements.md`. Three
things changed, and they are one change seen from three sides.

**Mode 2's clause was merged into mode 3's.** It used to read *"Mode 2: $now line$ must be covered by the
period 'no on-screen task' but not one of the three dynamic periods"*; it now reads *"Mode 2 & 3: $now line$
must be covered by the period 'no on-screen task'"*. A dynamic period's kind is `no task allowed`, which
covers "no on-screen task" a fortiori — so under the restated rule *being covered* and *being coverable by one
of the three* stopped being two questions, and the second predicate (`breaksAreTakenAt`) had mode 2 placing
the three where mode 3 did not. It is deleted. `lineIsCoveredAt` is the one predicate the placement reads the
mode through, and the two away modes are byte-for-byte one plan.

**So the difference had to move somewhere, and the user put it on the CUE.** *"In $now line$ mode 2 only, the
screen breaks are not notified."* `DynamicPeriods.breaksAreNotifiedAt` is the one place it is decided and
`SchedulerDomain.cueCrossings` the one place it is read: in mode 2 every screen of the account is locked and
nobody has said they are taking a break, so a break that falls due is placed, drawn and counted by the bars —
and never announced. Modes 1 and 3 announce. The crossing is *dropped* rather than swallowed downstream, so
nothing marks it announced and a mode that flips back inside the same scan window still says what it crossed.
This is deliberately not a second reading of the lock: `deviceUnlocked()` answers *may this device say
anything*, per cue and per device, and is asked as it always was; this answers *does the account's mode make
this an announced break*, which is a fact about the schedule and belongs beside the placement.

**And the reported symptom was the third side of it.** *"When the $now line$ reaches the end of a 20s/5min/15min
screen break in mode 2 or 3, then it stays in the past (it currently disappears)."* It disappeared because a
break falling due inside a running pause was pushed past it: any emptiness absorbs a dynamic period, and while
the pause is ongoing the end of that emptiness IS the now-line — and goes on being the now-line for as long as
the user stays away. The break rode the line and never happened. The requirements' new last bullet is the
answer, and it is stated as a rule about periods rather than about the line:

> When a "no on-screen task" period touches the start of a dynamic restrictive period, and that this chain of
> "no on-screen task" periods ends somewhere in $[now line;+infinity)$, then the dynamic restrictive period
> now starts at the start of this chain. If it means starting in the past, this is the only exception to the
> **frozen past** rule.

`DynamicPeriods.chainTaking` is the whole of it (`chainStartTouching` until the post-mortem at the end of this
file, which is where the clauses below were corrected). The minutes already spent away COUNT towards the break
that falls due at the end of them, so the break is placed where they began, is over by the time the line has
moved on, and stays drawn there. Three clauses, each doing work: a **chain**, so two periods that abut are one
stretch exactly as they are for the recurrence bars; **ending at or after the line**, so a pause the user came
back from is finished business and the exception to the frozen past stays confined to the case it is written
for; and read off the **environment**, never the walk's own output — a placed dynamic period is `no task
allowed` and would qualify as a chain of its own, where the chain merge is already the rule.

Two things it is *not* allowed to do. It may not cover the line in a mode that forbids that, so a **pose**
pulled back far enough to reach `t_p` in mode 1 keeps the drag instead — refusing it there is mode 1's own rule,
not an exception to this one. And it may not re-open the slots the walk has already passed: a pulled-back
period floors its own bar at the instant it fell due, which is what keeps the placement loop monotone.

What follows from all of it, and needed no code: the break is **never stretched** to keep covering the line. It
keeps its own length, and what reaches from its end to the line is the ordinary `awayCover` — which the
calendar draws as the derived **Inactivity** band, or as **Sleep** where the stretch is inside a §17 window
(`sleepPanels` returns a window in progress whole, past part included, and `pastCoveredRegions` counts a sleep
band as covered so no Inactivity is derived under it). Both oblique layers hatch that stretch by their own
rule: in mode 2 this device's OS lock scan hatches its own layer and a peer that cannot be asked is assumed
locked; in mode 3 the away button feeds its own layer, drawn dotted.

Pinned by `ScreenBreakChainPullBackTest` (new), and by the rewritten mode cases in `DynamicPeriodsTest`,
`TpModeTest` and `DraggedPoseNoIdlingTest`.

---

## The pause the break was taken IN was cancelling the break — 2026-09-10

The report: *"I got a notification for a 5min screen break, did the 5min break, woke the app up, and saw in the
calendar an inactivity period instead of the 5min break."* Confirmed from the release account's own
diagnostics without asking what the screen looked like (`CLAUDE.md`): `17:36:20 notification [Screen break] take
a 5min pose`, then `device sleep 6min (17:36:16 → 17:42:55): now-line swept in mode 2` — and nothing drawn over
those six minutes but the derived grey band.

The section above shipped the pull-back for exactly this case, and it turned out to reach almost nothing.
Three separate rules were each enough on their own to erase the break, and the first two hid the third:

**1. The stretch barred the break it was the taking of.** The bar is *"after any ≥ 5-minute stretch covered by
'no on-screen task' without any task, no 5min period in the next 1 hour"*. A five-minute pause is exactly long
enough both to BE a 5-min pose and to bar one — so the walk pushed the occurrence to `pauseEnd + 1h`, nothing
touched its start any more, and the pull-back found nothing to pull back. The tell was that the break appeared
and then vanished *while the user was still away*: under five minutes the stretch barred nothing and the break
was drawn at the walk-away; at five minutes exactly it disappeared. The bar is about what comes **after** a
stretch, and a break placed at the stretch's own start is not after it — so a stretch no longer bars the
occurrence it takes (`barStretch`'s `spared`). It has to be asked per label against every label's current bar,
not for the label whose turn round the walk it is: a stretch bars labels other than that one, and the first fix
(skipping the span on that label's own turn) was still defeated by the 15-min pose's turn and by the re-anchor
off a look-away placed in the same pause.

**2. The drag carried the pose over the pause to the now-line.** `takenScreenBreakPanels` re-derives the past
with the mode the account is in NOW, and the user is back at the screen, so mode 1 dragged every pose the day
owed straight to `t_p` — over the pause, which is the one stretch the line was demonstrably *not* at a screen
for. That is the same mistake `sweepMode` exists to prevent for the journey (*"the mode is the JOURNEY's, not
the arrival's"*), reappearing in the display path. The drag now puts an owed pose **down** at the first
`no on-screen task` chain it meets, and only carries it to the line when there is none: the line dragged it
only for as long as it was in mode 1, and a chain behind the line is the timeline's own record of when it was
not. Where the chain is too short to take the break, the drag picks it straight back up.

**3. The pull-back was undone by the user coming back.** *"The chain ends somewhere in $[now line;+infinity)$"*
was read as a question about where the line is now, so the break sat at the pause's start for the whole time
the user was away and moved out of it the instant they returned. That is the **frozen past** broken by a mode
flip. The clause is the present tense of "the chain took this break" — a chain reaching the line is one the
user is still inside — and the past-tense half is that the chain **outlasted** the break, which never changes
as the line advances. A chain shorter than the break took nothing: the user came back too soon, the break was
not completed, and it is owed again.

One rule fell out of fixing them: **a chain gives each of the three one occurrence**, and is an ordinary rest
stretch to it afterwards. It is what the chain merge would leave of two placed at the same instant anyway — and
without it the break's own re-anchor lands back inside the chain that just took it, is taken again, and the
walk crawls forward a millisecond at a time until `MAX_STEPS` stops it (observed as the test suite going from
20 s to over ten minutes).

What the calendar draws now is what the section above always said it would: the pause's first five minutes as
the break, the remainder as the derived **Inactivity** band behind it, and the same picture before and after
the unlock. Pinned by `ScreenBreakTakenWhileAwayTest` (new — the report, the frozen past, the too-short pause,
the pause with no break due in it, and that the stretch still bars what follows it), and by the rewritten cases
in `ScreenBreakChainPullBackTest` and `DynamicPeriodsTest`.

A consequence worth stating, because it is visible: a break falling due inside **any** `no on-screen task`
chain is now drawn at that chain's start — a night, a long pause, a period the user drew. That is the
requirements' rule rather than a new one; it was simply unreachable while the stretch's own bar fired first.

---

## Each break is its own kind again; the look-away has a mode — 2026-09-29

`docs/scheduler/scheduler_requirements.md` (changed 2026-09-29, commit `5398550` and after) states three things this ADR had
decided the other way. The requirements are the authority, so the code followed them.

**The kinds.** The 20 s break *"allows no task"*; the 5-min break is two periods, a first minute that allows no task
and four minutes of a kind of its own; the 15-min break is a kind of its own. So the look-away stays `no task
allowed`; the pose's last four minutes are **"5min screen break"** (`PeriodKinds.BREAK_5MIN`) and the 15-min pose is
**"15min screen break"** (`PeriodKinds.BREAK_15MIN`), chosen by `DynamicPeriods.breakKind`. This is NOT the old
closed-head/open-tail shape coming back: there is still no `ScreenBreakPeriod`, no `doableDuringBreak` switch and no
per-break accepted set. Each part is an ordinary kind, and a task works through it exactly when it has a non-zero
resilience to that kind. Both new kinds start at 0 for every task, so nothing changes until the user sets one.
Sleep resilience became editable at the same time: the requirements call a sleep period's 0 a default.

**The rest stretch.** *"after a ≥5-minute of 'no screen'"* — nothing more. The *without any task* clause (and with it
"a pre-placed task is a task") came from an older README; `DynamicPeriods.isRestAt` is now `Base.noScreenAt`.
Whether an off-screen task may run in the stretch does not change that nobody was at a screen.

**The look-away and the mode.** *"The $now line$ must be in mode 1 or 3 before entering the 20s break"*, and
*"When $now line$ enters a '20s screen break' restrictive period in mode 1, it gets in mode 3"* until it leaves it.
- `DynamicPeriods.dragsAtLine(label)` became `dragsAt(label, mode)`: poses in mode 1, the look-away in mode 2
  (`]now line; now line + 20s]`, as the requirements' example says).
- A mode-1 line inside a look-away is in mode 3 for the ENGINE too (`SchedulerDomain.lookAwayHoldUntil`, read by the
  engine and the calendar alike), so the cue, the away cover and the mode-1 pose removal follow it. It cannot return
  to mode 1 meanwhile; mode 2 is never held this way. The plan is not redone for those twenty seconds: the at-screen
  plan already includes the look-away.

Rejected: keeping the look-away undragged in mode 2 on the grounds that it "costs no working time". That reasoning is
about a user at a screen; in mode 2 nobody is, and the requirements forbid entering it there.
