There is an infinite line over the set of real numbers, from −∞ on the left to ∞ on the right.

There is a 0-dimensional “now line” chip on the line that moves to the right, with a mathematically continuous movement. If the program was put to sleep, when it wakes up, the chip is at the position it would have been if it had moved continuously while the program was asleep.
There are different kinds of elements. A state of the line is a set of intervals each associated to an element type and a percentage. The same element type can't be present several times at the same position on the line. An element with 0% is considered absent.

Example of a state of the line:
- A at [$x_1$, $x_2$) 100%
- A at $x_2$ 50%
- B at $x_3$ 100%
- C at $x_1$ 100%

There are several modes, and only one is applied for one position of the chip on the line. Every bounded stretch of the line contains finitely many mode transitions. The mode transitions are given externally.

There are "element rules". In an element rules, there are two sides:
- The left side is a boolean expression manipulating element types and percentages.
- The right side is an expression with "and", "or" and intervals of elements with percentages. The position of those intervals are relative to either the position p where the left side is met, or the l left edge (bound or unbound) of the largest continuous interval that meets the left side and includes p.


Examples:
- A → B (meaning B 100%)
- A → no B (meaning B 0% as well)
- A → A or D and B and A and $p_b + p_a = 1$
- A & B → C 45% 3 units on the left
- A or B → C 2 units on the right of l or D 3 units on the left

The left bound of intervals applied from intervals relative to l in the "right side" of the element rule are open if the "right side" says it is open or if the intervals that match the "left side" exclude l.
Example: A -> B [1, 2] at l, A at (0, 1] adds B at (1, 2]

