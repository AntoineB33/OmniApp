// Three words more than the formal syntax has. "E allowed" is met at x if E at x can be chosen. "E ignoring F" is E read on the
// line as it would be if no rule placed F. The rules under "in turn:" are applied one position p after the other, from the chip to the
// right and, at one position, in the order they are written: each reads the line as those before left it.
// What a rule places comes before the goals: what the scheduler placed for them never keeps it out. Nothing is placed left of the chip.

given: Tasks, element types // the tasks of the task tree
given: TreeRules, rules // the constraints of the task tree, for example: task A 100% → no task B; task A 80% → no task B or task B 20%; task A >0% → "exhausting the eyes"
given: PresenceRatios, goals // reach the presence ratio targets
given: MinimumTimes, goals // reach the minimum time targets

goals: minimize "inactivity" ≫ (PresenceRatios, MinimumTimes)

- kept: "sleep" // its placement comes before the constraints
- "user action" → "exhausting the eyes"
- "no break" → "exhausting the eyes"

// The three screen breaks
Resting = no "exhausting the eyes"
Breaks = "20s break" or "5min break" or "15min break"
LookedAway = ("looking 20 feet away" or "sleep") for ≥ 20s
Taken = ("5min break" or "cancelled 5min break") for ≥ 5min // a cancelled one counts as taken
Rested = Resting for ≥ 15min
Rest5 = Resting ignoring Breaks and "5min break" allowed
Rest15 = Resting ignoring Breaks and "15min break" allowed

// A break is due at the first position p where nothing has stood for it for a while and where it can hold on: on (p, p + 1s], less than a
// second being no place for a break. If it is not allowed at p itself (a "user action", the chip in a mode that refuses it), p is excluded.
// Otherwise it goes back to where the rest it is in begins, or to the chip if that is further right, and is cancelled if that rest covers it.
// Where that rest leaves out its own first position (a "user action"), the break leaves out the one it goes back to.
- in turn:
  - no Rested on (p − 2h, p + 1s) and "15min break" allowed on (p, p + 1s] and no "15min break" on (p, p + 1s] →
    let s = (if "15min break" allowed at p and Rest15 just before p then first x ≥ l(Rest15, p) for "15min break" on (x, x + 1s] else p);
    if Rest15 just before p and no Rest15 at l(Rest15, p) then "15min break" on (s, s + 15min] where possible
    else "15min break" on [s, s + 15min] where possible // (a rest that covers it is one of 15 minutes: it is not due there)
  - no (Taken or Rested) on (p − 1h, p + 1s) and "5min break" allowed on (p, p + 1s] and no "5min break" on (p, p + 1s] →
    let s = (if "5min break" allowed at p and Rest5 just before p then first x ≥ l(Rest5, p) for "5min break" on (x, x + 1s] else p);
    if "5min break" allowed at p and Rest5 on (s, s + 5min) then "cancelled 5min break" on [s, s + 5min]
    else if Rest5 just before p and no Rest5 at l(Rest5, p) then "5min break" on (s, s + 5min] where possible
    else "5min break" on [s, s + 5min] where possible
  - no LookedAway on (p − 20min, p + 1s) and "20s break" allowed on (p, p + 1s] and no "20s break" on (p, p + 1s] →
    "20s break" on [p, p + 20s] where possible

- "20s break" → "looking 20 feet away"
- "5min break" → "looking 20 feet away"
- "15min break" → "looking 20 feet away"
- "1h before bed" → "looking 20 feet away"
- "sleep" → "looking 20 feet away" where possible // not at a "user action", nor where a mode says "exhausting the eyes"
- "looking 20 feet away" → no "exhausting the eyes"
- "sleep" → "1h before bed" on [l − 1h, l] where possible
- reserved: "20s break", "5min break", "cancelled 5min break", "15min break", "1h before bed", "sleep"
- "inactivity" ↔ no Tasks

// The modes at the chip: what its devices are, and the switches that are on. Where they cannot all hold, the one switched on last does, and of
// the others what it leaves possible.
- mode "no device is unlocked" → no ("computer" or "phone") and no "exhausting the eyes"
- mode "a computer is unlocked" → "computer"
- mode "a phone is unlocked and no computer" → "phone"
- mode "no break" → "no break"
- mode "not resting when unlocked" → ("computer" or "phone") and ("20s break" or "exhausting the eyes") or no ("computer" or "phone") and no "exhausting the eyes" // off by default
- mode "looking 20 feet away when locked" → "computer" or "phone" or "looking 20 feet away" // off by default
- mode "resting when locked" → "computer" or "phone" or no ("exhausting the eyes" or "looking 20 feet away") // on by default
- mode "inactivity" → "inactivity"
