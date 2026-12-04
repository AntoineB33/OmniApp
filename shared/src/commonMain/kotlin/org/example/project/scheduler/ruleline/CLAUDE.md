Invariants for this directory. Paths are from the repo root; global rules are in `CLAUDE.md`.

**Before editing here, read the parts of these that cover your change** (they are long: search them for what you are touching):

- `docs/invariants/line.md`

A port of `C:\code\line_manager\scripts` (the requirements' whole model), layer by layer: `Positions.kt` =
`intervals.py`, `Region.kt` = `region.py`, `Rules.kt` = `rules.py`, `Solver.kt` = `solver.py`, `Sweep.kt` =
`sweep.py`, `LineState.kt` = `line.py`, `Resolve.kt` = `resolve.py`, `Guards.kt` = `guards.py`, `Constraints.kt` =
`constraints.py` (+ `ratio_plan.cycle`), `Problems.kt` = `problems.py`, `ModeRules.kt` = `mode_rules.py`, `Modes.kt` =
`modes.py`, `Script.kt` = `script.py`, `ScriptText.kt` = `script_text.py`, `Watch.kt` = `watch.py`, `Score.kt` = `score.py`, `ScoreSearch.kt` = `score_search.py`, `RatioPlan.kt` =
`ratio_plan.py`, `Instant.kt` = `instant.py`, `Pace.kt` = `pace.py`, `Probability.kt` = `probability.py`, `Generator.kt` =
`generator.py`, `Simulation.kt` = `simulation.py`, `Timed.kt` = `timed.py` (the default rules' formal syntax, `docs/scheduler/default_scheduler_rules_math.md`); `PyNum.kt` and `PyRandom.kt` are Python's numbers and `random`. Plan and order: `docs/adr/0018-the-line-is-the-reduction-of-its-edits.md`
§ *2026-11-28*. The app reaches it only through `domain/RuleEngineBridge.kt` (an optional seed of the fill, off, and
`RuleEngineShadowTest`).

A behaviour change starts in the reference; then `python -I scripts/ruleline-golden.py` rewrites the golden files and
the port must reproduce them. Never edit a golden file by hand.
Verify with `./gradlew :shared:jvmTest --tests "org.example.project.scheduler.ruleline.*"`.
