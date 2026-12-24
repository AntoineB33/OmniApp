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

- the placement of "sleep" has a higher priority than the constraints
- a point in time with a user action on a device also has "exhausting the eyes"
- a "20s break" -> "20s break" [0, 20s] at l where it is possible, with a bigger priority than optimization; if there is a $a$ where there is not "20s break" for every $b$ such as $a \le b \lt l+20s$, then a "20s break" is placed as close as possible to l at least 20s after it.
- a "5min break" -> "5min break" [0, 5min] at l where it is possible, with a bigger priority than optimization; if there is a $a$ where there is not "5min break" for every $b$ such as $a \le b \lt l+5min$, then a "5min break" is placed as close as possible to l at least 5min after it.
- a "15min break" -> "15min break" [0, 15min] at l where it is possible, with a bigger priority than optimization; if there is a $a$ where there is not "15min break" for every $b$ such as $a \le b \lt l+15min$, then a "15min break" is placed as close as possible to l at least 15min after it.
- when the app wakes up, the now line almost instantly catch up by advancing rapidly in mode "rest" -> no "exhausting the eyes".

**start of rules procedural description:**

- For every i, where i is -infinity or has "20s break" or "sleep" that doesn't have a continuous "20s break" or "sleep" stretch of 20 seconds overlapping (i, i+20min], a "20s break" appears at t, with t=max(i+20min, now).
- For every i, where i has "5min break" or is the end of a continuous no "exhausting the eyes" stretch of 15 minutes that doesn't have a continuous "5min break" stretch of 5 minutes or a continuous no "exhausting the eyes" stretch of 15 minutes overlapping (i, i+1h], a "5min break" appears at t, with t=max(i+1h, now).
- For every i, where i is the end of a continuous no "exhausting the eyes" stretch of 15 minutes that doesn't have a continuous no "exhausting the eyes" stretch of 15 minutes overlapping (i, i+2h], a "15min break" appears at t, with t=max(i+2h, now).
- Check to roll back: In the two previous rules, the 3 screen breaks placed at t must do the roll back, once per break to check. If there is an $a$ where no "exhausting the eyes" is true for every b such as $a \le b \lt t$, then the start of the break is $\max(p, now)$, excluded or not, with $p$ the start of this no "exhausting the eyes" period. The chip is excluded if in mode "rest". If a “15min break” ends up at a “5min break”, the “5min break” is removed.

**end of rules procedural description:**

- "20s break" → no "exhausting the eyes"
- “5min break” -> no "exhausting the eyes"
- “15min break” -> no "exhausting the eyes"
- "sleep" -> no "exhausting the eyes"
- "1h before bed" -> no "exhausting the eyes"
- "sleep" -> "1h before bed" [-1h, 0] at l where it is possible, with a bigger priority than optimization goals
- the three screen breaks, “1h before bed" and "sleep" are reserved to those rules: the scheduler can’t place them outside of those rules.
- "Inactivity" is where there is no task.
- constraints of a task tree, for example:
        - task A 100% -> no task B
        - task A 
        - task A 80% -> no task B or task B 20%
        - task A >0% -> "exhausting the eyes"