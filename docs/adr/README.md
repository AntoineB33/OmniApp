# Architecture Decision Records

`CLAUDE.md` (global rules) and `docs/invariants/` (per subsystem) state the active invariants — what you must not break. These records say **why**, what was tried
first, and which post-mortems produced each rule. Read the relevant one before changing a subsystem; the
"rejected" and "post-mortem" sections exist because those mistakes were made and are tempting to remake.

`CHANGELOG.md` (repo root) carries the dated log of what changed when, including the Supabase and SQLite
migration history.

| # | Record | Covers |
| --- | --- | --- |
| [0001](0001-scheduler-model.md) | The scheduler model | the walk it was (§1–§9), why not a solver (§10), the score-based scheduler that replaced the walk (§11: the score, its search, progressive stages), and reaching the best score when it is reachable (§12: wall-time search, seeds, the desktop MIP measured, the best score wins between devices), the plan per mode class (§13), and time left to nobody as a decision the score prices (§14) |
| [0002](0002-calendar-layers-and-grey.md) | The calendar's two layers, and what GREY means | OS lock history as the layer source, assumed-unlocked default, derived grey bands, a panel's jump to its task |
| [0003](0003-screen-breaks.md) | Screen breaks: the three dynamic restrictive periods | a kind per break (since 2026-09-29), the three recurrence bars, rest stretches, the derived anchors, the look-away's mode, the `t_p` modes |
| [0004](0004-relative-priority.md) | Relative priority (PRD §5) | the model, percentage-scaling solve, pin semantics, the task-relations list, categories and the rules that hold a share |
| [0005](0005-sync-and-merge.md) | Snapshot sync and the three-way merge | auto push/pull, catch-up on resubscribe, merge rules, lost-ack repair |
| [0006](0006-pause-cue-delivery.md) | Pause-cue delivery | presence `t_a`/`t_b`, e1 vs e2, the overdue gate, `device_break` |
| [0007](0007-accounts-and-persistence.md) | Accounts, persistence, authoritative vs. derived | guest accounts, per-account partitions, the reconstructibility rule, sleep carving |
| [0008](0008-task-trees-and-timeline.md) | Task trees and the timeline blend | live alternatives, keyframes, the quantized re-plan exception |
| [0009](0009-display-hot-path-and-horizon.md) | Display hot path, horizon, rolling calendar | O(screen) rule, horizon clamping, the rolling grid and its layout trap |
| [0010](0010-alarms.md) | Alarms and timers (PRD §18) | phone arming vs. desktop sweep, the synthesized tone, a timer as an alarm at an absolute instant |
| [0011](0011-global-keyboard-shortcuts.md) | System-wide keyboard shortcuts | the swallow rule, hook vs. `RegisterHotKey`, the shortcuts window |
| [0012](0012-clipboard-format.md) | The clipboard text is readable | what a copy carries, the prose format, the resilience attribute, paste strictness, the deep-copy depth window |
| [0013](0013-task-colours.md) | Task colours: the leaves own the circle | maximal spread for the childless tasks, depth-first order, a parent in its own arc, ties settled toward the previous answer |
| [0014](0014-window-frame.md) | One window frame, and nothing that vanishes on a click | the end of the two sorts, the head's five buttons, fill/maximize algebra, the three resizable edges, the reduce bar, focus-based keyboard ownership |
| [0015](0015-one-device-plans.md) | One device plans, and the others take its rules | the election on a re-plan, the ranking, adopting a peer's runs, the deadline, why not a server probe or CPU load |
| [0016](0016-sync-by-rows-and-the-server-quota.md) | Sync by rows, history as diffs, and the server-quota test | the 2026-09-14 outage, rows per entity, tombstone life, per-device undo, what the quota test measures |
| [0017](0017-rule-structure-break-machine-and-cursor.md) | Rule structure: the break machine and the rule cursor | the requirements' "no global lookups", the screen breaks as a forward state machine (replacing the recurrence-bar walk), the compiled task rules and their forward cursor, the strict wake journey |
| [0018](0018-the-line-is-the-reduction-of-its-edits.md) | The line is the reduction of its edits | line_manager's reverse logic ported, folding by timeline position at now − 30 days, the date-ordered merge, a moved block on top, refused cross-device undo, the five phases; the generated script in force (2026-12-22), read and edited by the user (2026-12-23) |

## Related docs

- `docs/SCRIPTS.md` — the `scripts/` entry points, state dirs, deploy gotchas.
- `docs/PAUSE_CUE_DELIVERY.md` — the live runbook for the cue path (Firebase/APNs setup, on-device test steps).
- `docs/MANUAL_TESTING.md` — manual test procedures.
- `docs/PRD_TaskScheduler.md` — the product spec the section numbers (§5, §8, §9, §15, §17, §18) refer to.
- `ARCHITECTURE.md` — module layout and §8 the sync architecture.

## Writing a new record

Add a numbered file, link it from the table above, and put the one-line invariant in the matching `docs/invariants/` file — or in `CLAUDE.md` if it can bite anywhere. Keep the
invariant and the record in sync: if an invariant says "never X", the record says why X was tried and what broke.
