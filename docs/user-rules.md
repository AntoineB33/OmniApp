# The user's rules: what the app reads beyond `docs/scheduler/`

User 2026-12-09: *"The user can customize as much as they want the optimization goals and the constraints of the
scheduler (both schedulers)."* The user's rules (the **Rules** app setting, the Calendar's **Rules** action, the
`MenuControl.UserRules` field) are written in the syntax of `docs/scheduler/scheduler_requirements.md` and run on the
formal engine (`ruleline/Timed.kt`, `domain/UserRules.kt`). This file lists what the app reads there that the spec's
syntax does not say. It is the app's interpretation, not the spec: `docs/scheduler/` belongs to the user.

## Elements

- A task's title: every task of that title.
- A kind of restrictive period, by the spec's name (`"20s break"`, `"no screen"`…).
- **A category of tasks** (2026-12-09): its name is the "or" of the tasks carrying it, as `given: N, element types`
  says of a set. Where a rule places it, a task of it is laid, the leaves first (only a leaf is laid).

## Percentages (2026-12-22)

- A task's block has a percentage: the one stated for it ("percentage" of a block in its edit window, or the side
  dragged between two blocks sharing the width), 100 % where none is. A rule reads it (`"A" 80% → …`) and places a task
  at one (`→ "B" 20%`). A kind of period is at 100 % or not there: a rule placing one at another percentage is refused.
- `p("A") + p("B") = 1` (or `= 100%`) on a right side is the requirements' `$p_b + p_a = 1$`: A and B are both there,
  at percentages adding up to that. What is already on the line keeps its percentage; the others share what is left.
  The requirements' own example is written `"A" → "A" or "D" and "B" and "A" and p("A") + p("B") = 1`: under an A at
  80 %, the first operand (A at 100 %) cannot be chosen, so D is placed, and B at 20 %.

## A total of time over a stretch (a constraint)

    - at least 15h of "A" on [2026-12-09 14:00, 2026-12-12 18:00]
    - at least 1h30min of "Gym" or "Run" on [2026-12-10 00:00, 2026-12-17 00:00]

*Between the two instants (a day and a time, `YYYY-MM-DD HH:MM`, on the device's clock), the elements together are on
the line for at least that long.* The spec's `E for ≥ d` is one continuous run; nothing in its syntax sums a stretch,
nor names an absolute instant (C23: where 0 is is not defined), so both are said here.

- **Written by a form**, so a new user never types it: a task's actions › How long it takes › **At least this much
  time between two dates**, and a category's own actions, same name. Several tasks or categories added together make
  one total over all of them. The totals already naming them are listed there, each with its ✕.
- **Refused** (R71) when it does not read, ends before it starts, asks for more than the stretch holds, or — added at
  a now-line that leaves it too little — asks for more than what was lived in it and every stretch still ahead where one
  of its tasks may run as the plan sees it: sleep, a period barring them all and another task's pre-placed block taken
  off (`TimeTotals.mostReachable` → `SchedulerDomain.quantityMost`, the fill's own inputs and model with no search;
  two weeks of it built, every instant past that counted). The requirements: *a set of rules that is impossible to
  satisfy is refused*. A total already in the rules that time made impossible is kept: the plan gives it all it can.
- **Past its end** it constrains nothing, and still raises its tasks' target over the stretch it covered, as long as the
  lag replays it (`ScoreModel.raiseBehind`): the time it took is no surplus after it.
- **A constraint of the search** (`TimeTotals.quantitiesOf` → `ScoreModel.quantities`, `docs/scheduler_score.md`
  § *Quantities by a date*), read by both schedulers — the big one's every pass (rollout, exhaustive search, improver,
  the seeds, the platform solver) and the instant one. Its **slack** at an instant is the time still available to its
  tasks before its end minus the time still missing; where it is spent, only its tasks may be chosen, and another
  task's run never spends more than it. So every continuation offered keeps it wherever it can be kept, and nothing is
  laid beside the score.
- **What counts**: everything its tasks have in the stretch — the lived line behind the now-line, the user's blocks,
  and the plan's own runs. So the set gets what it asks, not that plus what its share would have given anyway.
- **Where it goes**: its target is raised to *what is missing over what is available* across the stretch, so the score
  spreads it among everything else it weighs (the percentages, the minimum times, the user's goals) instead of leaving
  it to the end.
- The break machine places no task.
- **A total over a task** counts the task and every task under it: only a leaf is ever on the line.
- **A formal rule's blocks are drawn as the plan's own runs**: the fill counts the blocks the rules require as
  pre-placed and emits a panel for each (`fillScheduleUninstrumented`'s `generated`). Before 2026-12-09 it counted them
  and drew none, so a formal rule placing a task (`"gym" → "Work" on [l, l + 1h]`) was planned around but never shown.

## Goals

User 2026-12-09: *"The user can customize as much as they want the optimization goals"*. One `goals:` line, in the
spec's own syntax (`≫` between tiers, `( , )` within one, `minimize "E"`, `minimize no "E"`), replaces the default
order `(PresenceRatios, MinimumTimes)` (`UserGoals`):

    goals: minimize "Read" ≫ (PresenceRatios, MinimumTimes, minimize no "Gym" or "Swim") ≫ minimize "TV"

- `PresenceRatios` (criterion 1) and `MinimumTimes` (criterion 2) are named once each. `minimize "inactivity"` is the
  plan's own rule (nobody only where no task may run): it may stand alone first, nowhere else.
- `minimize "E"`, E a task's title or a category (and every task under them): each of its tasks' presence is scored
  against a target of 0, with criterion 1's closed form, unit, memory and discount (`ScoreModel.advanceGoal`).
  `minimize no "E"`: its absence, against 1 wherever it may run.
- **`≫` is strict** (the requirements: *G₂ is only a tie-breaker of G₁*): the score is a list of tiers compared in
  order (`Scores`, `ScoreModel.tierCount`), a later tier deciding only between continuations every earlier tier ties.
  `MinimumTimes` in another tier than `PresenceRatios` is criterion 2 in that tier. Within one tier the goals add up as
  the criteria do. With no goals line the score has one tier and is the number it always was.
- Read by both schedulers: the fill's score (the big scheduler, and the instant one's plan). The break machine places
  no task.
- **Written by a form**: an element's **Less of it, or more: a goal of the scheduler** (a task's Priority & inputs, a
  category's What the scheduler does with its tasks): less / more, and before / with / after the percentages. It
  edits the one goals line; its ✕ takes a goal back, and with only the default order left the line goes.

## Not read yet

- `given: N, goals`, and a goal over a stretch (`minimize "Gym" on [22:00, 24:00]`): a goal is over the whole line.
