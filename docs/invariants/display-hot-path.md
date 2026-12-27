# Display hot path

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `AGENTS.md`.

---

### Display hot path

→ ADR 0009.

- **Anything recomputed on every `nowMillis` tick must be bounded by the visible window, never O(total
  history).** Under sim the now-line ticks ~20×/s; an O(history) recompute pegs the UI thread and the window
  is created but never shown — which looks exactly like "the app won't open".
- **THE PLAN IS NEVER REDUCED ON THE FRAME LOOP.** One `fillSchedule` is 25-80 ms on a real account
  (`PerfBenchmarkTest`, and it grows with the task count), and both hosts run the engine on a main-thread
  scope — the composition's on desktop, the foreground service's on Android — because everything else it does
  is a cheap edge that belongs there. So `SchedulerEngine` reduces its two expensive plan intents
  (`RefreshSchedule`, `ExtendSchedule`) on `planDispatcher` (`Dispatchers.Default`) and nothing else moves:
  same intent, same reducer, one definition of a re-plan.
  - **Only the engine's own triggers may go off-thread.** The reducer's in-line re-plans — `ForceTaskSwitch`,
    `ForceTaskStart`, a sleep-schedule edit, a removed record — are direct answers to a press and must be in
    the state before it returns.
  - **Two threads therefore reduce against `SchedulerState`, so `dispatch` publishes by COMPARE-AND-SET** and
    re-reduces when it loses. A plain assignment lets a 60 ms plan publish a state derived from before the
    keystroke that landed inside it — the keystroke silently reverts, seconds after it was typed, and reads
    exactly like the sync clobbers in ADR 0007. `PlanConcurrencyTest` is that guard; `reduce.contended` in the
    overlay counts the retries, and more than a trickle of them means the re-plan is being asked for far too
    often, which is a rule-change bug upstream and not something to fix at the publish.
- **THE DERIVATION IS HELD ON WHAT IT READS, and a state change that touches none of it costs nothing**
  (`App.kt`'s `CalendarDisplayMemo`, 2026-09-21). `App`'s body re-runs for every state change there is — an
  engine tick, a sync, a log row, a keystroke in the tree — and the derivation is ~25 ms of the frame it
  lands in, plus the recomposition every equal-but-new record list forces on the calendar. The memo's key
  names every value the derivation reads and nothing else: a value it reads left out freezes the calendar on
  the reading taken before that value moved, an extra one only costs a miss. It has **two slots** because the
  calendar reads the derivation twice — at the line and one millisecond later ([withLineMotion]) — and one
  slot would make the two readings evict each other.
  - **The halves that do not read a task's TITLE are held separately** (the recurrence bars' environment, the
    past and forward screen-break placement, the reminder regeneration, the derived pauses). A rename
    rewrites `tasks`, so the whole-derivation memo misses on every letter typed into a cell; none of those is
    a function of a title, and `planTasksOf`'s value — priority, minimum, resilience, no title — is what
    carries the tasks into them.
  - **A record is read over the VISIBLE WINDOW, never over the account's history.** `task.record` is every
    stretch of it ever worked (2333 on the release account against the ~150 a week draws), and clipping and
    wrapping all of them per reading was the same rule broken one level down.
  - **A RENAME IS RE-LABELLED, NEVER RE-DERIVED** (`CalendarDisplayCache`). A rename moves exactly two of the
    derivation's inputs — the task's title and the titles of the panels the reducer renames with it — and no
    edge at all, so when the only difference is task titles the held reading has its records re-labelled from
    the tasks instead of being derived again (~0.5 ms against ~15 ms). That is what lets the user's two rules
    hold together: the calendar's titles change in the frame the letter lands in, and the letter does not pay
    for a placement nobody moved. The shortcut is refused the moment a title that no task owns moves (a
    renamed screen break, a hand-drawn period), because only the derivation knows where those are named from.
    It is pinned against deriving again by `CalendarRelabelEquivalenceTest`.
