# Accounts and sync

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `AGENTS.md`.

---

## Accounts

→ ADR 0007.

- **The app always has somewhere for the data to be, and never asks for a sign-in.** Without an account the device is on
  **This device only** (`AccountInfo` null, or a guest: `email == null`), the words the Online window and the Account
  section use, which also say that losing the device loses the data.
- **This device only: nothing of the user's data is sent** (user 2026-12-22: *"Stop uploading"*) until "Create account".
  - **A computer has no server account at all** and makes no request: its data is the unclaimed partition (`''`), which
    `device_account_log` names as an account like another. `SchedulerSyncEngine.ensureAccount` → `enterDeviceOnly`.
  - **A phone has a guest account** (GoTrue anonymous sign-in, no credentials), because the server pushes the "pause finished"
    cue to it (`guestNeedsServer`): presence, breaks, Sleep / Work mode and the push token go, nothing else.
    Requires `enable_anonymous_sign_ins` on the project (a manual/`config push` step — `db push` does not apply auth settings).
  - The engine has two gates and every call goes through one: `syncSession()` (rows, history, activity, Claude logs,
    Realtime: an account with credentials only) and `cueSession()` (the pause cue: also a phone's guest). `reconcile()` stops
    before its first request on a guest. A guest made by an older build keeps its account and stops sending; what it had sent
    stays on the server.
- **"Create account" makes the data here the account's, and sends all of it.** A guest is CLAIMED (`PUT /auth/v1/user`): the
  same user id, never a second account, and the reconcile is asked for explicitly, no account change following. With no
  server account it signs up, and the new account adopts the unclaimed partition and its stretch of `device_account_log`.
- Sign-out and remote force-logout both land on **This device only** (a phone: a fresh guest).
- `DeviceDataTest` holds all of it: no request from a computer, the cue's only from a phone, everything after "Create account".
- **Local data is partitioned per account** (schema v9). **Switching accounts deletes nothing**, and no data
  may smear between partitions. Partitions are never merged, but where the user asks for it (next point).
- **Signing in from a guest account asks** (user 2026-12-22: *"Make sign-in ask."*). A phone's guest is left for good — signing out makes
  another — so where the device holds anything (`DeviceData.summary`), the Account section asks: add it to the account, or leave it
  behind. Added (`DeviceData.into`): the account's own rows and settings stand, the guest's elements come beside them, every
  id the guest minted renamed by a tag of the guest (ids are unique within ONE account only). Only once the account's
  rows are pulled (`SchedulerSyncEngine.reconciledAccount`); until then it waits in `device_data_carry` (23.sqm), so a
  restart or a lost connection loses nothing. Its undo history and windows are not carried. A phone's guest partition is kept; the
  unclaimed partition is emptied once added (`clearUnclaimedAccountData`), as signing out shows it again: left behind, it is there.
  A launcher's credentials ask nothing and add nothing. `DeviceDataTest`.
- The revision baseline / `dirty` / logout baseline are per account too. `saveSyncMeta` refuses to write
  bookkeeping when the save changes the active account.
- Device-level facts (device id, sleep-scan checkpoint, window placement, recorded active sessions, the account log) are
  **not** account-scoped. The window placement is also published to the active account as this device's rows
  (`deviceWindows`, `persistence.md` § *State*, user rule 2026-12-16): the account sees each device's windows; an
  account switched away from keeps them as last published.
- The force-logout check **fails open**, so an unapplied migration never wedges syncing.
- **The desktop driver opens ONE CONNECTION PER THREAD, so the pragmas are load-bearing.** A file-backed
  `JdbcSqliteDriver` uses SQLDelight's `ThreadedConnectionManager` (only an in-memory URL gets a single
  shared connection), and the app writes from the save debounce, the reconcile, the UI thread's `flush()`
  and the engine's own stores — all at once, on different connections. So
  `FileSchedulerStore.connectionProperties()` sets **`journal_mode=WAL`**, **`busy_timeout`** and
  **`synchronous=NORMAL`** on the `Properties` every connection is opened with, and there is no second
  place a connection is made. The defaults are `delete` + a **3 s** timeout that THROWS rather than waits:
  `save()` rewrites the whole Undo/Redo history in one transaction (~72 MB on the release account), which
  outlives 3 s, and the `[SQLITE_BUSY] The database file is locked` that follows escapes an unguarded save
  site and reaches the user as the packaged launcher's fatal `Error` box. **Every jvmTest store is
  `IN_MEMORY`**, so no ordinary test exercises the threaded manager — `DesktopStoreConcurrencyTest` is the
  one that does; keep it.

