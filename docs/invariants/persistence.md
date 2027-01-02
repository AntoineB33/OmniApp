# Persistence: history units and the store

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `AGENTS.md`.

---

### Persisted-DB compatibility

Moved here from `AGENTS.md` 2026-12-19 (code comments cite it as `CLAUDE.md` § *Persisted-DB compatibility*).

- Any change to `SchedulerState` / `SchedulerStateCodec` / the `Persisted*` types, or to reducer logic that writes state, **must come with a test** that loads a payload written by the *previous* shape and asserts it still loads correctly or is migrated on load.
- New field on a `Persisted*` type ⇒ give it a default, and extend a decode test with a payload lacking it.
- `decode` must **heal** states an older build wrote that current invariants forbid — not surface them as anomalies.
- Same for the SQLite schema (`Scheduler.sq` + a new `N.sqm`): reproduce the previous on-disk shape in a test and assert the upgrade keeps the data.

### State: authoritative, derived, local-only

**Persist and sync only state that cannot be recomputed from other persisted data.** Before persisting or syncing a field, ask whether it can be re-derived; if so, recompute it. Derived state is stripped from the wire, and an engine tick that *only* re-derives something never marks the state dirty or triggers a sync push. Local-only view state is persisted locally and never synced. (Moved here from `AGENTS.md` 2026-12-19, where code comments cite it as `CLAUDE.md` § *State*.) This is the whole of the classification. A new field of the state is classified here in the change that adds it. → ADR 0007.

