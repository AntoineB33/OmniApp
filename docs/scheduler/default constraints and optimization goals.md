# optimization goals
All those optimization goals are using the minimum window discrepancy criterion.
- **Screen breaks:** Those optimization goals have absolute priority over the next ones.
  - There must be as few i as possible where i=[s, s+1h], s has "intensive screen tasks" and i isn't overlapped by a continuous "away from screen and moving" or "sleep" stretch of 5 minutes. If they are, the necessary distance to extend i must be as low as possible.
  - There must be as few i as possible where i=[s, s+2h], s has "less intensive screen tasks" and i isn't overlapped by a continuous "away from screen and moving" or "sleep" stretch of 15 minutes, or by two separate continuous "away from screen and moving" or "sleep" stretches of 5 minutes. If they are, the necessary distance to extend i must be as low as possible.
- Minimize periods with no task as much as possible. This optimization goal has absolute priority over the next ones.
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

- "sleep" from 22:50PM to 06:50AM, nowhere else. Other options allow customizing it easily depending on life constraints or other contexts.
- "sleep" → "relaxing without screen" [-1h, 0] at l where it is possible, with a bigger priority than optimization goals. That means what in the elements proposed to satisfy the optimization goals are ignored when checking where "relaxing without screen" is allowed, and if it leads to placing something that contradicts with something proposed to satisfy the optimization goals, then the proposed schedule is invalid.
- "sleep" → no task
- "away from screen and moving" → no ("intensive screen tasks" or "less intensive screen tasks")
- "intensive screen tasks" → no "less intensive screen tasks"
- When a device of the account has the screen on → "screen on" (but can be edited later by the user)
- When a computer of the account has the screen on → "computer"
- When a phone of the account has the screen on → "phone" (can be useful information on the calendar)
- User action on a device of the account → "intensive screen tasks" (but a mode rule wins over it)
- **Modes on by default:**
  - Mode "intensive screen tasks when screen on" → "intensive screen tasks" or no "screen on"
- **Modes off by default:** Some combination of modes are impossible.
  - Mode "reading a book" → "intensive screen tasks"
  - Mode "less intensive screen tasks when screen on" → "less intensive screen tasks" or no "screen on"
  - Mode "less intensive screen tasks" → "less intensive screen tasks"
  - mode "inactivity" → no task

# Default constraints on a task T
- T → no "relaxing without screen"

# Default categories on a task T
- "intensive screen tasks" ("intensive screen tasks" element -> "intensive screen tasks")
