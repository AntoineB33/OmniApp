# ADR 0018 — The line is the reduction of its edits (line_manager's reverse logic)

Status: accepted, 2026-10-22. Phases 1 and 2 of 5 shipped (the engine and the fold, not yet wired to anything).

## Context

`C:\code\line_manager\` is the user's formal model of what OmniApp's timeline is: an infinite line, a chip moving
right continuously (the now-line), kinds of elements on sets of intervals and points (panels, periods), rules between
kinds, modes given from outside (`t_p`), and a machine that generates "texts" of rules and reverses the previous
text's edits when it installs a new one (the scheduler and its set of rules output). It comes in two parts:

- `reverse_logic/` — edits (add, remove, move, extend, retract), their reversal, rule adaptation ("the newest edit
  wins"), drags. Requirements in its `requirements.md`, proofs in `SEMANTICS.md` (T1–T6, Theorems 3.2–3.6).
- `rules_generation/` — texts, the chip, the machine that runs an optimizer under a CPU and time budget.

OmniApp's manual editing had grown a hand-made approximation of `reverse_logic`: the `tm_level` stack fixed at
placement (2026-10-17, citing the older single-file `line_manager.py`), `tmLeft` for the hole rule, `rejoinedPattern`
for occurrences put back. Each was a special case of the property the reference proves in general — an edit followed
by its inverse leaves the line as it was (T3), an edit reversed leaves the line as if it had never been made (T4).

The user decided (2026-10-22) to copy the logic itself, not to keep it as a reference only.

## Decision

**The line is recomputed from the ordered list of active edits** — the reference's model, ported as-is to
`shared/.../scheduler/line/` (`Rational`, `Region`, `LineRules`, `LineChoice`, `LineEngine`). The line is never stored
as truth: two histories with the same visible line can differ in what an undo gives back (with `D → ¬C`, removing C
gives back D after "add D, add C" and nothing after "add C").

The user's decisions on how it lives in a multi-device, long-lived app:

1. **What is far in the past of the TIMELINE is folded** — flattened into a plain record and ignored by the replay —
   at **F = now − 30 days**. Folding is by timeline position, not by edit count or age: the cost is bounded by the
   stretch of timeline still live. The folded side is a fixed constraint for the live solve, the reference's own pin
   (`rules_generation` R6, `LineSystem.force`), placed at F instead of at the chip. Consequence, accepted: an edit no
   longer adapts anything before F, and Undo takes back only the part of an edit still after F.
2. **An edit that touches the timeline before F is applied FLAT** — written into the folded record as a plain diff,
   with no rule adaptation — not refused.
3. **The merge orders the edits by the date they were made** (device clocks corrected by the server's `Date` offset;
   ties by device id), not by arrival. A late offline edit lands at its date and the line after it is replayed; an
   edit no longer valid there is skipped and listed (the reference's `refused`).
4. **A moved block lands ON TOP** of what it is dragged over: a move is a new edit, and the newest edit wins. This
   reverses the 2026-10-17 rule that a move keeps the block's `tm_level` — which existed only because the old raise
   broke move-and-move-back, and the reduction (§ 2, Lemma 2.1) does not have that problem.
5. **Undoing an edit that another device's later edit requires is REFUSED** with a notice (`DependencyError`), rather
   than taking the other device's edit with it (`reverseAll`): a device never undoes another's units
   (`persistence.md` § *One history, per-device undo*).

Phases: (1) port the engine with its tests — **done**; (2) folding at F — **done**, below; (3) the calendar's manual edits become line
edits, the panels and `tm_level`s of existing databases migrated into a folded base plus one edit per live block in
level order; (4) date-ordered sync of the edits (a `line_edit` table, the purge at F, the quota test); (5) later, if
wanted, the scheduler's plan as a `rules_generation` text reversed on each re-plan.

## Phase 2: the fold (`FoldedLine`, 2026-10-23)

- **The record is `rules_generation`'s pin, and it is the NEWEST level of every solve** — "newest of all", as the
  reference's pins are. First built as the oldest edit, it failed at once: with "X forbids C one unit right", an old C
  that a newer X had beaten came back when the X was folded into an oldest record, and pushed the X out of the past.
  Top priority is also what makes "an edit no longer adapts anything before F" true without a second check: an edit
  whose claims the pin would drop is refused like any edit whose claims are dropped.
- **But an edit's validity is judged as it was made.** Validating a replayed edit against the pin as the newest (or
  re-applying the live edits to rebuild after a fold) refused older edits a newer one had made adapt: they were valid
  then, and are not valid if applied anew. So a replay validates with the record as the history's base, and a fold
  rebuilds with `LineSystem.restore`, unvalidated, then checks the rebuilt line equals the old one.
- **Flat edits adapt nothing, so one that breaks a rule is refused** rather than completed: under "A → B" an A added
  before F without its B is refused. This is the strict reading of "applied flat"; whether a flat add should carry its
  derived elements is phase 3's question, when the calendar's records meet real rules.
- Measured: 360 random folds, all made, every one leaving the line unchanged, ordered disjunctions included.

## How the port is held to the reference

- `LineReverseLogicTest` is `test_reverse_logic.py` test for test (39 tests + 2): the theorems on random histories,
  acceptance against a brute-force search, the requirements' three examples step by step.
- `LineGoldenTest` replays `resources/line/reverse-logic-golden.json`, written by the Python reference itself
  (`scripts/line-reverse-logic-golden.py`): every step's outcome and the line after it must be the reference's,
  region for region. Regions are canonical, so a tie-break or a periodic tail that differs shows as an inequality.
- Coordinates are exact rationals over `Long`; arithmetic that would overflow throws instead of wrapping.

## Rejected

- **Keep line_manager as a reference only** (the first recommendation): the user wants the semantics, and the
  hand-made approximations are exactly the "second copy of a rule that drifted" `CLAUDE.md` warns about.
- **Cap the history by count** (`MAX_HISTORY_UNITS`-style, evicting the oldest edits): a dropped edit changes what
  later edits do, not only how far Undo reaches (the `D → ¬C` example). Edits are folded by timeline position instead,
  and live line edits must never be evicted by the count cap.
- **Order the merge by server arrival**: considered for its simplicity; the user chose creation date.

## Open, found by the port

- **The lattice step on millis.** With every rule offset 0, the reference takes g = 1; on millisecond coordinates
  the finite ordered-disjunction search then walks one lattice position per millisecond of an anchor's span. Phase 3
  must give positions a unit (or g a scale) before an `ImpliesAny` rule meets a real panel.
- **Cost — a blocker for phase 3.** `LineSystem.apply` solves the whole active history, and `reverse`/`requires`
  replay it edit by edit (O(n²) solves). The fold bounds n, but not enough: measured 2026-10-23, a replay of ~60 live
  edits (two a day over 30 days, one simple rule) costs **~100 ms per edit** on the JVM, and an undo replays all of
  them. A real account makes far more than two edits a day. Before the calendar runs on it, the solve must be made
  incremental — rules relate only points within their reach, so an edit's level can only change what lies within reach
  of its regions — and measured on a copy of the release DB (`docs/PERFORMANCE.md`). The infinite-lattice search is the reference's own algorithm and its cost: a closure over
  a window of ~2 × radius lattice positions for every local check, thousands of times — 10–20 s for the worst of the
  property test's 30 cases (Python's whole suite is ~7 min). The window closure was moved to primitive flags (16 s →
  11.5 s on the worst case, same answers); the rest is algorithmic.

## 2026-11-28: the reference grew; the port follows it (`scheduler/ruleline/`)

The user asked that `docs/scheduler/scheduler_requirements.md` be satisfied, and chose to start the rule engine. Since the
phase-1 port, `C:\code\line_manager` replaced `reverse_logic/` with `scripts/` (~15k lines): percentages and percentage
rules, element rules anchored at p or at l, mode rules, positions x + kε with ε periods, lazy regions, the rules
generator and its scripts, the instant schedule, the pace, the probability finder and the memory limit — the
requirements' whole model, which OmniApp's scheduler only approximates by hand (`BreakMachine`, the fill).

Decision: **port `scripts/` layer by layer into `shared/.../scheduler/ruleline/`, each layer held to golden files the
reference writes** (`scripts/ruleline-golden.py`), the same discipline as phase 1. The old `scheduler/line/` port stayed
until `ruleline` covered what it did, then went (step 7). Order, from the dependency graph of `scripts/`:

1. `intervals.py`, `region.py` → `Positions.kt`, `Region.kt` — **done** (`RuleLineGoldenTest`).
2. `rules.py` → `Rules.kt` — **done**, without `parse_rules`'s satisfiability check, which is the solver's
   (`RuleLanguageGoldenTest`: the reference's 309 rule texts, random ones, rule sets, left sides read on values).
3. `solver.py`, `sweep.py`, `line.py` → `Solver.kt`, `Sweep.kt`, `LineState.kt` — **done** (`SolverGoldenTest`: 501
   random rule sets and claims, the lattices and the sweep both reached — its outward decision, look-ahead, runs and
   repeats — and `satisfiable`; `LineStateGoldenTest`). The sweep's probe (`_probe`) is ported but no golden case
   reaches it yet. The solver's time limit and its "by point" flag are process-wide where the reference's are per
   thread (`SolverLimits`): to settle when the generator runs beside the display.
4. `resolve.py`, `guards.py` → `Resolve.kt`, `Guards.kt` — **done** (`ResolveGoldenTest`: 200 random sequences of
   the user's, the script's and the mode rules' edits, 674 steps, the search for the fewest elements reached by 49 of
   them; only cases the reference answers the same under two hash seeds). `state_delta.py` is not ported: it exists
   to send a state between Python processes cheaply, and Kotlin runs edits on threads. The reference raises a
   `TypeError` (`-inf // period`) on a few rule sets where `not` or `<` puts a kind on a region with no left end — a
   bug of the reference, reported to the user; the golden test accepts any exception there.
