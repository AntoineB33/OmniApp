# Scheduler score definition

`docs/scheduler/scheduler requirements.md` asks for "the best possible score for the two optimization criteria" without
defining the score, and leaves the definition to the implementation. This document is that definition. It adds no
requirement: it only fixes what "best" means. Every § below names a section of `docs/scheduler/scheduler requirements.md`.

**Implemented in part (2026-11-08).** `ScoreModel` now scores each task's own compensation length $\lambda_i$, the
rare tasks discounted over their own $\tau_i$ (and $\Theta$ over the ordinary ones), and reads each task's past back to
$4 \max \lambda_i$ (still under the 90-day cap of § *How far back*). Not yet: the maximum execution time, the
formulas (each needs a field of the task the account does not hold yet), the rare tasks placed on the
cycle in closed form, and the past beyond the cap. line_manager's score (`tests/cross_score_cases.py` there) agrees with
`ScoreModel` within 0.7 % on 60 cases with tasks from 20 minutes to 1100 hours of period.

## Notation

* All times are in minutes. $x$ is the $now line$ and $m$ its mode.
* $R(t)$ is the rule state input in force at instant $t$. *(2026-12-19)* **The targets along the timeline are one
  evolution** — `docs/scheduler/scheduler requirements.md` § *expected result from a specific example* speaks of the
  "presence ratio target evolution" and asks for the targets to be matched "as much as possible in any windows": a
  window's target is the evolution integrated over it (`ScoreModel.Evolution`, a moving stretch sampled in steps), and
  the fill is one search under it. Until then each stretch was decided under the state in force there alone, a new state
  catching up on the past; the requirements dropped that rule on 2026-11-12 and now forbid the catch-up.
* For each task $i$: priority $P_i \ge 0$, minimum execution time $M_i$, maximum execution time $X_i$ ($\infty$ by
  default, never below $M_i$: a rule state with $X_i < M_i$ is refused where it is entered), resilience $r_{i,k}$ to
  each kind $k$, and quantities by a date (§ *Quantities by a date*).
  The nominal share is $\pi_i = P_i / \sum_j P_j$ (uniform over all tasks if every priority is 0).
* **Formulas** *(2026-11-07)*. A target ratio, minimum or maximum execution time given as a formula of the position
  on the timeline is read like every other quantity of the rule state: the decision at $t$ uses its value at $t$, as
  if that value held at all times, past included. That is the requirement's "the result on $(0, \infty)$ is the same
  as if $r$ were $r_2$ at all times", and a linear formula is the same with infinitesimal steps (§ *The schedule the
  rules give*).
* The environment at instant $t$ is the set of restrictive periods covering it, the pre-placed tasks, and the
  three dynamic restrictive periods as placed for $(x, m)$. The **multiplier** of task $i$ at $t$ is
  $\mu_i(t) = \prod_k r_{i,k}$ over the kinds $k$ covering $t$. Inside a pre-placed task of task $a$,
  $\mu_a(t) = 1$ and $\mu_i(t) = 0$ for $i \ne a$. Inside a pre-placed block owned by no task, $\mu_i(t) = 0$ for
  every $i$.
* $t$ is **schedulable** when $\mu_i(t) > 0$ for at least one task. The **schedulable clock** $u(t)$ is the
  schedulable time elapsed up to $t$. Every duration and distance below is measured on this clock, so a stretch
  where no task may run (a night, a 20s period) is transparent to the score: it neither discounts, nor forgets,
  nor separates.
