There is an infinite line from −∞ on the left to ∞ on the right.

There is a 0-dimensional chip on the line that moves to the right, with a mathematically continuous movement. If the program was put to sleep, when it wakes up, the chip is at the position it would have been if it had moved continuously while the program was asleep.
There are different kinds of elements. A state of the line is a set of intervals each associated to an element type and a percentage. The same element type can't be present several times at the same position on the line. An element with 0% is considered absent.

Example of a state of the line:
- A at [$x_1$, $x_2$) 100%
- A at $x_2$ 50%
- B at $x_3$ 100%
- C at $x_1$ 100%

There are several modes, and only one is applied for one position of the chip on the line. Every bounded stretch of the line contains finitely many mode transitions. The mode transitions are given externally.

There are "percentage rules". Each element have a set of possible percentages with conditions. The conditions describe the specific elements that can be present at the same position on the line, and their percentages.

Examples:
A is always 100%
B can be:
- 100%
- 20% with other elements that have a total sum of 80%
C can be:
- 100%
- 80% with only B

There are "element rules". In an element rule, there are two sides:
- The left side is a boolean expression manipulating element types, percentages and the length of the interval.
- The right side is an expression built from `and`, `or`, intervals of elements with percentages, earliest-position placements, and read-only conditional checks.

Positions of intervals and bounds on the right side can be relative to:
- `p`: the position where the left side is met.
- `l`: the left edge (bound or unbound) of the largest continuous interval that meets the left side and includes `p`.
- `r`: the right edge (bound or unbound) of that same interval.
- `now`: the current position of the chip.
- `l(E, t)` or `r(E, t)`: the left or right edge (bound or unbound) of the largest continuous interval that meets boolean expression `E` and includes position `t`.

The right side supports the following constructs:
- **Interval placement:** `E P% on I` (or `at pos`), placing element `E` at percentage `P%` across interval `I` (or at position `pos`).
- **Chip scoping:** Prefixing the right side with `on [now, +∞)` restricts all placements of the rule to positions >= `now`; any portion of a placed interval to the left of `now` is clipped rather than causing a contradiction.
- **Earliest-position placement:** `at earliest t >= B [where G(t)] : R(t)` (or `let t0 = earliest t >= B [where G(t)] : ...`) selects the smallest position `t` >= `B` (approaching from the right, using `x + ε` when the first position after an excluded bound `x` is needed) such that the read-only guard `G(t)` holds at `t` and placing `R(t)` is valid. `B` may be a `max(...)` of multiple lower bounds, meaning `t` must satisfy all of them simultaneously.
- **Read-only guards and conditionals:** `where G(t)` and `if G(t) then R1 else R2` evaluate boolean expression `G` at position `t` against the current state of the line without adding or removing elements to force `G` to be true or false.
- **Defeasible placement (`unless contradicted by user edits`):** By default, element rules are hard constraints. A rule (or right-side clause) marked `unless contradicted by user edits` yields to user edits without invalidating the left side or causing a refusal:
  - For an interval placement, it applies pointwise at every position of the target interval where it does not contradict user edits.
  - For an earliest-position placement, `t` must be chosen so that `R(t)` (including any hard rules it triggers) does not contradict user edits; if no such `t` exists, nothing is placed.
  - Unlike `or`, optimization goals cannot override a defeasible rule where no user edit contradicts it.

Examples:
- A → B 100%
- A → B 0%
- A & B → C 45% 3 units on the left
- A or B → C 100% 2 units on the right of l or D 100% 3 units on the left
- A [length >= 10] → on [now, +∞), unless contradicted by user edits: at earliest t >= max(r + 5, now) where not B : C 100% on [t, t + 1)

There are also "scheduler placement restrictions", which list element types that the rules generator (and its generated scripts) cannot place on the line except where required by an element rule. User edits and mode rules may still place these elements freely.

Example:
- scheduler-restricted: X, Y

The rules must be deterministic, giving the same result if the input, the program's logic and resources (memory, CPU, time...) are the same, with an exception on the optimization problems that can be using randomness.
If there is an "or" on the right side of the element rule, and that no optimization goals act as a tie-breaker, the leftmost operand (leftmost in the expression) that can be chosen is chosen. The position that chooses first is the closest to 0, and the one to the right if two positions are equally close to 0. If the solver hits a repeating cycle OR exceeds $N$ consecutive $\varepsilon$-steps at the same real coordinate, switch to small interval lengths chosen from the context.

A position is a real number x or x + kε, with k a non-zero integer and ε an infinitely small positive distance: x + ε is after x and before every real number greater than x. When a rule needs the first position after x, it uses x + ε.
Example: "A → B or C", "B → E", "B → no E on (0, 1] of l", A on [0, 2]: B is at 0 and at 1 + ε.

