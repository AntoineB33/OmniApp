# optimization goals

- Minimize "inactivity" as much as possible. This optimization goal has absolute priority over the next ones.
- Reach the presence ratio targets as much as possible.
- Reach the minimum time targets as much as possible.

constraints:
- ("no computer unlocked" or "not on computer”) and ("no phone unlocked" or "not on phone") -> "no screen"
- a "20s break" lasts 20 seconds
- a "5min break" lasts 5 minutes
- a "15min break" lasts 15 minutes
- For every i, where i is -infinity or the end of a "20s break" that doesn't have a "20s break" overlapping (i, i+20min), a "20s break" appears at t, where t is from the right as close as possible to i at least 20 minutes after it, verifies not ("no computer unlocked" and "no phone unlocked”).
- For every i, where i is the end of a "5min break" or 15 minutes of "no screen" that doesn't have a "5min break" or a 15 minutes of "no screen" overlapping (i, i+1h), a "5min break" appears at t, where t is from the right as close as possible to i at least 1 hour after it.
- For every i, where i is the end of a "15min break" or 15 minutes of “no screen” that doesn't have 15 minutes of "no screen" overlapping (i, i+2h), a "15min break" appears at t, where t is from the right as close as possible to i at least 2 hours after it.
- in the two previous rules, the 5 or 15 minute break placed at t must check one thing. If at t or $t - \epsilon$ there is a ("no computer unlocked" and "no phone unlocked") period, then the first position p of the break is from the right as close as possible to the start of this period.
  - If it is a 5min break and $p - \epsilon$ is in ("no computer unlocked" and "no phone unlocked”), then the 5min break is cancelled.
  - If p is in a 5min break and 15min break, the 5min break is cancelled where it is possible.
  The check from the two previous rules must not be done again there.
- “sleep”  -> “no screen”
- “5min break” -> “no screen”
- “15min break” -> “no screen”
- "1h before bed" -> “no screen”
- "sleep" -> "1h before bed" -1h at l where it is possible
- the three screen breaks, “1h before bed" and "sleep" are reserved to those rules: the scheduler can’t place them outside of those rules.
- constraints of a task tree, for example:
        - task A 100% -> no task B
        - task A 80% -> no task B or task B 20%
        - task A >0% -> no "no screen"
- at startup, "no screen" and "inactivity" at (-infinity, infinity) and periodic "sleep" periods

# The same constraints in the rule language of scheduler_requirements.md

An element written without a percentage is at 100%. L stands for ("no computer unlocked" & "no phone unlocked").

Element rules:
1. ("no computer unlocked" or "not on computer") & ("no phone unlocked" or "not on phone") → "no screen"
2. "20s break" → "20s break" on [l, l + 20s) & no "20s break" at l + 20s
3. "5min break" → "5min break" on [l, l + 5min) & no "5min break" at l + 5min
4. "15min break" → "15min break" on [l, l + 15min) & no "15min break" at l + 15min
5. no "20s break" →
   if no "20s break" on (l, l + 20min)
   then first t ≥ l + 20min where (not L at t & possible("20s break" on [t, t + 20s))): "20s break" on [t, t + 20s)
   else nothing
6. not ("5min break" or "no screen" for ≥ 15min) →
   if l ≠ −∞ & no ("5min break" or "no screen" for ≥ 15min) on (l, l + 1h)
   then first t ≥ l + 1h where possible("5min break" on [t, t + 5min)):
     if L at t or L at t − ε
     then first p ≥ s where possible("5min break" on [p, p + 5min)), with s = l(L, t) if L at t, else l(L, t − ε):
       if L at p − ε or "15min break" at p
       then nothing
       else "5min break" on [p, p + 5min)
     else "5min break" on [t, t + 5min)
   else nothing
7. not ("15min break" or "no screen" for ≥ 15min) →
   if l ≠ −∞ & no ("no screen" for ≥ 15min) on (l, l + 2h)
   then first t ≥ l + 2h where possible("15min break" on [t, t + 15min)):
     if L at t or L at t − ε
     then first p ≥ s where possible("15min break" on [p, p + 15min)), with s = l(L, t) if L at t, else l(L, t − ε):
       "15min break" on [p, p + 15min)
       & (if "5min break" at p then no "5min break" on [l("5min break", p), l("5min break", p) + 5min) where possible else nothing)
     else "15min break" on [t, t + 15min)
   else nothing
8. "sleep" → "no screen"
9. "5min break" → "no screen"
10. "15min break" → "no screen"
11. "1h before bed" → "no screen"
12. "sleep" → "1h before bed" on [l − 1h, l) where possible
13. the task tree's rules, for example:
    - task A 100% → task B 0%
    - task A 80% → task B 0% or task B 20%
    - task A → no "no screen"

Reserved: "20s break", "5min break", "15min break", "1h before bed" and "sleep" are reserved to rules 2 to 12.

State of the line at the absolute start of the program: "no screen" on (−∞, +∞), "inactivity" on (−∞, +∞), and "sleep" on periodic intervals.