- **A ROW THE USER DID NOT TOUCH MUST NOT RE-COMPOSE.** Compose skips a row only when it can see that its
  arguments are unchanged, and it compares an argument it cannot prove stable BY INSTANCE — so a callback
  that closes over the whole `SchedulerState`, over the visible order, or over a `Cell`, and any holder of
  callbacks rebuilt inline (the row's contextual menu), is a changed argument on every state change, for
  every row. All ~44 visible rows re-composed for every tick, sync and keystroke until 2026-09-21. The state
  is read inside those callbacks through a `rememberUpdatedState` holder, and per-row holders are
  `remember`ed on what they offer. `recompose.TaskRow` ÷ `recompose.App` is the number: ~1 per changed row,
  not one per row on screen.
- **THE DISPLAY IS NOT POLLED. It is re-derived when the SET OF RULES says the picture changes**
  (`SchedulerDomain.displayResampleDelayMillis`), and the drawn line is not one of the things derived from
  it. The scheduler returns a set of rules and everything `App`'s body builds is read out of it, so the
  display is a **piecewise** function of the now-line: **nothing in the past is a function of the line** (the
  past is frozen — only an event, a "look away now" or a hand edit, changes it), **nothing in the future is
  either until the line crosses a boundary the rules already named**, and **what does follow the line follows
  it AFFINELY** (the panel growing behind it, a live
  band ending at it). So:
  - **The motion of every edge is READ, never declared** (`withLineMotion`): `App`'s one derivation
    (`deriveCalendarDisplay`) is read at the line and one millisecond later, and an edge that moved by exactly
    that millisecond follows the line (`CalendarRecord.startFollowsLine` / `endFollowsLine`). Never thread a
    "this follows the line" flag through the domain functions — that is a second copy of each one's rule.
    The second reading is taken only while the calendar is open and only when the first reading or the
    instant changed. Records whose readings straddle a boundary are left still, never guessed.
  - **The boundaries are the derived model's own bounds** — its FIXED ones, plus the instants an edge that
    follows the line meets a fixed one (`bound − offset`) or crosses a midnight into another row. The model
    cannot change shape before the first of those still ahead of the line — plus the next local midnight, the
    one boundary no panel carries (the day rollover). Sleep until it.
  - **An edge that follows the line is never a boundary and never a pin: it is DRAWN** (see the next rule). A
    FIXED bound sitting ON the line (`NOW_LINE_ANCHOR_SLACK`, 2 ms) is a pin whose motion was not read, never a
    boundary ahead of it — counting one answers "one millisecond" and turns the sleep into a busy loop — and it
    alone is re-derived at the display's own resolution (`onNowLineResolutionChanged`: ~75 s per pixel at the
    default zoom, ~0.6 s at the ceiling) until a reading recovers its motion.
  - **The floor and the ceiling only BOUND that answer** (250 ms / 50 ms accelerated; 30 s). The ceiling is
    the engine's own production cadence, so a boundary this gets wrong costs a late redraw and never a wrong
    answer — no derivation can go staler than it did when the engine's tick drove it.
  - **The sampler's effect is keyed on its own TICK, never on the delay.** `App` recomposes for plenty of
    reasons that have nothing to do with the clock, and a key that moved with the answer would restart the
    sleep each time — a busy app would then never reach the end of one and the now-line would stop.
  What moves is bought separately, on the frame clock (next rule). Never point the two at one value again, and
  never put this back on a timer.
- **EVERYTHING THAT FOLLOWS THE LINE MOVES CONTINUOUSLY, and the screen's pixels are the only rounding**
  (ADR 0009, 2026-09-17). Nothing the line drags may be read to the second (`recordsForDay` places at
  `hourOfDayExact`), and nothing that moves may be rounded to the pixel. `WeekView` samples the exact clock on
  the frame clock (`rememberFrameNowMillis`) only while something that moves is on screen, and three readers
  share it:
  - the **composition** reads it stepped to the pixel (`lineCompositionMillis`) and ONLY in a column holding a
    record that follows the line: that column's records are advanced along the line (`advancedAlongLine`), so
    hit-testing, hover tiles, the overlap slices and label fits are one pixel at most out of step, and every
    other column recomposes not at all;
  - the **layout phase** adds the rest of the pixel (`lineDriftHours`) in `timelineSpan` — THE placement for
    every block slice, screen-break band, period box, sleep outline, layer band and band label. A node with a
    following edge is laid out on whole pixels and its layer translated by the fraction and scaled by
    `height / ceil(height)` about its top, so both edges are exact. A node with no following edge keeps the
    whole-pixel `Dp` path, which keeps still text crisp. Never place one of those elements with a bare
    `offset(y = …)` again: it would step beside everything that glides;
  - the **line**, its dot and the overdue-reminder stack read it in a fractional
    `graphicsLayer { translationY = nowLineOffsetPx(…) }` — `IntOffset` cannot carry a fraction.
  The contract is `CalendarLineMotionTest`: extrapolating one reading equals reading the rules again at every
  instant before the boundary the reading predicts.
