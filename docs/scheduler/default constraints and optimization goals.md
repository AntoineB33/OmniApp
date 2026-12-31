Those constraints and optimization goals are the default ones.
Any change of those set of rules and goals from real life contexts must naturally be included in what the two schedulers are able to solve efficiently.

# Constraints
- "sleep" from 22:50 to 06:50, nowhere else. Other options allow customizing it easily depending on life constraints or other contexts.
- "sleep" → "relaxing without screen" [-1h, 0] at l where it is possible, with a bigger priority than optimization goals.
- "sleep" → no "task"
- "eye-strain" ↔ "high eye-strain" or "light eye-strain"
- "eye rest and moving" → no "eye-strain"
- "high eye-strain" → no "light eye-strain"
- When a device of the account has the screen on → "screen on" (but can be edited later by the user)
- When a computer of the account has the screen on → "computer"
- When a phone of the account has the screen on → "phone" (can be useful information on the calendar)
- User action on a device of the account → "high eye-strain" (but a mode rule wins over it)
- **Modes on by default:**
  - Mode "high eye-strain when screen on" → "high eye-strain" or no "screen on"
- **Modes off by default:** Some combination of modes are impossible.
  - Mode "reading a book" → "high eye-strain"
  - Mode "light eye-strain when screen on" → "light eye-strain" or no "screen on"
  - Mode "light eye-strain" → "light eye-strain"
  - mode "inactivity" → no "task"

# optimization goals
All those optimization goals are using the minimum window discrepancy criterion.
- **Eye breaks:** Those optimization goals have absolute priority over the next ones.
  - There must be as few i as possible where i=[s, s+1h], s has "high eye-strain" and i isn't overlapped by a continuous "eye rest and moving" or "sleep" stretch of 5 minutes. If they are, the necessary distance to extend i must be as low as possible.
  - There must be as few i as possible where i=[s, s+2h], s has "light eye-strain" and i isn't overlapped by a continuous "eye rest and moving" or "sleep" stretch of 15 minutes, or by two separate continuous "eye rest and moving" or "sleep" stretches of 5 minutes. If they are, the necessary distance to extend i must be as low as possible.
  - In an interval i with "sleep" at both bounds and "eye-strain" inside, $s$ the first time with "eye-strain" and $e$ the last time with "eye-strain". A continuous "15 squeeze-blinks" stretch of 90 seconds must be placed n=3 times, each time at the start of an interval that has no "eye-strain", has "eye-strain" at or on the left of the left bound, and is at least 90s long. Each of the n "15 squeeze-blinks" stretches must be as distant from the others, $s$ and $p$ as much as possible. n is adjusted so that an interval in i without "15 squeeze-blinks" stays between 3 and 8 hours.
- Minimize periods with no "task" as much as possible. This optimization goal has absolute priority over the next ones.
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

# Default constraints on a task T
- T → no "relaxing without screen"

# Default categories on a task T
- "high eye-strain"
- "task"

# Default vocal messages
- "eye rest and moving" has a warning 30 seconds beforehand
- "15 squeeze-blinks" is 2s of open eyes, then 2s of closed eyes, then 2s of firmly closed eyes. There is a different sound for the start of each of the three steps. The sound for the start of the first step rings at the end.