Formal syntax of a set of rules (E is an element or a boolean expression of elements):
- An element type is written between quotation marks, a name given by "N = E" or "given:" without them: `no "exhausting the eyes"` is "exhausting the eyes" 0%.
- "N = E" names E. An element without a percentage is >0% in a boolean expression and 100% on a right side. "no E" is E 0%, and not E when E is an expression of elements.
- "A ↔ B" is the two rules "A → B" and "B → A".
- Positions are written with p, l, durations and ±∞; ±∞ plus or minus a duration is ±∞. ±∞ is not a position of the line: written as a position, it stands for that end of the line, and what is placed there is placed at infinity. "E at x" is E at the position x, "E on I" is E at every position of the interval I, "no E on I" is E at no position of I, "E just before x" is met if E is at every position of some interval (y, x) with y < x. "E from x" is E at x and not E just before x.
- "E for ≥ d" is met at x if the largest continuous interval that meets E and includes x is at least d long. "end of E" is met at x if x is the right bound of a largest continuous interval that meets E. "−∞" is met only at p = −∞, the left end of the line.
- l(E, x) is the left edge of the largest continuous interval that meets E and includes x, or, when E is not at x but just before x, that ends at x. l alone is l(left side, p).
- On a right side: "first x ≥ a for R where C" is the smallest position x ≥ a where C is met and R can be chosen, R and C being written with x (+∞ if there is none; without "where C", only R is required). "let y = a;" names the position a. "if C then A else B" is A if C is met, B otherwise, A and B being right sides or positions. "nothing" places nothing. "R where possible" places R only at its positions where it can be chosen. R can be chosen when R, together with everything the rules then require because of it (for example a break's whole duration), can be on the line without breaking a rule and without removing what a generated script must not remove.
- The rules hold all at once: a rule reads the line that meets all of them, what the other rules place included, except that for each p it reads the line without what is there only because of its own right side for this p, directly or through other rules.
- "reserved: E" means the generated script places E only where the right side of a rule requires it, and a requirement that comes back to that E itself through the rules is not a reason.
- "kept: E" means the generated script never removes E.
- "start:" gives the state of the line at the absolute start of the program: what is under "user edit:" is added by user edits, what is under "not user edit:" is not.
- "given: N, K" names N, something the user gives, of kind K: "element types" (in a boolean expression, N is the "or" of them), "rules" (all of them are rules of the set), "periodic intervals" (intervals repeating with a period; "E on N" is E on each of them) or "goals".
- "minimize E" is the goal of having E on as little of the line as possible.
- What follows "//" on a line is a comment and is not part of the rules.
- "goals: G₁ ≫ G₂" means G₂ is only a tie-breaker of G₁, each goal being reached as much as possible. "(G₁, G₂)" groups goals whose order is not given.

The rules must be deterministic, giving the same result if the input, the program's logic and resources (memory, CPU, time...) are the same, with an exception on the optimization problems that can be using randomness.

**Or tie-breaker:** If there is an "or" on the right side of the element rule, and that no optimization goals act as a tie-breaker, then:
- For a "mode rule", if what is on the chip already satisfies the right side, then it doesn't change it.
- Otherwise, the leftmost operand (leftmost in the expression) that can be chosen is chosen. The position that chooses first is the closest to 0, and the one to the right if two positions are equally close to 0.

  For this tie-breaker, ε can be used as a positive number so small it must be insignificant in every context that is important for the scheduling. Two ε can have different values.
  Example: "A → B or C", "B → E", "B → no E on (0, 1] of l", A on [0, 2]: B is at 0 and at 1 + ε.

  If the solver hits a repeating cycle OR exceeds $N$ consecutive ε-steps at the same real coordinate, switch to δ as a small value but still significant.

  The or tie-breaker is overridden by optimization goals.


If an interval that stretches to +infinity must be placed at -infinity and vice versa, then it is placed on the whole line.

A "mode rule" is the same as an element rule, but can add or remove elements only at the position of the chip.

Example:
- mode 1 → D 100% & E 100%

A set of rules that is impossible to satisfy is refused. If the rules imply to put something at infinity, it is considered possible. Some possible sets of rules are refused too, as this problem is undecidable in general.

The state of the line can be modified only by the user, the mode rules, the "generated script", the memory limit managers and the syncing between devices.

The "rules generator" takes the current state of the line, the current generated script and the chip's position and produces a "generated script" to solve optimization problems and satisfy constraints.
A generated script must never:
- Change the left side of the chip.
- Remove elements added by the user. It can however remove elements indirectly added by the user through the rules, without removing the user-added elements themselves.
At the absolute start of the program, the generated script is only an instruction to run the rules generator once as soon as possible. The generated script is changed only when the generator finds a new one or the user edits it. If the generator is called to run again while it is already running, the previous run is cancelled and the new one starts.

The rules generator must be able to resume its run after a program sleep.

The "allocated resources quantity" hyperparameter q in [0, 1] balances between resource usage economy (0) and optimization problem-solving (1). When q is lower, then a rules generator run will be faster and use less CPU resources to solve the optimization problems, and the current generated script will trigger less frequently a new rules generator run. At 1, the generator uses all the time the pace allows finding the best arrangement.

# There are two schedulers.
- **Instantaneous scheduler.** Suppose $i_c = {now} U [c_{s0}, c_{e0}] U [c_{s1}, c_{e1}] U ...$, where $[c_{sn}, c_{en}]$ is the window on the timeline of the nth calendar open on the app, and $i_r = [now, now + 10s] U [c_{s0}, c_{e0} + 10s] U [c_{s1}, c_{e1} + 10s] U ...$. As soon as $i_c$ has a schedule that is obviously wrong or doesn't satisfy docs\scheduler\\, the instantaneous scheduler starts. When it runs, it almost instantly (less than 0.2s I'd say) publishes a generated script so that $i_r$ has a scheduler that is not obviously wrong and satisfies docs\scheduler\\. If the user zoomed out so much, or customized the constraints so that the big scheduler publishes something before the instantaneous scheduler could, then the instantaneous scheduler is cancelled.
- **Big scheduler.** When it runs, it has a minimum pace to schedule the future. It works on the schedule from now to infinity, depending on q.

The reason for this is that the goal is to get a good idea of what could be the schedule of the week instantly, while having a very optimized schedule as time passes, with a pace that keeps the app lightweight at every moment.

A run of the big scheduler is progressive: it publishes a series of generated scripts, each replacing the previous one, and ends after publishing the last one (or never ends if there is no last one). It has a minimum progressive pace. $t_{def}$ is initialized to $t_{start}$ + 10s, where $t_{start}$ is the moment the big scheduler starts, and when $t_{def}$ gets a value $t_{val}$ at $t_{real}$ in the wall-clock time, then at $t_{real}$ + 10s, $t_{def}$ is >= $t_{val}$ + 10min. If the program gets interrupted, this pace can be adjusted. The big scheduler doesn’t change the schedule in [now; $t_{def}$].

