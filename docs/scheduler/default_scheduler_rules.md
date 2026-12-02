# optimization goals

- Minimize "inactivity" as much as possible. This optimization goal has absolute priority over the next ones.
- Reach the presence ratio targets as much as possible.
- Reach the minimum time targets as much as possible.

constraints:
- ("no computer unlocked" or "not on computer”) and ("no phone unlocked" or "not on phone") -> "no screen"
- a "20s break" lasts 20 seconds
- a "5min break" lasts 5 minutes
- a "15min break" lasts 15 minutes
- For every i, where i is -infinity or the end of a "20s break" that doesn't have a continuous "20s break" stretch of 20s overlapping (i, i+20min), a "20s break" appears at t, where t is from the right as close as possible to i at least 20 minutes after it, verifies not ("no computer unlocked" and "no phone unlocked”).
- For every i, where i is the end of a "5min break" or 15 minutes of "no screen" that doesn't have a continuous "5min break" stretch of 5 minutes or a continous "no screen" stretch of 15 minutes overlapping (i, i+1h), a "5min break" appears at t, where t is from the right as close as possible to i at least 1 hour after it.
- For every i, where i is the end of a "15min break" or 15 minutes of “no screen” that doesn't have a continuous "no screen" stretch of 15 minutes overlapping (i, i+2h), a "15min break" appears at t, where t is from the right as close as possible to i at least 2 hours after it.
- in the two previous rules, the 5 or 15 minute break placed at t must check one thing. If at t or $t - \epsilon$ there is a ("no computer unlocked" and "no phone unlocked") period, then the first position p of the break is from the right as close as possible to the start of this period.
  - If it is a 5min break and $p - \epsilon$ is in ("no computer unlocked" and "no phone unlocked”), then the 5min break is cancelled.
  - If p is in a 5min break and 15min break, the 5min break is cancelled where it is possible.
  The check from the two previous rules must not be done again there.
- “sleep”  -> “no screen”
- "20s break" → "no screen"
- “5min break” -> “no screen”
- “15min break” -> “no screen”
- "1h before bed" -> “no screen”
- "sleep" -> "1h before bed" -1h at l where it is possible
- the three screen breaks, “1h before bed" and "sleep" are reserved to those rules: the scheduler can’t place them outside of those rules.
- constraints of a task tree, for example:
        - task A 100% -> no task B
        - task A 80% -> no task B or task B 20%
        - task A >0% -> no "no screen"
- at startup, "no screen" and "inactivity" at (-infinity, infinity) and periodic "sleep" periods