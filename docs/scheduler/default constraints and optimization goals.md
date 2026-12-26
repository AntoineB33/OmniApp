# optimization goals

- **Screen breaks:** Those optimization goals have absolute priority over the next ones.
  - There must be as few i as possible where i=[s, s+1h], s has "intensive screen tasks" and i isn't overlapped by a continuous "away from screen and moving" or "sleep" stretch of 5 minutes. If they are, the necessary distance to extend i must be as low as possible.
  - There must be as few i as possible where i=[s, s+1h], s has "less intensive screen tasks" and i isn't overlapped by a continuous "away from screen and moving" or "sleep" stretch of 15 minutes, or by two separate continuous "away from screen and moving" or "sleep" stretches of 5 minutes. If they are, the necessary distance to extend i must be as low as possible.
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

- "sleep" from 22:50PM to 06:50AM, nowhere else.
- "sleep" → "relaxing without screen" [-1h, 0] at l where it is possible, with a bigger priority than optimization goals
- When a device of the account has the screen on → "screen" if not contradicting with user edit
- When a computer of the account has the screen on → "computer" if not contradicting with user edit
- When a phone of the account has the screen on → "phone" if not contradicting with user edit
- **Modes on by default:**
  - Mode "intensive screen tasks" → "intensive screen tasks"
  - mode "resting when locked" → "unlocked" or no "exhausting the eyes"
- **Modes off by default:**
  - Mode "less intensive screen tasks" → "less intensive screen tasks"
  - mode "not resting when unlocked" → ("computer" or "phone") and ("20s break" or "exhausting the eyes") or no ("computer" or "phone")
  - mode "looking 20 feet away when locked" → "computer" or "phone" or "looking 20 feet away"
  - mode "inactivity" → "inactivity"
  - mode "no break" → "no break"

# Default constraints on a task T

- T → no "inactivity".

# Default categories on a task T

- "on screen"
- Constraints of a task tree, for example:
        - task A 100% → no task B
        - task A 80% → no task B or task B 20%
        - task A >0% → "exhausting the eyes"