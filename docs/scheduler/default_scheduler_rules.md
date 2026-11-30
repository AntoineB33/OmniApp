# optimization goals

- Minimize "inactivity" as much as possible. This optimization goal has absolute priority over the next ones.
- Reach the presence ratio targets as much as possible.
- Reach the minimum time targets as much as possible.

constraints:
- screen break constraints, they must be true on the right of the “now line” chip.
    - the three screen breaks induce “no screen”.
    - a "20s break" lasts 20 seconds
    - a "5min break" lasts 5 minutes
    - a "15min break" lasts 15 minutes
   - For ever i, where i is the end of a "20s break" that doesn't have a "20s break" present in (i, i+20min), a "20s break" appears at t, if t is from the right as close as possible to i at least 20 minutes after it, and to the “now line” chip, verifies not ("all computer shut" and "all phone shut") and doesn’t contradict user edits.
   - For every i, where i is the end of a "5min break" or 15 minute of "no screen" that doesn't have a "5min break" or a 15 minutes of "no screen" present in (i, i+1h), a "5min break" appears at t, if t is from the right as close as possible to i at least 1 hour after it, and to the “now line” chip, and doesn’t contradict user edits.
   - For every i, where i is the end of a "15min break" or 15 minutes of “no screen” that doesn't have 15 minutes of "no screen" present in (i, i+2h), a "15min break" appears at t, if t is from the right as close as possible to i at least 2 hours after it, and to the “now line” chip, and doesn’t contradict user edits. 
    - a 5 or 15 minute break placed at t by those rules must check one thing. If at t there is a ("all computer shut" and "all phone shut") period, then the break is from the right as close as possible to the start of this period and to the “now line” chip.
    - "sleep" -> "1h before bed" -1h at l where it doesn’t contradict user edits and is on the right of the “now line” chip.
    - the three screen breaks, “1h before bed" and "sleep" can’t be placed by the scheduler outside of those rules.
    - constraints of a task tree, for example:
            - task A 100% -> no task B
            - task A 80% -> no task B or task B 20%