- **THE LINE'S CLOCK IS READ ONCE PER EIGHTH OF A PIXEL OF TRAVEL, NEVER ON EVERY FRAME** (user rule 2026-10-15:
  *"It must not have a noticeable impact on the battery or fans, except when the scheduler engine runs"*;
  `rememberFrameNowMillis`, `lineSampleWaitMillis`). Reading it in every `withFrameNanos` makes Compose produce a frame
  at the monitor's refresh rate for as long as a calendar shows the line — the release app was measured at ~53 % of a
  core idle (the UI thread and two Skia render threads, ~60 identical frames a second for a line crossing a pixel every
  ~75 s). So after each sample it waits, in real time, until the line has moved `LINE_SUBPIXEL_STEPS` (8)-th of a pixel
  at the zoom in force: ~9 s at the default zoom, ~75 ms at the ceiling. The app clock's pace is read off the last two
  frames (a time simulation runs it at anything; a held one is read every frame); a zoom restarts the wait; a newer
  reading of the rules pulls the clock forward at once. Never put a per-frame read back: measure an idle release app
  (CPU-seconds of the process over a minute, then the threads' own) before and after any change to this path.
- **The engine writes no row on the frame loop** (2026-12-28). SQLite has one write lock and the snapshot save holds it for
  its whole transaction, so the smallest write from this thread waits for the save the user's own edit set off. The engine's go
  to `SchedulerEngine.storeDispatcher`, one at a time and in order: `awaitStoreWrite` where the row is read back after (the
  session), `queueStoreWrite` elsewhere (the banked breaks). `EngineStoreWritesOffTheFrameLoopTest`.
- **THE CALENDAR IS HANDED THE RULES OVER AN INTERVAL, NOT ONE READING** (user rule 2026-10-15: *"as performant as
  the graph by the Python program, with the scheduler engine returning a set of rules that covers all the situations
  over a bigger time interval"*). `App` reads the derivation into a CHAIN of pieces (`CalendarChain`,
  `calendarPieceAt`, `extendCalendarChain` in `CalendarLineMotion.kt`): each piece is the reading at a boundary with
  its motion (`lineMotionOf`), valid until the next boundary it names — `if line in [B_k, B_k+1)`, exactly the branches
  of `C:\code\scheduler\test.py`. The calendar window walks the chain ITSELF (`rememberActivePiece`), one wake per
  boundary at the boundary's own instant; time passing derives nothing. So:
  - **The chain is keyed on the inputs, never on the instant.** A changed input rebuilds it from where the line IS
    (the clock, not `nowMillis`, which can be a whole piece behind). Never add a value to the key that moves with
    time alone — the banked-breaks record enters it without `untilMillis`/`lineMillis`, which the engine re-publishes
    every 20 s and the calendar reads only for its two-day staleness.
  - **Pieces are read AHEAD of the line**, one per idle moment (`CALENDAR_CHAIN_READ_GAP_MILLIS`), while the chain ends
    within `CALENDAR_CHAIN_LOOKAHEAD_MILLIS` of the line, and never in the frame that built the chain
    (`CALENDAR_CHAIN_SETTLE_MILLIS`). With no calendar open only the piece the line is in is kept.
  - **A piece's reading never straddles a boundary**: it moves on a millisecond until its motion is read whole
    (`PIECE_READ_ATTEMPTS`); one that still cannot is trusted for `STRADDLED_PIECE_MAX_MILLIS` only. No piece is
    trusted longer than `CALENDAR_PIECE_MAX_MILLIS` (10 min) — a safety net for a change the records would not show.
  - The contract is `CalendarPieceChainTest`: **the chain evaluated at any instant it covers is the rules read at that
    instant**, the 15-min break dragged from the very millisecond the line reaches it included.
- **WHERE THE LINE IS is asked of the line's clock, never of the reading of the rules** (2026-10-15, zoomed to
  seconds with "Lock to now": the line vanished and the timeline flickered between two instants). Zoomed to the
  ceiling a second is ~390 px and the reading lags the line by up to the 30 s ceiling — many screens. So whether the
  line is on screen (a column drawing it, `framesWanted` sampling for it) reads `compositionNowMillis`; and the
  line's clock **never falls back** to an older reading when sampling stops (it is re-read once when what the grid
  shows changes instead). Either half alone put back the loop: line judged off screen → sampling stops → clock
  falls back on screen → sampling restarts → clock jumps forward.
