# optimization goals

goals: minimize "inactivity" ≫ (reach the presence ratio targets, reach the minimum time targets)

constraints:

L = "no computer unlocked" and "no phone unlocked"

- ("no computer unlocked" or "not on computer") and ("no phone unlocked" or "not on phone") → "no screen"
- "20s break" → "20s break" on [l, l + 20s) and no "20s break" at l + 20s
- "5min break" → "5min break" on [l, l + 5min) and no "5min break" at l + 5min
- "15min break" → "15min break" on [l, l + 15min) and no "15min break" at l + 15min
- (−∞ or end of "20s break") and no ("20s break" for ≥ 20s) on (p, p + 20min) →
  let t = the first possible position ≥ p + 20min for "20s break" where not L;
  "20s break" at t
- (end of "5min break" or "no screen" on [p − 15min, p)) and no ("5min break" for ≥ 5min or "no screen" for ≥ 15min) on (p, p + 1h) →
  let t = the first possible position ≥ p + 1h for "5min break";
  if L at t or L at t − ε then
    let u = the first possible position ≥ (l(L, t) if L at t, else l(L, t − ε)) for "5min break";
    if L at u − ε or "15min break" at u then nothing else "5min break" at u
  else "5min break" at t
- (end of "15min break" or "no screen" on [p − 15min, p)) and no ("no screen" for ≥ 15min) on (p, p + 2h) →
  let t = the first possible position ≥ p + 2h for "15min break";
  if L at t or L at t − ε then
    let u = the first possible position ≥ (l(L, t) if L at t, else l(L, t − ε)) for "15min break";
    "15min break" at u and (no "5min break" on the "5min break" interval at u) where possible
  else "15min break" at t
- "sleep" → "no screen"
- "20s break" → "no screen"
- "5min break" → "no screen"
- "15min break" → "no screen"
- "1h before bed" → "no screen"
- "sleep" → "1h before bed" on [l − 1h, l) where possible
- reserved: "20s break", "5min break", "15min break", "1h before bed", "sleep"
- constraints of a task tree, for example:
        - task A 100% → no task B
        - task A 80% → no task B or task B 20%
        - task A → no "no screen"
- start: "no screen" on (−∞, +∞), "inactivity" on (−∞, +∞), "sleep" on periodic intervals
