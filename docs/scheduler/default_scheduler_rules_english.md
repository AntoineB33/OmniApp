# optimization goals

- Minimize "inactivity" as much as possible. This optimization goal has absolute priority over the next ones.
- Reach the presence ratio targets as much as possible.
- Reach the minimum time targets as much as possible.

**example of optimization goals benefitting the ultra-optimization:**
- A with presence ratio target evolution:

  $$
  p_a = \begin{cases}
  0.8 - \frac{t}{4} & \text{if } t < a \\
  0.1 & \text{otherwise}
  \end{cases}
  $$
- B with presence ratio target evolution $p_b = |\cos(t^2)|$
...

# constraints

- "sleep" can't be removed
- a point in time with a user action on a device also has "exhausting the eyes"
- a "20s break" lasts 20 seconds
- a "5min break" lasts 5 minutes
- a "15min break" lasts 15 minutes

**start of rules procedural description:**

- For every i, where i is -infinity or the end of a continuous "20s break" or "sleep" stretch of 20 seconds that doesn't have a continuous "20s break" or "sleep" stretch of 20 seconds overlapping (i, i+20min], a "20s break" appears at t, where t is as close as possible to i at least 20 minutes after it.
- For every i, where i is the end of a continuous "5min break" stretch of 5 minutes or a continuous no "exhausting the eyes" stretch of 15 minutes that doesn't have a continuous "5min break" stretch of 5 minutes or a continuous no "exhausting the eyes" stretch of 15 minutes overlapping (i, i+1h], a "5min break" appears at t, where t is from the right as close as possible to i at least 1 hour after it.
- For every i, where i is the end of a continuous no "exhausting the eyes" stretch of 15 minutes that doesn't have a continuous no "exhausting the eyes" stretch of 15 minutes overlapping (i, i+2h], a "15min break" appears at t, where t is from the right as close as possible to $i$ at least 2 hours after it.
- Check to roll back: In the two previous rules, the 5 or 15 minute break placed at t must do the roll back, once per break to check. If there is an $a$ where no "exhausting the eyes" is true for every b such as $a \le b \lt t$, then the break starts at the start of this no "exhausting the eyes" period. $p$ is the start of the break, excluded or not.
  If it is a “5min break”:
  - If there is an $a$ where no "exhausting the eyes" is true for every b such as $a \le b \lt p$, then the now line is excluded from the “5min break”.
  - If a “15min break” ends up at $p$, then the “5min break” is canceled.

**end of rules procedural description:**

- "20s break" → no "exhausting the eyes"
- “5min break” -> no "exhausting the eyes"
- “15min break” -> no "exhausting the eyes"
- "sleep" -> no "exhausting the eyes"
- "1h before bed" -> no "exhausting the eyes"
- "sleep" -> "1h before bed" -1h at l where it is possible
- the three screen breaks, “1h before bed" and "sleep" are reserved to those rules: the scheduler can’t place them outside of those rules.
- "Inactivity" is where there is no task.
- constraints of a task tree, for example:
        - task A 100% -> no task B
        - task A 
        - task A 80% -> no task B or task B 20%
        - task A >0% -> "exhausting the eyes"