# Optimization goals
1. Minimize "inactivity" as much as possible. (Absolute priority over goals 2 and 3.)
2. Reach the presence ratio targets as much as possible.
3. Reach the minimum time targets as much as possible.

# Percentage rules
- "20s break", "5min break", "15min break", "no screen", "1h before bed", "sleep", "no computer unlocked", "no phone unlocked", "not on computer", and "not on phone" are always 100% (when present).
- Task tree elements follow their task-tree percentage combinations (see the examples at the end).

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

## No screen
(R1) "sleep" 100% → "no screen" 100% at p

(R2) "1h before bed" 100% → "no screen" 100% at p

(R3) ("no computer unlocked" 100% or "not on computer" 100%) & ("no phone unlocked" 100% or "not on phone" 100%) → "no screen" 100% at p

## Screen break scheduling (on [now, +∞))
(R4) "20s break" 100% & no ("20s break" 100%) in (r, r + 20min)
     → first t >= max(r + 20min, now)
       where not ("no computer unlocked" 100% & "no phone unlocked" 100%) at t
         and non-contradicting user edits for [t, t + 20s):
         "20s break" 100% on [t, t + 20s)

(R5) ("5min break" 100% or ("no screen" 100%, duration >= 15min))
     & no ("5min break" 100% or ("no screen" 100%, duration >= 15min))
       in (r, r + 1h) [excluding self-placed]
     → let t = max(r + 1h, now);
       if ("no computer unlocked" 100% & "no phone unlocked" 100%) at t then
         if (("no computer unlocked" 100% & "no phone unlocked" 100%), duration > 5min) at t then
           nothing
         else
           let t' = max(l("no computer unlocked" 100% & "no phone unlocked" 100%, t), now);
           "5min break" 100% on [t', t' + 5min)
       else
         "5min break" 100% on [t, t + 5min)

(R6) ("15min break" 100% or ("no screen" 100%, duration >= 15min))
     & no ("no screen" 100%, duration >= 15min)
       in (r, r + 2h) [excluding self-placed]
     → let t = first x >= max(r + 2h, now)
               where non-contradicting user edits for [x, x + 15min);
       if ("no computer unlocked" 100% & "no phone unlocked" 100%) at t then
         if (("no computer unlocked" 100% & "no phone unlocked" 100%), duration > 15min) at t then
           nothing
         else
           let t' = max(l("no computer unlocked" 100% & "no phone unlocked" 100%, t), now);
           "15min break" 100% on [t', t' + 15min)
       else
         "15min break" 100% on [t, t + 15min)

In (R5) and (R6), the check at t is done once: at t' neither the window nor the user edits are checked again.

## Bedtime preparation (on [now, +∞))
(R7) "sleep" 100%
     → "1h before bed" 100% on [l - 1h, l) ∩ [now, +∞)
       where non-contradicting user edits

## Task tree constraints (examples)
(R8) task A 100% → task B 0%
(R9) task A 80% → task B 0% or task B 20%
