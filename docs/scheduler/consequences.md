This file compiles answers to questions about the requirements. Those answers don’t bring any more information, as they directly derive from them.

- Undefined optimization concepts: if the requirements don’t define the optimization concepts, then it doesn’t limit what the program must do about it.
- When the requirements say “almost instantly” without giving a concrete time limit, it means the requirements don’t impose a concrete time limit.
- A 20s screen break can happen as soon as the user unlocks the computer. It is because the user could have been reading a book close to its eyes the whole time the computer was locked.
- In default_scheduler_rules.md, the and clauses must not be read as or clauses.
- If a user edit forbids "20s break" on [now, +∞), then there is no 20s break in the future.
- if the user is still on the computer but bed time is in 10 minutes, then with the default set of rules the next 10 minutes are scheduled with “1h before bed”
- In default_scheduler_rules.md, "all computer shut" and "all phone shut" are "no computer unlocked" and "no phone unlocked": the requirements define no other element for a device that is locked.
- In default_scheduler_rules.md, a "5min break" whose t (one hour after i) is already left of the "now line" chip is placed at the chip: a generated script cannot change the left side of the chip, and "as close as possible to i" is then the chip.
- In default_scheduler_rules.md, the screen elements ("20s break", "5min break", "15min break", "no screen", "1h before bed", "sleep", "no computer unlocked", "no phone unlocked", "not on computer", "not on phone") are always 100%, since it is not specified otherwise.
- In default_scheduler_rules.md, i = −∞ places the first "20s break" at the "now line" chip (or the first position on its right verifying not ("no computer unlocked" and "no phone unlocked")): nothing left of the chip can change.
- A 5min break moved to p gives way to a 15min break at p. A 15min break moved to p removes any 5min break at p, except a break that can't be removed: one the user placed.
- The 5min "p − ε" cancel can only fire when the break couldn't start at the lock's start, for example because the lock started left of the chip.
- Take a 5-minute break whose due time t is inside a lock that started at i + 55 min and lasts less than 15 min. The check moves the break to the lock's start, which is inside (i, i+1h). That break now "overlaps (i, i+1h)", but since this check must not be done again, it isn't cancelled.
- "inactivity" is not much defined in docs\scheduler\
- Only goal 1 is said to come before the others. The English doesn't say how 2 and 3 compare, so the formal version groups them in parentheses.
- If the scheduler places a 20s break starting at t, then [t, t+20s] is 20s break.
- The startup state is not a user edit.
- When the scheduler places a no screen period in the future, it uses “no computer unlocked” and “no phone unlocked”
