Invariants for this directory. Paths are from the repo root; global rules are in `CLAUDE.md`.

**Before editing here, read the parts of these that cover your change** (they are long: search them for what you are touching):

- `docs/PLATFORMS.md` (add a platform difference there before branching on it)
- `docs/invariants/shortcuts.md` (`GlobalHotkey.kt`)
- `docs/invariants/screen-breaks.md` (`Voice.kt`, `SystemNotifier.kt`, `DeviceInfo.kt`)
- `docs/invariants/alarms-and-timers.md` (`AlarmSound.kt`, `AlarmTone.kt`)
- `docs/invariants/pause-cue.md` (`PauseCueLocal.kt`)

The `expect`/`actual` seams. An `actual` is an adapter: logic it grows belongs in `commonMain`, where every platform
shares it. Reasoning and post-mortems: `docs/adr/`. Verify with `./gradlew checkChange` (an `expect` change compiles
on every target only there).
