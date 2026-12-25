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

# Constraints

- the placement of "sleep" has a higher priority than the constraints
- a point in time with a user action on a device also has "exhausting the eyes"
- mode "no break" → "no break"
- "no break" → "exhausting the eyes"

**Start of procedural description of the result:**

- **Find the smallest $s$:**
  - **Choosing i:** 
    - **Case 1:**
      - $triggers$ = the end of a continuous ("looking 20 feet away" or "sleep") stretch of at least 20s,
      - $obstacles$ = a continuous "looking 20 feet away" or "sleep" stretch of at least 20 seconds,
      - $spacing$ = 20 minutes,
      - $break title$ = "20s break",
      - $d$ = 20 seconds.
    - **Case 2:**
      - $triggers$ = the end of a continuous "5min break" stretch of at least 5 minutes or the end of a continuous no "exhausting the eyes" stretch of at least 15 minutes,
      - $obstacles$ = a continuous "5min break" stretch of at least 5 minutes or a continuous no "exhausting the eyes" stretch of at least 15 minutes,
      - $spacing$ = 1 hour,
      - $break title$ = "5min break",
      - $d$ = 5 minutes.
    - **Case 3:**
      - $triggers$ = the end of a continuous no "exhausting the eyes" stretch of at least 15 minutes,
      - $obstacles$ = a continuous no "exhausting the eyes" stretch of at least 15 minutes,
      - $spacing$ = 2 hours,
      - $break title$ = "15min break",
      - $d$ = 15 minutes.
  - For every i, where i is -infinity or anything in $triggers$ that doesn't have anything in $obstacles$ overlapping (i, i+$spacing$], $s$ is:
    - $\ge max(i+$spacing$, now)$,
    - as small as possible,
    - with a non-empty continuous (no $break title$) stretch starting from $s$, $s$ excluded,
    - a non-empty continuous $break title$ stretch is allowed from $s$ with $s$ excluded if necessary, with a bigger priority than the optimization goals.
    
    If no such $s$ exists, go back to choosing i.
  - $exclusion$ gets TRUE if $s$ needs to be excluded, FALSE otherwise.
  - If there is anything in $obstacles$ overlapping (i, $s$], go back to choosing i.
- **Roll back check:** This check ignores screen breaks placed by the constraints. If $exclusion$ is FALSE, $break title$ is not "20s break", and there is an $a \lt s$ where $n$ = (no "exhausting the eyes" and $break title$ is allowed with a bigger priority than the optimization goals) is true for every b such as $a \le b \lt s$, then:
  - $exclusion$ gets FALSE.
  - $s$ becomes $\ge \max(p, now)$ as small as possible where a non-empty continuous $break title$ stretch is allowed from $s$ with a bigger priority than the optimization goals and $s$ excluded if necessary. $p$ is the left bound of the largest continuous $n$ stretch ending at $s$. If $s=p$ and $p$ is excluded from the continuous $n$ stretch, then $s$ is excluded. $exclusion$ gets TRUE if $s$ is excluded.
- If this is the (Case, i) pair with the final lowest $s$, do the next steps, otherwise go back to choosing i. Tie-breakers: $exclusion$ = FALSE first, then longest $d$ first
- From $s$ to $s$+$d$ $break title$ appears everywhere it is allowed, with a bigger priority than the optimization goals, with $s$ excluded if $exclusion$.
- Repeat from the start of the procedural description.

**end of procedural description of the result**

- "20s break" → "looking 20 feet away"
- "looking 20 feet away" → no "exhausting the eyes"
- “5min break” → "looking 20 feet away"
- “15min break” → "looking 20 feet away"
- "sleep" → "looking 20 feet away"
- "1h before bed" → "looking 20 feet away"
- "sleep" → "1h before bed" [-1h, 0] at l where it is possible, with a bigger priority than optimization goals
- the three screen breaks, “1h before bed" and "sleep" are reserved to those rules: the scheduler can’t place them outside of those rules.
- "Inactivity" is where there is no task.
- Constraints of a task tree, for example:
        - task A 100% → no task B
        - task A 80% → no task B or task B 20%
        - task A >0% → "exhausting the eyes"
- When a computer of the account is unlocked → "computer"
- When a phone of the account is unlocked, but no computer of the account is unlocked → "phone"
- By default:
  - mode "not resting when unlocked" is off,
  - mode "looking 20 feet away when locked" is off,
  - mode "resting when locked" is on.
- Mode "unlocked so not resting" → ("computer" or "phone") and ("20s break" or "exhausting the eyes") or no ("computer" or "phone") and (no "exhausting the eyes")
- Mode "looking 20 feet away when locked" → "computer" or "phone" or "looking 20 feet away when locked"
- Mode "resting when locked" → "computer" or "phone" or no ("exhausting the eyes" or "looking 20 feet away when locked")
- Mode "inactivity" → "inactivity"