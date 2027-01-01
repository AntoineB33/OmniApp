# New-user walks of the Search window's ▾

User 2026-11-28: *"I want proper tree architectures to ensure very intuitive navigation for a new user to easily and
rapidly get to the element they want. They don't know in advance where to look, and they don't necessarily read fast."*

Each Search-window walk is a request a new user makes, what they think at each step, and what they hover and set. Every walk starts
the same way: **Search** in the left-side menu (*"lists are made there"*), then the **▾** beside the bar (*"the options
must be behind the arrow"*). The root reads: Recent, Currently on, Find by text, Which elements, Order, Display, Tasks &
targets, Calendar, Alarms timers & alerts, App & history, Other pages.

`NewUserWalksTest` holds every Search-window walk below as data (the request, the categories hovered, the configuration set) and fails
when one stops leading there, or when a top category has no walk. A request the tree cannot answer is fixed in the tree
first, then added to the test and here.

## Find by text

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| tasks whose description mentions the dentist | "Typing dentist finds names only. Where do I say *description*?" | Find by text › Where to search › **Description**, then type "dentist" in the bar |
| the word run, not running | "It must be about how the text matches." | Find by text › Matching › **Match whole word** |
| tasks with gym or sport | "Two words, either one." | Find by text › **Search bars** › add a bar, formula OR |
| tasks whose subtasks say buy | "Found by what's under them." | Find by text › Where to search › In children › **Search the children** |

## Which elements

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| only the alarms and the timers | "Which elements: that's choosing what's listed." | Which elements › **Types** › alarm, timer |
| everything but one task | "Leave one out." | Which elements › Include & exclude › **Excluded elements** |
| what I changed yesterday | "A day. Date & calendar." | Which elements › Date & calendar › **Dated from** › span *yesterday* |
| what is on my calendar tomorrow at 3 pm | "The calendar, at a moment." | Which elements › Date & calendar › **Is on the calendar at** |
| the tasks with no parent task | "Parents." | Which elements › By parent or child › **Has no parent of the types** › task |
| the subtasks of Work | "Children of something." | Which elements › By parent or child › **Children of** › Work |
| the alarms changed on a day a timer ran | "Two things: first, when did the timer run?" | App & history › History › **Changed element** › the timer: its units give the day. Then a new list: Which elements › Types › alarm; Date & calendar › **Changed from** › that day (and **Changed until**) |

*Fixed 2026-11-28:* "the subtasks of Work" had no filter ("By parent" listed parents only): **Children of** lists the
direct children, here and under Tasks. A request across types had no path: **Changed from / Changed until** lists the
elements a history unit changed in a span, so the day one thing happened is read off its history, then asked of another
type.

*Fixed 2026-11-28:* "yesterday" had only **Dated on**'s weekday chips, which also list the same weekday of every other
week. **Dated from** has today, yesterday, the last 7 and 30 days in a drop-down beside its field, which fill it and
**Dated until**.

## Order

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| everything by name | "Order." | Order › **Sort by** › name |
| the alarms by their time | "Order, again." | Order › **Sort by** › *alarm: time* |
| the same, by someone who thinks "alarms" first | "Alarms have their own options." | Alarms, timers & alerts › Alarms › **Sort by** › time |

*Fixed 2026-11-28:* Order's Sort by offered the whole list's methods alone; a type's ("alarm: time", "history unit:
date") stood only under that type. Both now write the one list of methods. The ▾'s bar finds a Sort by by its methods:
"sort by date", "sort by time".

## Display

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| this window bigger when it opens | "How it looks." | Display › **Size** |
| the results opened on their children | "How it looks." | Display › **Expand the results** |

## Tasks & targets

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| the tasks I took out of every tree | "Tasks." | Tasks & targets › Tasks › **In a task tree** › *no (taken out of every tree)* |
| the tasks the scheduler can place | "Tasks." | Tasks & targets › Tasks › **Schedulable** › yes |
| the tasks of one category | "Tasks." | Tasks & targets › Tasks › **Category** |
| the tasks with no category | "Tasks." | Tasks & targets › Tasks › **Has a category** › no |
| the subtasks of Work | "Tasks, under one." | Tasks & targets › Tasks › **Children of** › Work |

*Fixed 2026-11-28:* the category filter picks one category and has no "none": **Has a category** › no.

*Fixed 2026-11-28:* "In a task tree › no" never said *deleted*; it reads "no (deleted)", and the ▾'s bar finds it by
"deleted".
*Changed 2026-12-01:* a task out of every tree is not deleted (user rule: deleted is "removed from anywhere in the
db"); the choice reads "no (taken out of every tree)". A deleted task is listed nowhere.

## Calendar

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| the restrictive periods I made myself | "Periods are on the calendar." | Calendar › Restrictive periods › **Default periods** › *no (yours)* |
| the periods never put on the calendar | "Same place." | Calendar › Restrictive periods › **On the calendar** › no |

*Fixed 2026-11-28:* "Default periods" read yes / no; they read "yes (the app's)" / "no (yours)".

## Alarms, timers & alerts

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| the alarms that are off | "Alarms." | Alarms, timers & alerts › Alarms › **State** › off |
| the alarms ringing at the weekend | "Alarms, their days." | Alarms, timers & alerts › Alarms › **Rings on** › Sa, Su |
| the timers running now | "Timers." | Alarms, timers & alerts › Timers › **State** › running |
| the repeating reminders | "Reminders." | Alarms, timers & alerts › Reminders › **Repeats** |
| the screen-break notifications | "Notifications are alerts." | Alarms, timers & alerts › Notifications › **From** › screen break |
| the notifications of the last 7 days | "Same place, a span." | Alarms, timers & alerts › Notifications › **Dated from** › span *last 7 days* |

## App & history

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| the history units about a window opening or closing | "History." | App & history › History › **What was done to a window** › opened, closed; **Sort by** › date |
| the same, by someone who thinks "windows" first | "It's about windows." | App & history › Windows › **What was done to a window** |
| the history, newest first | "History." | App & history › History › **Sort by** › date, descending |
| what I undid | "History." | App & history › History › **Undone** › yes |
| every change to my alarm Wake up | "History of one thing." | App & history › History › **Changed element** |
| yesterday's history | "History, a day." | App & history › History › **Dated from** › span *yesterday* |
| the windows minimized now | "Windows." | App & history › Windows › **State** › minimized |
| the keyboard shortcuts I changed | "Shortcuts." | App & history › Keyboard shortcuts › **Rebound** › yes |

*Fixed 2026-11-28:* no filter said what a unit did to a window ("Changed element types › window" also listed every move);
"Category › window navigation" looked like the answer and held only focus moves (it reads "focus moves between windows").

## Other pages

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| my Claude prompts in one project | "Not the scheduler: another page." | Other pages › Claude Code logs › Prompts › **Project** |

## The task tree

User 2026-11-28: *"Start with adjusting the task tree with particular situations."* These walks start on the Task
Scheduler's tree, where a new user's first move on a task is a **right-click** on its row (*"what can I do with
this?"*). The menu reads, from the top: start this task now, **rename (enter)**, **add a sub-task**, **delete (del)**,
edit task, copy id, copy path, deep copy, collapse. **edit task** opens the task's own window, whose actions read as a
handful of categories, each a click to open: Open or remove from the list, Notes (md elements), Clicks and keys,
**Open & go to**, **Calendar**, **How long it takes**, **Priority & inputs**, **Sub-tasks & place in the tree**, **Categories**,
**Copy, create & delete**. `TaskActionsTreeTest` holds every walk below.

| Situation and request | Thinking | Clicks |
| --- | --- | --- |
| a new tree, first task "Dentist": give it a step "Book it" | "Something *under* it. Right-click." | right-click Dentist › **add a sub-task**, type "Book it", Enter |
| a typo in "Dentsit" | "Rename. Right-click." | right-click › **rename (enter)** (also: Enter on the selected row) |
| a task no longer wanted | "Delete. Right-click." | right-click › **delete (del)** (also: Delete on the selected row) |
| the dentist takes at least 45 min | "How long… it's the task's own setting: edit it." | right-click › edit task › **How long it takes** › Minimum time |
| a 10-min warm-up, then the run | "Splitting its time." | edit task › How long it takes › **Schedule unit** |
| do it right now | "Right-click shows it first." | right-click › **start this task now** (or edit task › Calendar › Start now) |
| put it on Thursday at 6 pm | "The calendar." | edit task › **Calendar** › Add to the calendar |
| may it happen during Sleep? | "When it can be placed: the calendar." | edit task › Calendar › **Resilience** |
| move its blocks already placed | "The calendar, its blocks." | edit task › Calendar › **Checked blocks** |
| where is it on the calendar? | "Go there." | edit task › **Open & go to** › Go to calendar |
| a task found in a Search window: where is it in the tree? | "Go there." | edit task › Open & go to › **Go to task tree** |
| it should count more than its siblings | "How much it counts: priority." | edit task › **Priority & inputs** › Priority weights |
| how important is it overall? | "Priority." | edit task › Priority & inputs › **Relative priority** |
| running also counts for Health | "It counts for another task." | edit task › Priority & inputs › **Set of tasks** |
| "Groceries" also belongs under Home | "A second place in the tree." | edit task › **Sub-tasks & place in the tree** › Add under |
| a task mirrored in three places: which? | "Its places." | edit task › Sub-tasks & place in the tree › **Paths** |
| give it my usual sub-steps | "Its sub-tasks." | edit task › Sub-tasks & place in the tree › **Add default sub-tree** |
| a tree 6 levels deep, everything opened: tidy up | "Close what's under it." | right-click › **collapse** (level 0 closes all, 1 keeps its children) |
| label it urgent | "A label is a category." | edit task › **Categories** › Add a category |
| a second gym task like this one | "A copy." | edit task › **Copy, create & delete** › Duplicate |
| send the branch as text | "Copy, with what's under it." | right-click › **deep copy** (or edit task › Copy, create & delete › Deep copy) |
| write why I do it | "A note." | edit task › **Notes (md elements)** |
| 300 tasks: where is "dentist"? | "Lists are made in Search." | left-side menu **Search**, type "dentist": each row says its path |
| a word typed anywhere in the actions | "I'll type what I want." | edit task, type "minimum" in the actions' bar: its category opens on it |

### Full walk: “Kotlin Coroutines & Flow”

#### Make the parent task and its four children

**What the new user is thinking:** “I want one place for this subject, with its four learning topics underneath it. I
should start from the task-tree row that will own the new subject, then create each topic while that subject is the
selected parent.”

**Actions:**

1. In the Task Scheduler, find the task-tree root row for the tree where this subject belongs.
2. Right-click that root row.
3. In the context menu, click **add a sub-task**.
4. Type `Kotlin Coroutines & Flow` into the new child row.
5. Press Enter to finish naming the parent task.
6. Right-click the new `Kotlin Coroutines & Flow` row.
7. Click **add a sub-task**.
8. Type `Coroutines Basics` into the new child row.
9. Press Enter to finish naming it.
10. Right-click `Kotlin Coroutines & Flow` again.
11. Click **add a sub-task**.
12. Type `Structured Concurrency` into the new child row.
13. Press Enter to finish naming it.
14. Right-click `Kotlin Coroutines & Flow` again.
15. Click **add a sub-task**.
16. Type `Kotlin Flows` into the new child row.
17. Press Enter to finish naming it.
18. Right-click `Kotlin Coroutines & Flow` again.
19. Click **add a sub-task**.
20. Type `Android Integration` into the new child row.
21. Press Enter to finish naming it.

The result is one parent with four children. Each new child is created under the parent because the user invokes
**add a sub-task** on the parent row, not on a sibling.

#### Add one progression input to each child

**What the new user is thinking:** “Each topic needs its own progress value. I will add the same input name to each
topic, so I can read that topic's value in its formula. I expect a new integer input to start at zero.”

The user now performs the following complete sequence on `Coroutines Basics`:

1. Right-click the `Coroutines Basics` row.
2. Click **edit task**.
3. In the task's action window, find and open **Priority & inputs**.
4. Click the **Inputs** action.
5. Click the field labelled **New integer input**.
6. Type `progression`.
7. Click **Add input**.
8. Confirm the editor now shows `progression: 0`, with an up arrow and a down arrow.

The user repeats that full sequence for `Structured Concurrency`:

1. Right-click the `Structured Concurrency` row.
2. Click **edit task**.
3. Open **Priority & inputs**.
4. Click **Inputs**.
5. Click **New integer input**.
6. Type `progression`.
7. Click **Add input**.
8. Confirm `progression: 0` appears with up and down arrows.

The user repeats that full sequence for `Kotlin Flows`:

1. Right-click the `Kotlin Flows` row.
2. Click **edit task**.
3. Open **Priority & inputs**.
4. Click **Inputs**.
5. Click **New integer input**.
6. Type `progression`.
7. Click **Add input**.
8. Confirm `progression: 0` appears with up and down arrows.

The user repeats that full sequence for `Android Integration`:

1. Right-click the `Android Integration` row.
2. Click **edit task**.
3. Open **Priority & inputs**.
4. Click **Inputs**.
5. Click **New integer input**.
6. Type `progression`.
7. Click **Add input**.
8. Confirm `progression: 0` appears with up and down arrows.

The arrows change only the task's input. The up arrow is unavailable at 5, and the down arrow is unavailable at 0.

#### Set the example inputs

**What the new user is thinking:** “I can test the values I mentioned without changing the other topics. The inputs
start at zero, so I need three upward steps for `Coroutines Basics` and two for `Structured Concurrency`.”

For `Coroutines Basics`, the user:

1. Right-clicks `Coroutines Basics`.
2. Clicks **edit task**.
3. Opens **Priority & inputs**.
4. Clicks **Inputs**.
5. Clicks the up arrow beside `progression` once; the displayed value changes from 0 to 1.
6. Clicks that up arrow a second time; the displayed value changes from 1 to 2.
7. Clicks that up arrow a third time; the displayed value changes from 2 to 3.

For `Structured Concurrency`, the user:

1. Right-clicks `Structured Concurrency`.
2. Clicks **edit task**.
3. Opens **Priority & inputs**.
4. Clicks **Inputs**.
5. Clicks the up arrow beside `progression` once; the displayed value changes from 0 to 1.
6. Clicks that up arrow a second time; the displayed value changes from 1 to 2.

The user leaves `Kotlin Flows` and `Android Integration` at 0. To check the stated zero case later, the user does not
need to press either arrow for those tasks.

#### Make each child's relative share depend on its input

**What the new user is thinking:** “The input is not itself a priority. I need to tell the app what fraction of the
parent's share each input should produce. I also need to choose the formula: knowing that one value is 0 and should
correspond to relative priority 1 does not tell me how values 1 through 5, or two siblings together, should map.”

For `Coroutines Basics`, the user:

1. Right-clicks `Coroutines Basics`.
2. Clicks **edit task**.
3. Opens **Priority & inputs**.
4. Clicks **Presence ratio target**.
5. In the **Presence ratio target evolutions** row, clicks **New**. This creates a target evolution for the task in this
   task's action window and selects it for editing.
6. In the **relative to** field, opens the task picker.
7. In that picker, clicks `Kotlin Coroutines & Flow`, making it the relative task.
8. In the **formula (the ratio, 0 to 1)** field, types the user's chosen expression using `progression`.
9. Checks that the formula is accepted and that no incoherence is shown for this target.

The user repeats the complete evolution setup for `Structured Concurrency`:

1. Right-clicks `Structured Concurrency`.
2. Clicks **edit task**.
3. Opens **Priority & inputs**.
4. Clicks **Presence ratio target**.
5. Clicks **New** in the **Presence ratio target evolutions** row.
6. Opens the **relative to** task picker.
7. Clicks `Kotlin Coroutines & Flow`.
8. Types the chosen `progression` expression into **formula (the ratio, 0 to 1)**.
9. Checks that the formula is accepted and that no incoherence is shown for this target.

The user repeats the complete evolution setup for `Kotlin Flows`:

1. Right-clicks `Kotlin Flows`.
2. Clicks **edit task**.
3. Opens **Priority & inputs**.
4. Clicks **Presence ratio target**.
5. Clicks **New** in the **Presence ratio target evolutions** row.
6. Opens the **relative to** task picker.
7. Clicks `Kotlin Coroutines & Flow`.
8. Types the chosen `progression` expression into **formula (the ratio, 0 to 1)**.
9. Checks that the formula is accepted and that no incoherence is shown for this target.

The user repeats the complete evolution setup for `Android Integration`:

1. Right-clicks `Android Integration`.
2. Clicks **edit task**.
3. Opens **Priority & inputs**.
4. Clicks **Presence ratio target**.
5. Clicks **New** in the **Presence ratio target evolutions** row.
6. Opens the **relative to** task picker.
7. Clicks `Kotlin Coroutines & Flow`.
8. Types the chosen `progression` expression into **formula (the ratio, 0 to 1)**.
9. Checks that the formula is accepted and that no incoherence is shown for this target.

The formula editor reads `progression` from the targeted task, and the relative task is the parent chosen in the picker.
The user must choose the actual expression. In particular, this walkthrough does not claim what the two values 3 and 2
produce: the request does not yet define the mapping from progression values to relative shares. If all four children
receive targets, their ratios also need to be coherent together under the scheduler's rules.

#### See inputs and relative priority while browsing task rows

**What the new user is thinking:** “I want to browse the subject and see both the value I change and the share that
results. Search can show the children under the parent, and its row layout can show both pieces of information.”

1. Click **Search** in the left-side menu.
2. In the Search window's configuration section, open **Which elements**.
3. Open **Types**.
4. Make sure **task** is checked.
5. Return to the Search window's search field.
6. Type `Kotlin Coroutines & Flow`.
7. In the result list, find the `Kotlin Coroutines & Flow` row.
8. Click its expansion arrow to show its child tasks.
9. Open the Search window's configuration drop-down.
10. Open **Display**.
11. Open **Row layout**.
12. Click **Add a part**.
13. Choose **priority relative to the parent (task rows)**.
14. Click **Add a part** again.
15. Choose **task inputs (task rows)**.
16. Read each child's progression value and relative share on its row.
17. To change one value, click its up or down arrow on that child's row, respecting the displayed 0–5 limits.

This row layout is optional; the same values and controls remain available through each task's **Inputs** action.

*Fixed 2026-11-28:* a task's window listed its 32 actions in one column, past the 15 rows a node may hold: they are
under the categories above (`SearchDomain.TASK_ACTION_CATEGORIES`, the same funnel as "Deep copy" and "Checked
blocks", which now stand inside Copy, create & delete and Calendar). Renaming, adding a sub-task and deleting were keys alone
(Enter, the arrow then a click, Delete): the right-click names them. "Md elements" reads "Notes (md elements)".

## Every other element's actions

User 2026-11-28: *"Yes, next tree."* Every type's element opened (a row's "edit…", a double-click, "Open") listed its
own settings, then a dozen rows every element has: New, Duplicate, Delete, Parents, Notes, Add / Remove a category,
Add to the calendar, Deep copy, Checked blocks. An alarm read 21 rows. The shared rows now stand under three
categories, **Calendar**, **Copy, create & delete** and **Categories, parents & notes**, and a type with many settings
groups its own. What says what the element is (its state, title, run, progression) stays at the top. No type opens on
more than 11 rows. `TaskActionsTreeTest` holds every walk below.

| Request | Thinking | Clicks |
| --- | --- | --- |
| my wake-up alarm on weekdays only | "When it rings." | the alarm › **When it rings** › Days |
| the alarm at 6:45 | "When it rings." | the alarm › When it rings › **Date and time** |
| the alarm softer, no voice | "How it rings." | the alarm › **How it rings** › Alert |
| turn the alarm off | "Its state, at the top." | the alarm › **State** |
| delete this alarm | "The row says delete." | the alarm › **Copy, create & delete** › Delete |
| every new alarm rings 30 s | "What a new one starts with." | the alarm › **Default configuration of a new alarm** › Rings for |
| start the timer | "At the top." | the timer › **Run** |
| the timer keeps counting past zero | "How it rings, when it's done." | the timer › How it rings › **Below zero** |
| water the plants every 3 days | "When it reminds." | the reminder › **When it reminds** › Every |
| the quota restarts every week | "Its loop." | the quota › **Its loop** › Loop |
| how far the quota is | "At the top." | the quota › **Target progression** |
| warn me 10 minutes before Sleep | "Notifications." | the period › **Notifications** › Notifications before |
| put the period on the calendar | "Calendar." | the period › **Calendar** › Add to the calendar |
| rename the category | "At the top." | the category › **Name** |
| file the chrono under a category | "Categories." | the chrono › **Categories, parents & notes** › Add a category |
| a note on the shortcut | "Notes." | the shortcut › Categories, parents & notes › **Notes (md elements)** |
| add an alarm tomorrow at 7 | "Where it rings: the calendar." | right-click the calendar at 7 tomorrow › **add…** › alarm |

*Fixed 2026-11-28:* alarm 21 rows, quota and reminder 19, restrictive period and timer 18 — past the 15 a node may
hold. A creation row ("New alarm") keeps its few default rows flat, as the default configuration's group does. The
calendar's own right-click menu (edit…, add…, day…, display…, lock…) was already short and is unchanged.

## One value to several elements: "every element's value"

User 2026-12-09: *"tell me the thinking process and actions (without any shortcut) of a new user that wants to run every
timer created earlier that day. There is a window showing with an added elements list section the user doesn't want to
change, but there is a timer row among them and the user sees the run action for timers in the action section."* Then
*"Make sure any other random scenario would be successful this time."* The walk first stopped at three places, then at a fourth (the user had to start T first; the + fixes it): "Run" had
no button (it was taken for live state); no filter knew when an element was created; and adding a timer to the
"running" pair in B left it in "idle" too, the row red, nothing written. All three fixed; `NewUserWalksTest.
timers_created_today_run_from_one_timer_s_row` holds the walk.

**The walk.** Window W, its added elements left alone; timer T among them, its "Run" in W's actions section — a row
titled **Run**, T's **Start**, **Pause** and **Reset** under it. Every timer is idle; T was made yesterday. (A first
version of this walk began "T › Run › Start": the user asked for today's timers, not T — user: *"What?"*.)

1. *"Start would start T alone, and T may not be today's. Is there a way to reach the others from here?"* At the right
   end of the Run row, a small blue point; hovered, it says **every element's value**. Click: under T's buttons, one row per value
   the timers hold — here one, titled by every timer's name, **idle** beside it, with a **context** row and a
   **states** row under it. No row of the elements that are no timers (user 2026-12-09).
2. *"No group of running ones: I'll make one."* Beside "every element's value", a **+**. Click: a new row at the bottom,
   empty; its **states** row says "Choose the contexts first."
3. *"Which timers go in it?"* Its **context** row is a field. Click: pop-up B, the account's elements, its added
   elements empty.
4. *"Only today's timers."* B's **▾** › **Which elements** › **Types**: only *timer*; **Which elements › Date &
   calendar › Dated from**, its drop-down › **today**. An element is dated at its creation (a history unit, a
   notification, a log entry at theirs). The results: the timers made today.
5. *"All of them."* Click the first, Shift+click the last, right-click › **add**. In W, the new row is titled by
   their names, **idle** beside it; they left the first row (an element is in one row). Its **states** row now shows
   **Start**, **Pause**, **Reset**.
6. *"Run them."* That **states** row's **Start**: every timer made today starts; T does not.

Had B added an alarm, the row listing the pairs would turn red, *"not possible: … not timers"* beside it, its info bubble
saying why and that nothing is written while it is red — every element keeps its value, which the app reads. Each pair
ends on a **🗑**: its elements are then in no pair, red, until moved to another.

W's added elements never changed. Every value an element holds and its row changes works so (`EveryValueWritesTest`):

| Request | Thinking | Clicks |
| --- | --- | --- |
| the three quotas called "Read" | "Their title." | a quota › Title › every element's value › "Read"'s context › B: add the two |
| pause every running chrono | "Their run." | a running chrono › Run › every element's value › its pair's **states** › Pause |
| 30 min for every task made today | "Their minimum time." | a task › Minimum time › every element's value › 30's context › B: Dated from today › add |
| these notes on that alarm too | "Its notes." | the alarm › Notes › every element's value › the note's pair › B: add the alarm |
| every workplace on Windows 11 | "Their system." | a setup › Operating system › every element's value › its context › B: add |

A value no element holds yet has no pair: make one with the **+**, give it its elements in B, then set the value in its
**states** row (steps 2–6).

## Markdown notes

Starting in the edit field described in the request, the user clicks where the link should go (setting the caret), then
right-clicks there. The menu says how to link without requiring them to know `[[...]]` syntax; the existing picker still
does the choosing and child-link semantics. The creation/link flow is covered by `MdEditorContextMenuTest` and
`MdLinkTest`; the later Search walk reuses the tested **Children of** setting.

| Request | Thinking | Clicks |
| --- | --- | --- |
| link this note to an existing note called "Projects" | "I want a connection. Right-click where it should go." | click the note field at the insertion point › right-click there › **Link an existing note** › click **Projects** in the md links list |
| make a new "Book appointment" note under the current note | "It belongs under this note, so use the child-note action." | click the note field at the insertion point › right-click there › **Create a child note** › type "Book appointment" at the caret › click **New md element “Book appointment”** in the md links list |
| find "Book appointment" later, when I only remember its parent | "I know where I put it: ask for that note's children." | left-side menu **Search** › open the **▾** › Which elements › **Types** › choose only Markdown elements › open the **▾** again › Which elements › By parent or child › **Children of** › choose the current note › read the Book appointment result |

## Categories, whatever the type

User 2026-11-29: *"customize the display of every row that the user would have given a custom category, and get a list
of all those rows sorted by the time the user gave them this category."* Every category is the user's (the app ships
none), so "a custom category" is any category. `CategoryRowsAndAddedInTest` and `NewUserWalksTest` hold it.

**The walk, step by step.**

1. *"I want a list of rows. Lists are made in Search."* Click **Search** in the left-side menu. The window opens on the
   tasks; the bar is empty.
2. *"It shows only tasks; I want everything that has a category. The options are behind the arrow."* Click the **▾**
   beside the bar. The root reads: Recent, Currently on, Find by text, **Which elements**, Order, Display, …
3. *"Which rows: that's 'Which elements'."* Hover **Which elements**. It reads: Types, Only this page's types, Letters at
   places, Include & exclude, Date & calendar, By parent or child, **By category**.
4. *"By category."* Hover it: **Has a category**, Children of, Category. Set **Has a category › yes**. The list now
   holds the tasks AND the alarms, timers, shortcuts… that carry one (a task-only filter would have hidden them; a new
   user does not think of "Types" first).
   - *"Only one category, 'Urgent'?"* Same node: **Children of › Urgent** (carrying a category is being its child).
5. *"Now the order: when I gave them the category."* Back to the root, hover **Order**; set **Sort by** and check
   **when given its category** (the ▾'s bar finds it by "sort by category"). Descending puts the latest first. A row
   given its category before the history began has no time and goes last.
6. *"Now how each row looks."* Hover **Display**: **Row layout** stands right there (until today it stood only under
   Tasks & targets › Tasks, where someone thinking "display" never looks). Set the parts a task row shows, in order.

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| every row I gave a category | "Which rows." | Which elements › By category › **Has a category** › yes |
| the rows of the category Urgent, whatever their type | "Same place." | Which elements › By category › **Children of** › Urgent |
| those rows by when they got their category | "Order." | Order › **Sort by** › *when given its category* |
| what a task row shows | "How it looks." | Display › **Row layout** |
| the tasks with no category | "Tasks." | Tasks & targets › Tasks › **Has a category** › no |

*Fixed 2026-11-29:* "Has a category" was a task filter (only under Tasks): set, it listed the tasks alone, and an alarm
carrying a category was never found. It is about every type now (read off the one parent index), under the new
**Which elements › By category** and still under Tasks. No order said when a category was given: **when given its
category** reads it off the history (`SearchDomain.categoryGivenAt`, the units not undone). **Row layout** also stands
under Display.

## The added elements list is a list like any other

User 2026-11-29: *"since the list in the added elements list section is a list like any other, what is in the list only
depends on its search configurations, which here would be: filter to only the rows that got added in window [window
id]; sort on the date the user added it in window [window id]; activate the mode 'added elements list' for those
rows."* Its ▾'s "Currently on" now reads exactly those three: **Added in window › this window**, **Sort by › when added
to the window**, **Added elements list** (with "A drop button per element"). No row is given beside them ("Listed from"
no longer names it).

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| why is this list holding these rows? | "What's on." | the list's ▾ › **Currently on** |
| the elements I added in my other Search window, here | "Which elements… taken in." | Which elements › Include & exclude › **Added in window** › that window |
| the added elements by name instead | "Order." | the list's ▾ › Order › **Sort by** › name |
| the added elements' rows offering "add" again | "What a right-click does." | Display › Interaction & menus › **Added elements list** › off |

*Fixed 2026-11-29* (user: *"Why only tasks? What do you mean 'before the history began'? 'its row goes last'?"*):
- **Row layout is every row's.** An alarm's row shows the parts it has, in the order set: type, arrow, title, details,
  categories, id, **when given its category**, **in the added elements of**; the task-only parts (path, percentages,
  minimum time, logo) are marked "(task rows)" in its drop-down.
- **When a category was given is kept with it** (`categoryTimes`), not only in the history, which keeps the last 1000
  units a category: before, an older gift had no time and its row went last — as if it were the newest. A category
  given before any time was kept (before this build, its unit since trimmed) is older than every dated one: it comes
  **first** in ascending order, and its row says "category given before <the oldest unit's date>".
- **Another window's added elements can be taken out of its list** from here (below).

## The rows of every added elements list

User 2026-11-29: *"get the list of rows that are in any added elements list right now, and decide which one to remove
them from a specific added elements list."* `CategoryRowsAndAddedInTest`, `NewUserWalksTest`.

1. *"A list of rows: Search."* Left-side menu › **Search**, then the **▾**.
2. *"Rows that are in the added lists… which elements are taken in."* Hover **Which elements › Include & exclude**:
   **Added in window**. Its drop-down offers off, this window, **any window**, then each Search window by name and id.
   Choose **any window**: the list holds every window's added elements, this window's first, each once, in the order
   each was added ("when added to the window" is its default order).
3. *"Which list is each one in?"* Hover **Display › Row layout**, add the part **in the added elements of**: each row
   says "added in Search (Search#2), Search (Search#3)".
4. *"Take it out of that one."* Turn on **Display › Interaction & menus › Added elements list**, select the rows,
   right-click: **remove from Search (Search#2)** — one entry per window whose list holds some of them, the count
   beside it when it holds several. It is that window's own change (its History Unit, its Ctrl+Z). In the window's
   own added elements list, the same rows offer "remove" for that list and "remove from …" for the others.

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| the rows in any added elements list right now | "Which elements, taken in." | Which elements › Include & exclude › **Added in window** › any window |
| which lists hold each row | "How the row looks." | Display › **Row layout** › *in the added elements of* |
| take them out of one of those lists | "What a right-click does." | Display › Interaction & menus › **Added elements list**, then the row's **remove from …** |

*Fixed 2026-11-29* (user: *"Any pop-up window is a search window."*): "any window" read the frames' lists alone. It
reads `App`'s one list of every Search window (`SearchDomain.addedListsOf`, the list "State in each window" and
"Recent › Elsewhere" read): the frames, the left-side menu, every window drawn in another — a field's pop-up (the
parents of a task, the tasks an evolution goes to), a drop-down's, an actions section — and the ▾ windows. A pop-up's
**remove from …** is that pop-up's own change: for a field whose list is its caller's value, it writes that value (the
task loses that parent). A menu button's saved window is listed, shown and not written from here, as everywhere.

## Rows of hidden added lists under "hello!", second; "yo", ninth

User 2026-11-29: *"Get every row that appears by default in the first level of an added elements list everywhere in the
app. Take those that appear in 'added elements' list sections that are hidden but in an open window that doesn't have a
tab in the system tray, and put them as children in a row named 'hello!' appearing as the second row of the resulting
list. Add a row named 'yo' as the 9th row. This row will have a button on it that opens a pop-up window with nothing in
the search section and the added elements list section."* The words, as the app has them: the *system tray* is the
window bar along the bottom; a window without a tab there is a pop-up (a field's list, a drop-down, a ▾ window), the
left-side menu or a window drawn inside another; an added elements section is *hidden* when retracted to its arrow or
taken off by the background menu; *the first level* is what was added (`Config.added`), not the children under a row's
arrow; *by default* is the list as its configuration opens, the rows only selected (shown while selected) left out.
`CategoryRowsAndAddedInTest`, `NewUserWalksTest`.

1. *"A list of rows: Search."* Left-side menu › **Search**. *"The options are behind the arrow."* Click the **▾**.
2. *"Rows that are in the added lists: which elements are taken in."* Hover **Which elements › Include & exclude** ›
   **Added in window**, choose **any window** in its drop-down. The list holds every Search window's first-level added
   elements, this window's first, each once.
3. *"Only some windows: open, no tab, the list hidden."* A second drop-down appeared beside "any window", reading
   **every window**. Open it and check **open**, **without a tab (a pop-up, …)**, **its added elements hidden**: it reads
   "open, without a tab, its added elements hidden", and the list holds only those windows' rows — call them R.
   (*Fixed 2026-11-29: "any window" could not be narrowed; nothing knew which window had a tab or hid its list.*)
4. *"Put them in a row named hello!: they need a parent."* Click the first row, **Ctrl+A** (every row selected, so every
   one is in the added elements, and the actions section acts on them all). In the actions section, open **Categories,
   parents & notes › Parents** and click its **add a parent** field: a Search pop-up whose first row makes a new task from
   the bar. Type
   **hello!**, choose **create “hello!”**: a task "hello!" (in no tree) is the parent of every row of R — tasks, alarms,
   windows' rows alike (`AddedCommand.NewParentTask`). Already there.
5. *"Now the whole list again."* Back in the ▾, uncheck the three boxes (**every window**): the list holds every added
   row again, R among them.
6. *"hello! is not in the list: no window added it."* Hover **Which elements › Include & exclude › Included elements**,
   pick **hello!**. It is listed whatever the filter says. Its arrow opens on R.
7. *"R is twice: under hello! and at the top."* Same node, **Excluded elements**, pick R's rows (or, quicker: Display ›
   Interaction & menus › **A drop button per element**, then each R row's ✕ at the top level — what is under hello!'s
   arrow is hello!'s child and keeps no ✕ of the list's). They stay under hello!.
8. *"hello! second."* Hover **Display › Interaction & menus**, turn on **Arrange by dragging**, then drag hello! under the
   first row. *"…and back to normal clicks."* Turn it off: the rows keep their places — **Order › Sort by** now reads
   *the order dragged into* first, which says why. (*Fixed 2026-11-29: the order was read only while dragging was on, so
   hello!'s arrow, which a press opens, could not be used in the order the user made.*)
9. *"yo, ninth, with a button that opens an empty pop-up."* *"A row named yo: a new element."* In the bar of the
   **Included elements** pop-up, type **yo**: its first row makes a task "yo", in no tree, included at once.
   *"A button on it: what a click does is its own behaviour — 'Clicks and keys'."* Select **yo**; in the actions
   section open **Clicks and keys › these elements' own › click on its button** and choose **opens a pop-up window**. A
   **▾ window** button stands at the right of yo's row; clicked, a Search pop-up stuck to it shows nothing in its search
   section and nothing in its added elements list. What the user sets in it stays with the button. Then step 8 drags
   yo ninth. (*Fixed 2026-11-29, user rule: "Any button/field that open a window do it because they have this behavior
   defined in their action section … something the user can change". "Clicks and keys" only said what the presses do;
   it now sets the button's, `PressBinding`.*)

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| the first-level rows of every added elements list | "Which elements, taken in." | Which elements › Include & exclude › **Added in window** › any window |
| only those of open pop-ups whose added list is hidden | "Same row: which windows." | Added in window's check boxes › **open, without a tab, its added elements hidden** |
| make them the children of a new row hello! | "A parent." | Ctrl+A, actions › Categories, parents & notes › Parents › **add a parent** › create “hello!” |
| hello! in the list though no window added it | "Leave one in." | Which elements › Include & exclude › **Included elements** |
| R out of the top level, kept under hello! | "Leave them out." | Which elements › Include & exclude › **Excluded elements** |
| hello! second | "Move it." | Display › Interaction & menus › **Arrange by dragging**, drag, turn it off |
| why the rows keep that order | "Order." | Order › **Sort by** › *the order dragged into* |
| a row yo with a button opening an empty pop-up | "What a click does: its own behaviour." | yo's actions › **Clicks and keys** › these elements' own › **click on its button** › opens a pop-up window |

## Pizza: the ▾ contexts of lists holding 3–54 rows; "hello world" on row 2 of the lists they open from

User 2026-12-01: *"Create a category 'pizza', associate it to every context that matches this: the context is associated
to window B, which opens from the down arrow of window A, and A would show between 3 and 54 rows if it was open right
now. Then, the second row of the list that has a 'pizza' context as the down arrow must have a text on the left side
saying 'hello world'."* The words, as the app has them: a **context** is the place a window appears from and holds the
defaults of its search configurations; **the ▾ of a list has a context of its own per list** (`arrow:<the list's
context>`, as deep as three ▾), whose parent in the element tree is the list's context ("opens from"); *would show if
open right now* is the list its context's default lists over the account now (`SearchDomain.contextRows`, what a
context's "Row 3: …" facts read). `PizzaWalkTest`, `NewUserWalksTest`.

**Step 1: the ▾ contexts, and "pizza" given to them.**

1. *"Contexts are things of the app; a list of them is made in Search."* Left-side menu › **Search**. *"The options are
   behind the arrow."* Click the **▾** beside the bar.
2. *"I want contexts, not tasks."* Hover **Which elements**, open **Types**, check **context** alone (or type "context" in
   the ▾'s bar). The list holds every context, by name: "default of a Search window", "default of the down arrow (▾) of
   a Search window"…
3. *"Something about how many rows a list shows."* Still in **Which elements**: **Rows it lists** stands right under
   Types. (Typed "rows" or "down arrow" in the ▾'s bar finds it too; so does **App & history › Contexts (where lists
   open)**, where a user who went looking for "contexts" lands.) Type **3** in "from", **54** in "to".
4. *"Not B's own rows: A's, the list B opens from."* Its drop-down reads **in its own list**; choose **in the list it
   opens from**. The list now holds the ▾ contexts whose list holds 3 to 54 rows now — only a ▾ has a list it opens
   from, so nothing else is left. Each row's arrow shows the ▾ of that ▾ (window C), its own context.
5. *"Give them all a category."* Click the first row, **Ctrl+A** (every row selected is added; the actions section acts
   on them all). In the actions section, open **Categories, parents & notes › Add a category**, type **pizza**: the
   field's first row reads **create “pizza”**. Choose it: the category is made and given to every added context
   (one History Unit for the category, one for the links; Ctrl+Z takes each back).

**Step 2: "hello world" at the left of row 2 of the lists whose ▾ is pizza.**

6. *"Now the lists A whose down arrow is a pizza context."* Back in the ▾: **Which elements › By category** holds **Its ▾
   has the category** (also under App & history › Contexts). Check **pizza**; turn **Rows it lists** off (its ✕). The
   list holds the contexts A — the parents of the pizza contexts.
7. *"Change what these lists show."* **Ctrl+A**. In the actions section, **Their search configurations** (a context's
   own action) shows what is on in the first one and a **▾**: the same tree as any Search window's, writing into every
   added context at once, field by field.
8. *"A text on a row: how a row is drawn."* In that ▾, hover **Display**: **Text at the left of a row**. Type **2** in
   "row", **hello world** in the text. Every list opened in one of those contexts draws "hello world" at the left of its
   second row; "Currently on" of their ▾ says it.

*Or, the category way:* the same text can be put on the contexts through a category of theirs — give the A contexts a
category ("pizza lists") at step 7, then that category's **Settings in its contexts** ▾ sets it in every context the
category is given, now and later. This is how the app's own **check box list** category works: given to the
drop-downs whose options have check boxes, it turns **Right-click checks it alone** on in each of them.

| Request | Thinking | Hovers › set |
| --- | --- | --- |
| the ▾ contexts of the lists showing 3 to 54 rows | "How many rows: which elements." | Which elements › **Rows it lists** › 3 to 54, *in the list it opens from* |
| the same, looking for contexts first | "Contexts are the app's." | App & history › Contexts (where lists open) › **Rows it lists** |
| give them a new category pizza | "A category." | Ctrl+A, actions › Categories, parents & notes › **Add a category** › create “pizza” |
| the lists whose ▾ is a pizza context | "By category." | Which elements › By category › **Its ▾ has the category** › pizza |
| hello world at the left of their second row | "How a row looks." | Ctrl+A, actions › **Their search configurations** › ▾ › Display › **Text at the left of a row** |
| what a category sets in its contexts | "The category's own." | the category's actions › **Settings in its contexts** |

*Fixed 2026-12-01:* every ▾ opened in one context, whatever list it was of, so "the context of B, opened from A" could not
be told apart (`ContextDomain.arrowContextId`, `openerOf`; the ▾ contexts inherit the configurations tree's default as
the account has it). Nothing counted a context's rows (**Rows it lists**), nothing found a list by its ▾
(**Its ▾ has the category**), "Add a category" could not make one, a context's configurations could only be changed from
each configuration's "State in each context", nothing put a text on one row (**Text at the left of a row**), and a
category could set nothing in the contexts it is given (**Settings in its contexts**, the app's **check box list**).

## A new task from the left-side menu, and its name

User 2026-12-01: *"Add a button in the left-side menu of the Task scheduler page that creates a new task, and opens a
window showing only the action section, and has only the new task element in the added elements list section. Then,
click the button, modify the name of the task, then make it back to the default name, then change what is the default
naming system of a task element, then set back the default default naming system, then change the default default
naming system, etc…"* `NewTaskNamingWalkTest`, `TaskActionsTreeTest`.

The model under it: a new task's name comes from **a chain of defaults** (`NewTaskDefaults.naming`, `TaskNaming`). Level 0
is the naming system a new task is named by; level 1 is its default (what "back to its default" gives level 0); level 2 the
default's default; and so on, as deep as the user goes. A level with no name of its own **follows its default**, so it
changes when its default changes. Below the last level is the app's, "New task". `{n}` in a name is a number.

1. *"I want a new task. The menu on the left lists what I can do."* The left-side menu reads **New task**. Click it.
   A window opens beside the others (a new one at each click): only its actions, about one task called **New task**.
   (The added elements list holds that task alone; it is taken off like the search section, by the background menu.)
2. *"Change its name: the first thing I see."* The top reads: Open or remove from the list, **Name**, then Open & go to,
   Calendar, How long it takes… Type **Dentist** in Name's field, Enter (or click away). One History Unit.
3. *"Back to how it was: there's a button right beside it."* **back to the default name**: it reads "New task" again.
   (The line under the field says where that default comes from: *Default configuration of a new task › Name of a new
   task*, and what it is now.)
4. *"Change how new tasks are named. That's about making a new one."* Open **Copy, create & delete** (New, Duplicate, Copy ids
   stand there): inside, **Default configuration of a new task**. Its first row, **Name of a new task**, reads "New task"
   and "follows its default, the row below". Type **Task {n}**, Enter: it reads "its own". Step 3's button would now give
   "Task 1".
5. *"Back to the default naming system."* The same row's **back to its default**: "New task", "follows its default".
6. *"Change the default of that default."* The row under it, **Its default**: type **Chore**. The row above follows it:
   both read "Chore", and a third row has appeared, **The default of its default**, reading "New task" (the app's).
7. *"Etc."* Each row has its way back; there is always one more row than the deepest one set; the last line names the
   app's. Back on the first row, **back to its default** gives whatever the rows below say now.

| Request | Thinking | Clicks |
| --- | --- | --- |
| a new task, alone in a window | "The menu on the left." | left-side menu › **New task** |
| rename it | "Its name, at the top." | its actions › **Name** |
| its default name back | "Beside the name." | Name › **back to the default name** |
| every new task named Todo 1, Todo 2… | "Making new ones." | Copy, create & delete › Default configuration of a new task › **Name of a new task** › `Todo {n}` |
| that back as it was | "Same row." | Name of a new task › **back to its default** |
| change what "back to its default" gives | "The default's default." | the row below, **Its default** (and **The default of its default** below it…) |
| typed "naming" in the actions' bar | "I'll type it." | the actions' bar finds Name of a new task (also "default name", "back") |
| a new task without "can use token" | "What a new one starts with." | Copy, create & delete › Default configuration of a new task › **Categories of a new task** › ✕ |

*Fixed 2026-12-01:* a task had **no name of its own among its actions** (an alarm, a timer, a quota had "Title"): it was
renamed only in a tree cell, which a task made by "New" does not have. A new task's name was "New task" written twice in
the code (the Search window's "New", "add a parent › create"), with no setting: now one funnel, `TaskNaming.newTaskName`.
The left-side menu had no button making an element; a menu button can now (`CustomMenuButton.creates`), and say which
sections its window shows (`sections`: the Calendar button's "actions alone", now any button's).

## The token limits

User 2026-12-01: *"By default there must be a button in the left-side menu of the task scheduler that opens a window
showing two rows. The first says 'Claude: [percentage]' and the second says 'Gemini: [percentage]'. Both have the category
'token limits'. By default, there is a category 'token limits'. A quota associated with this category progresses only on
tasks associated with the category 'can use token'. By default, a task is associated to the category 'can use token'."*

Said in the model, nothing beside it: two ordinary categories the app puts in once (`TokenLimits`), two quotas, Claude
and Gemini, children of "token limits"; "progresses only on tasks of" is a setting of a category
(`Category.quotasProgressOn`): a quota carrying it moves only while a task carrying one of those categories is on the
line (its record behind the now-line, its blocks ahead). Every task the account held was given "can use token" once;
every new task is given it by its default configuration.

| Request | Thinking | Clicks |
| --- | --- | --- |
| where are my Claude and Gemini limits at? | "The menu on the left." | left-side menu › **Token limits**: "Claude: 43 %", "Gemini: 12 %" |
| more on Claude: what is due, its loop | "Open it." | double-click Claude › **Target progression** (it says what it moves on) |
| this task does not use tokens | "A label of the task." | the task's actions › Categories › **Remove a category** › can use token |
| a new limit, Mistral, counted the same way | "A quota, filed under token limits." | Search › ▾ Which elements › Types › quota; New; its actions › Categories, parents & notes › **Add a category** › token limits |
| why does Claude not move? | "The quota says." | Claude › Target progression: *moves only while a task of "can use token" is on the line* |
| count a limit only on my coding tasks | "What the category does to its quotas." | the category's actions › **Its quotas progress only on tasks of** › coding |
| the percentage on any quota row | "How a row looks." | ▾ › Display › Row layout › **target progression (quota rows)** |

## A day without Gemini

User 2027-01-01: *"A new user wants to add a large element on a day where the user can't use Gemini. By default, all tasks
allow the user to use Gemini. The Gemini quota element that counts the current ideal state of the quota must be adjusted
automatically. The user can see the ideal quota in 5h as well."* `NoGeminiDayWalkTest`.

1. *"It goes on Saturday."* Right-click the calendar on Saturday at 8:00 › hover **add…** › **Tasks** › **New task**.
   "Add to the calendar" opens by itself: *ends* **12 hours** after the start › **Add**. It allows Gemini, as every task does.
2. *"No Gemini on it. That's about this block."* Right-click it › hover **edit…** › the task › **Categories** › **Add a
   category** › **can't use Gemini** (or type "gemini" in the actions' bar).
3. *"And my quota?"* Left-side menu › **Token limits**: "Gemini: 38.5 % · in 5h: 41.7 %" (it read 35.7 % before, in a week lived whole
   until Wednesday noon). Nothing was typed there: the same quota has twelve hours less to be used in, so more of it is due
   by now. Claude has not moved.

| Request | Thinking | Clicks |
| --- | --- | --- |
| no Gemini during this task | "A label of the task." | its actions › Categories › **Add a category** › can't use Gemini |
| no Gemini and no Claude | "No tokens at all." | its actions › Categories › **Remove a category** › can use token |
| where should Gemini be in 5 h? | "Beside where it is now." | left-side menu › **Token limits**: "in 5h: …" |
| the same for Claude | "Another time to look at it." | Claude › Progression at other times › **+ In some hours** |
| in 3 h, not 5 | "Same place." | Gemini › Progression at other times › in **3** hours from now |
| no Claude during this task | "As for Gemini." | Add a category › type "can't use Claude" (made); that category's actions › **Quotas its tasks stop** › Claude |

User 2027-01-01: *"As long as it can be done both ways it is correct. The new user can also create quota elements that looks for
other things than having specific categories (anything must be possible in the app)."* A quota's actions hold **When it
moves**: **Moves only while on the calendar** and **Stands still while on the calendar**, each a Search window's own bar and ▾, with what it
finds said under it. Whatever a search finds among tasks, restrictive periods and calendar blocks can be looked for.

| Request | Thinking | Clicks |
| --- | --- | --- |
| the other way round: only tasks that can use Gemini | "Gemini looks for a category, my block hasn't it." | give the tasks a category "can use Gemini"; Gemini › When it moves › **Moves only while on the calendar** › Choose › ▾ Tasks & targets › Tasks › **Category** |
| a quota of my own, 20 h of anything called "read" | "A new quota, it looks for a name." | Search › ▾ Types › quota; New; **When it moves** › Moves only while… › Choose › type "read" |
| a quota that stops during meetings | "Stands still." | the quota › When it moves › **Stands still while…** › Choose › type "meeting" |
| a quota that only moves in one of my periods | "Not a task: a period." | When it moves › Moves only while… › Choose › ▾ Which elements › **Types** › restrictive period; type its name |

*Fixed 2027-01-01:* "can use token" was the only gate, Claude's and Gemini's together. A block laid past the end of the plan changed
nothing, and the percentage followed how far the plan reached: the days not planned yet counted as days without tokens. And a
quota was looked at in days or at a time of day, never in hours.

## Add anything to the timeline: the calendar's "add…"

User 2026-12-01: *"Add anything in the timeline. What do you think should appear in the 'add' window? The global root,
then a parent for the periods etc…?"* Every walk starts with a right-click on the calendar where the thing goes, then
a hover on **add…**: its Search window hangs from the menu.

**Before**, measured on a real account: 168 rows, flat — 141 tasks first by name (the first "Affichage de timelines…",
30 of them "planning"), then 11 periods, 3 alarms, 9 reminders, the four "New …" rows last. A new user after "sleep"
scrolled past every task; one after "an alarm" had no idea the alarms were below them.

**Now** ("Tree to navigate", on in this context; `SearchDomain.navigationTreeOf`, `AddWindowTreeTest`): while the bar is
empty, the root holds one row per kind of thing, in plain sight without scrolling —

| Row | What is under it |
| --- | --- |
| **Tasks** · 151 | **Task trees** (the global root: the user's own trees, as the task tree draws them), **New task**, then **Tasks taken out of every tree** · 10 (only when there are some: still in the account, laid by hand, not planned) |
| **Restrictive periods** · 11 | "New restrictive period", then sleep, before bed, the screen breaks, no screen… |
| **Alarms** · 3 | "New alarm", then each alarm |
| **Reminders** · 9 | "New reminder", then each reminder |

A type with no element but its "New …" row keeps that row at the root (a node of one row is a click for nothing); a
list of one type stays flat. **Typing in the bar lists every row flat**, each task with its path, so a user who knows a
name never walks.

| Request | Thinking | Clicks |
| --- | --- | --- |
| my sleep, tonight | "Sleep is no task. Periods?" | right-click tonight › add… › **Restrictive periods** ▸ › sleep (selected, it is in the added elements) › **Add to the calendar** |
| an alarm at 7 | "Alarms." | right-click at 7:00 › add… › **Alarms** ▸ › New alarm (first row) |
| a new alarm I already made, "eat" | "Alarms, again." | add… › Alarms ▸ › eat › Add to the calendar |
| remind me to take the towel | "A reminder." | add… › **Reminders** ▸ › towel › Add to the calendar |
| work on "find a job" | "It's one of my tasks; they're in my trees." | add… › **Tasks** ▸ › Task trees ▸ › tree-2026-10-20 ▸ › Medium Term ▸ › find a job › Add to the calendar |
| the same, knowing its name | "Just type it." | add… › type "job" in the bar: the rows go flat, "find a job" with its path › Add to the calendar |
| something I have no task for yet | "A new one." | add… › **Tasks** ▸ › **New task** (under Task trees) |

## Two tasks at the right-click, a third an hour later

User 2026-12-05: *"Add two tasks on the calendar on the position of the right-click of the user, and a third 1h after
this position, all lasting 30 minutes."* `CalendarAddNewTasksWalkTest`.

1. *"It goes on the calendar, here."* Right-click the calendar at 14:00. The menu: **edit…** (only if something is there),
   **add…**, then the view's entries (day…, display…, lock…). *"Add."* Hover **add…**: its Search window hangs beside it.
2. *"Tasks I don't have yet. Is there a 'new'?"* The root reads, without scrolling: **Tasks ▸**, **Restrictive
   periods ▸**, **Alarms ▸**, **Reminders ▸**. *"Tasks."* Click **Tasks**: it opens (a click opens a node here) —
   **Task trees ▸**, **New task**, **Tasks taken out of every tree ▸**.
3. *"New task."* Click it. It is outlined, it is in the added elements, and the actions section has opened by itself
   down to **Add to the calendar**, scrolled to it: *starts* [today] *at* 14:00:00 (the right-click; **Now** and
   **Right-click time** beside it), **new tasks** − 1 +, *ends* [1] [hours ▾] *after the start*, **Add**.
4. *"Two of them."* **new tasks** **+** → 2. *"Half an hour."* *ends*: type 30, pick **minutes**.
5. **Add 2**. Two panels, "New task" and "New task 2", stand side by side from 14:00 to 14:30. The line under the
   button says why they share: *tasks added together stand side by side*.
6. *"The third, an hour later."* The window is still there, pinned by the clicks. Start's time 14:00:00 → **15:00:00**
   (type it, or right-click the field: its steps). **new tasks** − → 1. Length still 30 minutes. **Add**: 15:00–15:30.
   (Or right-click the calendar at 15:00 and walk 1–5 again with one task.)
7. *"Now their names."* Right-click a panel › hover **edit…** › the task › its actions' **Name**.

| Request | Thinking | Clicks |
| --- | --- | --- |
| two new tasks here | "New, at the top." | right-click › add… › **Tasks** › **New task** › new tasks **+** › **Add 2** |
| all lasting 30 minutes | "How long: by the start." | Add to the calendar › ends **30 minutes** after the start |
| a third an hour later | "Same window, later start." | starts at **15:00:00** › new tasks **−** › **Add** |
| two tasks I already have, together | "In my trees." | add… › **Tasks** › **Task trees** › … › click one, click the other (both outlined) › **Add 2**: side by side |
| a task and an alarm at once | "Click both." | add… › Tasks › … › the task, then Alarms › the alarm › **Add to the calendar**, the one of both, is open |
| oops, not that one | "Click it again." | a second click takes it out of the added elements |

*Fixed 2026-12-05 (user: "the user has to right-click the element to add, select 'add', go to the action section of A,
find the calendar actions etc…")*: step 3 did not happen. A click on **New task** put nothing in the added elements (a
creation row is never shown added by being selected), a second task replaced the first unless Ctrl was held, the
actions section opened with every row closed — "Add to the calendar" was two levels in, under the element's group and
its **Calendar** category — and **Tasks** opened only on a double-click or its arrow. "add…" now has **A click adds the
row** on (`Config.clickAdds`) and pins the action "Add to the calendar" wherever it stands: in the group of the most
added rows (`SearchDomain.actionPin`). `CalendarAddClickAddsTest`.

*Fixed 2026-12-05:* **New task** laid nothing. Clicked, it went into the added elements, and "Add to the calendar" was
not listed for it, or was listed with a grey "Add". A new task was made only by a double-click, which a new user does not
try. "Add to the calendar" now makes the new tasks and lays them (`CalendarElements.Draft.newTask`, a Main unit for
each task as an alarm's is), as many as **new tasks** says (`Placement.newTasks`). And **two tasks laid by one "Add" at
one place left one**: the second hid the first (a task panel above another's hides it unless Shift). Things added
together are all wanted there, so they now share the width. What was there before is hidden as ever, and a task laid
by a later "Add" still hides it.

*Changed 2026-12-05* (user: *"the three first rows are task trees, new task and tasks taken out of every tree. Should
they be grouped inside one row for 'tasks'?"*): the tasks are one **Tasks** node, as every other type, its creation row
after the trees. The root is one row per type, all alike; the cost is one click more to a task.

## Every context's default, walked

User 2026-12-05: *"see the default search configuration of every contexts and see if they are adequate."* The catalog
holds 398 contexts: 34 lists, 23 right-click menus, 53 drop-downs, 27 other windows (their size alone) and 261 ▾
contexts (87 lists × 3 levels). The menus and drop-downs list what they are given; the windows are sizes. The 34 lists
were walked:

| Context | Walk | Was | Now |
| --- | --- | --- | --- |
| an element's own window | "Change this task." Enter on it › its window | one closed row, "Task: Dentist ▸", above everything | the group open: its rows and categories at once |
| the calendar's "edit…" | "Move the 14:00 block." Right-click it › edit… › click the task | the same closed row; the block two levels in | its group open, **Blocks on the calendar** opened and scrolled to (`actionPin(CalendarBlocks)`) |
| the Alarms window | "Wake me at 6:30, not 7." Alarms › … | alarms, timers, chronos, reminders in one list by name | **Alarms ▸ · Timers ▸ · Chronos ▸ · Reminders ▸**, one click opens; the alarm's group open |
| History, notifications, Categories, Task relations, Keyboard shortcuts, Claude Code logs, every element of a type | click a row to see or change it | its group closed | open (`Config.actionsExpanded`) |
| any tree to navigate | "Alarms." Click **Alarms ▸** | selected it; it opened on a double-click or the arrow | the click opens it (`PressDomain.TYPE_NODE_OPENS`) |

Left as they were: a page's Search button (user rule 2026-11-26: every search configuration off there), though it lists every element of
the app flat — a tree of one node per type would be the "add…" one's; the pickers and fields (a task cell's list, "add a parent", a presence row's fields, a period's
resilience, the evolutions fields), whose rows are picked and whose actions nobody comes for; a Search window opened on
nothing (tasks alone: typed, never walked); the sections (actions, added elements) and the left-side menu, which list
what they are given.

*Open:* the 261 ▾ contexts. Every list's ▾ is a context, and the ▾ of that ▾ too: the chain has no end, so the catalog
stops at 3 levels (`ContextDomain.ARROW_DEPTH`) and a 4th ▾ shares the configurations tree's. Listed flat, they are
two thirds of "Types: Context".

## Take a task out of a tree, or wipe it out

User 2026-12-01: *"The user can remove a task from a task tree easily and still add it to the calendar, but completely
wiping it out should need some navigations in a tree of rows."*

| Request | Thinking | Clicks |
| --- | --- | --- |
| this row should not be in my tree | "Remove it, like any list." | select the row › **Delete** (or right-click › **remove from this list (del)**) — the task stays in the account |
| put it on Tuesday anyway | "It's still mine." | right-click Tuesday › add… › Tasks ▸ › **Tasks taken out of every tree** ▸ › it › Add to the calendar |
| find the tasks I took out | "Tasks, not in a tree." | Search › ▾ › Tasks & targets › Tasks › **In a task tree** › no (taken out of every tree) |
| get rid of it for good | "It's the task itself I'm done with: its own options." | Search › type its name › select it › actions: **Copy, create & delete** ▸ › **Delete** ▸ › 🗑 Delete for good (it says what goes; Ctrl+Z brings it back) |

## A category for a branch, and a rule about it

User 2026-12-09: *"Create a category A, give it to task T and every task descendant of T, and to task B. Add a scheduler
rule that there must be 15h of tasks A from now to a specific date and time."* `CategoryBranchWalkTest`,
`TaskActionsTreeTest`.

1. *"A category is a label I put on a task. I start from T, in my tree."* Right-click **T**'s row. The menu reads: start
   this task now, rename (enter), add a sub-task, remove from this list (del), **edit task**, … *"Nothing says category.
   Its own settings must be in 'edit task'."* Click **edit task**.
2. T's window opens on its group: Name, then the categories, each a click — Open & go to, Calendar, How long it takes,
   Priority & inputs, Sub-tasks & place in the tree, **Categories**, Copy, create & delete. *"Categories."* Click it.
3. It opens on: **Add a category**, **Add a category to it and every task under it**, Remove a category, Remove a
   category from it and every task under it, Task cell categories. *"The second one says exactly what I want."*
4. Click the field of **Add a category to it and every task under it**, type **A**. No category is called A: the first
   row reads **create “A”**. Click it (or Enter). The category A is made and given to T and every task under T, at
   any depth — one History Unit for the category, one for the tasks (Ctrl+Z takes each back).
5. *"Now B."* Close the window (or leave it), right-click **B**'s row › **edit task** › **Categories** › **Add a
   category** (B has nothing under it, or only it is wanted) › type **A**: the row **A** is the category just made,
   not "create" — click it.
6. *"Now the rule: 15 hours of A before Friday 18:00. It's about A, so it's in A's settings."* Left-side menu
   **Search**, type the category's name: its row says *Category*. Click it: its actions open. They read: Name, Task
   cell category, … and a heading **What the scheduler does with its tasks** ▸. *"The scheduler, my tasks: there."*
   Open it: Rules, Add a rule, **At least this much time between two dates**, Less of it, or more: a goal of the
   scheduler. *"Add a rule"* is tempting, but its form says *each task of A comes to N % of the task above it* — a
   share, not hours. *"At least this much time between two dates: that's my sentence."*
7. The row reads *at least* [15h] *from* [today's date and the time now, already filled] **Now** *until* [YYYY-MM-DD
   HH:MM]. Type **15h**; leave *from* as it is (it is now); type Friday's date and **18:00** in *until*. **Add**.
8. The rule is listed above the form (*at least 15h of A from … until …*, its ✕ to take it back), and the plan lays
   what A still lacks ahead, spread over the free time until Friday 18:00, by the tasks of A in turn. A rule no plan can
   keep (more hours than the stretch holds) is refused with a notice saying why.
   - *Or from a task:* T's window › **How long it takes** › the same row: a total over T counts T and everything under
     it. With several tasks or categories selected, one total over all of them.
   - *Or by text:* Search › "rules" › **Rules**: the line it writes is `- at least 15h of "A" on [2026-12-09 14:00,
     2026-12-12 18:00]` (`docs/user-rules.md`).

| Request | Thinking | Clicks |
| --- | --- | --- |
| a new category A on T and everything under T | "Its labels; the second row says it." | right-click T › edit task › **Categories** › **Add a category to it and every task under it** › create “A” |
| the same category on B | "Same place, the name already exists." | right-click B › edit task › Categories › **Add a category** › A |
| take A off the whole branch | "Same place, remove." | edit task › Categories › **Remove a category from it and every task under it** › A |
| at least 15 h of A before Friday 18:00 | "About A: its settings." | Search › A › What the scheduler does with its tasks › **At least this much time between two dates** › 15h, until Friday 18:00 › Add |
| at least 2 h of Gym this week | "About Gym: how long." | right-click Gym › edit task › **How long it takes** › At least this much time between two dates |
| a rule naming A | "The scheduler's rules." | Search › "rules" › Rules: `- "B" → "A" on [l, l + 1h]` |

*Fixed 2026-12-09:* a task's **Add a category** only picked an existing category: a new user typing "A" found no row
and no way to make one there (the element's "Add a category" could, the task's could not). It now offers **create
“A”**, as the element's does. **Nothing gave a category to a branch**: every task under T was opened one by one (or
found in a Search window, where **Children of** lists the direct children only). **Add a category to it and every task
under it** (and its Remove) does it in one unit, over the live tree. The Categories node now opens on giving one, the
occurrences' **Task cell categories** last. **The user's rules could not name a category**: an element was a task's
title or a period kind; a category's name is now its tasks (leaves first, for what the rules place).

*Fixed 2026-12-09* (user: *"The user can customize as much as they want the optimization goals and the constraints of
the scheduler … a set of tasks must appear at least 15h in a specific time interval"*): **no rule said a total of time
over a stretch** — `docs/scheduler/`'s syntax has none, and nothing planned toward one (a quota is a pace line shown,
a category rule a share, a task's minimum one run's length). It is a constraint of the user's rules now
(`TimeTotals`, `docs/user-rules.md`), written by a form. And **a rule laying a task was never drawn**: the fill counted
the block as pre-placed (it planned around it) but no panel stood for it, unlike a pinned block of the user's.
`TimeTotalsTest`, `UserRulesTest.a_total_of_time_is_what_the_plan_gives`.

## Less TV, as a goal of the scheduler

*"The plan gives TV its share, but I'd rather it gave TV less, as long as nothing else suffers."*

1. *"It's about TV."* Left-side menu **Search**, type **TV**: its row says *Task*. Click it: its window opens, its
   actions under a few headings: Where it is, When it's done, How long it takes, **Priority & inputs**, …
2. *"Less of it: that's how much it counts."* Open **Priority & inputs**: Relative priority, Priority weights, …,
   **Less of it, or more: a goal of the scheduler**. *"Relative priority"* would lower its share for good; *"a goal"* is
   the sentence they had. Open it.
3. The form reads *I want* ◉ less of it ○ more of it, *and it counts* ○ more than the percentages ◉ as much as the
   percentages ○ only to break a tie. *"As much as the percentages"* is chosen already: TV loses time where that costs
   the others little. **Add**.
4. The goal is listed above the form (*less of TV, as much as the percentages*, its ✕). The plan is made again: TV
   comes less often. A category's goal is the same row under the category's **What the scheduler does with its
   tasks**; by text: Search › "rules" › **Rules**, the line `goals: (PresenceRatios, MinimumTimes, minimize "TV")`
   (`docs/user-rules.md` § *Goals*).

| want | thinks | does |
| --- | --- | --- |
| less TV, softly | "About TV: how much it counts." | Search › TV › Priority & inputs › Less of it, or more › less, as much as the percentages › Add |
| as much Read as can be, first | "About Read." | same › more of it, more than the percentages › Add |
| the minimum lengths before the percentages | "The scheduler's rules." | Search › "rules" › Rules: `goals: MinimumTimes ≫ PresenceRatios` |

## Known gaps, not fixed yet

- **A reminder has no creation date**: its list is recorded by no history unit, so "Dated from" never lists one. An
  element made before the history kept it, or whose creating unit was purged since, has none either.
- **"State in each context", "Clicks and keys" and "Default presences"**: their "context" row is a link opening the
  contexts, not a field moving them between groups as B does; a configuration given to some contexts is set from a
  Search window of the contexts (Types: context), their "Their search configurations" action.

- **"Add to the calendar" has no "share the width" of its own**: a task laid by a second "Add" where one stands hides
  it, as a drag does without Shift; the way to keep both is to add them together, or Shift-drag after.
- **New tasks are made with the app's name ("New task", "New task 2")**: renamed after, from the panel or Search.

- **A new user who thinks "period" reads "Restrictive periods"**: the kind's own name, said everywhere; sleep and the
  screen breaks are restrictive periods to the app, maybe not to the user.
- **No "New timer" in "add…"**: a timer is not laid at a right-click (`CALENDAR_CREATABLE`), so a new user after a
  timer there finds no row unless one already exists.
- **Double-clicking a task cell in "Task trees" renames it** (the tree's Edit Mode), where a user may expect it added:
  a click selects it, and a selected row is in the added elements.

- **Only a row's button is set by the user so far**: the other presses of "Clicks and keys" (click, double-click,
  Enter…) and a field's window are still said, not set.
- **A row under a listed parent is also listed at the top** until excluded (step 7): no configuration says "a row
  shown under a listed row is not listed again".

- **A pop-up is listed while it exists**: open, or keeping a configuration of its own. A field whose pop-up was never
  opened has no window yet, so its list is not among them.

- **Conditions across types are two walks, not one.** "The alarms changed on a day a timer ran" reads the day off the
  timer's history, then asks Changed from / until of the alarms; no one configuration joins two types.
- **Children of** lists the direct children; their children are not listed (a "child distance" would).
- **The ▾'s bar reads no info bubble** (measured: too many answers); a request worded only like a description is
  found by its category instead.
- **A task's colour** is the app's (every task its own, `TaskColorSpace`): a request to "make it red" has no action.
- **The Token limits window has no "New"**: it shows its rows alone, so a third limit is made from a Search window
  (above), or by bringing its added elements and actions back with the background menu.
- **A quota is gated by a task's own categories**, not by a task cell category one occurrence carries.
- **"Clicks and keys"** stays a top row of a task's actions, a category of one; a new user rarely needs it first.
- **"Rows it lists" counts the account's rows**: a list whose rows its caller gives (a menu, a drop-down) counts as a
  window of the account would — the caller is not known from its context. "Text at the left of a row" holds one row.
- **The Search window's task rows** keep their own menu (add, add and remove the others…): rename, add a sub-task and
  delete are the tree's rows' alone.