| Class | Contents | Rule |
| --- | --- | --- |
| **Authoritative** | task tree (task **resilience** included, a task's **set of tasks** and the tasks with no path it keeps, its **named formula inputs** (`Task.inputValues`), and a task's **last path** once no task tree holds it), the account's **period kinds**, named task trees, the default sub-tree + its switch, user-authored/pinned panels (their **repeat pattern** and its **exceptions**, the **occurrence a block was edited out of**, the **timeline level** each stands on, **when it was placed** and **when its percentage was said** (`statedAtMillis`, `saidAtMillis`: the order the edits stand in), **where the hole rule filled after it left** and **the categories the interval carries** (`TaskPanel.categoryIds`), included), the **hidden timeline levels** (what a placed block covers of another, a repeating block whose first occurrence is covered included, `hiddenPanels`) and the periods the app conducted, chores/reminders, sleep schedule (**the nights whose window or hour before bed was dragged away**, **the length of its "no screen before bed" period** and **the day its goal is reached on** included), the **modes** the user switched on or off, each with its instant (`modeSwitches`, `LineModes`: the last 15 days' and the one before them; a setting, one undo step each), alarms, timers (**whether one is running**, **the current run's length** and **the instant a rung one reached zero** included), chronos (**whether one is running** included), **quotas** (their amount, loop, resilience, particular loops and the other times they are looked at), settings, the system-wide chord bindings, the **task relations** the user kept or struck off, the account's **categories** (their **kind** included) and their **rules**, the task cell categories each **cell** carries, the **pins** of both priority windows, the **goals** (`presenceEvolutions`, **the version the schedulers read while one is incoherent** included: `PresenceEvolution.applied`, user 2026-12-09 — no other data says it), the **default configuration** of a new alarm, timer, reminder and quota (**when a new alarm or reminder is set**, `newAlarmTimes`/`newReminderTimes`, included), Undo/Redo history units, manual record edits, **the links between the task trees' tasks** (`taskLinks`, one row each), **the Claude Code logs the account keeps** (`ClaudeLogKeeper`: their own table both sides, `claude_log_entry`, bounded per device and on the server — not on the entity wire) | persist + sync |
| **Derived** | auto/screen-break/sleep panels, a repeating block's occurrences, task colours, a running timer's remaining time, a quota's target progression, the dynamic periods' placement (the recurrence bars read their anchors out of the timeline), records the advance banks, the rules' repeating part (`scheduleCycle` — in memory only, not even persisted), the request for a run after the user rewrote the records (`recordRewrites` — in memory only), the generated script in force (`script`: what it still waits for, which rules it was found for, how far it was found to reach, what the user wrote in it for later (`users`) and left empty (`leftEmpty`); a pull that changes no rule keeps it, any other drops it but what the user wrote for later; what it places in the calendar windows open past its plan (`windows`) in memory only), the elected device's rules on the peers' broadcast channel (never stored, adopted as derived panels) | persisted locally, **stripped from the wire**, never trigger a push on their own |
| **Authoritative, the account's md elements** | `mdElements` (user rule 2026-11-19): each its text and the keys it is associated with, synced as rows like workplace setups; what a task's `text` held is lifted into them on decode (`MdDomain.liftTaskTexts`) | one row per md element, no migration |
| **Authoritative, the account's workplace setups** | `workplaceSetups`: synced as rows like chronos, each applied only on a device of its OS; `newWorkplaceDefaults`, what a new one starts with, a setting like `newQuotaDefaults` | one row per setup, no migration |
| **Authoritative, the contexts' defaults the user changed** | `contextDefaults` (user rule 2026-11-25, `ContextDomain`): one `ContextDefault` per context whose default the user changed — its configuration encoded whole, a few hundred bytes; none where the code's default holds (`ContextDomain.written` drops a row equal to it), so the rows are bounded by the contexts the code names. A row naming no context is healed away on decode. User 2026-12-01: a row `category:<category id>` is what that category sets in the contexts it is given (`ContextDomain.categorySettingsOf`), one per category — the app's "check box list" put in once at load (`withAppCategories`), its row kept when the user deletes the category so it is not put back, and a row `app-given:<category id>` (its `added`) the contexts the app gave it, so a later build gives only the new ones; what the categories set is laid in when read (`effectiveDefaults`, derived, never written) | one row per changed context, no migration |
| **Authoritative, the links between elements** | `elementLinks`: one `ElementLink` per parent and child, keyed by the two (`ElementTree.linkId`), ordered by `rank`; a key naming what is gone is ignored and kept, so an undo finds its links. A task's sub-list and `categoryIds` stay where they are | one row per link, no migration |
| **Authoritative, when a category was given** | `categoryTimes`: one `CategoryTime` per element and category it was given (`ElementTree.linkId` of the category's key and the element's), its time. The history that said it is trimmed (1000 units a category), so it cannot be re-derived: written by the commit that gives it, and for a unit the cap takes out, from that unit (`SchedulerReducer.commitDelta`, `withCategoryTimes`); never in a delta, so an undo and a redo are what they were; the times of a category deleted go with it, and (2026-12-01) a time whose element no longer carries its category — a task deleted, a link taken off — goes at the next commit, so the rows are bounded by what is carried (unbounded until then: `ServerQuotaTest` measured 825 rows an hour once every new task carried a category). Read by `SearchDomain.categoryGivenAt` (2026-11-29) | one row per time, no migration |
| **Authoritative, what a new task starts with** | `newTaskDefaults` (user 2026-12-01, `NewTaskDefaults`): its naming chain (level 0 the naming system, each next level the default of the one before, null = follows its default, at most 32) and the categories a new task is given; one field, written only once changed. `Category.quotasProgressOn` (the categories of tasks a quota carrying it progresses on) rides its category's row | one field, no migration |
| **Authoritative, the app's defaults put in once** | `appSeeded` (user 2026-12-01): one mark per default shipped after an account was made (`TokenLimits.SEEDED`, `NO_GEMINI_SEEDED`), so what the user deletes is not put back; merged as a union, never removed | one field, no migration |
| **Authoritative, what a press on an element's row does** | `pressBindings`: one `PressBinding` per element and press the user set (`PressDomain.bindingId`), what it does and, for a pop-up, that window's configuration (its bar's text left out). Set in the element's "Clicks and keys", one History Unit (`PressBindingsDelta`); none set, the press does what the app does (2026-11-29) | one row per binding, no migration |
| **Authoritative, how an element's row is drawn** | `displayModes`: one `ElementDisplayMode` per element the user gave a mode other than a plain row (`ElementDisplayModes`; "Display mode" in its actions, given to other elements by its pairs); stored as set, a plain row too; an element with none follows its kind's "New …" row (`ElementDefaults`); a mode this build does not know reads as a plain row (2026-12-16) | one row per element, no migration |
| **Authoritative, the "associations" lists** | `associations`: one `ElementAssociation` (`element`, `other`, and `rank`, its place: a Ctrl+Z puts it back there) per element in the list of one that is no md element — an md element's is its `MdElement.of`; read and written through `Associations` alone. One way since 2026-12-30: a row written before has no `oneWay` and is read as one in each list (`AssociationsTest`) | the list is ONE synced row (its elements have no `id`), merged element by element, no migration |
| **Authoritative, an element's titled lists** | `elementLists`: one `ElementList` per list the user made on an element (its id, whose it is, its title, its members by key; 2026-12-30), through `ElementLists` alone; a key naming what is gone is ignored and kept. **An older build's next sync deletes them**: it writes the account without what it does not know, so the devices are rebuilt together | one row per list, no migration |
| **Authoritative, any element as a category, and the category sub-lists** | `graphRules`: one `GraphRule` per element (or sub-list) and element it refuses above, below or between, and one per part of an element's formula no other list holds (`Kind.Formula`, its `other` the part as text with keys for names; an older build drops it; `GraphFormulasTest`); `elementCategories`: one `ElementLink` per element and category that is no category object (a category object stays carried as before); `categorySubLists`: one `CategorySubListMember` per element, naming its sub-list, so an element is in one at most whatever two devices do. Read and written through `ElementCategories` alone; a key naming what is gone is ignored and kept (`docs/general/directed graph.md`, `CategorySubListTest`; 2026-12-28) | one row each, no migration |
| **Authoritative, a priority relative to a category** | `categoryPriorities`: one `CategoryPriority` per task and task it is relative to, stored whether or not the categories link them yet; the first of the tasks it is under is read (`TaskLanes`). Written by `SetRelativePriority` where no path of the task tree links the two (2026-12-28) | one row per pair, no migration |
| **Authoritative, the priority of an element that is no task** | `elementPriorities`: one `ElementPriority` per element the user gave one (its share, 0 to 1); none: what its categories have left, shared equally (`ElementPriorities`), never stored. A task's stays in the weights (2026-12-29) | one row per element, no migration |
| **Authoritative, an element's action rows laid out, and the windows its row opens** | no list of their own (2026-12-29): the rows hidden and their order are `contextDefaults` rows `actions-hidden:<key>` / `actions-order:<key>` (`ElementActionRows`); what the user changed of a row's pop-ups is the `config` of that press's `pressBindings` row — **the change alone** (`ContextDomain.changeOf`), laid over what the row opens it with, the button's kept whole — and `parts`, the parts it shows (null: the app's) (`CallerWindows`) | one row each, no migration |
| **Authoritative, the defaults of the defaults** | `defaultLevels`: one `DefaultLevel` per kind and level n ≥ 2 of a default configuration the user set (level 1 is the `new…Defaults` fields); a level with no row follows the next, past every row the app's (`DefaultLevels`; 2026-12-16) | one row per kind and level, no migration |
| **Authoritative, a default held empty** | `heldValues`: "key|Action" of a "New …" row (or an element's notes) that holds its own value of an action though it is empty, so it does not follow its default (`ElementDefaults`; 2026-12-16) | one row per mark, no migration |
| **Removed 2026-11-19, the life plan** | `lifePlan` is no field any more: an older payload's is read past, the next save writes none and the next sync deletes its rows; a unit of it (`"type":"lifePlan"`) is skipped as an unknown one; a unit or focus stamped `LifePlan` reads as no window (`LifePlanRemovedTest`) | no migration |
| **Authoritative, each device's windows** | `deviceWindows` (user rule 2026-12-16: *"As much information as possible is synced between devices … they can see which window is currently open in this account, its position etc..."*; `DeviceWindow`, `DeviceWindows`): a mirror of every row of the device's `window_placement` table that is an OPEN window or a view row, plus one row naming the device's kind (`@device`) — so: which windows are open, on what (a per-object window's object), their position, size, filled axes and reduced state, and each window's own configuration (a Search window's query, checked kinds, filters, added elements and "Add to the calendar" start and end; the Configuration Search and Added elements configurations windows' own; the History window's filter; the notifications a calendar window shows as chips), and the view rows: the feature page shown and whether the lateral menu is collapsed (`AppView`, its stacking order left out), the lateral menu's items (`LateralMenu`, `LateralMenu/<page>`, the logs page's included, its **global** flags with it), the names given to windows (`TabTitles`), their colours (`WindowColors`) and sections (`WindowSections`), the chords mapped to windows (`WindowShortcuts`), the global windows (`GlobalWindows`), the pop-ups left open (`OpenPopups`), the menu buttons' windows and layouts, the Claude Code logs' directory (`ClaudeLogs`), the window-number counters (`WindowIds`), the desktop app's own window (`AppWindow`, as the launch read it: the window writes its own row). Id `<device tag>/<frame or row id>`. Written by its device alone: `App` publishes the whole set (`publishedDeviceWindows` → `SchedulerIntent.PublishDeviceWindows`) at the one write every placement goes through (`updatePlacementById`) and whenever a load, a pull or another account's partition hands it another list; a row equal to the last one keeps its date, so nothing changes and nothing is pushed. No History Unit (the layout's unit is `App`'s `ExternalDelta`). A closed window's row is taken out (a tombstone), so the rows are bounded by the windows open. Shown on the other devices, never applied there: their Search windows' window rows (`SearchDomain.peerWindowRows`, `device:` ids that open nothing; the **Device** filter). The local `window_placement` table stays what the device draws, device-level, not per account: after an account switch the old account keeps this device's rows as last published. `DeviceWindowsSyncTest` | one row per window, no migration |
| **Local-only view state** | Each for its reason (2026-12-16, the rest moved to the row above). **Changed at every click, worth nothing to another device, and the egress budget is near its tenth** (`server-quota.md`): the focused window, the tree selection, the Search and Task trees windows' selections (`windowSelections`, in memory only), the Search window's sub-trees' own expansion/selection/edit session, the windows' stacking order (`AppView`'s `windowOrder`), WindowNav/Selection history. **The line's own past and its inputs, derived again from what the account shares or too large to send**: the OS-sleep scan checkpoint, the seconds an action was done on the computer (`input-activity/` beside the DB, 90 days), the screen breaks the line has banked (the frozen past of the three dynamic periods, pruned at 90 days) and the break machine at their front (`FrozenScreenBreaks.machine`, with the modes the line went through, `passed`; a break the user drags is their synced period since 2026-12-06), what a mode-1 line crossed of the user's "no screen" periods (`periodCrossings`). **What decides whether and where the device syncs, which a synced value cannot decide**: the device's work-offline choice, the Supabase project the device syncs with (`server_choice`, 19.sqm, docs/SERVER_SETUP.md), and the sync bookkeeping and keys (`account_sync`: the content key, tokens, cursors, base). **Per-device switches of the state not mirrored yet** (a follow-up: they live in `SchedulerState`, not in a placement row): `showScreenBreaks`/`showReminders`/`calendarDayMode` (the calendar's Day/Week display), the scheduler's allocated resources quantity `q` on this device (`planResources`), every sound of the app off on this device (`soundMuted`), whether pop-ups keep away from the bottom right of this screen (`popupsFarFromBottomRight`), this device's database limit. **Not state**: the refused-edit notice (`categoryRuleError`, not even persisted), the notification and Supabase usage logs of this device | persist locally, **never sync** |

- Local view state is stripped from the fingerprint by `withLocalViewStateNeutralized()` and carried across a
  pull by `withLocalViewStateFrom`.
- Calendar zoom is Compose-only state — never persisted at all.
- **The line's own past is local, and DERIVED from what the account shares** (2026-12-06, `docs/scheduler/`: *"one
  line per account"*, *"Delays in syncing between devices can modify data retroactively"*): the banked screen breaks,
  the materialized past Sleep (`sleep = true` panels) and `periodCrossings` are kept on this device, never synced, but
  each derive of the account's pauses (`SchedulerEngine.refreshDerivedPausesNow`) walks them again from the first
  instant the pauses changed inside the window both derives saw (the whole window at the first derive; nothing where
  two derives agree, since near the line the sessions are still the devices' claims and the line's reading stands),
  never before the end of a pause the derive's window starts inside — up to where the line is, never past it, out of shared inputs only:
  the state (the user's edits, the breaks they placed and removed, the sleep schedule) and the pauses
  (`SchedulerEngine.replayPastBreaks` → `SchedulerDomain.replayScreenBreaks`, `MaterializePastSleep`). The breaks are replaced only when the walk banks other ones (the machine
  the line carries is kept otherwise: a replay that changes nothing must publish nothing, `ServerQuotaTest`); what the
  line banked at or past the walk's end is kept. The past Sleep is ADDED to what this device froze,
  never put in its place: a lock only this device saw is not in the account's pauses yet. A device with no store of
  sessions knows no pause and walks nothing again. Stretches the OS lock history shows the device unlocked while the
  app was not running are this device's sessions (`reportTimeGap(unlocked)`): a device unlocked is a device
  active, and the account learns it. Between two derives the line writes them from this device's own reading of the
  mode. The "user actions" the breaks read are this device's alone so far (ADR 0018), so two devices may hold other breaks over
  a stretch one of them was worked at. `PastConvergesTest`.
- The one deliberate exception: the state is replayable from history units, but history is bounded
  (`MAX_HISTORY_UNITS`), so the entity rows stay authoritative.
- Authoritative state syncs as **one row per entity** and each History Unit as **one row**; the units are shared by
  every device, but Undo/Redo act only on this device's own (`sync-and-accounts.md` § *Sync by rows*,
  `persistence.md`).

---

### Adding a History Unit is ONE INSERT

→ ADR 0007. A History Unit is **immutable once committed** — with one named exception below — and the only
things that happen to a category's list are an append, a redo branch discarding the tail, and the cap evicting
the head. Persisting it must cost what those are worth — one row — and every piece below exists because it did
not.

A unit records **where it was made**: `HistoryUnit.window`, stamped at commit with `SchedulerState.focusedWindow`
once the shell turns `SchedulerReducer.stampsWindow` on. Since 2026-09-25 every window claims the focus, so the
focus IS where the user acts — there used to be a second, Compose-side answer (`activeWindow`) because only five
windows could be focused. Do not derive it from `HistoryCategory` (`Main` alone holds tree mutations, alarms,
timers, categories, relations and rebound chords). `Ctrl+Z` reads it (`SchedulerReducer.changesOf`: the changes
made in the focused window); a NULL window — a unit written before 11.sqm, or by a headless host — is the
tree's (the calendar's for a Calendar-stack unit), which is where it was undone from then. A **selection**'s window
is read off its delta, never off this stamp (`positionOf`): "go to task tree" pressed in Search selects a cell of
the tree.

**Every TYPE of window is a `HistoryWindow`** (user rule 2026-10-01 — the Search configurations window's "made in"
lists them all): the lateral-menu ones and every other window — the default sub-tree's task and category windows,
the weight table, relative priority, deep copy, the default alarm/timer and reminder, the calendar's element, block,
period and reminder editors, the "constrained in" picker, a history entry's and a task tree's detail, a notice. A
press in ANY window takes the focus for it **synchronously**, before the press commits anything:
`WindowFrameHost.onFocus` → `App.historyWindowOfFrame` (the frame id's base) → `FocusWindow`. And **a change a window
commits after the press that left it** (a Search row's rename, committed on blur) still names that window: the Search
window and the Added elements configurations window send their intents `MadeIn` themselves
(`SchedulerIntent.MadeIn` — the stamp, not the focus). A consequence: what is done in a per-object window is undone
with `Ctrl+Z` from THAT window, not from the one it was opened from.

**A History Unit for almost every user action** (user rule 2026-10-01 — the anomaly was an element added to a Search
window's list, which recorded nothing). Undoable, from the window it was made in, like every unit:

- **What `App` keeps outside the state** — a Search window's configuration (`search/<frame id>`: its added elements,
  text, types, filters, sorting, actions' filter), a window's layout (`window/<frame id>`: opened, closed, moved,
  resized, reduced, filled — its row without the configuration) and the lateral menu's buttons (`menu`) — is an
  `ExternalDelta` (`SchedulerIntent.RecordExternal`, recorded by `App.ViewHistoryRecorder`). Committing changes nothing
  in the state; undo and redo queue the value for `App` (`SchedulerState.externalRestores`, transient — never stored,
  synced or fingerprinted), which puts it back **three-way** (only while the thing is still what the unit left) and
  records nothing while it does. Nothing is recorded until the start-up has settled (the restores of the windows are not
  the user's). A text field typed into is one unit per run of keystrokes (`coalesceKey`) — except **a Search window's
  bar, one unit a keystroke** (user rule 2026-11-20, `ExternalKeys.SEARCH_TEXT`: its text alone, before and after;
  `ExternalDelta.runStart`, stored, marks a keystroke the user did something else before; never pushed, `Delta.synced`;
  in a history list of its own, `HistoryCategory.SearchText`, which no chord walks and whose store rows are a category
  like the others — user rule 2026-11-21; merged with the one before it at its cap; `popups.md` § *Search bars*). A window that
  closes hands
  the focus to the one under it, so its close is stamped with — and undone from — that window.
- **An account setting** — defining, deleting, resetting or duplicating a kind of period, its drawing and combination
  rules, creating, renaming (one unit per run of keystrokes), deleting or duplicating a category and its rules, the
  Notifications and voice switches — is a `SettingsDelta` (`SchedulerReducer.settingsUnit`): what the change moved of
  those settings, of the tree and of the panels, applied three-way piece by piece.
- **A timer's or a chrono's run the user moves** is a `TimersDelta` / `ChronosDelta` (`alarms-and-timers.md`); the ring
  is not.
- **Every other switch, number and default of the account, each pin, each task relation the user files, each task link
  and the Sleep / Work press** (user rule 2026-11-01) is a `SettingsDelta` too, through `SettingEntries`
  (`persistence/SchedulerStateCodec.kt`, `HistoryReachTest`): entries of text, diffed one by one, so a unit holds the one
  it moved. A new setting is one line in `SettingEntries.of` and one in `with`. A field typed into or a slider is one unit
  per run (`coalesceKey`), the deep-copy window's one Save one unit. A weight column added, moved or deleted carries its
  pins in its own unit, and a period laid over work carries the records it took (`withStrippedRecordsInUnit`,
  `PanelDelta.records`) — so one Ctrl+Z puts both back.
- **A unit of local-only view state alone** (`Delta.localOnly`: Day / Week, the two display switches, the mute, the plan's time
  limit) rides the next push like every unit but is no reason for one: `withLocalViewStateNeutralized` leaves it out of the
  fingerprint, or the Day / Week switch would talk to the server.
- What `App` keeps has four more keys (`ExternalKeys`): a calendar window's configuration, a Search configurations
  window's, the name a window was given and which windows are global.
- Still no unit, deliberately: what the app authors itself (the plan, the ring, a peer's pull, the wake instant lapsing),
  the calendar's transient editors and notices (they keep no layout row), where the user is looking and not what they
  changed (the page shown, the menu collapsed, a window's sections, the overlap key held), and the presses that act on
  the moment and have no before to go back to (Look away now, Switch task, Ping this time).
- An older build skips a unit whose delta it cannot read (`decodeUnit`), so the new kinds are safe across devices.

The exception: a unit whose gesture is still open (`Delta.coalesceKey` — a field being typed into live, see
`docs/invariants/alarms-and-timers.md`) is **replaced at the pointer** by the next keystroke's unit rather than
appended after it. It costs the alignment below nothing special: the replacement's `(length, hash)` differ, so
the digest diff simply ends the matched run there and the row is rewritten — one delete plus one insert, which
is what the append it replaces would have cost anyway, and the list does not grow.

- **The `history_unit` row's key is a stable `seq`, NOT the unit's position.** It is allocated once, when the
  unit is first written, and never renumbered; the list order is the seq order and the dense index the rest
  of the app speaks in (`HistoryRow.ordinal`, what a `history_pointer` indexes) is derived back from it on
  load. Keying on the position is what forced the rewrite: **the cap evicts from the FRONT**, so one new unit
  renumbered all `MAX_HISTORY_UNITS` of them and no row could be reused.
- **A save aligns the units by their place in time** (`timeMillis`, `chronoId`, kept for life): the stored rows skipped
  are deleted, a unit found with another digest is UPDATED in its own row, the rest appended (2026-11-20: a keystroke
  merged at the cap changes a unit near the head, which the old contiguous match turned into a rewrite of every row
  after it). A unit found nowhere after the last one (a peer's merged in between) rewrites from there, as before.
- **A save diffs the DIGEST, never the deltas** (`selectHistoryDigests`, `HistoryDigest`). Identity is
  `(timeMillis, chronoId, debugTainted, length, hash)`; a wrong "different" costs one rewritten row, a wrong
  "same" would keep a stale delta, which is why all five must agree. `window` is deliberately NOT among them:
  it is stamped once at commit and can never differ between a stored row and the unit that matched it, so
  adding it would only have made carried-up rows (whose column is NULL) look different and rewrite the lot. Reading the deltas back to compare them
  would reload exactly the bytes this exists to stop writing.
- **`delta` is the LAST column a SAVE reads, and that is a rule, not a layout.** SQLite walks a record from
  the front and a delta of tens of KB lives in overflow pages, so a column read after it drags the whole
  chain in: the same digest scan costs 36 ms with `delta` before it and 3 ms with it after (54 MB history).
  Anything a save reads goes BEFORE `delta`. The one column allowed after it is `window` (11.sqm): no save
  reads it — a unit is immutable, so its window takes no part in the digest — and its only reader is the full
  load, which walks `delta` anyway. That is what let it be an `ALTER TABLE ADD COLUMN` instead of the table
  rebuild 10.sqm needed, i.e. instead of rewriting tens of MB of delta text on the release account's first
  launch. **A new column that a save WOULD read still has to be a rebuild.**
- **`SchedulerStateCodec` memoizes each unit's serialized delta on the unit** (`HistoryUnit.encodedDelta`,
  seeded on load from the row just read). Without it the store's thrift is pointless: `encodeSnapshot` runs
  on every save AND again for every `syncFingerprint`, so the history was re-serialized **twice per
  keystroke debounce** — 267 ms a time on a full 1000-unit stack — before the store was even called. The
  reducer carries the same unit OBJECT through every state copy, which is what makes the memo hold.
- **`encodeSnapshot` asks for the payload WITHOUT the histories** (`toPersisted(withHistories = false)`). It
  used to build them into `PersistedState` and then `.copy(histories = null)` them away.
- Measured, 1000 units / 54 MB: **~500–870 ms → ~25–40 ms** to write, **267 ms → ~2 ms** to encode.

---


### A History Unit is what changed

→ ADR 0016. **A unit stores the diff of its edit, never the state before and after it.** A whole-tree unit was
396 KB on the release account (80 MB of history), and it is what made the synced document too big to write.

- The deltas carry `EntryChanges` / `TreeDiff` / `SetChanges` / `RecordChanges` (`state/HistoryDiff.kt`): for each
  entry the edit touched, its value before and after (null = absent). Typing one character into a title is a unit of
  a few hundred bytes; `HistoryUnitSizeTest` holds every everyday unit under **2 KB**.
- **Committing applies the diff exactly** (`Delta.commit`); **undo and redo apply it three-way, field by field**
  (`resolve`): a field still as the unit left it is moved back, a field another device changed since is left alone,
  a list is rebased by membership (`rebaseIds`). Undoing a unit must never take back a change it did not make.
- Counters never go down on undo; records are stripped from a tree diff unless the edit was about records.
- **A unit an older build wrote as whole snapshots still loads and undoes**, and is rewritten small the next time it
  is saved (`HistoryUnitSizeTest`; a row over `LEGACY_UNIT_CHARS` is re-encoded rather than memoized). The codec is
  compact JSON — no pretty printing.

### One history, per-device undo

→ ADR 0016. User rule, 2026-09-17: *"all history units must be synced. All devices have the same history database,
by ctrl+z, ctrl+y, ctrl+shift+z and alt+arrow keys act only for the history units associated to this device."*

- **Every unit records its device** (`HistoryUnit.deviceId`), a per-device key (`deviceSeq` = time × 1000 + chrono),
  whether it is `undone` and by which pin (`undoneBy`, user rule 2026-11-22), and when that last changed
  (`changedAtMillis`). They ride the unit's row JSON as extra
  top-level keys, so the local table needed no migration.
- **Undo takes this device's newest applied unit; redo its oldest undone one.** Other devices' units are skipped,
  never undone, and never block. The category pointer is this device's newest applied unit.
- **A step takes out one edit, not what came after it** (`docs/scheduler/scheduler requirements.md`: *"The line is computed from
  all the user's edits, kept in the order they were made, minus those the user decided to permanently delete"*;
  `state/EditsStillMade.kt`). Undoing a calendar unit that others came after — from another window, on another device — puts
  each block it touched where the last edit still made put it, and each other thing of it as the last that said it says.
  `calendar.md` § *The timeline levels*.
- **What the app authored is walked by no chord, and is no branch** (anomaly 2026-11-01; `Delta.authoredByApp`,
  `RecordDelta.byUser`). The work the line banks is a Main unit, to be seen and for the debug rollback, and it stamped the
  focused window: every few minutes one landed on top, so the next `Ctrl+Z` took a banked record back instead of what the
  user did, and it dropped their redo. Neither any more, on the server either (the server drops what the local history
  dropped). A record the USER takes out is theirs: "Remove" on a block, a period laid over it.
- **A change made in the left-side menu or the window bar is walked by `Ctrl+Shift+Z` / `Ctrl+Shift+Y` alone** (user rule
  2026-11-12, replacing 2026-11-01's "from whichever window has the focus", whose anomaly was a "Reset"). The menu is no
  window and takes no focus, so its units are stamped `HistoryWindow.Menu` (`SchedulerIntent.MadeIn`, its controls
  included) and `changesOf` refuses them in every window (`isAppWide`); a unit of the menu's buttons stamped with a
  window, written before, counts too. `App`'s root takes `Ctrl+Shift+Z/Y` on the PREVIEW pass, always
  (`HistoryChordRoutingTest`): a focused text field would answer them with its own redo. With nothing focused no
  modifier sees a key at all, so the desktop window hands them to `AppKeyFallback`. Restoring the menu is the one restore that is not three-way: nothing can come between its units, and
  a difference the app made itself (a button's configuration frozen at a start) must not leave an undo doing nothing.
- **Without Shift a chord is relative to the focused window, with Shift it walks every window** (user rules
  2026-09-25 and 2026-11-12; `SchedulerReducer.undoIn` over a `Pin`): `Ctrl+Z`/`Ctrl+Y` walk the Main and
  Calendar units stamped with the focused window (the Edit stack while a session is open), `Ctrl+Shift+Z`/`Ctrl+Shift+Y`
  every Main and Calendar unit (`Pin.AllChanges`); `Alt+←/→` the Selection units whose delta is the focused window's (and,
  for a per-copy selection, the focused copy's) — **selections of rows only**: the day a calendar is taken to is a
  change of that calendar (`ExternalKeys.CALENDAR_DAY`, walked by its `Ctrl+Z`); `Shift+Alt+←/→` every Selection and
  WindowNav unit (`Ctrl+Alt+←/→` did too, 2026-11-11 to 2026-11-12).
- **Each copy of a window is a window of its own** (user rule 2026-11-12): a unit records the copy it was made in
  (`HistoryUnit.instance`, what `focusedInstance` held: `""` for the original, `"#2"`…), stored with its window as ONE
  text, the copy's frame id (`windowColumn`: `Search#2`), in the store's and the server's `window` column — so no
  column was added. A row written before reads as the original's.
  `Ctrl+Z`, the window's pin and its redo branch are the copy's; a change made in a copy from outside it is
  `SchedulerIntent.MadeIn(window, instance, …)` with that copy's instance, never `""`.
- **Every list several pins walk behaves the same** (user rule 2026-11-22, `SchedulerReducer.Pin`, `HistoryPinsTest`,
  `HistoryReachTest`). A pin is one walk: a window's `Ctrl+Z` (`Pin.WindowChanges`), `Ctrl+Shift+Z` (`AllChanges`),
  a window's `Alt+←` (`WindowSelections`), `Shift+Alt+←` (`AllPositions`, the keyboard going to a pop-up included,
  `ExternalKeys.POPUP`), `Ctrl+Page Up` (`FocusMoves`, window moves alone), a Search
  bar's ↑ (`Bar`), an Edit Mode session (`Edit`). Two rules, nothing else:
  1. **A unit undone by a pin is passed over by every other pin, both ways.** Undo takes the pin's newest applied unit
     (any undone one is skipped); redo takes the oldest unit THIS pin undid (`HistoryUnit.undoneBy` = `Pin.id`). So
     `Ctrl+Shift+Y` no longer redoes what a window's `Ctrl+Z` undid, nor `Shift+Alt+→` what `Alt+←` undid.
  2. **A new unit drops the units undone by every pin whose list it joins** (`dropsRedoOf`, in `commitDelta`), in
     every category that pin walks, and no other pin's: a change in B drops what B's `Ctrl+Z` and `Ctrl+Shift+Z`
     undid, never A's `Ctrl+Z`'s (user example 2026-11-12 holds); a move of the focus drops what `Shift+Alt+←` and
     `Ctrl+Page Up` undid, never a window's `Alt+←`'s. What the app authored joins no list.
  A unit undone before pins were recorded (`undoneBy` null) is read by `legacyPinOf`: a change as its window's
  `Ctrl+Z`'s, a position as any position pin's (as every walk treated it then). The whole app's stored pin
  (`wholePin`, the `history_pointer` row `WHOLE_PIN_ROW`) is gone: a pin per unit says it all, and the row a build
  before wrote is read no more. A walk over two stacks orders them by `deviceSeq`, which is why `chronoId` is counted
  across **every** category: a press moves the focus and selects in one millisecond, and the two must still be walked
  in the order made.
- **Every window's selection is a unit** — the tree's (`SetSelectionDelta`), the projected windows'
  (`ViewSelectionDelta`, committed by `reduceInSearchSubtree` / `reduceInDefaultSubtree`; since 2026-12-23 each names its `section` and
  the list selected before and after, a unit written before that naming none and changing nothing),
  and `SchedulerState.windowSelections` (`WindowSelectionDelta`: the Search window's row, the Task trees window's
  open entry, per copy). A window's own reset (`SelectInWindow(record = false)`) is not one.
- **The server learns what a new unit dropped from the local history, never from a second copy of the rule**
  (2026-11-22, 2026-12-24): each unit a new one deletes for good is noted as the local history loses it
  (`SyncMeta.rowEditedAt`), and the next reconcile marks it `dropped` on the server, whether or not its undo was sent
  (`dropHistoryUnits`, by number). Other devices' redo branches stay theirs.
- **A unit with no device (written before this rule) is claimed by the device that loads it**, its `undone` read
  off the old pointer.
- Every unit syncs as a `history_unit` row (`sync-and-accounts.md` § *Sync by rows*); a peer's units are merged in
  by `MergePeerHistory`, which never touches this device's own.

