# The user's rules: what the app reads beyond `docs/scheduler/`

User 2026-12-09: *"The user can customize as much as they want the optimization goals and the constraints of the
scheduler (both schedulers)."* The user's rules (the **Rules** app setting, the Calendar's **Rules** action, the
`MenuControl.UserRules` field) are written in the syntax of `docs/scheduler/scheduler requirements.md` and run on the
formal engine (`ruleline/Timed.kt`, `domain/UserRules.kt`). This file lists what the app reads there that the spec's
syntax does not say. It is the app's interpretation, not the spec: `docs/scheduler/` belongs to the user.

## Elements

- A task's title: every task of that title.
- A kind of restrictive period, by the spec's name (`"eye rest and moving"`, `"relaxing without screen"`, `"no screen"`, `"sleep"`…). A rule
  written with a name of before 2026-12-27 is read with the one of now: `"5min break"` and `"15min break"`, `"1h before bed"`,
  `"away from screen and moving"`; and so are `"intensive screen tasks"` and `"less intensive screen tasks"`, as elements and in the modes' names.
- **A category of tasks** (2026-12-09): its name is the "or" of the tasks carrying it, as `given: N, element types`
  says of a set. Where a rule places it, a task of it is laid, the leaves first (only a leaf is laid).
- **`"task"`** (2026-12-27) is the category every task has by default: `"gym" → no "task"` keeps them all out. It cannot be taken off a task yet.
- **An element at a single point** (its end is its start) is a reason like any other: it holds at its instant.
- **A task with tasks under it** is where one of them is (`docs/general/DAG.md`: a parent needs one of its
  children, a child one of its parents). A rule reads it there, and what it asks of it is asked of them.
- `"exhausting the eyes"` is where no "no screen" is: `"A" → "exhausting the eyes"` is `"A" → no "no screen"`.
- **`"computer"` and `"phone"` cannot be read** by these rules: which device it is, the app tells no rule of yours. Refused, with
  the reason; `mode 1` and `mode "rest"` say whether one is unlocked at all.
- A name no task, category or kind of period has is refused on a right side; on a left side it is never met.

## Written otherwise than in the spec's syntax

- `[l − 1h, l]`, `[−1h, 0] at l` and `on [l − 1h, l]` are one thing; `where possible` and `where it is possible` too.
- `("A" or "B") on [l, r]` is `"A" on [l, r] or "B" on [l, r]`, and `"exhausting the eyes" on […]` is `no "no screen" on […]`.
- `"B" and ("C" where it is possible)`: said of one operand of an "and", between parentheses. It is not read in an "or".
- `allowed`, `ignoring` and `in turn:` are the engine's own words: a rule saying one is refused.

## Modes (2026-12-27)

    - mode "reading a book" → "Work"
    - mode 1 and mode "inactivity" → no "Work" or "Walk"

- A rule beginning with a mode is about the now-line alone. The modes: the five switches by their names (`"high eye-strain
  when screen on"`, `"reading a book"`, `"light eye-strain when screen on"`, `"light eye-strain"`, `"inactivity"`), `1` — a device of the
  account is unlocked — and `"rest"` — none is.
- Several can be on at once, and each asks what it asks. Where two of them ask what cannot both be, the one switched on last has
  it, rule by rule.
- Its "or": what is already at the now-line and satisfies it stays; otherwise the leftmost that can be there.
- The plan ahead is made as if the modes of now lasted, and again when one changes.

## What the plan does with a rule

- **The rules are read on the plan itself**: a run the scheduler makes is on the line like a block of yours, so a rule about it holds
  for it, and the plan is made again until it does (`docs/invariants/scheduler.md` § *The plan is held to the rules…*).
- **A break is on the line too.** A rule may read one, keep one out or place one. One that empties the time before the very break
  it reads has a plan that holds: that break's own time is then left without a task needing the screen.
- **What a rule demands keeps the breaks and the hour before bed out, as a block of yours does**: with `"gym" → "Read"`, no break is
  in the gym where Read needs the eyes. What it demands because of a run of the plan does not: that run draws back instead:
  what is proposed for the goals is ignored when a break is placed.
