There is an infinite line over the set of real numbers, from −∞ on the left to ∞ on the right.

There is a 0-dimensional “now line” chip on the line that moves to the right, with a mathematically continuous movement. If the program was put to sleep, when it wakes up, the chip is at the position it would have been if it had moved continuously while the program was asleep.
There are different kinds of elements. A state of the line is a set of intervals each associated to an element type and a percentage. The same element type can't be present several times at the same position on the line. An element with 0% is considered absent.

Example of a state of the line:
- A at [$x_1$, $x_2$) 100%
- A at $x_2$ 50%
- B at $x_3$ 100%
- C at $x_1$ 100%

There are "element rules". In an element rules, there are two sides:
- The left side is a boolean expression manipulating element types and percentages.
- The right side is an expression with 
  - boolean operators "no", "and", "or",
  - intervals of elements with percentages,
  - algebraic constraints,
  - where it is possible, with a bigger priority than optimization goals. That means what in the elements proposed to satisfy the optimization goals are ignored when checking where "relaxing without screen" is allowed, and if it leads to placing something that contradicts with something proposed to satisfy the optimization goals, then the proposed schedule is invalid.
  The position of those intervals are relative to either the position p where the left side is met, or the l left edge (bound or unbound) of the largest continuous interval that meets the left side and includes p.

Priority order: no > and/& > or

Examples:
- A → B (meaning B 100%)
- A → no B (meaning B 0% as well)
- A → A or D and B and A and $p_b + p_a = 1$
- A & B → C 45% 3 units on the left
- A or B → C 2 units on the right of l or D 3 units on the left

The left bound of intervals applied from intervals relative to l in the "right side" of the element rule are open if the "right side" says it is open or if the intervals that match the "left side" exclude l.
Example: A → B [1, 2] at l, A at (0, 1] adds B at (1, 2]

A "mode rule" is the same as an element rule, but only applied at the position of the chip. The mode transitions are given externally.

Example:
- mode 1 → D 100% & E 100%

**Or tie-breaker:** If there is an "or" on the right side of the element rule, and that no optimization goals act as a tie-breaker, then:
- For a "mode rule", if what is on the chip already satisfies the right side, then it doesn't change it.
- Otherwise, the leftmost operand (leftmost in the expression) that can be chosen is chosen. The position that chooses first is the closest to 0, and the one to the right if two positions are equally close to 0.

  For this tie-breaker, $ε_n$ can be used as a positive number so small it must be insignificant, but not too small for it to be computable. It can vary between $n$ with context around so it stays insignificant. If the context around is a set of position 0.5, 0.8, 1, 1.2, then maybe the epsilon for right after 1 could be 0.01. The project must define what "insignificant" means.
  Example: "A → B or C", "B → E", "B → no E on (0, 1] of l", A on [0, 2]: B is at 0 and at 1 + $ε_1$, and C at (0, 1 + $ε_1$)U(1 + $ε_1$, 2]

  If the solver hits a chain of consecutive ε-steps so large it actually becomes significant, switch to $δ_n$ instead as a small value that is significant.

  The Or tie-breaker is overridden by optimization goals.


If an interval that stretches to +infinity must be placed at -infinity and vice versa, then it is placed on the whole line.

A set of rules that the program knows is impossible to satisfy is refused.
If the rules imply to put something at infinity, it is considered possible.
Some possible sets of rules are refused too, with an error message explaining the user where it goes wrong.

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

When the user defines a set of rules that makes it difficult for the two schedulers to satisfy those paces, then those two paces are modified accordingly. The default set of rules must abide by those two paces. If the big scheduler still can't satisfy the pace, then the calendar shows an error.
The two schedulers must be ultra optimized for the default scheduler rules. The open/closed interval bounds and 0D points are allowed because they are useful in some context (recorded user action on a device that cuts a screen break in a 0D point, a screen break placed as (now, now+5min] in "high eye-strain when screen on" mode, etc...). That means the user can theoretically do anything with those rules, but the ones we already know can be useful must be included in what the schedulers are ultra-optimized to solve correctly.

