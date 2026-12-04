# optimization goals

- Minimize "inactivity" as much as possible. This optimization goal has absolute priority over the next ones.
- Reach the presence ratio targets as much as possible.
- Reach the minimum time targets as much as possible.

constraints:
- ("no computer unlocked" or "not on computer”) and ("no phone unlocked" or "not on phone") <-> "no screen"
- a "20s break" lasts 20 seconds
- a "5min break" lasts 5 minutes
- a "15min break" lasts 15 minutes
- For every i, where i is -infinity or the end of a continuous "20s break" stretch of 20 seconds that doesn't have a continuous "20s break" stretch of 20 seconds overlapping (i, i+20min], a "20s break" appears at t, where t is from the right as close as possible to i at least 20 minutes after it, verifies not ("no computer unlocked" and "no phone unlocked”).
- For every i, where i is the end of a continuous "5min break" stretch of 5 minutes or a continuous "no screen" stretch of 15 minutes that doesn't have a continuous "5min break" stretch of 5 minutes or a continuous "no screen" stretch of 15 minutes overlapping (i, i+1h], a "5min break" appears at t, where t is from the right as close as possible to i at least 1 hour after it.
- For every i, where i is the end of a continuous “no screen” stretch of 15 minutes that doesn't have a continuous "no screen" stretch of 15 minutes overlapping (i, i+2h], a "15min break" appears at t, where t is from the right as close as possible to $i$ at least 2 hours after it.
- Check to roll back: In the two previous rules, the 5 or 15 minute break placed at t must check one thing, once per break to check. If there is an $a$ where ("no computer unlocked" and "no phone unlocked") is true for every b such as a <= b < t, then the first position p of the break is from the right as close as possible to the start of this period.
  If it is a “5min break”:
  - If there is an $a$ where ("no computer unlocked" and "no phone unlocked") is true for every b such as a <= b < p, then the now line is excluded from the “5min break”.
  - If a “15min break” ends up at p with those rules, then the “5min break” is canceled.
- “sleep”  -> “no screen”
- "20s break" → "not on computer” and “not on phone”
- “5min break” -> “no screen”
- “15min break” -> “no screen”
- "1h before bed" -> “no screen”
- "sleep" -> "1h before bed" -1h at l where it is possible
- the three screen breaks, “1h before bed" and "sleep" are reserved to those rules: the scheduler can’t place them outside of those rules.
- "Inactivity" is where there is no task.
- constraints of a task tree, for example:
        - task A 100% -> no task B
        - task A 80% -> no task B or task B 20%
        - task A >0% -> no "no screen"
- start:
  - "no computer unlocked", "no phone unlocked" and “inactivity” on (−∞, +∞)
  - "sleep", with a user edit level of winning, planning by a sophisticated formula to infinity