- **A break is a pause** in a run, and in what a rule asks after a run of the plan: with `"Read" → "Write" on [r, r + 30min]`, the
  breaks stay inside those 30 minutes. By the letter such a plan is invalid, but Read could then never be planned.
- **What a break itself asks for** (`"5min break" → "Read" on [l − 10min, l]`): where an earlier break, a night, the hour before one
  or the now-line keeps it out, the break begins later; the hour before bed likewise.
- **A task that needs the eyes is never asked for where they rest**: `"eye rest and moving" → "Read"`, `"no screen" → "Read"` are
  refused with the reason. One that needs no screen may be asked for there. `"sleep" → "Read"` is refused whatever the task (*"sleep" → no
  task*); `"relaxing without screen" → "Read"` is not: refusing that hour is a task's own default, which a rule may override.
- **"Where it is possible" comes before the goals** (user 2026-12-27): where it is possible is read without what the plan proposes. A
  plan with something there that cannot be beside what is then placed does not hold, and is made again.
- **An "or" no goal settles** takes what the plan already holds, and else its leftmost operand that can be there.
- **A task whose rule would leave time to nobody** is laid only where that time is nobody's anyway. A night stays: no
  rule takes a piece of it.
- **What was lived stays**: a change of the rules does not rewrite it.
- **An occurrence of a block that repeats only stands**: a rule read at a distance keeps other blocks away from it, and never
  takes a piece of it.
- **A set no line satisfies is refused** when it is written, and so is an edit whose rules the app cannot read in time.
- **A refusal says where it goes wrong** (user 2026-12-27): the line that does not read, the rule naming what the app cannot place,
  the rules that cannot hold together and no other, the one that takes the most time. Some sets that could hold are refused too: the app
  looks for a line that satisfies them from an empty one, over a day.

## Percentages (2026-12-22)

- A task's block has a percentage: the one stated for it ("percentage" of a block in its edit window, or the side
  dragged between two blocks sharing the width), 100 % where none is. A rule reads it (`"A" 80% → …`) and places a task
  at one (`→ "B" 20%`). A kind of period is at 100 % or not there: a rule placing one at another percentage is refused.
- **Algebraic constraints** on a right side: sums of percentages and numbers, each percentage with a factor if any, compared with `=`,
  `≤` or `≥` (`<=`, `>=`). `p("A")` is the requirements' `$p_a$`, and `1` is `100%`: `p("A") + p("B") = 1`, `p("B") ≥ 1/2 p("A")`,
  `20% ≤ p("B") ≤ 50%`. At p, or where it is said: `("B" and p("B") ≤ 50%) on [l, l + 1h]`.
  - What is already on the line keeps its percentage. An element written beside (`"B" and p("B") ≤ 50%`) is there, as close to 100 % as
    they let it be; one that is not may be at 0 %, so absent, and is as close to that as they let it be. Several move by the same amount.
  - Refused, with the reason: `<` and `>` (no percentage is the closest to a bound left out), "no" before one, "where it is possible"
    after one, one no percentages meet, more than 6 elements that depend on each other.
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

## How often a task comes back (2026-12-31)

    - in any 3h, 10min of "Walk"
    - in any 2h from "Work", 2 times 5min of "Walk" or "Stretch"

The form of the *"Eye breaks"* goals of the default constraints, about any task or category: *there must be as few i as possible where
i = [s, s + 3h], s has another task (after `from`: one of those), and i isn't overlapped by a "Walk" stretch of 10 minutes; if they are, the distance
to extend i must be as low as possible.* Several times: that many separate stretches (`WindowGoals`).

- **Written by a form**: a task's actions › How long it takes › **At least this often**, and a category's own actions, same name.
- **Three hours are three hours of the time the scheduler fills**: an hour or more with nothing on the line (a night) is no part of them. A
  stretch goes on over a pause of 15 min at most (an eye break).
- **A constraint of the search**, before the percentages and the user's goals, read by both schedulers (`docs/scheduler_score.md` § *Goals over any
  window*). Where the task may not be, it comes as soon as it may; the lived line says how long it has waited.