- **The lock is exact in the draw phase.** The grid is re-centred once per pixel step from an effect a frame late;
  the rest is a draw-phase translation of the grid by the line's travel since that centring (`lockDriftPx`), so the
  locked line sits in the middle on every frame and the timeline glides under it.
- **What the calendar COMPOSES is bounded by the visible window too.** A day row is one whole day tall while
  the viewport is not, so every `DayColumn` culls its output to `visibleHourWindow(...)`: a record scrolled
  out of view emits no UI node. This is a frame cost, not a tick cost — every floating window shares one
  Compose scene, so whatever the calendar keeps in the tree is redrawn on every frame *anything* in the app
  animates (dragging the reminders window was the reported symptom).
- **The cull window is QUANTIZED (`visibleHourWindow`), and must stay so.** Culling makes composition a
  function of the scroll; read unquantized, it would recompose every column on every scrolled pixel and cost
  more than it saves. The day-rows are still *placed* by the layout-phase `offset { … }` read of `offsetPx`.
- **The calendar's per-column derivations are cached on their inputs.** `overlapLayout` / `weightHandles` are
  pure functions of a day's blocks and are asked three times per `DayColumn`, while the column recomposes for
  every state change `App`'s body sees — a keystroke in the task tree included. Each site is
  `remember(blocks)`, so an unrelated recomposition pays nothing. Keep the key the block list itself: keyed on
  anything narrower, a cached slicing outlives the blocks it describes.
- **Cull the EMISSION, never the list.** `overlapLayout` widths, the reminder/alarm stacking sweeps,
  hit-testing, the contextual menu and the drag snap set all still see the whole day — a partner scrolled out
  of view must still narrow the block on screen. A block mid-gesture is exempt: its slices hold the gesture.
- **Test against a large, realistic DB**, not just an emptied one — an empty account hides the cost entirely.
- **The stored plan ends where the last run stopped** (`docs/invariants/scheduler.md` § *Progressive Calculation*,
  2026-11-30): at `PLAN_RUN_BUDGET` runs ahead of the line, not at a time. It does not follow the scroll or the week:
  the calendar past the definitive front shows the instant schedule (below). From 2026-11-18 it was `now + 168 h`;
  until then the latest of the week's end, the calendar's end and `now + 10 min`.
- **The next run is an instant the script in force names, never one read off the panels**
  (`scheduler.md` § *The script in force asks for the runs*): every 4 h of the line at the default `q`, never one per tick.
  A fill judged against a goal that rolls with the line is the 2026-07-28 self-retrigger (`NextRunRuleTest`).
- **A fill cuts the previous plan's auto panels past its own horizon too.** With the ten-minute floor a fill
  that stops short of an older, longer plan is routine; the old panels answer rules the fill may have replaced,
  and one abutting the new tail was read by the next extension as materialized and kept as definitive
  (`SchedulerFillTest.a_re_plan_shorter_than_the_old_plan_drops_the_old_plan_beyond_it`).
- **Past the definitive front the calendar shows the INSTANT schedule** (requirements § *Two paces*, user rule
  2026-11-11: *"the instantaneous scheduler schedules for the part of the timeline displayed"*): the same fill as below,
  with `fillSchedule(instant = true)` — `InstantSchedule`, the score's own policy rolled by two-hour parts, nothing
  searched — from the front (`firstFreeMoment` of the plan), not only past the 168 h goal (a run in flight leaves the
  front where its last step reached). Re-derived when the front moves (a step published).