---

## Sync

→ ADR 0005 (the merge, the triggers), ADR 0016 (rows, not a document). **Automatic in both directions**; the Sync
button is a force-now fallback only — do not reintroduce a button-only model.

- **All sync paths funnel through the one mutex-guarded `SchedulerSyncEngine.reconcile()`.**
- Local→remote: a fingerprint-moving edit enqueues a **500 ms debounced** push. Derived/tick reschedules
  leave the fingerprint unchanged and never enqueue one.
- Remote→local: `RealtimeSnapshotSubscriber` (`postgres_changes` on **`scheduler_head`**) **pokes** `reconcile()`;
  it never applies the event body itself, and **it ignores a head change this device wrote**
  (`RealtimePhoenix.changeWriterDeviceId`).
- **Streaming is not synchronization.** `postgres_changes` has no cursor to resume from, so **every
  (re)subscribe must reconcile** as a catch-up.
- **The same socket carries a second channel: the scheduler peers' private broadcast** (`realtime:scheduler:<userId>`,
  `SchedulerPeerChannel`, `scheduler.md` § *One device plans*). It is not sync: nothing on it is a row, nothing is
  replayed. A refused join (migration 20260916000000 not applied) leaves the head subscription running and every
  device planning for itself — do not treat it as an auth failure.
- **Every launch reconciles once**, and **every account change reconciles once**.
- **A device's activity counts for the account it was associated with then** (`docs/scheduler/scheduler requirements.md`,
  2026-12-19; `DeviceAssociation`): the account it was logged to at that instant (a guest is an account, and so is no account: `''`), the first
  account also covering the time before it. The device logs its accounts (`device_account_log`, written by
  `saveSyncMeta` itself, migration 22.sqm); a reconcile pushes its own rows only where it was associated with the
  account signed in, cut at a switch, and a first pull for an account drops the peers' rows another account left.
  Its rows are its app sessions and the stretches its OS recorded it unlocked (device id `<id>/os`,
  `SchedulerEngine.recordOsUnlocksNow`: at launch, and on a phone at each lock and unlock), so the account's pauses —
  its stretches with no "exhausting the eyes" — are where no associated device was unlocked, app running or not.
- Active-session rows ride **every** reconcile — never a timer or beat — and are not re-sent when this device's
  own rows are those it last pushed.

### Sync by rows

→ ADR 0016, `server-quota.md`. Migration 20260917000000. **Never sync the state as one row again**: a document
rewritten on every edit is what filled the database.

- **`scheduler_entity` holds one row per synced entity** — `EntityRows.split` of the wire payload: every array of
  objects with unique string ids (tasks, cells, lists, panels, alarms, reminders…) gives one row per element, keyed
  `(kind, id)`; every other top-level field is one `field` row. `EntityRows.join` is its exact inverse. **The
  histories are not entities.** A new top-level collection needs nothing: it splits by the same rule.
- **Every write takes the next `revision`** from one sequence (a trigger). A pull asks for `revision > cursor` written
  by another device (`device_id <> me`), in pages of 1000.
- **A reconcile reads everything in one request** (`pull_account`, migration 20261226000000, `RemoteSnapshotClient.pullAccount`,
  2026-12-26): the logout marker, the entity rows, the history units and the other devices' sessions, in one snapshot of the
  server's. It comes first, before anything is pushed, and its values are opened only once the marker is read: a row sealed
  under a key made after the account was emptied must not keep this device signed in. **The rows are pushed last**: their push
  is what calls the other devices (`scheduler_head`), which read everything at once, so what goes after it waits for the next
  call. A project without the function (404)
  is read table by table, asked again at the next start. A build from before reads the tables, which did not change.
