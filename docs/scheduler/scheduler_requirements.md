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
- The left side is a boolean expression manipulating element types and percentages. Any sub-expression may be constrained by the duration of the maximal continuous interval that meets that sub-expression (e.g., `(A 100%, duration >= 15min)`). The left side may also include window predicates checking whether an (optionally duration-constrained) expression is present or absent in an interval relative to `p`, `l`, `r`, or `now` (the current position of the chip) — where an interval is "present" in a window if at least one of its points lies in that window. A window predicate may optionally exclude intervals placed by the same rule instance so that redirected placements inside the checked window remain justified rather than self-canceling.
- The right side is an expression built from:
  - `"and"`, `"or"`, and intervals of elements with percentages, positioned relative to `p` (a position where the left side is met), `l` (the left edge, bound or unbound, of the maximal continuous interval `i` containing `p`), `r` (the right edge, bound or unbound, of `i`), or `now`.
  - Domain and non-contradiction clipping: a right-side interval (or rule) may be restricted to a domain such as `[now, +∞)` and/or marked `where non-contradicting user edits`. When clipped, the element is placed only on the points of the target interval inside the domain that do not contradict user edits, rather than altering the left-side elements or refusing the edit.
  - Earliest-valid placement (`first t >= anchor where condition: ...`): places an element interval starting at the leftmost position `t` (closest from the right) at or after one or more lower bounds (e.g., `max(r + 20min, now)`), such that `t` and the placed interval (respecting its duration constraint) satisfy the stated condition and do not contradict user edits. If no such position `t` exists, nothing is placed.
  - Conditional branching (`let t = ...; if expr at t then ... else ...`): evaluates a candidate position `t`, tests whether a boolean expression `expr` holds at `t`, and may reference `l(expr, t)` or `r(expr, t)` (the left or right edge of the maximal continuous interval of `expr` containing `t`) in the resulting placement.

Element types may also have:
- Duration constraints specifying the exact or minimum length of every maximal continuous interval of that element.
- Placement restrictions specifying that the element cannot be placed by the generated script outside of a designated set of element rules (it may still be placed by user edits, mode rules, or those designated rules).

Examples:
- A → B 100%
- A → B 0%
- A & B → C 45% 3 units on the left
- A or B → C 100% 2 units on the right of l or D 100% 3 units on the left
- A 100% & no (A 100%) in (r, r + 10min) → first t >= max(r + 10min, now) where valid: A 100% on [t, t + 1min)

The rules must be deterministic, giving the same result if the input, the program's logic and resources (memory, CPU, time...) are the same, with an exception on the optimization problems that can be using randomness.
If there is an "or" on the right side of the element rule, and that no optimization goals act as a tie-breaker, the leftmost operand (leftmost in the expression) that can be chosen is chosen. Earliest-valid placement (`first t >= ...`) is always deterministic and is not overridden by optimization goals. The position that chooses first is the closest to 0, and the one to the right if two positions are equally close to 0. If the solver hits a repeating cycle OR exceeds $N$ consecutive $\varepsilon$-steps at the same real coordinate, switch to small interval lengths chosen from the context.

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
- Place elements with a placement restriction outside the rules designated to place them.
At the absolute start of the program, the generated script is only an instruction to run the rules generator once as soon as possible. The generated script is changed only when the generator finds a new one or the user edits it. If the generator is called to run again while it is already running, the previous run is cancelled and the new one starts.

The rules generator must be able to resume its run after a program sleep.

The "allocated resources quantity" hyperparameter q in [0, 1] balances between resource usage economy (0) and optimization problem-solving (1). When q is lower, then a rules generator run will be faster and use less CPU resources to solve the optimization problems, and the current generated script will trigger less frequently a new rules generator run. At 1, the generator uses all the time the pace allows finding the best arrangement.

There are two schedulers.
- Instantaneous scheduler. When it runs, it almost instantly publishes a generated script, so that [now, now + 10s] and all the currently displayed parts of the timeline have a schedule that satisfy all the constraints, and doesn't appear obviously wrong regarding the optimization goals. It runs whenever [now, now + 10s] or a displayed part of the scheduler hasn't a schedule that is not obvious wrong. The instantaneous scheduler isn't triggered by the generated script.
- Big scheduler. When it runs, it has a minimum pace to schedule the future. It works on the schedule from now to infinity, depending on q.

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


- "no computer unlocked" at now line chip if no computer logged in this account is unlocked
- "no phone unlocked" at now line chip if no phone logged in this account is unlocked
- "not on computer" at now line chip if every computer logged in this account that is unlocked is in mode "the user left", or if 20s break is due
- "not on phone" at now line chip if every phone logged in this account that is unlocked is in mode "the user left", or if 20s break is due