- **What it shows there is published as the script's, and drawn from there** (2026-12-23, requirements: the instantaneous
  scheduler *"publishes a generated script"* for *"each open calendar window"*): `SchedulerIntent.PlaceInWindows` →
  `GeneratedScript.windows` → `App.kt`'s `farWeekPlan`. One publication per new fill, never a save (`dispatchNow`), nothing per
  frame. Until the state drawn holds the last one published the window counts as computing (`farWeekPublished`): drawn
  before, a frame showed the plan of the window or of the rules before it.
- **What the instant plan shows at a moment depends on that moment and the state, NEVER on the window** (ADR 0018
  § *The four writers*, item 5, 2026-12-04: what is drawn must be the line, the same however it is looked at). A day
  window and the week holding it show the same runs and breaks to the millisecond
  (`InstantDisplayPlanTest.an_instant_shows_the_same_plan_in_a_day_window_and_in_a_week_window`). So the extension from
  the front is laid as one plan from the front — `instantAttachedEndMillis` is where it gives way to the chunks (the
  first chunk seam past `front + INSTANT_DETACH_AFTER_MILLIS + INSTANT_WARM_UP_MILLIS`, 8–15 days past the front) — but
  **made only as far as the window needs it**: to the first night after the window's end (R86, 2026-12-11). A night is
  where no run and no break goes on, so a longer plan lays the same up to there (the test above compares a day with a
  wide window over it); the cache keeps how far it made it, and a window reaching further makes it again, further.
  Made to `instantAttachedEnd` whatever was shown, a week drawn right after a launch was 1.5 s. Past
  `instantAttachedEnd` the line is

  cut in **chunks of a fixed epoch grid** (`INSTANT_CHUNK_MILLIS`, 7 days), each seamed at the first night on or after
  its grid line (`instantSeamMillis`: nobody runs in a night, so two chunks meet without a cut run), each planned on its
  own. A window shows the segments it reaches; where a seam has no night, a run or break straddling it is taken from
  the chunk it started in and trims the next (`what_a_chunk_shows_follows_on_from_the_chunk_before_and_breaks_nothing`).
  The plans are cached in an `InstantDisplayCache` the calendar holds (the attached one keyed on the front and the
  line's live inputs, the chunks on the rules, the mode and the zone): scrolling within the same chunks re-runs nothing.
  The breaks drawn ahead follow the same split: the machine walk up to `instantAttachedEnd`, the chunks' breaks past it.
- **What that costs follows the WINDOW, never its distance from the line** (requirements § *Two paces*, Example 3:
  *thousands of years in the future*, nothing obviously wrong). The one funnel is `SchedulerDomain.instantDisplayPlan`:
  a moment before `instantAttachedEndMillis` is on the extension from the front; one past it is in a chunk planned
  **on its own**, from `INSTANT_WARM_UP_MILLIS` (24 h) before its start with every lag at its
  target (`fillSchedule(noPast = true)`), nothing between walked. Walked from the front, a window two years out took
  140 s on account 3 (2026-11-12) and was drawn empty all along (`InstantDisplayPlanTest`). A chunk
  is keyed on its place, the rules and the mode only — the front moving and the line's live inputs do not re-run it.
- **A window past the front repairs what it drew** (R86, 2026-12-11). App.kt keeps the plan runs it last drew
  (`drawnPlan`, written once per new list) and hands them to `instantDisplayPlan(previous = …)`, which gives each
  segment's fill the ones over it as `adoptedPlacements`: `InstantSchedule.repair` lays them again where the new rules
  let them stand. While the next fill computes, those runs past the front are what the window shows. A segment with
  nothing drawn before is repaired from nothing (`adoptedPlacements = emptyList()`): the instant schedule's ruled
  policy alone, no past replayed and nothing scored — the engine's own instant fill with no plan in force lays it the
  same way. The scored plan (`InstantSchedule.plan`, offsets tried per part) was most of a launch's 1.5 s week; the
  ratios stay roughly kept (`InstantDisplayPlanTest`'s shares within ±40 %, two years and a thousand years out too).
- **While the launch walks the stretch the app was closed, the window shows a HELD line** (`vm.held`, 2026-12-11):
  `App.kt` draws `heldDisplay?.state ?: vm.state` and `heldDisplay?.frozenBreaks ?: engine.frozenBreaks` — the line as
  loaded with the instantaneous scheduler's ten seconds on it, derived at the clock like any state — until the walk ends
  (`screen-breaks.md` § the walk behind the display). Nothing per frame is added: two flows read, one null test.
- **Under 0.1 s right after a launch too** (R86, 2026-12-11). On a JIT the first fills of a process run interpreted:
  `InstantWarmUp` runs the same calls on a made-up three-task account once, in the background, while
  `TaskSchedulerViewModel` reads the account from disk (~1–2 s, done before the walk through the closed stretch; run
  beside that walk instead it made the walk 3.5× slower, and a warm-up on the real account beside it 2× slower). And
  the big scheduler's steps run on threads of a lower priority (`SchedulerEngine.stepDispatcher`,
  `platform.bigSchedulerDispatcher`), so a window's fill wins the cores it wants at the same moment: with both, this
  week on the release account was drawn 26–47 ms after the launch's 10-s script, 14–28 ms after (three launches,
  `:shared:scriptsProbe -PprobeOnly=launch -PprobePrevious=inForce`, the probe run as a foreground app: Windows
  power-throttles a JVM Gradle forks, `ProbeForeground`); throttled, 39–88 ms; without either change 60–2,800 ms. Per fill, three reads
  are made once per distinct input rather than once per task or per stretch (`ScheduleFill.windowsFor` by set of
  kinds, `ScoreModel`'s multipliers by the windows over a segment, the breaks' refusals by which break kinds a task
  refuses), and the breaks ahead are predicted once (`breaksTheLineWillMeet` read off the drawn breaks): ~60 → ~20 ms
  warm for seven days.