If an interval that stretches to +infinity must be placed at -infinity and vice versa, then it is placed on the whole line.

A "mode rule" is the same as an element rule, but can add or remove elements only at the position of the chip.

Example:
- mode 1 → D 100% & E 100%

A set of rules that is impossible to satisfy is refused. If the rules imply to put something at infinity, it is considered possible. Some possible sets of rules are refused too, as this problem is undecidable in general.

The state of the line can be modified only by the user, the mode rules, the "generated script" and the memory limit managers.

The "rules generator" takes the current state of the line and the chip's position and produces a "generated script" to solve optimization problems and satisfy constraints.
A generated script must never:
- Change the left side of the chip.
- Remove elements added by the user. It can however remove elements indirectly added by the user through the rules, without removing the user-added elements themselves.
At the absolute start of the program, the generated script is only an instruction to run the rules generator once as soon as possible. The generated script is changed only when the generator finds a new one or the user or the generated script itself edits it. If the generator is called to run again while it is already running, the previous run is cancelled and the new one starts.

The rules generator must be able to resume its run after a program sleep.

The "allocated resources quantity" hyperparameter q in [0, 1] balances between resource usage economy (0) and optimization problem-solving (1). When q is lower, then a rules generator run will be faster and use less CPU resources to solve the optimization problems, and the current generated script will trigger less frequently a new rules generator run. At 1, the generator uses all the time the pace allows finding the best arrangement.

There are two schedulers.
- Instantaneous scheduler. When it runs, it almost instantly gives a schedule for [now, now + 10s] and all the currently displayed parts of the timeline. The schedule must satisfy all the constraints, and must not appear obviously wrong regarding the optimization goals.
- Big scheduler. When it runs, it has a minimum pace to schedule the future.

A run of the big scheduler is progressive: it publishes a series of generated scripts, each replacing the previous one, and ends after publishing the last one (or never ends if there is no last one). It has a minimum progressive pace. $t_{def}$ is initialized to $t_{start}$ + 10s, where $t_{start}$ is the moment the big scheduler starts, and when $t_{def}$ gets a value $t_{val}$ at $t_{real}$ in the wall-clock time, then at $t_{real}$ + 10s, $t_{def}$ is >= $t_{val}$ + 10min. If the program gets interrupted, this pace can be adjusted. The big scheduler doesn’t change the schedule in [now; $t_{def}$].
To satisfy this pace, the generator can look at the current generated script.

When the user defines a set of rules that makes it difficult for the two schedulers to satisfy those paces, then those two paces are modified accordingly. The set of rules described in docs\scheduler\default_scheduler_rules.md must abide by those two paces.
The two schedulers must be ultra optimized for the default scheduler rules.

The "probability finder" program is used to find probability rules in the mode transitions pattern. This helps the rules generator be more performant with a low q.

Edits from the user (including mode switches) win over what is on the line. The fewest older elements are changed. If a result cannot be computed in reasonable time, the edit is refused. For example:
"A → B 100% or C 100%"
A and B at [1, 2]
user edit: remove B at 1.5
Now A at [1, 2], B at [1, 1.5)U(1.5, 2] and C at 1.5.


The line is computed from all the user's edits, kept in the order they were made.
Where edits contradict each other, directly or through the rules, the newer one wins.
An older edit gives way only where, and as long as, it contradicts newer ones: when that contradiction disappears, it applies again.
When a change on the line is due to element rules triggered by a user edit and has no other reasons to be there, then when this reason disappears, the change is removed. For example:
"A → B"
line empty
user edit 1: add A at 1
user edit 2: remove A at 1
Now the line is empty again.


Every calculation, except for the run of the rules generator, must be considered instantaneous for the state of the line. If the user does an edit that takes time to compute, then when done the state of the line is shown as if the edit was instantaneous. During the calculation, the display of the line doesn't stop and continues to update smoothly, then when it is complete it updates as if the calculation happened instantly. For example, the user changes a mode that must cut the element the chip was pushing forward, but it takes time. So the chip continues to push the element forward, and when the calculation is done, the element has a hole behind the chip as if it started to cut the element at the chip's position when the mode was changed.
For the rules generator however, when a new generated script is published, it is applied and doesn't revert the display. When the rules generator starts, it takes a snapshot of the current state of the line and the chip's position, and uses it to compute the generated script. That means that if it returns a new script, it could be that the current state already disrupts the new plans so much that the new script instantly triggers a new run.

To not hit memory limits, the most useless information gets deteriorated or removed. It can deteriorate some features like the edit replay.
