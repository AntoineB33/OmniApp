# The line: edits, reversal, rule adaptation

Active invariants. Reasoning and post-mortems: `docs/adr/0018-the-line-is-the-reduction-of-its-edits.md`. Dated log:
`CHANGELOG.md`. Global rules that always apply: `AGENTS.md`.

---

### The engine is a port, and the reference decides (`scheduler/ruleline/`)

→ ADR 0018 § *2026-11-28*. `ruleline` is `C:\code\line_manager\scripts` in Kotlin, layer by layer (positions x + kε,
regions, the rule language, the solver and the sweep, the claims and line state, the resolution of edits, the
generator's inputs, the generator, the two schedulers and the simulation); the file mapping is in
`scheduler/ruleline/CLAUDE.md`. Each layer is held to `scripts/ruleline-golden.py`'s files (`RuleLineGoldenTest`,
`RuleLanguageGoldenTest`, `SolverGoldenTest`, `LineStateGoldenTest`, `ResolveGoldenTest`, `GeneratorInputsGoldenTest`,
`LastLayerGoldenTest`, `TimedRulesGoldenTest`). The first port (`scheduler/line/`, of `reverse_logic/`) is gone: `ruleline` covers it.

- **The reference was deleted on 2026-12-07 (user's decision)**, so `ruleline` is the engine and `docs/scheduler/` alone
  judges it. The golden files are frozen regression tests: they can no longer be regenerated. A behaviour change is held
  by a `jvmTest` that names the requirement it reads (`FormalRulesTest`). A golden case the change makes wrong is
  removed with its reason, never edited by hand to the new answer.
- **Never add a fast path that answers differently.** An optimization is fine when the golden tests still pass
  unchanged; a shortcut that changes a tie-break (closest to 0 first, the leftmost kept, the first operand) is a
  second copy of the rule.
- **Coordinates are exact.** Never route a position through a `Double`: "move then move back" relies on
  `(x + d) - d == x`. `Rational` throws on `Long` overflow rather than wrapping.
- **The same inputs answer the same.** A random choice of the reference is drawn by `PyRandom` (CPython's generator)
  from the same seed, and a number keeps Python's promotion (`Num`: exact until a float joins). Where the reference
  breaks a tie by Python's set order, the port uses a fixed order; golden cases are kept only when the reference
  answers the same under two hash seeds, and a case the reference settles near its own time limit is left out: no
  expected answer may depend on a clock.
- **Python's unbounded integers are `Long` here**: where the reference relies on growing past 2^63, the port must say
  how it stops instead (`ScreenBreaks.around`), or compute exactly another way (`limitDenominatorOf`: the closest
  fraction of a float whose exact denominator no `Long` holds, `LimitDenominatorTest` against CPython).

### The generated script in force is a `Script` (`domain/GeneratedScript.kt`, `domain/ScriptOfPlan.kt`)

- `SchedulerState.script` (2026-12-22) holds it, saved with the plan: who wrote it, where the chip was, how far it places,
  and its instructions that WAIT. Those true at the chip when it is published are executed there and then: what they place
  is the plan's own content of `state.panels` ahead of the chip, so nothing is held twice. `ScriptOfPlan.scriptOf` writes
  both halves out as one `ruleline.Script`; its text (`textOf`: a header, then `Script.text()`) reads back into the same
  script, and executed from an empty line puts on it the plan the state holds (`GeneratedScriptTest`).
- The default rules' generation is pre-baked (user, 2026-12-12): the fill and `BreakMachine` decide, `ScriptOfPlan`
  writes their decisions as instructions. A script first takes back what an earlier one placed ahead of the chip of
  what it plans, the user's own left as they are; it places the tasks, the three breaks and "1h before bed", never "sleep".
- Positions are exact seconds after the local start of the run's day; kinds are one word (`task:<id>`, `Break20s`,
  `Break5`, `Break15`, `BeforeBed`, `UserAction`); modes are the app's numbers (`DynamicPeriods`).
- **An instruction of the script and what the engine does at the chip are one rule said twice**, until the interpreter is
  what runs the line: `if the chip is on UserAction and is on Break5, then from the chip, put Break5 100% on (0, 300]; run
  the generator again.` is `BreakMachine.act` and `answerActionsInBreaks`. Change both together. `ScriptShadowTest`
  (`domain/ScriptShadow.kt`) says where they part: the scripts, executed by `Simulation` along a path of the devices and
  of the user's actions, each rerun answered by the app's generator at that instant, make the breaks `BreakMachine` takes
  on it — synthetic paths, random ones, and (`OMNIAPP_SHADOW_DB`, a copy) a release DB's nights.
- `ChipOn.also` (*"and is on K"*) reads K at the chip, its own point apart: a user action puts "exhausting the eyes" at
  that point, so the break goes on right after it. A "the chip is on K" instruction that asks for the generator is
  answered once at a position (`Simulation.askedOn`): the next script says the same, and the chip has not moved.
- `ChipThrough` and `ChipBefore` stay in the language for a script that holds something at the line; the default rules
  hold nothing there since 2026-12-12.

### The script in the user's words (`domain/ScriptInWords.kt`, `domain/ScriptEdit.kt`)

- The script in force as the user reads and edits it (2026-12-23; what it accepts: `docs/user-rules.md` § *The generated
  script*): `ScriptOfPlan.scriptOf`'s instructions with the tasks' titles, the device's clock and durations.
- **What `textOf` writes, `read` reads back to the same lines** (`EditedScriptTest`). An instruction added to
  `ScriptOfPlan.standing` needs its words here: `whenOf` and `linesOf` fail on one they do not know.
- Its instants are whole seconds, the plan's are milliseconds: an edit is matched to the plan's own instants within a
  second (`ScriptEdit`), never laid as the text says it where the text did not change.

### Timed rules: the rules as they are written (`Timed.kt`)

- **`parseFormal` reads the formal syntax** of `docs/scheduler/scheduler requirements.md`, in which the user
  writes their own rules: run in the app before every plan (`domain/UserRules.kt`, `docs/user-rules.md`). The default rules have had no
  formal document since 2026-12-27: `BreakMachine` and the fill place the breaks, held to `spec/EyesRulesOracle.kt`.
- **Three words the requirements' syntax does not have**, the engine's own, refused in the user's rules: `"K"
  allowed` (`Allowed`: what the rules forbid there, read without what is being placed), `E ignoring F` (`Ignoring`), and a block `- in
  turn:` whose rules place one element after the other, each on the line as the one before left it — the English text is a
  procedure (*"Repeat from the start"*); read all at once, one past in 2,000 differed.
- **Read to the point, open bounds included** (`Pos` = x + kε). A stretch counted from l is open on its left where the left side
  excludes l (*"A -> B [1, 2] at l, A at (0, 1] adds B at (1, 2]"*). `l(E, x)` IS the left edge, also where E leaves it out: "at l(E,
  x)" and "first x ≥ l(E, x)" read that position, not the next. `E just before x` is read at p, l, a name, and those plus a distance.
- **`first x ≥ a for R where C`** jumps from one bound of what it reads to the next, never scans, and may answer the chip itself.
  In a closure rule, what it places changes what it reads: the position is held by a `let`, or it runs for ever.
- **"Insignificant" has one definition: ε is exact, δ is of its context** (requirements, § *Or tie-breaker*): an ε is insignificant everywhere, so a chain of ε-steps is
  taken as significant after `MAX_EPS_STEPS` at one coordinate; the next choice is then `deltaAt` further: a tenth of the distance
  between the positions around, never over one of them, read before the "or" chose anything (else it shrinks at every step).
- **Right sides with "or"**: what is there already is kept; else the leftmost operand that can be chosen, the position closest to 0
  first — an element rule only where no goal settles it, which is the plan's to say (`Asked`, `Planned`: what the rules ask of the
  plan, read back on the plan it made). A mode rule (`choose`) reads what is at the chip.
- **A stretch may follow a parenthesis or the eyes** on a right side: `("Read" or "Walk") on [l, r]`, `"exhausting the eyes" on […]`.
- **One rule that is met changes nothing for the others elsewhere** (`standing`: what was there before is read with the same absences).
- **Algebraic constraints** (`Percentages.kt`, `RSum`): those of one "and" at one place are met together, exactly (`percentagesMeeting`), by
  the percentages the closest to what is written without them. What comes out at 0 % is asked for by nothing.
- **"Where it is possible" is read without the runs a plan made** (`unproposed`), and what it then places contradicts them: the plan, not the
  placement, gives way.
- **A refusal names its rule**: a `TimedError` of `parseFormal` ends with the line, `conflicting` keeps the rules refused by themselves,
  `TimedTooSlow.rule` is the one that spent the most.
- **What a sweep placed and another rule takes back** does not end it: the rest is swept on, and `refusal` alone says no line
  satisfies a set (R71). An evaluation past its work throws `TimedTooSlow`: the edit is refused (R96), a plan keeps the rules' last
  answer.
- **"Reasonable time" is a count of steps, never a clock** (*"The project defines what "reasonable" is, to keep determinism"*):
  `RulesWork`, `SchedulerDomain.EDIT_RULES_WORK` for an edit, ten times that for a merge of two devices, `SolverLimits` for the older
  solver. A slow or busy device refuses what the others do. An answer kept from before is charged what it cost. Only a search for a
  better plan may stop on a clock. A new loop of the evaluator counts its steps (`work.spend`).
- **The golden file** keeps the document as it was before 2026-12-12: a test of the reader, no longer regenerable. Eleven cases were
  removed, each with its reason at the head of `TimedRulesGoldenTest`.

### The line is a function of the ordered edits

- **The line is never stored as truth**: it is recomputed from the user's edits, kept in the order they were made
  (`rebuild`, `LineState.history`). Where edits contradict, the newer wins; an older one gives way only where and as
  long as a newer one contradicts it.
- **An edit is refused rather than half-applied**: `applyEdit` throws `Refused` (it breaks the rules, or the
  generator would remove what the user put) or `Undetermined` (no answer in reasonable time), and the state is left
  as it was.
- **Past the memory limit** the far left of the chip is flattened (`flattened`), then removed
  (`Simulation.withinMemory`): the reversal is degraded there, the line itself unchanged.

### OmniApp's world as rules (`RuleEngineBridge`)

→ ADR 0018 step 7. `ScheduleFill.Input` translated: positions in seconds after the fill's start (exact
milliseconds), a kind per task and per restrictive-period kind, the periods and pre-placed blocks the user's claims,
the frozen past the generator's, every task's resilience written for every period kind (the rule engine's default is
1, the app's `PeriodKinds.defaultResilience`). Not carried yet, so the bridge declines such a fill: sets of tasks, a
rule state changing over the fill, PRD §7 / §13's first run. `RuleEngineShadowTest` runs both schedulers on a copy of
a real account (`OMNIAPP_SHADOW_DB`, never the live file).

### Built for the calendar's blocks (2026-12-06 to 12-25)

The blocks, periods and nights the user places are that function in the app: by the date of their edits, on every device of the
account, an undo taking out one edit, a repeating block being one edit, the user's rules read among them (`calendar.md` § *The
timeline levels*, `sync-and-accounts.md` § *Conflicts are MERGED*).

### Decided, not yet built (ADR 0018 phases 3–5)

- Undoing an edit another device's edit requires is refused with a notice.
- Live line edits are never evicted by `MAX_HISTORY_UNITS`.
- The fold point, when the line is wired to the app, is quantized (midnight UTC, 30 days back) so every device
  folds at the same point, and nothing folds on a timer.
