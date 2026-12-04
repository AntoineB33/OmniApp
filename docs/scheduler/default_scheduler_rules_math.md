given: Tasks, element types // the tasks of the task tree
given: TreeRules, rules // the constraints of the task tree, for example: task A 100% → no task B; task A 80% → no task B or task B 20%; task A >0% → no "no screen"
given: Nights, periodic intervals // where the user sleeps
given: PresenceRatios, goals // reach the presence ratio targets
given: MinimumTimes, goals // reach the minimum time targets

goals: minimize "inactivity" ≫ (PresenceRatios, MinimumTimes)

Locked = "no computer unlocked" and "no phone unlocked"
chip // the position of the "now line" chip when the rule is read

- ("no computer unlocked" or "not on computer") and ("no phone unlocked" or "not on phone") ↔ "no screen"
- "20s break" → "20s break" on [l, l + 20s] and end of "20s break" at l + 20s
- "5min break" → "5min break" on [l, l + 5min] and end of "5min break" at l + 5min
- "15min break" → "15min break" on [l, l + 15min] and end of "15min break" at l + 15min
- (−∞ or end of ("20s break" for ≥ 20s)) and no ("20s break" for ≥ 20s) on (p, p + 20min] →
  let t = first x ≥ p + 20min for "20s break" from x where not Locked at x;
  "20s break" from t
- (end of ("5min break" for ≥ 5min) or end of ("no screen" for ≥ 15min)) and no ("5min break" for ≥ 5min or "no screen" for ≥ 15min) on (p, p + 1h] →
  let t = first x ≥ p + 1h for "5min break" from x;
  if Locked just before t then
    let u = first x ≥ l(Locked, t) for "5min break" from x;
    if "15min break" at u then nothing
    else if Locked just before u then "5min break" from u and no "5min break" at chip
    else "5min break" from u
  else "5min break" from t
- end of ("no screen" for ≥ 15min) and no ("no screen" for ≥ 15min) on (p, p + 2h] →
  let t = first x ≥ p + 2h for "15min break" from x;
  if Locked just before t then
    let u = first x ≥ l(Locked, t) for "15min break" from x;
    "15min break" from u
  else "15min break" from t
- "sleep" → "no screen"
- "20s break" → "not on computer" and "not on phone"
- "5min break" → "no screen"
- "15min break" → "no screen"
- "1h before bed" → "no screen"
- "sleep" → "1h before bed" on [l − 1h, l) where possible
- reserved: "20s break", "5min break", "15min break", "1h before bed", "sleep"
- "inactivity" ↔ no Tasks
- start:
  - not user edit: "no computer unlocked" on (−∞, +∞), "no phone unlocked" on (−∞, +∞), "inactivity" on (−∞, +∞)
  - user edit: "sleep" on Nights