- **The devices of an account write one at a time, each only over what it has read** (2026-12-24, `take_write_turn`,
  migration 20261224000000). A push says the last revision the device has read (`X-Seen-Revision`), and the server refuses
  its rows (409, `UnseenRowsException`) where another device's is newer: the device pulls again, merges and pushes again,
  within the same reconcile (`PUSH_TRIES`). Two devices syncing in the same instant (both back online at once) each pulled
  before the other wrote: the account then held some rows of one and some of the other, a merge of neither. The turn also
  makes a revision taken first be seen first: a cursor never passes one still on its way. A server without the migration
  takes the rows all the same, as does any server from a build that sends no header (`RowSyncTest`,
  `two_devices_that_sync_in_the_same_instant_keep_the_edits_of_both`).
- **A deletion is a tombstone** (`deleted = true`, no payload), and **a tombstone lives a week**
  (`purge_scheduler_tombstones`, scheduled daily by `pause-cue-setup.sql`). So **a device that last pulled more than
  six days ago does not trust its cursor** (`FULL_PULL_AFTER_MILLIS`): it reads every live row and takes an entity
  absent from them as gone. Lengthen the retention and the threshold together, never one alone.
- **The server's rows are the base + what was pulled**; the device's own rows are what it holds. A reconcile then
  pushes every row that differs and a tombstone for every row it no longer has — an edit writes the rows it touched
  and nothing else. **A device that has no edits takes the pulled state as is; one with edits merges it** (below).
- **A push records what it is about to write BEFORE the request** (`RowBase.pending`). Its answer may be lost after
  the server applied it; the next reconcile then writes each of those rows again as the device now holds it — or a
  tombstone. Without that, deleting an entity whose creation was never acknowledged sends nothing, and the server
  keeps it forever (`RowSyncTest`).
- **`scheduler_head` is the only published table**: one row per account, bumped by a statement trigger on
  `scheduler_entity` with the writing device. Never add `scheduler_entity` or `history_unit` to the publication.
- **`scheduler_snapshot` is emptied, read-only and unpublished.** An older build's push fails there, harmlessly.
- **History units are rows too** (`history_unit`, `persistence.md` § *One history, per-device undo*): a device
  pushes its own units changed since its last push (a commit, or an undo/redo flipping `undone`), marks `dropped` (and
  empties the delta of) those a new edit deleted for good, and pulls the other devices' units by revision. **Its units go
  before its rows, and the others' are read with theirs, in one snapshot, or after them**: of every row read, the edits it comes from are known. A unit
  deleted for good is told whether or not its undo was (a device can undo and edit again between two pushes): it is noted
  as the local history loses it, in `SyncMeta.rowEditedAt` under `history_unit/<category>/<number>`, until it is told.
  The server keeps the newest 1000 per category (a trigger), like each device. A unit that is the device's view alone
  is never pushed (`Delta.synced`: a Search bar's keystroke, user rule 2026-11-20) — the bar's TEXT still reaches the
  account, in its window's row (`deviceWindows`, user rule 2026-12-16), at the usual edit push.
- **Each device's windows are rows only that device writes** (`deviceWindows`, id `<device tag>/<frame id>`): the merge
  never meets two edits of one, and a pull brings only the other devices' (a device never pulls its own writes).
  Published at the write every placement goes through, so a drag pushes once, at its end, and with the edit push
  (debounced), never on a timer.

### The Claude Code logs ride their own call

The logs the account keeps (`claudelogs/CLAUDE.md`) are not entities and never ride a reconcile: the logs page asks
`SchedulerSyncEngine.syncClaudeLogs` when it reads them (shown, Refresh, the account switched), and a write of Claude
Code's sends what it wrote with no pull (`claudelogs/CLAUDE.md`, user rule 2026-11-01) — push the newest this
device holds that the server does not, then pull the other devices' rows by revision (`claude_log_sync` holds the cursor
per account). Off the reconcile mutex, refused while offline like every request, and a result about another account than
the one now active is dropped.

