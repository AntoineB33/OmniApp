# optimization goals

goals: minimize "inactivity" ≫ (reach the presence ratio targets, reach the minimum time targets)

constraints:

L = "no computer unlocked" and "no phone unlocked"
T = task₁ or … or taskₙ, every task of the task tree

- ("no computer unlocked" or "not on computer") and ("no phone unlocked" or "not on phone") ↔ "no screen"
- "20s break" → "20s break" on [l, l + 20s] and no "20s break" at l + 20s + ε
- "5min break" → "5min break" on [l, l + 5min] and no "5min break" at l + 5min + ε
- "15min break" → "15min break" on [l, l + 15min] and no "15min break" at l + 15min + ε
- (−∞ or end of ("20s break" for ≥ 20s)) and no ("20s break" for ≥ 20s) on (p, p + 20min] →
  let t = first x ≥ p + 20min for "20s break" from x where not L at x;
  "20s break" from t
- (end of ("5min break" for ≥ 5min) or end of ("no screen" for ≥ 15min)) and no ("5min break" for ≥ 5min or "no screen" for ≥ 15min) on (p, p + 1h) →
  let t = first x ≥ p + 1h for "5min break" from x;
  if L at t or L at t − ε then
    let u = first x ≥ (if L at t − ε then l(L, t − ε) else t) for "5min break" from x;
    if L at u − ε or "15min break" at u then nothing else "5min break" from u
  else "5min break" from t
- end of ("no screen" for ≥ 15min) and no ("no screen" for ≥ 15min) on (p, p + 2h) →
  let t = first x ≥ p + 2h for "15min break" from x;
  if L at t or L at t − ε then
    let u = first x ≥ (if L at t − ε then l(L, t − ε) else t) for "15min break" from x;
    "15min break" from u
  else "15min break" from t
- "sleep" → "no screen"
- "20s break" → "no screen"
- "5min break" → "no screen"
- "15min break" → "no screen"
- "1h before bed" → "no screen"
- "sleep" → "1h before bed" on [l − 1h, l) where possible
- reserved: "20s break", "5min break", "15min break", "1h before bed", "sleep"
- "inactivity" ↔ no T
- constraints of a task tree, for example:
        - task A 100% → no task B
        - task A 80% → no task B or task B 20%
        - task A >0% → no "no screen"
- start:
  - not user edit: "no computer unlocked" on (−∞, +∞), "no phone unlocked" on (−∞, +∞), "inactivity" on (−∞, +∞)
  - user edit: "sleep" on periodic intervals
