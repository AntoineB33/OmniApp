The aim of this app is to do anything and know anything very rapidly, easily and intuitively.
docs\general\, docs\scheduler\ (except default_scheduler_rules.md and the part of scheduler_requirements.md to formalize default_scheduler_rules_english_draft.md) and the first paragraph of AGENTS.md is written by me. The rest is written by AI agents, so be careful not to blindly trust them.
What is written by me:
- don't change anything there unless specifically told.
- They must be guaranteed to be fully satisfied, or as much as possible for subjective rules.
For docs\scheduler\consequences.md, make sure it only states what is already implied by the other docs I wrote, while never giving any other information. When it doesn't, tell me.
---
---

Kotlin Multiplatform (KMP) project targeting Windows Desktop first.

Everything below is agent-written and kept short on purpose: what protects the user, how to check a change, and where
each rule lives. The rules themselves are in `docs/invariants/` (indexed below), their reasons in `docs/adr/` (start at
`docs/adr/README.md`), the dated log, every Supabase and SQLite migration included, in `CHANGELOG.md`. Where any of them
disagrees with the user's documents above, the user's documents win.

## Agent safety

- **The live release app.** The deployed Windows app is the user's live runtime, on `%USERPROFILE%\.omniapp-release`.
  Never run a dev/test build against that state dir: it can overwrite the live DB. Agent builds use
  `-Pomniapp.stateDir=...` with a throwaway dir (`%USERPROFILE%\.omniapp-dev`, `.omniapp-guest`) or an account script.
  Do not kill `org.example.project.exe` or rerun `scripts\account3-deploy-windows.bat` unless the user asks.
- **Git** (user rule 2026-11-04): commit and push as you see fit, **on the `1.6.0` branch only**. Never commit to or
  push any other branch (`main` included), and never open a pull request unless asked.
- **The screen** (besides the global rules; a voice tells the user to come back when a screen-taking command ends):
  do every compile, test and edit first, then take the screen once. Launch the app in the foreground:
  `perf-profile.bat`, `account1-empty-and-open.bat` and `account2-open*.bat` return at once (background launches), so
  their "come back" is only said at the end of the turn.

## Checking a change

- `./gradlew :shared:jvmTest --tests "..."` — the tests a change affects, while working.
- `./gradlew checkChange` — the one gate (README § *Test your change*): `:shared:jvmTest`, every target this machine can
  build, and `startupCheck` + `specCheck` where a release DB exists. Run it after a change to shared code; do not
  assume `expect`/`actual` works until it passes. A new check belongs in it. `:shared:check` is not a gate (red on the
  machine-level sqlite migration verify), so a `.sqm` needs its own migration `jvmTest`.
- `./gradlew :shared:startupCheck` — headless start-up on a copy of the release DB. Run it before reporting a client
  change done: a green `jvmTest` once shipped a release that drew no window for 90 s.
- `./gradlew :shared:specCheck` — the calendar a copy of the release DB draws, judged against
  `docs/scheduler/default_scheduler_rules.md`. A change to what the calendar draws is not done while it is red; never
  weaken a check to make it pass.
- `./gradlew :shared:longTest` — the long scheduler simulations (`-PlongScale=0.25` to shrink them). Not in
  `checkChange`: run it before reporting done a change to what the scheduler answers, and read what it prints.
- `tryDesktop` / `tryAndroid` / `tryWeb` — try a change away from the release state; `:desktopApp:run` for UI.
- Diagnose calendar anomalies with `scripts\collect-diagnostics.bat`, slowness by measuring it (`docs/PERFORMANCE.md`),
  never by asking the user to describe it or by reading for it.

## Say what must be redeployed

When reporting a change done, name what must be redeployed, or say "no deploy needed". **Supabase**
(`supabase/migrations/`, Edge Functions, `pause-cue-setup.sql`) → `scripts\deploy-supabase.bat`; **the client apps**
(any Kotlin) → an app rebuild via `scripts\account{1,2,3}-*deploy*.bat`. A green gate does not make a change live.
Scripts and their gotchas: `docs/SCRIPTS.md`.

## Rules that fire anywhere

Each has its whole statement and reasons in the file named.

- The user's rules recorded here until they move into the user's documents:
  - **A Search window lists only what its configuration says** (user 2026-11-21, 2026-12-09): rows a caller gives go
    through a filter of its configuration, listed in its ▾ and turned off there — never drawn beside it under a label.
    `task-tree.md` § *A window's rows are its configuration's answer*, `RowSourcesAreFiltersTest`.
  - **No text of the app is cut by "…"** (user 2026-11-04): too long a text wraps; the tree's title clipped with its
    red ▸ is the one accepted cut (user 2026-11-22). `NoTextCutByAnEllipsisTest`.
- **Persisted-DB compatibility** (the whole rule is in `persistence.md`). A change to `SchedulerState`, `SchedulerStateCodec`, the `Persisted*` types, the
  reducer logic that writes state or the SQLite schema comes with a test loading the *previous* shape; a new field gets
  a default; `decode` heals what older builds wrote. `persistence.md`.
- **Persist and sync only what cannot be recomputed.** `persistence.md` § *State: authoritative, derived, local-only*.
- **The server budget** (a tenth of every Supabase free-tier quota, `ServerQuotaTest`). `server-quota.md`.
- **No timer-driven request, poll or heartbeat; the runtime never scans the timeline; time passing never re-plans.**
  `pause-cue.md`, `display-hot-path.md`, `scheduler.md`.
- **The score decides, not sameness across devices.** `scheduler.md` § *The best score*.
- **Per-tick work is bounded by the visible window; `dispatch` publishes by compare-and-set.** `display-hot-path.md`.
- **Platform differences per input event or injected seam, never per build.** `docs/PLATFORMS.md`.
- **One rule, one funnel**: before adding a path that answers a question the app already answers, route through the
  existing one. **Prefer the model that already exists** over a mechanism beside it. **Test against a large, realistic
  DB**, never an emptied one.

## Subsystem invariants — read before editing

Each file is long: read the parts covering your change. Source directories carry a `CLAUDE.md` pointing at them.

| `docs/invariants/` | Before touching |
| --- | --- |
| `scheduler.md` | the plan, the score and its search, resilience, restrictive periods, when the plan is recomputed, the runtime's forward cursor |
| `screen-breaks.md` | the three dynamic periods (the break machine), the `t_p` mode, the now-line sweep, every notification / voice cue |
| `calendar.md` | the grid, layers, grey periods, hover bubbles, the now-line, panel menus, what may be banked as a record |
| `display-hot-path.md` | anything on a per-tick or per-frame path (`App.kt` included), the resample delay, the schedule horizon |
| `popups.md` | any pop-up window |
| `priorities.md` | relative priority, the weight table, the task-relations list, categories and category rules |
| `task-tree.md` | the tree and its drawings, sub-lists, the clipboard, find & replace, task colours, the Search window, task weights and minimums |
| `sync-and-accounts.md` | accounts, partitions, the reconcile, sync by rows, the three-way merge |
| `server-quota.md` | anything that sends, stores or publishes on Supabase |
| `pause-cue.md` | presence, the Edge Functions, the cron, the traffic budget |
| `persistence.md` | what is persisted and synced, history units, the store, the SQLite driver |
| `alarms-and-timers.md` | alarms, timers, the arming loop and the ring sweep |
| `shortcuts.md` | the five system-wide chords, rebinding, the hover hints |
| `line.md` | the line engine ported from `line_manager`, its golden file |

The Claude Code logs page keeps its invariants in `claudelogs/CLAUDE.md`.