### Typing saves and pushes, both debounced

Every keystroke is an intent (`UpdateEditText`), and `dispatch` schedules a save for **every** intent that
changes state. Two debounces, and neither is a throttle — a burst of typing collapses into one of each:

1. **400 ms** (`SAVE_DEBOUNCE_MILLIS`) → `store.save(encodeSnapshot(state))`, the local SQLite write.
2. **500 ms** (`AUTO_PUSH_DEBOUNCE_MILLIS`) → `reconcile()`, after the save, and only when the edit moved
   `syncFingerprint` (the reconstructibility rule — a tick-only reschedule pushes nothing).

**The push is REST; the WEBSOCKET is how peers hear about it.** `reconcile()` writes the rows over HTTP, the
trigger bumps `scheduler_head`, and each peer's `RealtimeSnapshotSubscriber` receives that change and pokes its own
reconcile.

**An edit session is local until it ends: no reconcile runs while a cell is in Edit Mode** (2026-11-03,
`TaskSchedulerViewModel.reconcileUnlessEditing`, `TwoDevicesEditTest`). A keystroke DOES change the tree (each one is a
task, `task-tree.md`), so the fingerprint moves and the push is asked for — it is held, as is a pull a peer's push pokes,
and the one reconcile they owe runs when the session ends. Before, the push sent each half-typed task, and a pull ended
the session in the middle of a word: the letter's task stayed in the cell, on both devices, and the next keystrokes were
lost. A pull already on its way when the typing began keeps the local session (`applyRemoteSnapshot`). Do not "fix" this
by syncing the draft: a half-typed title is not an authoritative change, and peers must not see one.

**An id is unique across the account's devices** (2026-11-03, `SchedulerState.mintedNumber`, `TwoDevicesEditTest`). Each
counter is the device's own, so two devices minting at once handed out the same task, cell, list, panel, category or tree
id, and the merge made two things one — or kept one and lost the other. A synced device tags what it mints with its own
id (`task/user/12.k3x9`: four base-36 characters hashed from it, `deviceIdTag`, short because every synced row carries
it; eight hex characters until 2026-11-03); a build without sync keeps the bare number; ids minted before keep their shape.

### The conflict-resolution model

`docs/scheduler/scheduler requirements.md`: *"Delays in syncing between devices can modify data retroactively. In this case, the app
acts like it always got the info, and the project must define a conflict-resolution model."* This is that model (written in one
place 2026-12-30); the next section is how it is carried out.

1. **An account has one line, and it is what the edits of all its devices give**, made one after the other in the order of their dates on
   the server's clock. An edit that comes late takes its place in that order and what follows is read again: the calendar shows what it
   would have shown had the edit been known at its date, behind the now line too.
2. **Edits that say different things all stand.** Of two elements, of two values of one element, of two members of one list.
3. **Of two that contradict each other, the newer one wins**, whichever device syncs first. On the calendar the older one gives way only
   where, and as long as, it contradicts the newer. Two of the same millisecond are settled by what they say, so every device picks the same.
4. **An edit taken back is one never made.** The block it moved is where the last edit still made put it, whichever device made that one.
5. **What happened is added up, never chosen.** The work done, the pauses and the devices' screens are the account's from every device.
   A block put by hand on another device hides the work under it, as on one device. Of two works that cannot be together, each done on a device unaware
   of the other's, the one the account already holds stands (an agent's reading, for the user to overrule).
6. **What is worked out is never merged, it is worked out again** from 1 to 5: the breaks and the sleep behind the line, how blocks stand
   together. Of two plans for the same rules, the one of the better score is every device's.

Known limit: 4 is read from the joined history for the calendar alone. Anywhere else (a title, a setting), Ctrl+Z puts back what its
own device held before the edit, even where another device had changed it meanwhile.

### Conflicts are MERGED