- **Nor does the derivation walk from the line to a far window** (2026-11-30). The nights are laid from the night before
  the displayed span (`displaySleepFromMillis`), and the break environment (`displayBreakEnv`, lazy) is built only for
  the walk from the line, never for a window planned on its own: ten years out they were 3 600 nights and a 55–70 ms
  walk on the UI thread at each derivation (`CalendarBreaksBeforeTheFarFillTest`). `InstantSchedule` settles its
  cursor once per part, so its trials no longer re-integrate every lag from the fill's start (quadratic in the span,
  the same plans to the bit). Measured on account 3: a far week ~40–90 ms, a week five days out ~150–250 ms.
  2026-12-04 (window-independent plan): the extension from the front ~90–120 ms against ~65 ms for the old 7-day
  fill, a far week ~30–80 ms, a far week from the cache ~2 ms.
- **The window is never drawn empty while its plan computes**: the last plan's runs past the front stay drawn beside
  what the state holds now (a dragged block where it is dragged) until the next one lands.
- Beyond the ceiling, the far fill runs off the UI thread and is **never stored in `state.panels`**. It is keyed on
  the span AND on what the plan is a function of — the rules (`schedulingSignature`), the mode, the banked screen
  breaks, the observed evidence and the live pause's bounds — and given the same inputs the engine's own fills get:
  keyed on the span alone it went on showing the plan of rules the user had since edited. **The screen breaks the
  calendar draws past the ceiling are that fill's**, which is the one walk from the line
  (`screen-breaks.md`); below it they are the same walk made in the display derivation, to the end of the span. It is an **extension** of the materialized plan (`keepExistingUntilMillis`), so where the rules
  repeat (`state.scheduleCycle`, `scheduler.md` § *The rules repeat*) it unrolls them rather than searching — a
  30-day view of a 6-task account went from ~165 ms to ~40 ms (2026-09-16, JVM test) — and past the 168 h limit it
  never searches at all.
- Horizon growth dispatches `ExtendSchedule`, not `RefreshSchedule`.
- Day rows are `wrapContentHeight(Alignment.Top, unbounded = true).height(dayHeight)` — both halves
  load-bearing. `requiredHeight` silently centres the row and shows the wrong hours.

---