# Anticipating changes
Why a program to generate a script instead of the schedule directly? Because it allows the schedule to smoothly adapt to quasi-continuous changes that can probably happen.
Examples:
- the user adds a block of task A, the generated script may react by triggering a new run of both schedulers. The result is a generated script that could give instructions parameterized by the position of the block of task A if the user drags it with the mouse. As a result, if the user drags this block, instead of launching both schedulers repeatedly very fast, reacting to every new position of task A, it already knows what is the best schedule as the block moves.
- if the user starts dragging the bound of a block, the generated script launches both schedulers to get the perfect or very good schedule depending on the position of the bound around its current one.
Of course, it must not be an excuse to increase the cpu usage for little gain. This is only an option when q is high and the resources are high too, or when the parameterized schedule is actually easy to get.

**Example:** Let's say there are only tasks A and B, both with a presence ratio target evolution of 50%, and a minimum time target evolution of 1h. The line is initially empty, then gets filled by the best schedule, and the user is dragging a 1h block of A.
A → no B and A 100%
B → B 100%
No other constraints or optimization goals. Both optimization goals have a weight.
The app would easily end up with a generated script that guarantees the best possible schedule and doesn’t call the schedulers as long as the user just keeps dragging the block.


The "probability finder" program is used to find probability rules in the mode transitions pattern. This helps the rules generator be more performant with a low q.

# User edits
Edits from the user win over what is on the line. Mode rules win over user edits. The fewest older elements are changed (under a reasonable computation limit). If a result cannot be computed in reasonable time, the edit is refused and a pop-up tells the user that something is wrong with the rules. The project defines what "reasonable" is. For example:
"A → B 100% or C 100%"
A and B at [1, 2]
user edit: remove B at 1.5
Now A at [1, 2], B at [1, 1.5)U(1.5, 2] and C at 1.5


The line is computed from all the user's edits, kept in the order they were made, minus those the user decided to permanently delete.
Where edits contradict each other, directly or through the rules, the newer one wins.
An older edit gives way only where, and as long as, it contradicts newer ones: when that contradiction disappears, it applies again.
When a change on the line is due to element rules triggered by a user edit and has no other reasons to be there, then when this reason disappears, the change is removed. For example:
"A → B"
line empty
user edit 1: add A at 1
user edit 2: remove A at 1
Now the line only has a no A period.


Every calculation, except for the run of the rules generator, must be considered instantaneous for the state of the line. If the user does an edit that takes time to compute, then when done the state of the line is shown as if the edit was instantaneous. During the calculation, the display of the line doesn't stop and continues to update smoothly, then when it is complete it updates as if the calculation happened instantly. For example, the user changes a mode that must cut the element the chip was pushing forward, but it takes time. So the chip continues to push the element forward, and when the calculation is done, the element has a hole behind the chip as if it started to cut the element at the chip's position when the mode was changed.
For the rules generator however, when a new generated script is published, it is applied and doesn't revert the display. When the rules generator starts, it takes a snapshot of the current state of the line and the chip's position, and uses it to compute the generated script.

To not hit memory limits, information gets deteriorated or removed, starting from the most useless data. It can even deteriorate some features like the edit replay, in which case some pop-up windows can offer the user alternatives to avoid exceeding memory limits.


Each device recorded to have been using this account is associated with a period, to show in the timeline which was unlocked and when.
"user action" is at the now line chip if and only if the user is doing an action on a device logged in this account, or uses the "ping this time" button, which only places a "user action" at the current time.

Delays in syncing between devices can modify data retroactively. In this case, the app acts like it always got the info, and the project must define a conflict-resolution model.
Info is collected by the app as best as it can, within the limit of each platform.

The default q value is automatically adjusted for each device for the app to be lightweight most of the time.

# Expected result from a specific example
Here is an example with three tasks A, B and C, with the presence ratio target evolution as a constant, 10% for A and 45% for B and C, and every task has the minimum target evolution to 10 minutes constantly. The constraints are just no task can overlap another, and the whole timeline is clear.
It should be done in a way that the presence ratio targets are matched as much as possible in any windows. That means here starting with 10min of B, then 10min of C.
If the past already has tasks, in this specific context, we take the result without taking them into account, decide a window [x, inf) of it from the past tasks and place it at the now line.