A three-way merge over a recorded common ancestor (`account_sync.base_payload`, the `RowBase`: the rows as the
server holds them after the last reconcile).

- Added on one side ⇒ kept. Deleted on one side and untouched ⇒ deleted. Different fields ⇒ both applied.
  Same field, or delete vs. edit ⇒ **the newer edit wins** (ADR 0018 stage 6, 2026-12-04; `scheduler requirements.md`:
  *"Where edits contradict each other … the newer one wins"*). Each row carries the date its writer made the edit
  (`scheduler_entity.edited_at`, migration 20261204000000): a device dates the rows an authoritative edit changed
  (`SchedulerSyncEngine.markDirty(payload)`, against the rows it last saw — a load or a pull applied is no edit of its
  own, `baselineLocalRows`), keeps the dates of what it has not pushed (`account_sync.row_edited_at`, 21.sqm), and sends
  each beside its row, on the server's clock (`RemoteSnapshotClient.serverClockOffsetMillis`, from the `Date` header of
  the last pull: the 2026-10-22 decision). The same millisecond is settled by the two rows' texts, compared the same way
  on both devices. A write that knows no date (a re-seal, a re-send) keeps the row's (`keep_entity_edited_at`). Where a
  date is unknown — a row an older build wrote — the older rules decide: **remote wins**, and **edit wins** over a
  deletion. `RowSyncTest` (`the_newer_edit_of_a_row_wins_whichever_device_syncs_first`, …).
- `Task.record` is **unioned**; chores/alarms resolve as **whole objects**; id counters take the
  **max**, and a pull never takes them back (`withLocalViewStateFrom`: an id names one thing for ever); ordered lists
  merge membership then follow the remote's order.
- **The calendar is merged as the edits it is made of, not as rows** (2026-12-24, `EditsOfTwoDevices`, ADR 0018). A block
  is ONE element, however each device's edits cut it in pieces: where it stands is the later of the two placings
  (`statedAtMillis`), its percentage the later of the two said (`saidAtMillis`), and a device that only cut it said nothing
  of it. A block one device took back and the other put elsewhere, unaware, stands where it was put; anything else said of
  it meanwhile is said of nothing. An occurrence of a repeating block (or a night) both devices took out of its pattern is one
  block too. How the blocks stand together is read again (`TimelineLevels.settle`, with the user's rules, for at most 5 s:
  past that they stand as without them, until the next edit there). The work each device did is added up, and hidden where the other put a block over it; of two works that cannot be
  together, each done on a device unaware of the other's, the account's stands.
- **Then the joined history decides which edits still stand** (`EditsStillMade.readAgain`, from `MergePeerHistory`). The rows
  a device sends say what it believed: where both took back edits of one block, unaware, neither's rows hold the answer,
  which is where the last edit still made put it. A unit the other device deleted for good is read as one undone. What a row
  says that the history does not hold (too old, not here yet) stays. Both devices read the same edits, so both get the same
  line. Held by `CalendarEditsOnTwoDevicesTest`: random sessions of edits, undos and redos on two devices that meet the
  account one after the other or in the same instant, checked at each meeting against `docs/scheduler/`.
- **The result is repaired, not trusted** (`SnapshotMerge.repair` + `pruneDetachedTree`).
- **A row the server forgot to stay under its limit is not a deletion** (user rule 2026-11-03; `server-quota.md` §
  *Near the limit, the server forgets*; `ForgottenRows`, `ForgottenHistoryTest`): the server deletes it with no tombstone,
  so an incremental pull never hears of it, and writes ONE row of kind `forgotten` saying what it no longer holds. That row
  is never state: a device keeps it apart (`RowBase.forgotten`) and never pushes nor deletes it. On a FULL read (a cursor
  older than six days), a row the device knew on the server, missing and covered by it, is read as still there: kept,
  and not sent back. The server no longer holds the whole account: a device that never held a forgotten row cannot get
  it. Known edge: an old row really deleted elsewhere while this device was away six days stays here.
