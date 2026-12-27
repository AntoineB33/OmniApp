Invariants for this directory. Paths are from the repo root; global rules are in `AGENTS.md`.

**Before editing here, read the parts of these that cover your change** (they are long: search them for what you are touching):

- `docs/invariants/line.md`

A port of `C:\code\line_manager\scripts` (the requirements' whole model), layer by layer: `Positions.kt` =
`intervals.py`, `Region.kt` = `region.py`, `Rules.kt` = `rules.py`, `Solver.kt` = `solver.py`, `Sweep.kt` =
`sweep.py`, `LineState.kt` = `line.py`, `Resolve.kt` = `resolve.py`, `Guards.kt` = `guards.py`, `Constraints.kt` =
`constraints.py` (+ `ratio_plan.cycle`), `Problems.kt` = `problems.py`, `ModeRules.kt` = `mode_rules.py`, `Modes.kt` =
`modes.py`, `Script.kt` = `script.py`, `ScriptText.kt` = `script_text.py`, `Watch.kt` = `watch.py`, `Score.kt` = `score.py`, `ScoreSearch.kt` = `score_search.py`, `RatioPlan.kt` =
`ratio_plan.py`, `Instant.kt` = `instant.py`, `Pace.kt` = `pace.py`, `Probability.kt` = `probability.py`, `Generator.kt` =
`generator.py`, `Simulation.kt` = `simulation.py`, `Timed.kt` = `timed.py` (the default rules' formal syntax, `docs/scheduler/default constraints and optimization goals.md`); `PyNum.kt` and `PyRandom.kt` are Python's numbers and `random`. Plan and order: `docs/adr/0018-the-line-is-the-reduction-of-its-edits.md`
§ *2026-11-28*. The app reaches it through `domain/UserRules.kt` (the user's rules, read before every plan and by the break
machine) and `domain/RuleEngineBridge.kt` (an optional seed of the fill, off, and `RuleEngineShadowTest`).

**The reference is gone (user, 2026-12-07: `C:\code\line_manager` deleted).** This directory is now the engine itself,
judged against `docs/scheduler/` only. The golden files stay as regression tests of what was ported and can no longer be
regenerated (`scripts/ruleline-golden.py` needed the reference). A behaviour change is held by a test in `jvmTest`
that states the requirement it reads (`FormalRulesTest`: the requirements' own examples). A golden case that the change
makes wrong is removed with the reason given, never rewritten by hand to the new answer. Where an AI-written doc
(`docs/invariants/line.md`, ADR 0018) disagrees with `docs/scheduler/`, `docs/scheduler/` decides.
Verify with `./gradlew :shared:jvmTest --tests "org.example.project.scheduler.ruleline.*"`.
