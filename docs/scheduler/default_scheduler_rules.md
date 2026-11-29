# optimization goals

- Minimize "inactivity" as much as possible. This optimization goal has absolute priority over the next ones.
- Reach the presence ratio targets as much as possible.
- Reach the minimum time targets as much as possible.

constraints:
- screen break constraints, they must be true on the right of the “now line” chip.
    - a "20s break" lasts 20 seconds
    - a "5min break" lasts 5 minutes
    - a "15min break" lasts 15 minutes
    - a "20s break" appears at t, where t is as close as possible to every "20s break" at least 20 minutes after it, as close as possible to the “now line” chip on the right, verifies not ("all computer shut" and "all phone shut") and doesn’t contradict user edits.
    - a "5min break" appears at t, where t is as close as possible to every "5min break" and every 15 minutes of continuous “no screen” at least 1 hour after it, as close as possible to the “now line” chip on the right, verifies not ("all computer shut" and "all phone shut") and doesn’t contradict user edits.
    - a "15min break" appears at t, where t is as close as possible to every 15 minutes of continuous “no screen” at least 1 hour after it, as close as possible to the “now line” chip on the right, verifies not ("all computer shut" and "all phone shut" and “no 15min break”) and doesn’t contradict user edits.
    - a 5 or 15 minute break placed at t by those rules must check one thing. If at t there is a ("all computer shut" and "all phone shut") period, then the break is placed at the start of this period instead of t.
    - "sleep" -> "1h before bed" -1h at l where it doesn’t contradict user edits
    - constraints of a task tree, for example:
            - task A 100% -> no task B
            - task A 80% -> no task B or task B 20%

All those optimization goals and constraints can be modified easily by the user.