5. `constraints.py`, `problems.py`, `mode_rules.py`, `modes.py`, `script.py`, `script_text.py`, `watch.py` →
   `Constraints.kt`, `Problems.kt`, `ModeRules.kt`, `Modes.kt`, `Script.kt`, `ScriptText.kt`, `Watch.kt` — **done**
   (`GeneratorInputsGoldenTest`: 286 cases — the constraints' targets, edits and placements on break-like lines, the
   problems' errors and proposals, the triggers' next positions, scripts and their text read back, the mode rules
   compiled along segments with constraints and pushes, read inside the compiled stretches). Not ported, being
   machinery of the Python program rather than rules: `Place.run` (draws on a Tk canvas), `prepare_ahead` and
   `take_ahead` (runs checked in another process). `cycle` and its `Built` region come from `ratio_plan.py` early;
   `script_python.py` needs `ratio_plan.py` and goes with layer 6. Where the reference doubles a window over unbounded
   integers (`ScreenBreaks._around`), the port stops before a `Long` overflows and makes the still-cut end infinite: it
   is only compared. Found in the reference: its script parser cannot read back a `ChipOn` trigger ("the chip is on K
   …") nor an edit "from the chip, …" — what generated scripts write for pushes — and after a refused `every 0 s:`
   line an event line raises `KeyError`. Reported to the user; the port reproduces the reference.
6. `score.py`, `score_search.py`, `ratio_plan.py`, `instant.py`, `pace.py`, `probability.py`, `generator.py`,
   `simulation.py` → `Score.kt`, `ScoreSearch.kt`, `RatioPlan.kt`, `Instant.kt`, `Pace.kt`, `Probability.kt`,
   `Generator.kt`, `Simulation.kt` (+ `PyNum.kt`: Python's number promotion, exact unless a float joins;
   `PyRandom.kt`: CPython's Mersenne Twister, so a seed draws what it draws in the reference) — **done**
   (`LastLayerGoldenTest`: 265 cases — CPython's random draws, mode models and their scenarios, `turns`, `Plan` and `Fill` on random lines, the score and its targets within 1e-9 with the instant schedule, 40 whole generator runs (its search among the predictions and placements reached) and 25 simulations whose logs hold the script's, the mode rules' and the user's changes, refusals and reruns; under two hash seeds). What runs on a time budget — the score search's improving
   and deepening, the pace's steps, the generator at q = 1 or paced — is ported but held to the reference only where
   it does not depend on the clock: a golden answer never may. Not ported: `script_python.py` (a script written as
   Python source and executed: Kotlin has no such evaluation; a script is the data of `Script.kt`), the worker
   processes (`edit_worker.py`, `generator_worker.py`: Kotlin runs these on threads, hooks `Simulation.calculate`
   and `aheadJobs`). The generator's interface is `Generating` (the rules generator and the pace's `Stepped`). This
   is the second copy of the score beside OmniApp's own scheduler (`docs/scheduler_score.md`): step 7 must leave one.
7. Wiring: the calendar's elements and the default rules (`docs/scheduler/default_scheduler_rules.md`) written as rules,
   the scheduler replaced, `scheduler/line/` removed. Started 2026-11-28:
   - `scheduler/line/` is **removed** (`Rational` moved into `ruleline`, the only user left).
   - **The bridge** (`RuleEngineBridge`): `ScheduleFill.Input` — the app's tasks, restrictive periods, pre-placed
     blocks and frozen past — as the rule engine's kinds, claims and score (`docs/invariants/line.md`).
   - **Measured on the real account** (`RuleEngineShadowTest`, a copy of the release DB: 141 tasks, 337 periods, 1119
     past runs, 24 h ahead), both plans judged by both scores. The rule engine's instant schedule is far behind (J
     about twice the app's plan's); its score search, ~4 s, first beat the app's plan on both scores (1.2 % on the
     app's) — and that exposed an optimizer fault rather than a reason to switch: `ScheduleOptimizer` improved only the
     candidate that scored lowest before improvement, the plan on screen, when the rollout's continuation improves
     further. Improving the two best (`IMPROVED_CANDIDATES`) made the app's fill 1.4 % better and 2.6× faster there,
     and then better than every continuation the rule engine found. So the rule engine's search is wired only as an
     optional seed (`ScheduleFill.Input.ruleEngine`, off), and **the score's search stays the app's**: the rule
     engine's port of the score is a second copy, kept for the comparison and the reference's tests.
   - **The breaks, measured** (`BreakRulesShadowTest`, 2026-11-28): `BreakMachine.predictExpected` and the rule
     engine's `ScreenBreaks` over the real account's known "no screen" ahead (four nights, 96 h), from the same rested
     start. The 5-min and 15-min breaks are identical (28/28 each, the pull to a period's start included). The 20 s
     break differs after every night, by one rule: the reference bars a break kind for its pause after ANY "no screen"
     as long as it, so no 20 s break for 20 min after waking; the app bars the 20 s only after a 20 s break (user rule
     2026-10-05, `default_scheduler_rules.md`) and takes one on return. The reference was the one off the user's rules;
     fixed there at the user's word (`ScreenBreaks.own`: a kind whose pause follows only its own breaks, the frozen
     past's included, or a break it fell due in — the app's chain rule; `Break20s` by default, written "none within P
     after a K"), then ported. Measured again from a start at a screen (four nights): the first night's eve
     identical break for break; after each night every break 20 s later in the rule engine, which measures the
     5-min break's hour from the end of the 20 s break taken on return (it touches the night, and a break is "no
     screen" there) where the app measures it from the night's end. The user's call (2026-11-28): *"any screen break
     -> 'no screen'"* — the rule engine was right, and `BreakMachine.enter` now continues the stretch a break touches:
     167 of 167 breaks at the same instant over four nights. And the 5-min break, by the user's pointer to
     `default_scheduler_rules.md`: an hour after a 5min break or a 15 minute "no screen" — both engines barred it
     after any 5 minutes of it. Both changed (`BreakMachine`: one 15-minute stretch threshold, the 5min break's own
     hour; the reference: `ScreenBreaks.after`). Not ported: the frozen past's other kinds, for the joined rule (a 20 s that fell
     due in a break ended before the chip).
     Open, not exercised by the account: `default_scheduler_rules.md` bars the 5-min break after "a 5min break or a
     15 minute no screen", both engines after any 5 minutes of it. Not compared yet: the modes (the drags at the line).
   - **What is left is the model, not the search**: the task tree's relations and the default rules as element and
     mode rules, the breaks as constraints instead of `BreakMachine`, and the line as the reduction of the user's
     edits instead of stored panels — which changes what is persisted and synced (`persistence.md`,
     `sync-and-accounts.md`, `server-quota.md`), the user's live data. Each is its own stage, measured on the real
     account the same way before it replaces anything.

