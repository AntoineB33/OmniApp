# Optimization goals
1. Minimize "inactivity" as much as possible (absolute priority over goals 2 and 3).
2. Reach the presence ratio targets as much as possible.
3. Reach the minimum time targets as much as possible.

# Percentage rules
- "20s break" is always 100%
- "5min break" is always 100%
- "15min break" is always 100%
- "no screen" is always 100%
- "1h before bed" is always 100%
- "sleep" is always 100%
- "all computer shut" is always 100%
- "all phone shut" is always 100%
- (Task tree elements define their allowed percentages according to the user's task tree.)

# Scheduler placement restrictions
- scheduler-restricted: "20s break", "5min break", "15min break", "1h before bed", "sleep"

# Element rules

## Screen breaks induce "no screen" (on the right of now)
- "20s break" 100% → on [now, +∞): "no screen" 100% at p
- "5min break" 100% → on [now, +∞): "no screen" 100% at p
- "15min break" 100% → on [now, +∞): "no screen" 100% at p

## Screen break durations (on the right of now)
- "20s break" 100% → on [now, +∞): "20s break" 100% on [l, l + 20s) & "20s break" 0% at l + 20s
- "5min break" 100% → on [now, +∞): "5min break" 100% on [l, l + 5min) & "5min break" 0% at l + 5min
- "15min break" 100% → on [now, +∞): "15min break" 100% on [l, l + 15min) & "15min break" 0% at l + 15min

## 20s break recurrence
- "20s break" 100% → on [now, +∞), unless contradicted by user edits:
    at earliest t >= max(r + 20min, now) where not ("all computer shut" 100% & "all phone shut" 100%) :
      "20s break" 100% on [t, t + 20s)

## 5min break recurrence (triggered by "5min break" and by >= 15min continuous "no screen")
- "5min break" 100% → on [now, +∞), unless contradicted by user edits:
    let t0 = earliest t >= max(r + 1h, now) : "5min break" 100% on [t, t + 5min)
    if ("all computer shut" 100% & "all phone shut" 100%) at t0 then
      at earliest t >= max(l("all computer shut" 100% & "all phone shut" 100%, t0), now) :
        "5min break" 100% on [t, t + 5min)
    else
      "5min break" 100% on [t0, t0 + 5min)

- "no screen" 100% [duration >= 15min] → on [now, +∞), unless contradicted by user edits:
    let t0 = earliest t >= max(r + 1h, now) : "5min break" 100% on [t, t + 5min)
    if ("all computer shut" 100% & "all phone shut" 100%) at t0 then
      at earliest t >= max(l("all computer shut" 100% & "all phone shut" 100%, t0), now) :
        "5min break" 100% on [t, t + 5min)
    else
      "5min break" 100% on [t0, t0 + 5min)

## 15min break recurrence (triggered by >= 15min continuous "no screen")
- "no screen" 100% [duration >= 15min] → on [now, +∞), unless contradicted by user edits:
    let t0 = earliest t >= max(r + 2h, now) : "15min break" 100% on [t, t + 15min)
    if ("all computer shut" 100% & "all phone shut" 100%) at t0 then
      at earliest t >= max(l("all computer shut" 100% & "all phone shut" 100%, t0), now) :
        "15min break" 100% on [t, t + 15min)
    else
      "15min break" 100% on [t0, t0 + 15min)

## 1h before bed
- "sleep" 100% → on [now, +∞), unless contradicted by user edits:
    "1h before bed" 100% on [l - 1h, l)

## Task tree constraints (examples)
- "task A" 100% → "task B" 0%
- "task A" 80% → "task B" 0% or "task B" 20%