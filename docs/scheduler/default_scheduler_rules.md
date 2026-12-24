given: Tasks, element types // the tasks of the task tree
given: TreeRules, rules // the constraints of the task tree, for example: task A 100% → no task B; task A 80% → no task B or task B 20%; task A >0% → "exhausting the eyes"
given: PresenceRatios, goals // reach the presence ratio targets
given: MinimumTimes, goals // reach the minimum time targets

goals: minimize "inactivity" ≫ (PresenceRatios, MinimumTimes)

Resting = no "exhausting the eyes"

- kept: "sleep" // its placement comes before the constraints
- "user action" → "exhausting the eyes"
- mode "rest" → no "exhausting the eyes" and "rest mode" // the app catches up after it was asleep or closed, or no device is unlocked. "rest mode" only tells where the chip was in this mode
- "20s break" → "20s break" on [l, l + 20s] where possible
- "20s break" → let y = first x ≥ l + 20s for "20s break" at x; // where its end is missing, another as close as possible after it
  if no "20s break" just before l + 20s then "20s break" at y else nothing
- "5min break" → if no "15min break" on [l, l + 5min) then "5min break" on [l, l + 5min] where possible else nothing
- "5min break" → let y = first x ≥ l + 5min for "5min break" at x;
  if no "5min break" just before l + 5min and no "15min break" on [l, l + 5min) and no "15min break" on [y, y + 5min) then "5min break" at y else nothing
- "15min break" → "15min break" on [l, l + 15min] where possible
- "15min break" → let y = first x ≥ l + 15min for "15min break" at x;
  if no "15min break" just before l + 15min then "15min break" at y else nothing
- (−∞ or end of ("20s break" or "sleep")) and no (("20s break" or "sleep") for ≥ 20s) on (p, p + 20min] → // a shorter one is made up for before its first positions ask
  let t = first x ≥ p + 20min for "20s break" from x where no "rest mode" at x; // the chip is excluded in mode "rest"
  "20s break" from (if Resting on (p, t) then first x ≥ t for "20s break" from x where not Resting on (p, x] // a rest has one, at its start: the next is at its end
    else (if Resting just before t then first x ≥ l(Resting, t) for "20s break" from x where no "rest mode" at x else t))
- (end of "5min break" or end of (Resting for ≥ 15min)) and no ("5min break" for ≥ 5min or Resting for ≥ 15min) on (p, p + 1h] →
  let t = first x ≥ p + 1h for "5min break" from x where no "rest mode" at x;
  let u = (if Resting just before t then first x ≥ l(Resting, t) for "5min break" from x where no "rest mode" at x else t);
  if no "15min break" on [u, u + 5min) then "5min break" from u else nothing // a 15min break at a 5min one removes it
- end of (Resting for ≥ 15min) and no (Resting for ≥ 15min) on (p, p + 2h] →
  let t = first x ≥ p + 2h for "15min break" from x where no "rest mode" at x;
  "15min break" from (if Resting just before t then first x ≥ l(Resting, t) for "15min break" from x where no "rest mode" at x else t)
- "20s break" → no "exhausting the eyes"
- "5min break" → no "exhausting the eyes"
- "15min break" → no "exhausting the eyes"
- "sleep" → no "exhausting the eyes"
- "1h before bed" → no "exhausting the eyes"
- "sleep" → "1h before bed" on [l − 1h, l] where possible
- reserved: "20s break", "5min break", "15min break", "1h before bed", "sleep", "rest mode"
- "inactivity" ↔ no Tasks
