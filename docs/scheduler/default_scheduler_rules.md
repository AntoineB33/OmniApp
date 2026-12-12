given: Tasks, element types // the tasks of the task tree
given: TreeRules, rules // the constraints of the task tree, for example: task A 100% → no task B; task A 80% → no task B or task B 20%; task A >0% → "exhausting the eyes"
given: Nights, periodic intervals // the current sleep frequency configuration, at the first startup of the program
given: PresenceRatios, goals // reach the presence ratio targets
given: MinimumTimes, goals // reach the minimum time targets

goals: minimize "inactivity" ≫ (PresenceRatios, MinimumTimes)

Resting = no "exhausting the eyes"
chip // the position of the "now line" chip when the rule is read

- "user action" → "exhausting the eyes"
- "20s break" → "20s break" on [l, l + 20s] and end of "20s break" at l + 20s
- "5min break" → "5min break" on [l, l + 5min] and end of "5min break" at l + 5min
- "15min break" → "15min break" on [l, l + 15min] and end of "15min break" at l + 15min
- (−∞ or end of ("20s break" for ≥ 20s)) and no ("20s break" for ≥ 20s) on (p, p + 20min] →
  let t = first x ≥ p + 20min for "20s break" from x where "exhausting the eyes" at x;
  "20s break" from t
- (end of ("5min break" for ≥ 5min) or end of (Resting for ≥ 15min)) and no ("5min break" for ≥ 5min or Resting for ≥ 15min) on (p, p + 1h] →
  let t = first x ≥ p + 1h for "5min break" from x;
  let u = (if Resting just before t then first x ≥ l(Resting, t) for "5min break" from x else t);
  if "15min break" at u then nothing
  else if Resting just before u then
    let v = first x ≥ u for "5min break" from x and no "5min break" at chip;
    "5min break" from v and no "5min break" at chip
  else "5min break" from u
- end of (Resting for ≥ 15min) and no (Resting for ≥ 15min) on (p, p + 2h] →
  let t = first x ≥ p + 2h for "15min break" from x;
  if Resting just before t then
    let u = first x ≥ l(Resting, t) for "15min break" from x;
    "15min break" from u
  else "15min break" from t
- "20s break" → no "exhausting the eyes"
- "5min break" → no "exhausting the eyes"
- "15min break" → no "exhausting the eyes"
- "sleep" → no "exhausting the eyes"
- "1h before bed" → no "exhausting the eyes"
- "sleep" → "1h before bed" on [l − 1h, l) where possible
- reserved: "20s break", "5min break", "15min break", "1h before bed", "sleep"
- "inactivity" ↔ no Tasks
- start:
  - not user edit: "inactivity" on (−∞, +∞), "sleep" on Nights, "exhausting the eyes" on (−∞, +∞) where possible