* $\sigma(t)$ is the task scheduled at $t$: none where $t$ is not schedulable, and none where the continuation
  leaves schedulable time to **nobody** — which it does only where no task may run *(2026-11-18, user rule: "The deep
  search is worse than the instant schedule. Fix it.")*: the instant schedule never leaves time to nobody where a task
  may, and a search allowed to did so wherever every candidate would overshoot its own small lag by its minimum.
* $\tau_i = \max(M_i, 1) / \pi_i$ is **the smallest window in which task $i$ can get one slot of its minimum
  execution time at its share** (§ *Priority, Granularity and Compensation*: the window must be as small as
  possible while still allowing the minimum execution time). It is also the task's **period**: at its share, one
  panel of its minimum every $\tau_i$. A task with $\pi_i = 0$ takes $\Theta$.
* **Rare tasks** *(2026-11-07)*. $H = 168\text{h}$ is the longest the search plans ahead (§ *The rules repeat*). A
  task with $\tau_i > H$ is **rare**: its next panel can be further than anything the search lays out (a panel
  every few years). Every other task is **ordinary**.
  $\Theta = \max \tau_i$ over the ordinary tasks with $\pi_i > 0$ is the window in which every ordinary task can be
  matched. A rare task is discounted over its own window: $\Theta_i = \Theta$ for an ordinary task, $\tau_i$ for a
  rare one. With no rare task (every account before 2026-11-07), nothing below changes.

## The target share (priority percentage, resilience and compensation)

* **A pre-placed task decides who runs, not what the targets are** *(2026-12-29)*. Everywhere in this section, $\mu_i(t)$
  inside a pre-placed task is what the restrictive periods there say, as if the block were not there (where they refuse
  everybody, the block's owner alone). So the hour a user places counts towards its task's share like any other, and it deprives
  nobody: criterion 1 already carries what the others missed. Until then the owner's target was 100 % inside its own block:
  the hour counted for nothing, its task got its share again beside it, and with two equal tasks an hour of A at 1:00 made a
  90-minute panel where 60 is best (`HeldBlockBestScheduleTest`). **A block never pays for long ahead**: counted
  whole, a length $\ell$ keeps its task away for $a = \ell\,(1 - q_i)/q_i$. It is counted whole while $a \le \lambda$, then
  for the part that keeps the task away $\lambda\,(2 - e^{-(a - \lambda)/\lambda})$, never over $2\lambda$ (`ScoreModel.countedOfBlock`).
  Without it a day of a 25 % task kept it away for 32 hours, and the long simulations failed. With $\max(\lambda, \tau_i)$ for $\lambda$ they
  failed too: a task of a small share stayed away up to two days. Measured on five simulated accounts of 30 tasks over two weeks, the mean weekly
  shortfall and the least served task: 1.55 % and 0.57× before 2026-12-29, 1.75 % and 0.45× with $\max(\lambda, \tau_i)$, 1.03 % and
  0.73× with $\lambda$. So a long block of a task of a small share counts only in part. What is said below of a pre-placed task's compensation holds for
  a stretch of the same length refused by a period.

* Local share: $q_i(t) = P_i \mu_i(t) / \sum_j P_j \mu_j(t)$. If that sum is 0 while $t$ is schedulable,
  $q_i(t)$ is uniform over the tasks with $\mu_i(t) > 0$.
* **Compensation.** A task is deprived at $s$ by as much as its multiplier there is below its multiplier now.
  The influence of a deprivation decays exponentially with the schedulable distance from it, on both sides, over
  the task's **compensation length** $\lambda_i$ of schedulable time:
  $$c_i(t) = \frac{\pi_i}{\lambda_i} \int e^{-|u(t) - u(s)|/\lambda_i}\, \big(\mu_i(t) - \mu_i(s)\big)^+ \, du(s)$$
* **The compensation length is each task's own** *(2026-11-07)*: the user's value for the task if set, otherwise
  $$\lambda_i = \lambda + 3\,(\tau_i - \lambda)^+$$
  with $\lambda$ the account's **default compensation length**, 4h of schedulable time unless the user changes it.
  A task that recurs at least every $\lambda$ ($\tau_i \le \lambda$) keeps $\lambda$, so everything said below about
  $\lambda$ holds for it unchanged. A task that recurs less often gets about three of its own periods: a deprivation is
  still being repaid when its next panel or two come, instead of being forgotten long before (with $\lambda$ alone,
  a task due once a month would forget a week-long blockage in a day). The formula is continuous at $\tau_i = \lambda$,
  so a formula of the target ratio that moves $\tau_i$ across $\lambda$ moves $\lambda_i$ without a jump. The
  paragraph below says $\lambda$ for $\lambda_i$.
  With this constant, the compensation around a deprivation much shorter than $\lambda$ is proportional to its
  length (for two equal tasks, it repays exactly the time lost), and the compensation around a deprivation of any
  length is bounded by $2\pi_i\lambda$: the decay is what prevents a massive overcompensation. This bound is the
  saturation the requirements ask for: a deprivation much longer than $\lambda$ (a 24-hour pre-placed task, and a
  48-hour one) buys about the same compensation, at most $\pi_i(1-\pi_i)\lambda$ of extra presence on each side
  (an hour for a 50% task), and the schedule returns to the nominal shares within a few $\lambda$ of the blockage
  instead of repaying it indefinitely. For the tasks that recur at least every $\lambda$, it is one constant, not
  $\tau_i$: how much a task is repaid must not depend on its minimum execution time (with $\tau_i$, a 50% task with a
  30min minimum got about 15min back on each side of a day-long blockage, and one with a 10min minimum about 5min).
  Only past $\lambda$ does the task's period take over, where repaying within $\lambda$ would mean never. A stretch that
  deprives every task equally (a night) creates no relative compensation, because the shares are renormalized
  below. A task that is deprived at $t$ itself (its multiplier now is the lower one) is not compensated at $t$.
* Target share, with $C(t) = \sum_j c_j(t)$:
  $f_i(t) = q_i(t)\,(1 - C(t)) + c_i(t)$ if $C(t) \le 1$, otherwise $f_i(t) = c_i(t) / C(t)$.
  So $f_i \ge 0$, $\sum_i f_i = 1$, and $f_i = 0$ wherever task $i$ is forbidden.

## How far back the frozen past is read

*(2026-12-19)* The past no longer seeds a lag that is caught up: it decides **where the result without the past joins
the line** (§ *The past: the join*). It still has to be read far enough back to decide that as the whole history would,
so the reach below is kept (`SchedulePastLookbackTest`).

* **What a wall-time ceiling did.** A flat 168 h is what shipped, and it zeroed the lag of every task whose
  $\tau_i$ exceeded it — a share under about $M_i / 168\text{h}$, i.e. 0.3 % for a 30-minute minimum, a task that
  runs once a fortnight. A three-day pre-placed task ending nine days ago did not count as served at all: the task
  read as starved by twelve minutes instead of over-served by thirty-three hours, and was placed at the $now line$
  instead of not for weeks.
* **Before 2026-11-07, a 90-day cap** (`SchedulerDomain.SCHEDULE_PAST_LOOKBACK_CAP_MILLIS`) bounded the walk, so a
  fill never cost O(total history). It is what kept a task due less often than about every three weeks from its
  ratio: the requirements now forbid it ("any target ratio is reached, however small").
* **Each task reads its own past** *(2026-11-07)*, back to $4\lambda_i$ of schedulable time ($\lambda_i \ge \tau_i$,
  so this covers its lag's $4\tau_i$ too): hours or days for an ordinary task, decades for a task due every few
  years. A fill reads each task only that far, so the cost of a rare task is its few panels, not the history in
  between.
* **What is read, and the one approximation.** Inside the history the memory limit keeps whole (§ *Strict
  Requirements* of the requirements), everything is read as it is. Further back, only two things are kept, and they
  are kept for as long as some task's reach needs them: **each task's panels** (start and length) and **the
  schedulable clock** $u(t)$ at the panels' edges. That is the requirement's "how much the task was served, and
  when", exact. What is not kept there is the environment: further back than the whole history, it is read as
  uniform, every task at its nominal share and deprived of nothing. So a rare task's service is exact over its whole
  reach, and only the compensation for blockages older than the kept history is lost: a blockage that old repays
  a task due every few years by a fraction of one panel, at most.


## Criterion 1: the presence ratios matched in every window *(2026-12-19)*

`docs/scheduler/scheduler requirements.md` § *expected result from a specific example*: *"the presence ratio targets are
matched as much as possible in any windows. That means here starting with 10min of B, then 10min of C."*

* $e_i(t)$ is task $i$'s service minus its target since the windows began (the schedule's start when it is made from
  scratch): $\frac{de_i}{du} = \mathbb{1}[\sigma = i] - f_i(u)$, never forgotten. The error of the window $[s, t]$ is
  $e_i(t) - e_i(s)$, and **every window counts**:
  $$J_1 = \sum_i w_i \iint_{s < t} \big(e_i(t) - e_i(s)\big)^2 \, ds\, dt$$
* It is additive along the timeline: the instant $t$ adds the windows ending there, $T e^2 - 2e S_1 + S_2 \ge 0$ ($T$
  the windows' age, $S_1 = \int e$, $S_2 = \int e^2$ since they began, carried on the cursor). Over a stretch where $e$
  moves at one rate $a$ it is a quartic in the stretch's length, integrated exactly (`ScoreModel.integrateWindows`).
* $S_2 - S_1^2/T$ never decreases (its derivative is $(e - S_1/T)^2$): times the time left, it is the lower bound the
  search prunes and closes a window with.
* **Each task in its own unit** $w_i$ (`ScoreModel.lagWeight`, $\propto 1/\pi_i^2$ for a task due within four hours):
  each task's percentage is matched, not only the large ones'. Counted in bare minutes a 1.4 % task's error is
  negligible beside a 45 % one's, and the simulations left such a task at 0.71× its share. The unit leaves the example's
  optimum unchanged (checked offline under $1$, $1/f$ and $1/f^2$).
* **Checked against `C:\deposit\schedule.py`** (the user's file, 2026-12-19): its window-optimal 20-block cycle for the
  example (A 10 %, B and C 45 %, 10-minute minimums) is this criterion's optimum. Every phase of it ties, and the tie
  order opens with B10 C10. Its dwell schedules (its tests 2 and 3) score best among its schedulers.
* **Ties and the horizon.** From scratch, every phase of the result ties over an unbounded timeline; a finite horizon
  splits the tie by where it cuts the last cycle. Within `ScheduleOptimizer.END_EFFECT_TOLERANCE` (0.5 %, and at most
  $\Theta$ over the horizon) the tie order's opening is kept (`ScheduleCycleTest`, `EveryWindowExampleTest`).
* **The search's seeds.** The window rules' own continuations (`ScheduleOptimizer.windowSeeds`: the task furthest behind
  its virtual time $(e_j + \phi_j M_j)/f_j$, fixed or dwelling) compete with the rollout's. The rollout's trials look one
  window of minimums ahead, too short to see a whole cycle's windows.
* **The seed fitted to the blocks ahead** *(2026-12-30, `BlockRhythm`)*. Every rule that lays runs from the line learns of a
  pre-placed task when it reaches it, and cuts the run before it short. A window's error reads the same both ways in time, so what
  goes best before a block is what the window rule lays going back from it. The two rhythms meet: a few runs of the line's, then the
  block's, every one a little longer than by itself or, with one run more, a little shorter. With two equal tasks and a block of
  one of them, the best schedule is of that form at every position, one minute apart, up to a day and a half away
  (`HeldBlockBestScheduleTest`). On 270 made-up accounts of 2 to 21 tasks and 1 to 8 blocks, the plan costs 1.6 to 5.3 % less on
  average, once 1 % more, and takes about 15 % longer to find.

## The past: the join *(2026-12-19)*

*"If the past already has tasks, in this specific context, we take the result without taking them into account, decide a window
[x, inf) of it from the past tasks and place it at the now line."* (`ScheduleFill.join`) That is said of the example since 2026-12-27; the
app does the same everywhere, so that four years of surplus are not paid back (the user's question of 2026-11-29).

* **The result without the past** is laid from the line on a cursor whose windows start there, over
  `ScheduleFill.joinSpanMillis`: three $\Theta$ (at least two hours, at most a day), or a rare task's whole period. It is
  laid by the window rules alone (`ScheduleOptimizer.windowPlan`, the best of the window seeds by this score). x needs
  its rhythm, and the search follows anyway. Laid by the search, the join cost a fill 25 times its time on the real
  account (`startupCheck`, 2026-12-19).
* **x** is decided by criterion 1 itself. Each candidate is a run start of the result, or a point inside a run of the
  task the line stands in, as far into it as that run already is. It is laid after the real past, its windows reaching
  back over the past, and the best is kept (the earliest on a tie).
* **Placed at the line**: the cursor carries the result's errors and moments at x, and windows as old as x. The past keeps
  only what is not a matter of windows: the run in progress (criterion 2) and what the quantities served. The result's
  own continuation from x competes as a seed.
* **Once per plan.** A re-plan joins at the line. An extension joins where the plan in force was made
  (`GeneratedScript.plannedFromMillis`) and carries on everything since, what the line ran and the kept head
  (`ScheduleFill.carryOn`). Re-deciding x at every extension restarted a task due every day or two before it was ever
  due (`ScheduleSimulationTest`).

## Criterion 2: soft minimum execution time

* A **task panel** is a maximal run of task $i$ on the schedulable clock. A stretch where no task may run does
  not interrupt it (it is not schedulable time); the panel is interrupted only when schedulable time is given to
  another task or to nobody. Its length $\ell$ is measured on the schedulable clock, part before $x$ included.
* Its **shortfall** is $s = (M_i - \ell)^+$. A panel short by $s$ costs what raising an error of $M_i$ to $M_i + s$
  costs over the task's window $\tau_i$, in the task's unit $w_i$, scaled by every window the plan counts (from where
  they begin to the model's end, at least $\Theta$): those windows cross the panel, which is criterion 1's unit. It is
  charged when the panel ends, for every panel ending at or after $x$ (the panel still open at the end of the
  continuation is not charged):
  $$J_2 = \sum_{\text{panels}} w_i\, \tau_i\, s\,(2M_i + s)\cdot \max(T_{end}, \Theta)$$
  * **It is scaled by $\tau_i$, not by $M_i$.** Scaled by $M_i$ alone, a shortfall would grow cheaper against the
    error as the number of tasks grows (by the factor $\pi_i$), and on an account with thirty tasks nearly every panel
    would be trimmed below its minimum.
  * **Its slope at $s = 0$ is $2M_i\tau_i$, not 0.** A squared shortfall makes the first minutes missed free, so the
    best continuation would shave a minute or two off most panels. With this slope, a panel is cut short only where a
    larger error calls for it.

  It reproduces the example the requirements held until 2026-11-12 (`ScheduleCycleTest` keeps it): A 30min, B 15min,
  C 15min at 33% each gives A30 B15 C15 B15 C15, because splitting A into two 15min panels would gain less on criterion 1 than its
  shortfall costs on criterion 2.

## Criterion 3: soft maximum execution time *(2026-11-07)*

* A panel of task $i$ (as in criterion 2) longer than $X_i$ has an **excess** $e = (\ell - X_i)^+$. It costs what a
  shortfall of the same length costs, from the maximum instead of the minimum:
  $$J_3 = \sum_{\text{panels ending at } u_e \ge u(x)} e^{-(u_e - u(x))/\Theta_i}\; \frac{\tau_i\, e\,(2M_i + e)}{\max(M_i, 1)^2}$$
  So one minute past the maximum costs as much as one minute short of the minimum, and the cost grows with the
  excess as the shortfall's does: the requirement's "a panel longer than its maximum is allowed only where the other
  goals gain more than it costs".
* **The panel still open at the end of the continuation is charged** for the excess it already has, unlike a
  shortfall: a shortfall can still be made up by the panel going on, an excess can only grow. Without it, a
  continuation ending in one endless panel would never pay for it.
* With $X_i = \infty$ (the default) $J_3 = 0$.

## Sets of tasks

A task $X$ may hold a **set of tasks** $\{(j, p_j)\}$ (`Task.fulfilment`, user rule 2026-10-03): the tasks it fulfils
while it is on the calendar, each at a percentage $p_j \in (0, 1]$. "Watch videos explaining chemistry in Spanish"
fulfils "watch videos explaining chemistry" at 80% and "listen to Spanish" at 80%.

* **A run of $X$ serves each $j$ of its set at rate $p_j$**, counted as $j$'s own time is: past its share too, where the
  surplus makes $j$'s runs afterwards shrink *(2026-12-12)*.
* **Unless $X$ alone keeps every task at its share** (its set holds each task that has one, at $p_j \ge \pi_j$:
  `ScoreModel.creditStopsAtShare`). Such a run takes time from nobody, so its credit only fills a deficit: while $L_j < 0$,
  $j$ is served at rate $p_j$; on reaching $L_j = 0$ it is held there (served at $f_j$) when $p_j \ge f_j$, and keeps being
  served at $p_j$ otherwise; above $0$ it is served nothing. The lag ODE of § *Criterion 1* is integrated piecewise over
  those three regimes in closed form (`ScoreModel.integrateCredit`). Until 2026-12-12 every credit stopped at the share:
  what a run gave past it was forgotten, so the task asked for it again (`UserJourneyTest`: Exercise at 1.48× its share,
  1.14× since).
* **$X$'s own lag.** $X$ is scored like any task when it has a priority of its own. A task with no priority and a
  set (the usual pathless one, made from the Search window) is **unscored**: its runs are worth exactly what they
  serve through its set.
* **Where the task itself is refused, the set still serves it** (user rule 2026-11-22: *"Task A can have resilience 0
  somewhere but a task that represents task A can have a not null resilience there."*). The target share reads a
  **need** multiplier $\nu_j = \max(\mu_j, \max_X p_{X,j}\,\mu_X)$ over the tasks $X$ whose set holds $j$, in place of
  $\mu_j$ (the local share and its compensation); whether $j$ itself may run is still $\mu_j$. So a period that refuses
  $j$ still asks for $j$ where something serving $j$ may run, and that run's credit fills a real need there instead of
  being lost (`ScoreModel.pieceNeed`). A pre-placed block is its owner's alone, as before. Measured on `UserJourneyTest`
  (Exercise refused on the commute, a podcast run serving it at 100 % allowed there): Exercise 1.27× → 1.17× its share.
* **Where $j$ itself is refused ($\mu_j = 0$), the credit counts whole** *(2026-11-29)*: $j$ is served at $p_j$ there
  whatever its lag, past its share too, so the time it got there is remembered and $j$'s own runs afterwards shrink
  by all of it. Held at its share, a run of $X$ through a commute that refuses $j$ gave $j$ $p_j$ an hour while the
  score saw only the local share $q_j$ read off $\nu_j$ of it ($0.83$ of an hour for Exercise in `UserJourneyTest`), and the rest was
  lost: Exercise 1.22× → 1.19× its share (`ScoreModel.advance`).
* **Transitive.** A set holding a task that holds a set serves that one's set too, at the product of the
  percentages; where two paths reach the same task, the larger product counts, and a cycle is cut
  (`SchedulerDomain.fulfilmentCredits`).
* **Consequence (the user's rule).** A task whose set holds every schedulable task at 100% serves every task at
  rate 1 up to its share, so every lag stays at its best: a continuation filled by that task alone reaches $J = 0$,
  the best possible score — wherever every task of the set may run itself (where one is refused, its credit counts
  whole, above).
* **What the search must re-score.** A move of a run of $X$ changes the lag of every task in $X$'s set, not only
  $X$'s: the whole-continuation improvement re-scores those terms too (`ScheduleImprover.affectedBy`).

## Quantities by a date *(2026-11-07)*

A quantity $k$ of task $i$ asks for $Q_k$ minutes of presence within $[a_k, b_k]$.

* **Served so far**, at $t \in [a_k, b_k]$: $S_k(t)$, the presence of $i$ in $[a_k, t)$, whoever placed it, plus
  what runs of other tasks serve $i$ through their sets (§ *Sets of tasks*). **Missing**: $R_k(t) = (Q_k - S_k(t))^+$.
  **Available**: $A_k(t)$, the schedulable time in $[t, b_k]$ where $\mu_i > 0$ (where $i$ may run; a pre-placed
  task of another task and a period $i$ has resilience 0 to are not available).
* **The share it asks**: $g_k(t) = \min\big(1, R_k(t)/A_k(t)\big)$ where $A_k(t) > 0$, and nothing outside
  $[a_k, b_k]$. It is the requirement's "the part of $Q$ still missing spread over the time still available": served
  at $g_k$ from $t$ on, the task reaches $Q_k$ exactly at $b_k$.
* **The target is raised to it.** Where $g_k(t) > f_i(t)$, $f_i(t)$ becomes $g_k(t)$, and every other task's target
  is scaled by the same factor so that the targets still add up to 1. Where the raised targets of several tasks add
  up to more than 1, they are scaled to add up to 1, and every other task gets 0. A task with two quantities at once
  takes the larger $g_k$. Nothing else changes: the lag of criterion 1 now follows the raised target, so the task is
  spread over $[a_k, b_k]$ the way any target spreads it, not left to the end.
* **The shortfall**: $D = \sum_k R_k(b_k)$ over the quantities whose $b_k$ is after the $now line$, in minutes, not
  discounted and not weighted by task. A quantity whose $b_k$ is past is frozen: it no longer counts.
* **It comes before every other goal** (§ *The score*): of two continuations, the one with the smaller $D$ is
  better, whatever their $J$. So a quantity the constraints leave room for is always reached, and one they do not
  is missed by as little as they allow.
* The quantity is part of the rule state, so it keeps raising the target over $[a_k, b_k]$ when that interval is
  past: the time it took is not read as a surplus afterwards. Removing it after $b_k$ re-reads that past at the
  nominal share (the rule for a change of rule state), and the task then waits a while, as after any surplus.


**Implemented 2026-12-09** (`PlanQuantity`, `ScoreModel.quantities`; user: *"ultra-optimized schedulers even if I
want to add the constraint that some tasks must appear at least some time in an interval"*). A quantity is over a SET
of tasks (the user's rules' totals, `docs/user-rules.md`): its presence is the sum of theirs. How the search reads it:

* **$D$ first, as a constraint of the search.** At a cursor $u$, the **slack** is $A_k(u) - R_k(u)$. Where it is spent
  (at most 0) and a task of the set may run, only the set's tasks are candidates (`choicesAt`/`candidatesAt` of a
  cursor); elsewhere a run of another task ends where it would spend the slack (`runLimit` of a cursor). Every pass
  builds or checks its continuations through these: the rollout and its base policy, the lookahead, the exhaustive
  search, the seeds and the platform solver's answers (`legalPrefix`), the instant schedule. The improver takes no move
  that raises $D$ and takes one that lowers it by a second or more whatever $J$ does. So of two continuations the
  search compares, both have the smallest $D$ the constraints allow — 0 wherever the quantity can be met — and $J$
  alone decides between them, which is the order $(D, J)$ asks for.
* **The raised target** is read from the plan's start $x$: $g_k = (R_k(x) - P_k)/(A_k(x) - P_k)$ over the pieces the
  scheduler decides in $[\max(a_k, x), b_k]$, with $P_k$ the time the set's own pre-placed blocks give there. Served at
  $g_k$, the set keeps $R_k(t)/A_k(t) = g_k$ all along, so the static value is the path's value on the plan the target
  asks for. The set's targets share the raise as they share their own (evenly where none has one); the others are
  scaled to make room, before compensation.
* $A_k$ counts the schedulable time of the stretch where a task of the set may run, the set's pre-placed blocks
  included; the part of $[a_k, b_k]$ past the model's end counts whole (the next plan keeps it). $S_k$ counts the
  lived line behind $x$, then every run of the set the continuation has, pre-placed or decided.
* A quantity reaching past the repetition limit makes the search reach its end: a repetition unrolled before $b_k$
  would not keep it.
* **Behind $x$** *(2026-12-09)*: over the part of $[a_k, b_k]$ the lag replays (behind where the quantity is counted
  from, within the model), the set's target is raised to the share it took there, $S_k / A_k$ over that part
  (`ScoreModel.raiseBehind`) — so the time a quantity took is no surplus afterwards, the bullet above on a past
  interval. A quantity whose $b_k$ is past stays in the rule state for this alone, as long as the past is replayed (the
  90-day cap); it constrains nothing (its slack is never read past $b_k$) and does not stop the plan's repetition from
  being reused.
* **Refused where it cannot be met** (the requirements: *a set of rules that is impossible to satisfy is refused*): a
  quantity added whose $S_k(x) + A_k(x)$ is below $Q_k$ (`ScoreModel.quantityMost`, read off the fill's own inputs and
  model with no search, `SchedulerDomain.quantityMost`: two weeks of environment built, wall time past that).
## Goals over any window *(2026-12-31)*

A goal $w$ asks for $n_w$ separate stretches of at least $L_w$ of its tasks in every $[s, s + W_w]$ where $s$ has one of the tasks it is asked from (any
but its own by default). The windows are on the wall clock without the gaps of an hour or more where no task may run.

* **What is owed**: for $r = 1 … n_w$, $D_r$, the end of the oldest window that still asks for $r$ stretches. A stretch made whole shifts them
  ($D_r \leftarrow D_{r+1}$); a task it is asked from, after one, opens a new window ($D_{n_w}$).
* **When the next must begin**: $d_w = \min_r D_r - (r - 1)(L_w + a_w)$, $a_w$ half the distance the stretches would have evenly. One stretch: $D_1$.
* **Kept like a quantity's slack**: at the last place a whole stretch fits before $d_w$ (the first one after it where there is none), only its tasks may be
  chosen, until the stretch is whole; another task's run ends there. Two goals leave each other their place. A stretch with no other place in time
  goes on as far as it may.
* **The lateness** $\sum (\text{begin} - d_w)^+$, what is owed now included, comes before $J$ in every comparison (`ScoreModel.LATE_COST`), and no move of
  the improver raises it.
* **Its target is raised** to $L_w / (L_w + 2 a_w)$ where it is asked from any task, so the time it takes is no surplus.
* No repetition of the rules is searched for or laid with one in force: each decision reads what is owed.

Measured: one goal, 0 of 460 random lines wrong; two that may clash, 0 of 80 for the big scheduler and 5 of 600 for the instant one; several
stretches, 1 of 40 and 4 of 300, where the past left too much behind. 300 tasks over a week of breaks: the instant schedule 8 ms without, 19 ms with.

## The user's goals *(2026-12-09)*

User: *"The user can customize as much as they want the optimization goals and the constraints of the scheduler."* A
`goals:` line of the user's rules (`docs/user-rules.md` § *Goals*) adds, for each task $i$ a goal names, a second lag
$G_i$ with criterion 1's form: $\dot G_i = x_i - g_i - G_i/m_i$, with $g_i = 0$ for `minimize "E"` and
$g_i = [\mu_i > 0]$ for `minimize no "E"`, charged $w_i \int e^{-u/\Theta_i} G_i^2\, du$ **in the tier its goal stands
in**. The score is the list of its tiers $(J^{(1)}, J^{(2)}, \dots)$ in the goals line's order, **compared
lexicographically** (`Scores.better`): a later tier decides only between continuations every earlier tier ties (within
the relative tolerance of § *Ties*), which is the requirements' *G₂ is only a tie-breaker of G₁*. Criterion 1 is in
`PresenceRatios`' tier, criterion 2 in `MinimumTimes`'; a task several goals name takes the goal of the earliest tier.
Every pass compares tier by tier: the rollout's values and baselines, the lookahead's beam, the seeds, the improver's
per-task terms, the exhaustive search (each tier only grows, so a partial score with the presence tier's lower bound
added is a lower bound tier by tier, and prunes), the platform solver's answers and the instant schedule. With no goals
line there is one tier, and $J$ is the number it always was. The instant schedule's base policy, which picks each next
task by its lag, picks by the same terms tier by tier where goals exist: in a goal's own tier "less" pushes the task
away and "more" pulls it in, in `PresenceRatios'` tier the goal lag joins the task's lag (`InstantSchedule.ruled`).
The goal lag is never negative in cost, so every lower
bound stays one.

## The score

* **The balance of the criteria is the account's** (user rule 2026-10-06): $J = J_1 + w\,J_2 + w_X\,J_3$, with
  $w_X$ the **maximum time weight** *(2026-11-07)*, 1 by default, set like $w$, and $w$ the
  **minimum time weight** (`SchedulerState.minimumTimeWeight`, the calendar's configuration section). $w = 1$ is the
  default and the balance this document derives — § *Criterion 2* puts a shortfall in the unit of a lag, so the two
  add up as they are. $w = 0$ follows the percentages alone and cuts panels as short as that takes; a larger $w$
  holds panels at their minimum and lets the percentages lag. Measured (`MinimumTimeWeightTest`, the simulations):
  between $0.1$ and $10$ the plan barely moves — the slope of criterion 2 at a shortfall of nothing is already steep
  enough that panels are held at their minimum — and it is only towards $0$ that panels are cut. So the default
  stays $1$, and the setting is for an account that wants the other extreme. $w$ is part of the rule state: another
  $w$ is another best continuation, and every device of the account scores with the same one.
* **The score of a continuation is the pair $(D, J)$, compared in that order, lower is better**, with
  $J = J_1 + w\,J_2 + w_X\,J_3$ and $D$ the shortfall of § *Quantities by a date* (0 when there is none, so $J$ alone
  as before). Two values of $D$ within one second of each other are equal. Hard constraints are not in the score:
  a continuation that violates any requirement of `docs/scheduler/scheduler requirements.md` (resilience 0, pre-placed tasks,
  dynamic restrictive periods, $now line$ modes, frozen past) is not a candidate at all. Nor is leaving schedulable time
  to nobody where a task may run *(2026-11-18)*.
* **The best possible score** at $(x, m)$ is the infimum of $(D, J)$, in that order, over all candidate
  continuations of the frozen past. Because the discount is exponential, the score is time-consistent: the best continuation from a later
  $now line$ is the rest of the best continuation from an earlier one whenever $R$ and the environment did not
  change in between, so the frozen past and the definitive schedule never contradict the best score.
* **The schedule the rules give** at a $now line$ position is the first instant of the best continuation at that
  position. Where the rule state or the environment depends on the $now line$ (a transition between rule states,
  a dragged period, mode 2 and 3 covering the $now line$), the schedule is the path of those first instants as
  the $now line$ moves. Inside a transition between rule states, a run the continuation under $R(x_0)$ gives is
  ended at the first position $x$ of the $now line$ (located to one second) where the best first run under $R(x)$,
  with the run so far as the frozen past, is another task; the rules are made again from there.
* **The alternative schedule** at $(x, m)$ is the first task of the best continuation among those that do not
  start with $\sigma(x)$ and do start with a task — the requirements set the alternative as a task at the
  $now line$. Where $\sigma(x)$ is nobody, nothing is scheduled to be refused, and no alternative is named.
* **Ties.** Two continuations whose scores differ by less than $10^{-9}$ relative are tied, and the tie is broken
  by the task order: higher priority first, then title.
* **Degradation.** When the best score is not reached within the compute budget, the scheduler returns the best
  continuation it found. Nothing requires two devices to reach the same rules from the same inputs: where they
  differ, the one with the better score is kept (`docs/invariants/scheduler.md` § *One device plans*). The search
  has these passes over this one score:
  1. a **rollout policy** builds the continuation one decision at a time: every candidate task, and nobody, with
     every candidate length, looked into two runs deep, each trial completed by a simple base policy over a common
     window and closed with a lower bound of every lag;
  2. **seeds compete**: the window rules' continuations, the one fitted to the blocks ahead (§ *Criterion 1*), the
     continuation the re-plan replaces, and another device's continuation for the same
     rules, are cut to their longest prefix that still keeps every hard constraint, completed by the rollout
     policy, re-scored under the rule state and environment in force, and kept when they score lower — so a
     re-plan never returns a continuation worse than one it was shown;
  3. a **whole-continuation improvement** then shifts boundaries between neighbouring runs, swaps neighbouring
     runs, reassigns runs to other permitted tasks or to nobody and, once none of that helps, lengthens or shortens the first run after
     a block with those after it moved along, keeping a change only when it lowers $(D, J)$ of the WHOLE
     continuation. It can therefore only move the result closer to the best score, never away from it. (A search
     that judged each decision over its own window was tried and rejected: it made $J$ worse, because what is
     best for a window can cost more over the continuation.)
  4. **while wall time is left** — the time the § *Progressive Calculation* pace leaves a stage — an exhaustive
     branch-and-bound over the candidate lengths, started from the best continuation so far. When it finishes, the
     continuation is **certified**: nothing over the candidate lengths scores lower. This is what "if the best
     possible score is reachable within the required time … it must be reached" is answered with: the time is
     spent reaching it, and the result says whether it was. When it does not finish, the platform's own solver (the
     desktop's mixed-integer program over windows of the continuation) gets what is left, and anything it returns
     is re-scored here and kept only when $(D, J)$ goes down;
  5. the **alternative** of every run is the next-best first run of the decision asked where the run starts,
     and where the answer changes inside the run, the instant it changes, located to one second (the probes
     that locate it look one run deep; the answers at the run's two ends are the full decisions').

  Passes 1–3 are bounded in steps and always run; pass 4 is bounded in wall time and runs only when a fill is
  given time. The candidate lengths bound what "certified" claims: a continuation whose runs have other lengths
  is not examined, which is the one approximation a certified result still carries.

* **The search looks past what it materializes.** A fill searches one decision window (four times the longest
  minimum execution time) past the instant it materializes to, with the environment built that far, and emits only
  up to that instant. The runs at the end of a progressive stage are therefore decided with the same view ahead as
  any other, and the extension that keeps them as definitive keeps runs the stage's end did not bend.

## How far a run goes *(2026-11-30)*

Requirements § *Two schedulers*: the big scheduler *"works on the schedule from now to infinity, depending on q"*. My
reading, from a measurement rather than a guess (2026-11-30, 37 ten-minute steps on 4-, 12- and 30-task trees):

| | 4 tasks | 12 tasks | 30 tasks |
|---|---|---|---|
| passes 1–3 over the policy alone, per step | +0.03–3 % | +0.01–2.4 % | 0–1.3 % |
| steps whose pass 4 lowered the score, $q = 0.25$ | 9 / 37 | 0 / 37 | 0 / 37 |
| steps whose pass 4 lowered the score, $q = 1$ (~6 s a step) | 13 / 37 | 0 / 37 | 0 / 37 |
| a repeating cycle found | no | no | no |

Passes 1–3 buy a little at almost every step and cost 10–45 ms of it; pass 4 is what costs, and on most trees it buys
nothing. A step's cost also grows with how far the plan already reaches (measured: 5–20 ms on 2 tasks and 60–120 ms
on 12, about twice as much four weeks out as one), so a fixed reach of weeks would cost a 12-task tree 6–13 min of CPU
at every rule change. So `q` prices the run's WORK, and the reach is whatever that work buys:

* **No fixed end.** A run steps on from the line, ten minutes at a time, towards a ceiling a year out
  (`SchedulerDomain.PLAN_REACH_CEILING_MILLIS`, which only an empty plan's doubling steps ever reach).
* **A run from scratch goes as far as `q`'s work budget takes it** (`runWorkBudgetMillis`): $3\,\text{min} \cdot
  q/(1-q)$ of wall time once it is a day ahead (`PLAN_REACH_FLOOR_MILLIS`) — 1 min at the default 0.25, what a week
  cost a 12-task tree until now; 3 min at 0.5; 27 at 0.9; no limit at 1. A tree whose steps are cheap goes further on
  the same budget: this is how simple rules reach months at a low `q`. Every run reaches at least a day.
* **An extension restores the reach, it does not spend a budget**: the line moving on by an hour adds an hour at the
  far end, up to how far the script in force was found to reach (`GeneratedScript.reachMillis`).
* **On the real account** (account 3, 141 tasks, $q = 0.25$, 2026-11-30, the steps replayed on a copy): the old run to
  `now + 168 h` had spent 685 s of CPU by 66 h ahead and slowed to ~2.8 s a step, and had not reached 168 h after 30
  min; the new one stops at 60 s with 28 h stored (92 runs), its search having run at 8 of 169 steps. Past those 28 h
  the calendar shows the instant schedule. Raising `q` stores further.
* **It stops at the memory limit** (requirements: *"the most useless information gets deteriorated or removed"*):
  once the plan holds `PLAN_RUN_BUDGET` = 2 000 of its own runs ahead of the line — what one set of rules sent to the
  other devices may carry, about four weeks of 15-minute runs. Past it the calendar shows the instant schedule, and
  where the rules repeat, the cycle stands for the rest (§ *The rules repeat*). The run's last script says when the
  generator runs again (`nextRunAfterMillis`, requirements: *"When q is lower, … the current generated script will trigger
  less frequently a new rules generator run"*): `1 h / q` later — 4 h at the default 0.25, 1 h at 1 — at most 12 h, and
  never past half of what it placed.
* **Pass 4 pauses when it buys nothing** (`BarrenSearchPause`). After $\lceil 6q/(1-q) \rceil$ steps in a row (at
  least 1: 2 at the default 0.25, 6 at 0.5, 54 at 0.9) whose pass 4 left the score where passes 1–3 put it, the run
  stops granting it time; it probes again after a gap of that many steps, doubling while each probe finds nothing,
  up to a day of steps (144), and a probe that lowers the score resumes it at once. At $q = 1$ it never pauses —
  *"At 1, the generator uses all the time the pace allows"*. Passes 1–3 always run.

## Automatic q *(2026-11-30)*

User rule 2026-11-30: *"q can be different for each device, and is by default automatically adjusted with the device's
resources. The q-value of a device matters only when the network decides this device must be the one to run the
schedulers."* So `SchedulerState.planResources` (local-only, never synced) is null until the user types a value in the
calendar's configuration section, and an emptied field gives it back to the device. The `q` in force is read through
`SchedulerState.planQ()`, never the field.

* **The automatic value** (`DevicePlanResources.of`, set once at engine start by the hosts and `startupCheck`,
  `autoPlanResources`): $0.25\sqrt{	ext{cores}/4}$ within $[0.1, 0.35]$, halved on a phone (its battery pays), to the
  hundredth. 4 cores give 0.25, the old fixed default; 8 or more give 0.35 (a 2 min work budget); a phone of 8 gives 0.18.
  The search is one thread, so the more cores, the smaller the share of the machine a step takes. The ceiling stays low
  on purpose: the measurements above show `q` past the cheap passes buys little, and the user does not want fans
  running for nothing. Test engines keep 0.25, so a test does not depend on the machine.
* **Only the elected device's `q` is spent on a re-plan**: a rule re-plan, and the re-run after a flip below, go through
  `ScheduleCoordinator`, which runs them on the device the account elects. **A follower extending the plan it was
  sent spends none of its own** (`ScheduleCoordinator.following`, the rules in force made by another device): its
  extension runs at `q = 0` — no search, and only as far as its last run reached, else a day — until the elected
  device's own extension arrives and supersedes it.

## After a change of the devices' mode

Nothing: no default rule reads it since 2026-12-12 (`docs/invariants/scheduler.md` § *The rules are parameterized by the
mode — the user's own only*). Until then a flip laid the instant scheduler's answer and armed a later big run.

## The rules repeat

§ *Core Constraints*: *"The timeline is infinite forward"*. The set of rules is finite because the continuation
repeats.

* **Why it repeats.** Where the environment ahead is **uniform on the schedulable clock** — no pre-placed task, and
  every restrictive period either refuses every task (a night, a break, a wind-down hour nobody is resilient to) or
  is absent — nothing in the score depends on *where* on that clock a decision is taken: the multipliers, the
  targets and both criteria are the same everywhere, and the lags forget. So once the lags have settled, the best
  continuation from one instant is the best continuation from the same state one repetition later. A night does
  not shift the pattern, because it is not on the clock.
* **What the rules return.** When the task runs of the continuation — the task and how long it runs, the
  alternative-schedule splits inside a run left out — are seen **three times in a row** as the same sequence of at
  most 64 task runs, over a stretch uniform to the end of the continuation, the rules are the continuation up to
  the last copy, then **that copy repeated forever** (a *cycle*). The runs the search laid against the horizon are
  replaced by the repetition: they are shaped by the end of the search, not by the score.
* **A formula that repeats** *(2026-11-07)* (a target ratio higher in the mornings, a period $P$) repeats the rule
  state with it: the stretch is uniform only over whole periods of it, and a cycle is a sequence of runs that comes
  back at the same phase of every such formula. A formula that does not repeat (a linear change) never lets a cycle
  start before it ends.
* **Rare tasks are not in the cycle** *(2026-11-07)*. A rare task's next panel is usually further than $H$, so no
  cycle the search can see contains it. The cycle is found over the ordinary tasks, and each rare task's panels are
  then placed on it in closed form: between two of its panels a rare task's lag follows
  $dL_i/du = -\bar f_i - L_i/\tau_i$, with $\bar f_i$ its target averaged over the cycle, and its next panel starts
  where that lag reaches the lowest point of the orbit a task served one panel of $M_i$ every $\tau_i$ follows. The
  cycle is cut there for one panel and resumes after it (the ordinary tasks lose $M_i$ every $\tau_i$, which a rare
  task's tiny share makes negligible over a cycle, and which the search re-scores in full when that panel comes
  within $H$). This placement, the time the panel takes from the others aside, is the best one for the rare task's
  own terms; it is the second approximation of the repetition, marked like the first.
* **Where it stops holding.** A cycle belongs to the rule state it was found under and to the uniform environment it
  repeated over. Unrolling it past a pre-placed task, a period that treats the tasks differently, or under another
  rule state is refused, and the search runs again from there.
* **The limit, and its approximation (§ *Degradation*).** The search never plans further past the $now line$ than
  the ceiling of § *How far a run goes* (168 hours until 2026-11-30): the set of rules may not grow heavier than that. A continuation that reaches the limit without an
  exact repetition (tasks whose minimum times share no small common scale can take longer than that to repeat, or
  never do) returns the **closest approximate repetition** instead: among the windows of its last task runs between
  $\Theta$ and $2\Theta$ of schedulable time long, the one where $\sum_i (\text{share}_i - f_i)^2$ is smallest —
  each task's share of the window against its target at the window's start — with a window that would repeat into
  the task it ends with charged one whole unit. Beyond the limit the rules are that window repeated. It is the
  only approximation of the repetition, and it is marked as one (`ScheduleCycle.exact = false`).