- **The merge is applied locally AND pushed** — as the rows it changed. An edit made here while it was being computed is not
  lost: the merge is made again with it, never applied over it (`SchedulerSyncEngine.reconcile`).
- **History is not merged, it is shared**: every unit is its device's, and a pulled unit is added beside the local
  ones (`MergePeerHistory`), listed by the instant its device's own clock gave it. Which of two edits of the calendar is the
  newer is said by their dates, on the server's clock.

### The server a device syncs with

User rule 2026-11-04: OmniApp is shared with a few technical people, **each on a free Supabase project of their own**
(`docs/SERVER_SETUP.md`). A device syncs with the project chosen on its Settings page (**Server**: its address and
public key, `server_choice`, 19.sqm, local-only and device-level), else with the one built into the app
(`SupabaseConfig.chosen`, read once when the client is built — `App`, and the phone's `SchedulerHolder`).

- **The one built into the app is the one `scripts/accounts.env` names** (`SUPABASE_URL` + `SUPABASE_ANON_KEY`, the
  two lines the scripts read), generated at build time (`:shared:generateBuiltInServer` → `BuiltInServer`); neither
  set, the OmniApp project (`SupabaseConfig.OMNIAPP_PROJECT`); one set alone fails the build. So the desktop and the
  phone built from one checkout start on its owner's server — its first account is made there, nothing typed
  on either Settings page (user 2026-12-01, `docs/GETTING_STARTED.md`). `BuiltInServerTest`.

- **A choice takes effect at the next start.** An account lives on the server it was made on: choosing another drops
  this one's session (`SchedulerSyncEngine.serverChosen`, the local data stays) and cuts the client off
  (`RemoteSnapshotClient.offline`) — no sync, no guest account, no sign-in, no Refresh reaches the old server until the
  restart, and going online does not reopen it (`ServerChoiceTest`).
- **The app says when its server is behind**: `server_version` (migration 20261104010000, granted to `anon`) returns the
  latest migration the project applied, asked once per connect (a launch online, going back online), never on a timer;
  below `ServerVersion.REQUIRED_SERVER_MIGRATION` — kept the newest migration's by `ServerVersionTest` — or a 404, the
  Settings page says to run `scripts\deploy-supabase.bat`.

### Working offline

A device can be switched to work **completely offline** (the **Work offline** switch of the **Online** window,
`OnlineWindow`, opened from the lateral menu — it replaced the top-right sync chip and its button, 2026-09-24). It is a device-level,
local-only choice (`network_mode`, schema 14 — never synced, never a History Unit, not per account), remembered
across launches; a launch with `omniapp.startOffline` / `OMNIAPP_START_OFFLINE` starts offline whatever was chosen,
without overwriting the choice (`account3-deploy-windows-offline.bat` installs account 3 that way).

- **Nothing leaves the device.** `RemoteSnapshotClient.offline` refuses every request with
  `WorkingOfflineException` before it is sent — that is the hard gate — and the engine does not even ask: no
  reconcile, no guest account, no sign-in, no presence / break rows, no Realtime auth, so no socket.
  **But a press that asks the server a question** (user rule 2026-11-04: *"The refresh button should work even if the
  app is set offline"*): the Settings page's Refresh is sent inside `AskedByUser`, the gate's one way past, with the
  token refresh it may need — once per press, and nothing else with it (`ProjectUsageRefreshTest`). Sync never runs
  inside it.
- **Edits keep being saved and marked `dirty`**; nothing is lost and nothing is queued beside the dirty flag.
- **Going online reconnects exactly as a launch does** (`TaskSchedulerViewModel.connect`): a restored session
  reconciles, which pushes the offline edits merged with what the peers did; no session runs the launch's sign-in
  or, on a phone, creates the guest, which adopts what was made before it (the unclaimed partition).

### End-to-end encryption

User rule 2026-11-21: *"Make sure any data sent to the internet is crypted (even Supabase can read user's data)."* The
user chose the key (the account password) and what stays readable (below). `scheduler/sync/E2ee.kt`, migration
20261121000000, `E2eeTest`, `RawDeflateTest`, `SyncPayloadTest`.

- **The keys are made on the device.** PBKDF2-SHA256(password, `omniapp-e2ee-v1|` + email, 600 000) is the master;
  HKDF of it gives the **login secret** GoTrue is sent IN PLACE OF the password (so the server never receives the
  password) and the **key-encryption key**, which wraps the account's random 32-byte **content key**. The server holds
  only the wrapped key (`account_key`); each device keeps the clear one in `account_sync.e2ee_key` (20.sqm, local-only,
  per account). The derivation is pinned by `E2eeTest` and repeated in `scripts/internal/account_db_admin.py`: change
  one, change both, or every account is locked out of its server copy.
- **One funnel: `RemoteSnapshotClient`.** Every content value it writes is raw-DEFLATEd (`RawDeflate`, common code) then
  AES-256-GCM sealed, `e1:` + base64, bound by its associated data to where it is stored (`E2ee.entityPlace`,
  `historyPlace`, `claudeLogPlace`, `peerPlace`); every one it reads is opened there. **With no key it sends no
  content** (`E2eeException` before the request). Sealed: `scheduler_entity.payload`, `history_unit.delta`, a Claude
  log's `session_title` / `project` / `body`, and every message on the peers' broadcast channel (none is sent without a key).
- **Readable on purpose** (the user's choice: the features the server computes stay): timestamps, device ids, push
  tokens, break due times and windows, the away flag, the rows' kinds and ids, the history rows' category / window /
  flags, and `scheduler_entity.meta` — the bare structure `forget_old_history` walks (`occurrences`, `childListId`,
  `parentListId`, a panel's `end`, the `serverDatabaseLimitBytes` value; `E2ee.entityMeta`). **Never add a title, a note
  or any text to `meta`**, and never make server SQL read a payload: it is a ciphertext (`entity_meta()` reads `meta`,
  or the JSON payload of a row from before encryption).
- **Compression comes before the seal** because a ciphertext does not compress and base64 adds a third: measured on the
  release account's 3 178 rows, sealed alone 1.46× the plaintext (egress over budget in `ServerQuotaTest`), deflated
  then sealed 0.66×.
- **The flows.** A guest makes its key on the device and it never leaves it (no password to wrap it with). "Create
  account" wraps the guest's key with the new password before setting the credentials. A sign-in derives the keys,
  signs in with the login secret, and opens the wrapped key (or makes and stores one when no device has). **An account
  from before encryption** answers the login secret with 400: the device signs in with the password once, stores the
  wrapped key and moves the GoTrue password to the login secret (`adoptPasswordKey`). **A device already signed in when
  it got this build has no password**: a guest makes its key; an account with credentials syncs nothing and says
  `SIGN_IN_FOR_ENCRYPTION` until the user signs in again — or, when its launcher hands the credentials in (the account
  scripts, the release install), signs in again with them at launch (`TaskSchedulerViewModel.connect`,
  `needsPasswordForKey`). **The legacy move raises the force-logout marker before any row is sealed**
  (`RemoteSnapshotClient.markLogout`): a device still on a build without encryption reads a sealed row as missing and
  would push a tombstone for every row; the marker it already obeys signs it out first, pushing nothing. Forgetting the password loses the server copy (the devices
  keep theirs and send it again under a new account).
- **Old rows are written again sealed.** A device that synced before encryption (`RowBase.sealed` false, a cursor) pushes
  every row and every own History Unit once; any device rewrites a row it pulls in clear (`EntityRow.sealed`). A Claude
  log already on the server stays as it was until the server's 300 KB bound evicts it (log rows are insert-only).
- **Every device of an account must run a build with encryption**: an older build cannot read a sealed row.

### A device never pulls its own write back

A pull excludes this device's rows (`device_id <> me`) and every write is an idempotent upsert keyed by the entity
or the unit, so the lost-acknowledgement case the document sync needed `writer_device_id` for cannot pull an old
push over newer edits; `RowBase.pending` covers the rest (above).

---
