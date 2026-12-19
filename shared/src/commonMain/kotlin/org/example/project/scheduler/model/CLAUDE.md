Invariants for this directory. Paths are from the repo root; global rules are in `AGENTS.md`.

**Before editing here, read the parts of these that cover your change** (they are long: search them for what you are touching):

- `docs/invariants/persistence.md` (§ *State: authoritative, derived, local-only*)
- `docs/invariants/task-tree.md`
- `docs/invariants/priorities.md`

These are the persisted and synced types. A new field needs a default and a decode test with a payload lacking it
(`docs/invariants/persistence.md` § *Persisted-DB compatibility*); a field that can be re-derived is not stored at all.
Reasoning and post-mortems: `docs/adr/`. Verify with `./gradlew :shared:jvmTest`.
