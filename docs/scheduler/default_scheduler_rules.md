# Optimization goals
1. Minimize "inactivity" as much as possible. (Absolute priority over goals 2 and 3.)
2. Reach the presence ratio targets as much as possible.
3. Reach the minimum time targets as much as possible.

# Percentage rules
- "20s break", "5min break", "15min break", "no screen", "1h before bed", "sleep", "all computer shut", "all phone shut", "not on a computer", and "not on a phone" are always 100% (when present).
- Task tree elements follow their task-tree percentage combinations, for example:
  - task A can be: 100% (with task B 0%), or 80% (with task B 0% or task B 20%).
  - task B can be: 100% (with task A 0%), or 20% (with task A 80%).

# Duration constraints
- "20s break": exact duration = 20s
- "5min break": exact duration = 5min
- "15min break": exact duration = 15min

# Placement restrictions
- "20s break": generated script may place only via rule (R4).
- "5min break": generated script may place only via rule (R5).
- "15min break": generated script may place only via rule (R6).
- "1h before bed": generated script may place only via rule (R7).
- "sleep": generated script may never place (user edits / mode rules only).

# Element rules

## Screen break induction (on [now, +∞))
(R1) "20s break" 100% → "no screen" 100% at p on [now, +∞)
(R2) "5min break" 100% → "no screen" 100% at p on [now, +∞)
(R3) "15min break" 100% → "no screen" 100% at p on [now, +∞)

## Screen break scheduling (on [now, +∞))
(R4) "20s break" 100% & no ("20s break" 100%) in (r, r + 20min)
     → first t >= max(r + 20min, now)
       where not ("all computer shut" 100% & "all phone shut" 100%) at t
         and non-contradicting user edits for [t, t + 20s):
         "20s break" 100% on [t, t + 20s)

(R5) ("5min break" 100% or ("no screen" 100%, duration >= 15min))
     & no ("5min break" 100% or ("no screen" 100%, duration >= 15min))
       in (r, r + 1h) [excluding self-placed]
     → let t = first x >= max(r + 1h, now)
               where non-contradicting user edits for [x, x + 5min);
       if ("all computer shut" 100% & "all phone shut" 100%) at t then
         first t' >= max(l("all computer shut" 100% & "all phone shut" 100%, t), now)
         where non-contradicting user edits for [t', t' + 5min):
           "5min break" 100% on [t', t' + 5min)
       else
         "5min break" 100% on [t, t + 5min)

(R6) ("15min break" 100% or ("no screen" 100%, duration >= 15min))
     & no ("no screen" 100%, duration >= 15min)
       in (r, r + 2h) [excluding self-placed]
     → let t = first x >= max(r + 2h, now)
               where non-contradicting user edits for [x, x + 15min);
       if ("all computer shut" 100% & "all phone shut" 100%) at t then
         first t' >= max(l("all computer shut" 100% & "all phone shut" 100%, t), now)
         where non-contradicting user edits for [t', t' + 15min):
           "15min break" 100% on [t', t' + 15min)
       else
         "15min break" 100% on [t, t + 15min)

The all-shut branch of (R5) and (R6), as the user wrote it on 2026-12-01 (the rule language does not read it yet, so the
formulas above keep their older form): a 5 or 15 minute break placed at t must check one thing. If at t there is an
"all computer shut" & "all phone shut" period, then if this period is longer than the break, the break is cancelled;
otherwise the break is from the right as close as possible to the start of this period and to the "now line" chip
(t' = max(l, now)), and the checks of (R5) and (R6) (the window, the user edits) are not done again at t'.

## Bedtime preparation (on [now, +∞))
(R7) "sleep" 100%
     → "1h before bed" 100% on [l - 1h, l) ∩ [now, +∞)
       where non-contradicting user edits

## No screen
(R10) "sleep" 100% → "no screen" 100% at p
(R11) "1h before bed" 100% → "no screen" 100% at p
(R12) ("all computer shut" 100% or "not on a computer" 100%)
      & ("all phone shut" 100% or "not on a phone" 100%)
      → "no screen" 100% at p
(R13) "no screen" 100% placed by a user edit, by (R10) or by (R11)
      → ("all computer shut" 100% or "not on a computer" 100%)
        & ("all phone shut" 100% or "not on a phone" 100%) at p

So a "no screen" the user stated ahead of the chip (a night, the hour before bed, a drawn period) is, by the leftmost
operands of (R13), a period where every computer and every phone is shut: the "all computer shut" & "all phone shut" that
(R4), (R5) and (R6) test ahead of the chip. A "no screen" a screen break induces ((R1)–(R3)) is not placed by a user edit,
(R10) or (R11), so it brings nothing.

## Task tree constraints (examples)
(R8) task A 100% → task B 0%
(R9) task A 80% → task B 0% or task B 20%