## 2026-12-04: the four writers

User: *"I want docs\scheduler\ to be strictly satisfied"*, then, pointing at *"The state of the line can be modified
only by the user, the mode rules, the "generated script" and the memory limit managers"*: *"go on"*. An audit of who
writes the line found writers outside the four. Each is a stage; each is removed by routing it through one of the four,
never by a fifth writer beside them.

1. **"Look away now" written into the past once it ended** (`RecordConductedBreak` from the engine at the run's end)
   — **done 2026-12-04**: the press is the user's edit, recorded at the press on [press, press + 20 s]; a newer press
   replaces the one it interrupts. With it went the vanished-break bridge (`withVanishedBreaksBridged`,
   `vanishedPastBreaks`), which banked task records behind the chip.
2. **A break dragged by hand also changes past work** (`FillVacatedBreak`, `ClearWorkUnderBankedBreak` after
   `placeBreakByHand`): the drag is the user's edit, but filling the gap with the neighbouring task is a choice of the
   engine's, and "the fewest older elements are changed". **Done 2026-12-04**: one intent, `SettleWorkUnderMovedBreak`,
   through `settleRecords` — the work a banked break refuses is hidden, and given back where it no longer stands
   ("an older edit gives way only where, and as long as, it contradicts newer ones"); the place it left is not filled.
   The same writer for the other periods went the same day (user: *"Yes, both"*): a stored period, a Sleep window or an
   hour before bed dragged in the past leaves its place as it is (`vacatedPastFill`, user rule 2026-10-07, removed).
3. ~~**The frozen past moved by the break machine**~~ — **not a writer, checked 2026-12-04**: a history rewrite
   (`rebuildScreenBreaksFromHistory`, `absorbScreenBreakHistory`) re-derives only the machine's dues, what lies ahead
   of the chip; the banked breaks behind it are untouched (`record.copy(machine = …)`; `screen-breaks.md`: *"Nothing
   un-banks one"*). Pinned by `BreaksRebuiltFromHistoryTest.a_rebuild_or_an_absorb_never_moves_a_banked_break`. The
   audit that listed it read a comment, not the code.
4. **Inactivity bands written by the server** (`derive_pauses`, ADR on server-derived pauses), and, in
   `docs/scheduler/`, "inactivity" is where there is no task — not where no device is active. To be read as the mode
   history the mode rules lay at the chip, under its own kind.
5. **The calendar draws what no published script holds**: the breaks ahead (`breaksTheLineWillMeet` at drawing time)
   and the far plan (`display-hot-path.md`, "never stored in `state.panels`"). The instantaneous scheduler must
   *publish* a generated script; what is drawn must be the line. **Done 2026-12-04**: what was drawn past the front was the
   instantaneous scheduler's answer — a function of the state, not a writer — but its answer for a moment depended on
   the WINDOW (a fill ran to the displayed end, a far window was planned from its own start), so the same moment showed
   a different line in a day and in a week. `instantDisplayPlan` now answers by position only: the extension from the
   front runs to a fixed end (`instantAttachedEndMillis`), and past it the line is cut in chunks of a fixed epoch grid
   seamed at nights, each planned once and cached; the breaks drawn ahead follow the same split. Not done: the far plan
   is still not *stored* (the line as a published script waits for `ruleline/`).
6. **Rewrites with no named writer**: `MaterializePastSleep` at a sleep's end, the decode heals, the sync merge. Each is
   to be shown equal to one of the four (a user edit replayed, a memory manager) or removed. **Audited 2026-12-04**:
   - `MaterializePastSleep` (`SchedulerEngine.freezeSleepBehindLine`) **is the mode rules' answer, stored**: "sleep" is
     a user edit on periodic intervals (`default_scheduler_rules.md`, `start:`), and where the chip crossed it in mode
     1 the mode (a newer edit) contradicts its "no screen", so it gives way there and only there. The display already
     draws a night in progress that way (`retractOverAtScreenPast` over the past crossed in mode 1), so the freeze at
     the period's end changes no pixel. Two gaps remain, both stage 4's (the mode history at the chip): past sleep is
     local-only (`isRegeneratedPanel`), so two devices can hold two pasts; and the past before an account's first run
     shows no sleep, where the spec's `start:` puts it on every periodic interval (it reverses the user rule of
     2026-07-20 "an emptied account assumes no past sleep": to be decided with stage 4).
   - The decode heals **are the same edits read by the current logic**, not writers: the ones that touch the line are
     `unifyNoScreenPeriods` (the same set of positions, one element per stretch: `NoScreenPeriodUnifyTest`) and the
     work cut out of a conducted break an older build recorded through it (`ConductedBreakIsABreakTest`); the rest
     reshape trees, settings and rules.
   - **The sync merge was not**: `SnapshotMerge` resolved a conflict as "the remote wins" and a delete against an edit
     as "the edit wins", whatever the edits' dates, where the spec says *"the newer one wins"*. **Done 2026-12-04** (user:
     *"Yes, fix the merge"*): each row carries the date its edit was made (`scheduler_entity.edited_at`, the device's clock
     corrected by the server's `Date` header — the 2026-10-22 decision), and where both sides changed a row the newer
     edit wins, a deletion included (`RowNewer`, `sync-and-accounts.md` § *Conflicts are MERGED*). Ties are settled by the
     rows' texts rather than the device ids: pulling `device_id` too took the egress over its budget (`ServerQuotaTest`).
     A row with no date (an older build's) keeps the older rules.

The end of the road is the line as the reduction of the four writers' edits (`ruleline/`), with a test that fails when
anything else changes it; the stages above shrink the gap on the live scheduler until then.

Where the two requirement files differ, OmniApp's is the one to satisfy; the reference's `requirement.md` still has the
older wording of 2026-11-28's edits (positions over the reals; an "or" decided leftmost only when no optimization goal
breaks the tie; randomness allowed in optimization; the switch to small intervals after N ε-steps or a cycle) and of the
two schedulers. Those land in the reference first (`docs/invariants/line.md`), then in the port.

Coordinates stay `Rational` over `Long` (throwing on overflow) where the reference has unbounded `Fraction`s.

## 2026-12-12: the generated script

User: the generated script is a program that changes the line when events happen at the chip, and it must be, because
the goals and constraints can be anything; its generation may be pre-baked for the common sets. The app had no such
object: a run returned panels, and the reactions (a break held at the line, a run held at the line, when to re-plan)
were the engine's fixed code. Stages: (1) every run returns a `ruleline.Script` (`ScriptOfPlan`) — **done
2026-12-12**; (2) the script executed in shadow and held to the engine's breaks — **done 2026-12-12** as a test, not a runtime
shadow: `ScriptShadowTest` runs the scripts through `Simulation` (`ScriptShadow`) along device paths, reruns answered
by the generator, against `BreakMachine` on the same path (synthetic, random, a release-DB copy's night); it found four
faults of stage 1's scripts (a push leaving a trail, no take-back of an earlier script's plan, no 20s held through a
lock, no rerun at 3↔2), fixed in `ScriptOfPlan` with a new trigger `ChipBefore`. A runtime shadow would only repeat
it at the cost of the hot path; stage 3 replaces the engine's reactions instead;
(3) the switch: the script's actions
go through the reducer's funnel and the engine's reactions leave the runtime path (`BreakMachine` stays as the
pre-baked generator); (4) the script persisted locally, resumed after a restart; (5) shown; (6) a non-default rule set
generated by `RulesGenerator`.

## 2026-12-12 (later): the rules read "exhausting the eyes", not the devices

The user rewrote the default rules: one element, "exhausting the eyes", everywhere but in the nights, the hour before them
and the breaks, replaces "no screen" and the four elements of the devices. A device locked or unlocked is only shown.
What acts on the schedule is a "user action", a point. "I'm away" is replaced by a button that only places such a point
("ping this time"). Review of the stage-2 scripts the same day: mode 3 meant both "inside a 20s break at a screen" and
"I'm away", so a script held the poses in the second too (the app does not); reruns at every mode change were answered
from the break machine's own state, so `ScriptShadowTest` proved less than it said; its first instruction takes back
breaks the user placed; an instruction starting behind the chip is refused whole (`checkScriptEdit`, N1), not trimmed.
All four go with the rewrite below rather than being patched on modes that disappear.

Plan, replacing stages (3)–(6) above:

- **A. Rules and judge.** `DefaultRulesOracle` and its fuzz rewritten from the new file. The rule engine lets an element of
  the startup state give way to one the script places (tried: today a break then has no position it can be chosen at).
- **B. Input.** Each platform reports user actions by events, never by a poll; a point is kept only where "exhausting the
  eyes" is absent (elsewhere it changes nothing), so it stays small and syncs by rows. "Ping this time" replaces "I'm
  away" (button, chord, Search entries, stored spans, the account flag and the server's mode 3): not before C, or an
  unlocked device left alone would have no way to say so.
- **C. Breaks.** `BreakMachine` reads the new rules: modes 1/2/3, locks and their hold go; an action in a break makes it
  start again right of the chip.
- **D. Periods.** "no screen", "not on a computer"… become "exhausting the eyes" (persisted kinds healed on load, tested
  with an older payload) or a device's own period, shown only. Tasks' resilience to "no screen" becomes needing it or not.
- **E. Cues.** The server's end-of-break push is decided without mode 3 (Supabase budget: `server-quota.md`).
- **F. Script.** `ScriptOfPlan` and the shadow rebuilt on user actions: judged by the oracle and not only against the
  machine, tasks included, published late, late instructions trimmed to the chip, the user's breaks and removals kept.
- **G. Switch.** The script runs the line through the reducer; it catches up after a late sync or an edit of the past; a
  schedule obviously wrong still calls the instantaneous scheduler when the script asks for nothing.
- **H. The script persisted, shown, and editable by the user** (*"changed only when the generator finds a new one or the
  user edits it"*); then any rule set through `RulesGenerator`.

Settled (user, 2026-12-12): an action is a point and nothing more. Between two actions the line is in the break, so a
stretch worked through past a due break stays a break on the line, without "exhausting the eyes".

Settled (user, 2026-12-12): `"sleep" can't be removed` by a generated script (`kept: "sleep"`, `TimedRules.kept`; a user
edit still moves or removes a night). Since 2026-12-23 the user's words are *"the placement of "sleep" has a higher
priority than the constraints"*: the same for a script, and what a rule asks for in a night yields. The startup state is no rule any more: it is at the end of
`scheduler_requirements.md`.

**Stage A, the judge: done (2026-12-12).** `jvmTest/.../spec/EyesRulesOracle.kt`, beside `DefaultRulesOracle`, which still
judges the app until C. 10,000 random pasts (actions, rests, edits refusing a break) each have a line it accepts. Found on
the way: a 5min or 15min break falling due inside a 20s break rolls back to its start, taking away the "exhausting the
eyes" that 20s break needed. No line satisfies both rules unless each is read without what is there only through it,
*"directly or through other rules"*: then both start together. `BreakMachine` (C) must do the same. (Since 2026-12-22 a
20s break no longer needs "exhausting the eyes"; the two still start together.)
It does not judge the goals. **Left of A:** the rule engine letting an element of the startup state give way
(`Timed.kt`, `freeFromSet`); needed for customized rule sets (H), not for the default rules' own path. The fuzz of the app's
own drawing moves to this judge with C, since the app draws the former rules until then.

**Stage C, the rules: done (2026-12-12), not wired.** `domain/EyeBreaks.kt` replaces `BreakMachine`'s 1,069 lines with one
function without mode nor carried state: the breaks ahead of the chip from the breaks lived, the actions in a rest, the
rests and the user's refusals. `EyeBreaksTest`: 10,000 days lived through it, the user acting in the breaks, judged by
`EyesRulesOracle`. An action cuts the breaks it falls in (`EyeBreaks.cut`) and is kept only there. **Left of C, in one
change with B:** `stepScreenBreaks`, `replayScreenBreaks`, `breakMachineAt` and their readers on `EyeBreaks`; the record
keeps the breaks lived and the actions, the next break's start being the one thing armed; `t_p` modes and the pose held
at the line go; the fill puts no task needing the eyes under a break.

**Stages B, C and E: done (2026-12-12).** `stepScreenBreaks`, `actScreenBreaks`, `replayScreenBreaks` and `breakMachineAt` run
on `EyeBreaks`; `BreakMachine.State` keeps the breaks lived and the actions and arms the next start alone. The modes, the
held poses, the retraction at a screen, the branch of runs held for it and the plan laid at a flip are gone, with their
tests. Windows reports the time of the last input and Android the use of the phone (usage access, the user's choice over an
accessibility service). Every judge of the drawn calendar is on `EyesRulesOracle`. Left, each needed before saying that
`docs/scheduler/` is satisfied:

- **User actions: synced since 2026-12-22** (`screen-breaks.md` § *User actions*), the stretch the Android app was closed for
  included.
- **Where no device was unlocked is a rest since 2026-12-22** (the user's sentence of 2026-12-19; `FrozenScreenBreaks.away`).
  An "inactivity" period no longer is; a "no screen" one the user draws is (`PeriodKinds.coversNoScreen`; stage D renames it).
- **The probability finder** (`scheduler_requirements.md`: it finds *"probability rules in the mode transitions pattern"*)
  served the run asked after a mode change. No default rule reads a mode now, so nothing uses it; a user's mode rule could.
- **`ruleline/` still knows the former breaks** (`ScreenBreaks`, the script language's break lines); the shadow test that
  compared them is gone. The script's answer to an action is a rerun, not yet an instruction of its own: stage F (done
  2026-12-22, below).

## 2026-12-22: the script in force

User: *"Make sure the docs I wrote are satisfied. What is the form of the generated script in the actual code?"*

**What was found.** The script had the right form — a list of `if <trigger>, then <actions>.` — and nothing ran on it.
`ScriptOfPlan` built one lazily after each run; a probe and tests read it, the app never did. What the line did next was the
engine's: when to run the generator again was four loops of its own, each with its own reason; there was no script at the
absolute start; a restart lost it; an action in a break left the plan as it was until the break ended. So *"the generated
script is changed only when the generator finds a new one or the user edits it"* and *"the current generated script will
trigger less frequently a new rules generator run"* spoke of an object the app did not have.

**Decision.** `SchedulerState.script` is the generated script in force. It is written in the same reduction as the plan it
places, saved with it, and is the only thing that asks for a run. The state holds it without holding anything twice: the
instructions true at the chip when it is published were executed there and then, so what they place is the plan's own
panels ahead of the chip; the script keeps the instructions that WAIT. Written out, both halves are one `ruleline.Script`.

- Rejected: the script's whole text in the state, the panels being read off it. Two copies of a plan of thousands of runs,
  to be kept equal by every writer of the panels, and a parse on the way to the calendar.
- Rejected: `Simulation` running the line. It is exact (rationals) and general; a 48-hour plan takes it seconds, where the
  instantaneous scheduler has 0.2 s. It stays the judge: `GeneratedScriptTest` executes the published script and finds the
  plan, `ScriptShadowTest` executes scripts along paths of the devices and the user's actions and finds the breaks taken.
- A script asks for its next run at `1 h / q` on (at most 12 h, at most half of what is placed). Before, a refill came one
  hour before the end whatever `q` was, and an account with nothing to place ran the generator for ever.
- An action in a break makes the instantaneous scheduler repair the whole plan at once (`RepairSchedule`), then once a
  minute at most while the user goes on.

Where the plan of 2026-12-12 stands: **F done** (user actions, the tasks, "1h before bed", the user's own elements kept);
**G done for the runs** (the script asks, the engine obeys) — what a break does at an action is still `BreakMachine`'s, which
the script states and `ScriptShadowTest` holds to it; **H done**: persisted, shown and edited by the user (next section).

## 2026-12-23: the user reads and edits the script, and a far calendar window is the script's

*"The generated script is changed only when the generator finds a new one or the user edits it."* The user had no place to
see it, and nothing would have read an edit. "Generated script" is now a control of the left-side menu, an app setting and an
action of the calendar: a field saying the script in force, and doing what the user makes of it.

**The words are the requirements', with the user's names and clock** (`ScriptInWords`; `docs/user-rules.md` § *The generated
script*). The formal text (`ScriptOfPlan.textOf`) counts seconds from a midnight and names tasks by id: a judge reads it, no
one edits it.

**An edit is what differs between the text shown and the text applied, done on the script in force by then** (`ScriptEdit`):
a run publishes every fifth of a second, so the text read a minute ago is never the script in force.

- Rejected: the edited text becomes the script. It would put back every placement as it was read, over what the line has
  lived and what a run has placed since, and its seconds would move every block of a plan kept in milliseconds.
- Refused whole, with the line and why, where the rules leave nothing of it (`docs/general/window_row.md` § *User edit
  errors*): never half done, never kept silently as something else. A break, "sleep" and "1h before bed" are refused
  too: the rules place them, and the script would only be corrected at once.
- What the user empties stays empty until the scheduler plans again. The instantaneous scheduler fills a hole within
  seconds otherwise (*"obviously wrong"*), and taking a task off would have done nothing.
- What the user writes for later (an instant, an action in a break, a mode change) is carried by the scripts that follow
  until it is done: dropped at the next publication, it would have lasted a fifth of a second.
- No History Unit: undone an hour later, it would put back a plan the line has gone through. This device's alone, as the
  script is.

**What a calendar window shows past the plan** was made by the calendar for itself, and stood in no script, where the
requirements have the instantaneous scheduler publish one for *"each open calendar window"*. `GeneratedScript.windows` holds
it, the calendar draws what it finds there, and both texts of the script say it. It is not saved (made again in under 0.1 s,
and it changes with every scroll) nor the user's to edit: the big scheduler lays that stretch as it comes to it.

## What the edits and the rules became, 2026-12-25

Names above that the code no longer has belong to the steps they describe. What stands:

- **The order of the edits is their dates** (`editDate`, `TimelineLevels`): the newest wins, an older one shows again when what covered it goes.
  A repeating block is ONE block on its level, its occurrences derived and cut by what is newer, never stored in pieces.
- **Two devices' edits are one reduction** (`sync/EditsOfTwoDevices.kt`): merged by date, then read through the rules. Devices write in turn
  (`supabase/migrations/20261224000000_account_write_turn.sql`), so the second to push is the one that merges.
- **A record under a block stays whole and is hidden** (`WorkUnderBlocks`), so that removing the block gives it back.
- **The formal document's three break rules are applied in turn**, one position after the other, as the user's procedure is: read all at once,
  one past in 2,000 differed.
- **A break and a user's rule**: the breaks are placed on the line as the rules make it without them. Asking a cancelled break what it would
  have asked was tried and dropped: the answer then depended on the order the breaks were tried in, and plans had holes.
