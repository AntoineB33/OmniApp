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

## A total of time over a stretch (a constraint)

    - at least 15h of "A" on [2026-12-09 14:00, 2026-12-12 18:00]
    - at least 1h30min of "Gym" or "Run" on [2026-12-10 00:00, 2026-12-17 00:00]

*Between the two instants (a day and a time, `YYYY-MM-DD HH:MM`, on the device's clock), the elements together are on
the line for at least that long.* The spec's `E for ≥ d` is one continuous run; nothing in its syntax sums a stretch,
nor names an absolute instant (C23: where 0 is is not defined), so both are said here.

- **Written by a form**, so a new user never types it: a task's actions › How long it takes › **At least this much
  time between two dates**, and a category's own actions, same name. Several tasks or categories added together make
  one total over all of them. The totals already naming them are listed there, each with its ✕.
- **Refused** (R71) when it does not read, ends before it starts, or asks for more than the stretch holds.
- **What counts**: the line as it is — what was lived behind the now-line chip, and the user's own blocks ahead. The
  plan's runs are not counted: a pass reading the last pass's plan cannot take back what it laid.
- **What it lays** (`TimeTotals.blocksFor`): what is missing, as pre-placed blocks of the generated script (laid again
  at every plan, never stored — the other rules' outputs are the same), spread over the free time ahead in proportion
  to it, in pieces of at least 30 min, each a task of the set in turn. Free: no block of the user's, no refusal of the
  set, and a period there leaves a task of the set a resilience above 0. Where less is free than missing, all of it is
  laid: the plan does what it can. The screen breaks do not close a stretch (every run has them): a block is laid across
  them and lengthened by the time they take. Nor does "inactivity", which is only where the last pass left nobody.
- Read by the planner's fill (the big scheduler and the instant one's plan): the break machine places no task.
- **A total over a task** counts and lays the task and every task under it: only a leaf is ever on the line.
- **Drawn as the plan's own runs**: the fill counts the blocks the rules require as pre-placed and emits a panel for
  each (`fillScheduleUninstrumented`'s `generated`). Before 2026-12-09 it counted them and drew none, so a formal rule
  placing a task (`"gym" → "Work" on [l, l + 1h]`) was planned around but never shown.

## Not read yet

- `goals:` and `given: N, goals` in the user's rules: the goals are the default ones.