When the user defines a set of rules that makes it difficult for the two schedulers to satisfy those paces, then those two paces are modified accordingly. The default set of rules must abide by those two paces.
The two schedulers must be ultra optimized for the default scheduler rules.


# anticipating changes
Why a program to generate a script instead of the schedule directly? Because it allows the schedule to smoothly adapt to quasi-continuous changes that can probably happen.
Examples:
- the user adds a block of task A, the generated script may react by triggering a new run of both schedulers. The result is a generated script that could give instructions parameterized by the position of the block of task A if the user drags it with the mouse. As a result, if the user drags this block, instead of launching both schedulers in a rafal, reacting to every new position of task A, it already knows what is the best schedule as the block moves.
- if the user starts dragging the bound of a block, the generated script launches both schedulers to get the perfect or very good schedule depending on the position of the bound around its current one.
Of course, it must not be an excuse to increase the cpu usage for little gain. This is only an option when q is high and the resources are high too, or when the parameterized schedule is actually easy to get.

The "probability finder" program is used to find probability rules in the mode transitions pattern. This helps the rules generator be more performant with a low q.

# user edits
Edits from the user (including mode switches) win over what is on the line. The fewest older elements are changed. If a result cannot be computed in reasonable time, the edit is refused and a pop-up tells the user that something is wrong with the rules. For example:
"A → B 100% or C 100%"
A and B at [1, 2]
user edit: remove B at 1.5
Now A at [1, 2], B at [1, 1.5)U(1.5, 2] and C at 1.5.


The line is computed from all the user's edits, kept in the order they were made, minus those the user decided to permanently delete.
Where edits contradict each other, directly or through the rules, the newer one wins.
An older edit gives way only where, and as long as, it contradicts newer ones: when that contradiction disappears, it applies again.
When a change on the line is due to element rules triggered by a user edit and has no other reasons to be there, then when this reason disappears, the change is removed. For example:
"A → B"
line empty
user edit 1: add A at 1
user edit 2: remove A at 1
Now the line is empty again.


Every calculation, except for the run of the rules generator, must be considered instantaneous for the state of the line. If the user does an edit that takes time to compute, then when done the state of the line is shown as if the edit was instantaneous. During the calculation, the display of the line doesn't stop and continues to update smoothly, then when it is complete it updates as if the calculation happened instantly. For example, the user changes a mode that must cut the element the chip was pushing forward, but it takes time. So the chip continues to push the element forward, and when the calculation is done, the element has a hole behind the chip as if it started to cut the element at the chip's position when the mode was changed.
For the rules generator however, when a new generated script is published, it is applied and doesn't revert the display. When the rules generator starts, it takes a snapshot of the current state of the line and the chip's position, and uses it to compute the generated script.

To not hit memory limits, information gets deteriorated or removed, starting from the most useless data. It can even deteriorate some features like the edit replay, in which case some pop-up windows can offer the user alternatives to avoid exceeding memory limits.


Each device recorded to have been using this account is associated with a period, to show in the timeline which was unlocked and when.
"user action" is at the now line chip if and only if the user is doing an action on a device logged in this account, or uses the "ping this time" button, which only places a "user action" at the current time.

Delays in syncing between devices can modify data retroactively.
Info is collected by the app as best as it can, within the limit of each platform.

The default q value is automatically adjusted for each device for the app to be lightweight most of the time.

Elements placed in the timeline by the program at its first startup:
  - “inactivity” on (−∞, +∞)
  - "sleep", applying the current sleep frequency configuration in the whole timeline

If the app looks at the records of locks and unlocks of the device, and for each period no device associated with the account at that time was unlocked, there is a no "exhausting the eyes" period.
A device is associated with the account at t if there exist $t_a$ such that the device was logged to the account at $t_a > t$ and there is no $t_b$ such that the device was logged to another account at $t_b$ and $t < t_b < t_a$.

# Expected result from a specific example
Here is an example with three tasks A, B and C, with the presence ratio target evolution as a constant, 10% for A and 45% for B and C, and every task has the minimum target evolution to 10 minutes constantly. The constraints are just no task can overlap another, and the whole timeline is clear.
It should be done in a way that the presence ratio targets are matched as much as possible in any windows. That means here starting with 10min of B, then 10min of C.
If the past already has tasks, we take the result without taking them into account, decide a window [x, inf) of it from the past tasks and place it at the now line.
