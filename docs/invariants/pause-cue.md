# Pause cue

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `AGENTS.md`.

---

## Pause cue

→ ADR 0006. Runbook: `docs/PAUSE_CUE_DELIVERY.md`. **The live path still needs on-device confirmation.**

- Presence is a `t_a` `publish_presence` RPC while signed in **and unlocked**; the row is
  `{account, device, server-stamped time}` and **nothing else**. `t_a` is server-owned and returned by the RPC.
- **Nothing that changes with the schedule rides the presence tick.**
- **Two Edge Functions, both must be deployed.** `pause-cue` (e1) handles the clean lock and **decides**,
  anchoring at `now()`. `pause-cue-cron` (e2) handles the dirty kill; the cron already decided, so e2 only
  claims/computes/pushes, anchoring at `t2 = max(beat_at) + t_a/2`. Do not re-anchor the cron path to
  detection time.
- Both share `_shared/push.ts` and `build_pause_cue()`, so only the anchor may differ.
- **Only an OVERDUE break fires a cue** — judged against the account's own newest `beat_at`, never the cron's
  `now()`. Between the two dues the **longest overdue** governs.
- **Idleness is judged account-wide** (`max(beat_at)`), never per row.
- `device_break` is **account-keyed, holds only the two due instants, and is written only on change**
  (retried with backoff). The break LENGTH is the server's (`break_config.length_ms`), written
  by a client only for an account with eye-break goals of its own, on change (`publishBreakLength`); back at the default goals it writes null.
- **`break_due_ms` is the pose's next DUE** (`nextScreenBreakStartMillis`) — a fixed instant the recurrence
  bars derive, so it moves only when the rules or the environment do and can still be written event-driven. It
  is the same reading the local cue keys on, so the server and the client key on one instant; it moves with
  a "user action" that cuts a break too, and may come at every keystroke: while the line is in a break that one reads "already due" and the
  other keeps the value sent (`SchedulerEngine.updatePresence`, `UserActionInTheEngineTest`), so it is no write per action (`server-quota.md`).
- **The two dues say what a lock now has to last** (`SchedulerEngine.restedAway`, 2026-12-25): the server tells the pause is over once
  the account has been away for the length of the longest one due. A break goes on behind a lock for its own length, so each is
  sent as itself (the user's text of 2026-12-26; from 12-25 to then the default modes sent either as the 15min one); with a mode in
  which nothing rests, neither. Sent again when a mode is switched, by the one change write.
- A device belongs to exactly **one** account — every per-device table needs a server-side eviction trigger
  **paired with** a client re-assertion when the row is written event-driven.
- The Sleep/Work toggle writes `account_state` immediately, which suppresses the cue.
- **No mode 3** (migration `20261212000000_no_away_mode.sql`, 2026-12-12): "I'm away" is gone, so the account has no away
  flag, `tick_pause_cues` has two passes, and an updated client calls neither `sync_device_away` nor
  `publish_break_rules`. Both stay on the server for the apps not updated yet.

### Traffic budget

Steady state is the `t_a` RPC while unlocked — a DB write, not an Edge invocation, and nothing while locked.
Everything else is event-driven REST (reconcile, `account_state`, push-token registration, the
`publish_next_break` change write, the screen-off call, the logout check). **Never add a timer-driven
request.**

Free-plan metering is **egress** + Edge invocations, not request count — request count is the wrong axis to
optimize.

---