- **Refused** when it does not read, names no task nor category, or leaves no time for anything else (4 times 10 min in any 30 min). The eye break has
  its own goals, under its "Optimization goals".
- **Not read**: an "or" between two ways (*one of 10 min or two of 5*), which the eye breaks' goals have; a name in a `goals:` line.
- With tasks that may be at the same time, each lane is planned alone: one of "Walk or Stretch" in each lane keeps it on its own.

## Goals

User 2026-12-09: *"The user can customize as much as they want the optimization goals"*. One `goals:` line, in the
spec's own syntax (`≫` between tiers, `( , )` within one, `minimize "E"`, `minimize no "E"`), replaces the default
order `(PresenceRatios, MinimumTimes)` (`UserGoals`):

    goals: minimize "Read" ≫ (PresenceRatios, MinimumTimes, minimize no "Gym" or "Swim") ≫ minimize "TV"

- `PresenceRatios` (criterion 1) and `MinimumTimes` (criterion 2) are named once each. `minimize periods with no "task"` is the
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

## The generated script (2026-12-23)

The **Generated script** field (a control the left-side menu can hold, an app setting, an action of the Calendar) says the
script in force and takes what the user makes of it (`domain/ScriptInWords.kt`, `domain/ScriptEdit.kt`). Written on a
Tuesday at 08:00, cut:

    // Found by the big scheduler at 08:00. It places up to 2025-12-10 04:00.
    // First it takes off what an earlier script had placed ahead of the chip, never what you added.
    // What is under one "if" is done from top to bottom: a task put where another one is takes its place.

    if the chip is at or after 08:00, then
      put "eye rest and moving" on (09:00, 09:05] U (10:05, 10:10] U …;
      put "5min break" on (09:00, 09:05] U (11:15, 11:20] U …;
      put "1h before bed" on (22:30, 23:30];
      put "Read" on (08:00, 08:20] U (08:20:20, 08:40:20] U (08:40:40, 08:45:40];
      put "Walk" on (08:45:40, 09:00] U (09:05, 09:25] U (09:25:20, 09:36];
      …

    if the chip is at or after 12:00, then run the generator again.
    if the chip is on "user action" and is on "5min break", then from the chip, put "5min break" on (0, 5min]; run the generator again.
    // The mode changes where your devices are locked or unlocked, and where you switch one on or off.
    if 1 mode transition happened, then run the generator again.
    if the user edits what the rules, the constraints or the problems read, then run the generator again.

- **Names and instants.** An element between quotation marks, `//` a comment, as in the rules. A task by its title; where
  several have it, `"Read" #12` as the app writes it. An instant is the device's clock: `14:30`, `14:30:20`, or
  `2026-12-24 14:30` on another day than the one the text was written. After *from the chip*, a duration: `20s`, `1h30min`.
- **When**: `the chip is at or after 14:30` · `the chip is in [14:30, 15:00)` · `the chip is on "user action" and is on
  "5min break"` (or one of the two others) · `1 mode transition happened` · `the user edits what the rules, the constraints
  or the problems read`.
- **What**: `put "Read" on (14:30, 15:00] U (16:00, 16:20]` · `take "Read" off (14:30, 15:00]` · either after `from the
  chip,` · `run the generator again`. Several, separated by `;`, are done from top to bottom; a task put where another is
  takes its place.
- **Only what the user changed is done**, on the script in force by then: at once ahead of the now-line, or when its
  condition is met. A line for later is listed under *"// Yours"* and stays in every script until it is done — at an instant or
  a mode change once, at a user action each time. What is put, taken off or left empty stays until the scheduler plans
  again (a rule changed; a run that only goes further keeps it); to keep a task somewhere for good, add a block on the calendar.
- **Refused, with the line and why**: what cannot be read; a task that is unknown, has tasks under it, or shares its title;
  another percentage than 100; a break, "1h before bed" or "sleep" (the rules and the settings place them); an instant left
  of the now-line, or past where the script places; a task put where no part of it may stand, or taken off where a rule puts it back.
- This device's alone, as the script is, and no unit of the history.

## Not read yet

- `given: N, goals`, and a goal over a stretch (`minimize "Gym" on [22:00, 24:00]`): a goal is over the whole line.
