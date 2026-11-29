# Search configurations of the default Search window's ▾ — for a tree design

## What this is

OmniApp's "Search" button opens a Search window that lists every element of the app (tasks, alarms, timers, calendar
blocks, windows, history units…). A **search configuration** is a row with a state that decides what that window lists
and how: a filter, a sort, a display switch, a choice of types. At the right of the search bar, a **down arrow (▾)**
opens a pop-up whose rows are those configurations, laid out as a **tree**:

- A **category** (a node) only leads to other rows. Hovering it opens its children in a pop-up of their own.
- A **configuration** (a leaf) has a state and is set right in its row (a switch, a field, a drop-down, check boxes).

Below are all **113 configurations** that have a state. They are every leaf the tree must reach, generated from the
app's code on 2026-11-28. The "Reset" command is left out because it has no state.

## The task

Design the tree of categories above these leaves so that **a new user reaches the configuration they want quickly and
intuitively**.

### Fixed parts of the root (keep them, in this order)

1. **Recent** — what was changed here and in other ▾ trees, then every configuration, the last changed first.
2. **Currently on** — the configurations on now in this window (none in the default Search window: everything is off).
3. **Relevant here** — what this window is about (none for the default Search window).
4. **Default for this** — what this window opens with (none for the default Search window).
5. *(your categories go here)*
6. **The flat list** of every configuration and every category, last. It is shown only while the user types in the
   pop-up's bar, so a configuration is found by its name right there.

### Rules

- **No node holds more than 15 rows**, the root included (the flat list excepted, as it only shows while typing). Fewer
  is better: about 5 to 9 rows per node reads at a glance.
- **A configuration may appear in several places** wherever a user could look for it (e.g. a calendar filter under both
  "Calendar" and "Filters"). Every configuration must be reachable through at least one category path.
- Keep paths short: two or three hovers to any leaf is the goal.
- **Category names**: a few plain words that say what the user is after ("Which elements", "Order", "Tasks"), never
  jargon. No two siblings with the same name.
- A configuration's **check boxes** (listed under it) stay inside that configuration's row; they need no node of their
  own.
- The window's page is the **Task Scheduler**. Configurations of the "Claude Code logs" and "Settings" pages' types
  belong in the tree too, but a new user on the Task Scheduler rarely needs them first.
- "Applies to: every row" means it acts on every type. "Applies to: <type>" means it narrows or orders only rows of
  that type. Set, a filter of one type lists **only** that type's rows.

### What to give back

An indented tree, one row per line. Each category is a name; each leaf is the configuration's **id** in backticks
followed by its name, for example:

```
Recent
Currently on
Relevant here
Default for this
Find by text
  `SearchText` Search text
  Matching
    `MatchCase` Match case
…
(flat list)
```

Then a short list of the choices it makes: why each top category exists, and which configurations appear in more
than one place and why.

## The 113 configurations


### Applies to: every row

- **Search text** — id `SearchText`
  - Role: filter
  - Description: What the window's bar holds: the rows that answer it are listed, the best answers first.
  - In the default Search window: off
  - Place in today's tree: Search › Search text
- **Match case** — id `MatchCase`
  - Role: filter
  - Description: The bars match only text written with the same capitals.
  - In the default Search window: off
  - Place in today's tree: Search › Matching › Match case
- **Match whole word** — id `WholeWord`
  - Role: filter
  - Description: The bars match only whole words, never part of a longer word.
  - In the default Search window: off
  - Place in today's tree: Search › Matching › Match whole word
- **Use regular expression** — id `Regex`
  - Role: filter
  - Description: The bars hold regular expressions.
  - In the default Search window: off
  - Place in today's tree: Search › Matching › Use regular expression
- **Search in ids** — id `SearchInId`
  - Role: filter
  - Description: The bars are matched against each row's id.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Id
- **Search in names** — id `SearchInName`
  - Role: filter
  - Description: The bars are matched against each row's name — the only part searched by default.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Name
- **Search in descriptions** — id `SearchInDescription`
  - Role: filter
  - Description: The bars are matched against each row's description, the text of its info bubble.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Description
- **Search in buttons** — id `SearchInButtons`
  - Role: filter
  - Description: The bars are matched against the labels of what can be pressed on each row.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Buttons
- **Search in facts** — id `SearchInFacts`
  - Role: filter
  - Description: The bars are matched against each fact of a row, one "label: value" line each, as its deep copy writes them (a history unit's "Device: …", "Changed configuration: …", "Time: 2026-10-04 13:20").
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Facts
- **Search in children** — id `SearchInChildren`
  - Role: filter
  - Description: A row is also found by its children: those at the parent distance below, by the parts checked here.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Children › Search the children
- **Search in children's ids** — id `ChildSearchInId`
  - Role: filter
  - Description: A row is found by its children's ids.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Children › Id
- **Children's parent distance** — id `ChildDistance`
  - Role: filter
  - Description: How far below a row its children are read: any, every level; 1, its direct children; 2, their children alone…
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Children › Parent distance
- **Search in children's names** — id `ChildSearchInName`
  - Role: filter
  - Description: A row is found by its children's names.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Children › Name
- **Search in children's descriptions** — id `ChildSearchInDescription`
  - Role: filter
  - Description: A row is found by its children's descriptions.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Children › Description
- **Search in children's buttons** — id `ChildSearchInButtons`
  - Role: filter
  - Description: A row is found by the labels of what can be pressed on its children.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Children › Buttons
- **Search in children's facts** — id `ChildSearchInFacts`
  - Role: filter
  - Description: A row is found by its children's facts.
  - In the default Search window: off
  - Place in today's tree: Search › Where to search › Children › Facts
- **Search bars** — id `SearchBars`
  - Role: filter
  - Description: More bars beside the window's own, and the formula that puts them together (AND, OR, NOT).
  - In the default Search window: off
  - Place in today's tree: Search › Search bars
- **Types** — id `Types`
  - Role: filter
  - Description: The types of element the window lists.
  - In the default Search window: off
  - Place in today's tree: Types › Types
  - Its check boxes (each a row with its own on/off state, 29): task, task category, restrictive period, alarm, timer, chrono, quota, reminder, calendar block, calendar, history unit, notification, task relation, keyboard shortcut, app setting, workplace setup, md element, presence ratio target evolution, minimum length target evolution, window, prompt, answer, reasoning chain, search configuration, context, option, integer, action, creation
- **Only this page's types** — id `PageTypes`
  - Role: filter
  - Description: The type selector offers only the types of the window's feature page.
  - In the default Search window: off
  - Place in today's tree: Types › Only this page's types
- **Completion list** — id `CompletionList`
  - Role: display
  - Description: What the bar offers to complete what is typed.
  - In the default Search window: off
  - Place in today's tree: Search › Completion list
- **Sort by** — id `SortResults`
  - Role: sort (orders the rows)
  - Description: The order of every row: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Sorting › Sort by
- **Can go on the calendar at** — id `CalendarAdd`
  - Role: filter
  - Description: Only what can be put on the calendar at the instant given.
  - In the default Search window: off
  - Place in today's tree: Filters on every type › Can go on the calendar at
- **Is on the calendar at** — id `CalendarAt`
  - Role: filter
  - Description: Only what is on the calendar at the instant given.
  - In the default Search window: off
  - Place in today's tree: Filters on every type › Is on the calendar at
- **Dated on** — id `DatedOnDays`
  - Role: filter
  - Description: Only the rows dated on one of the days checked: a history unit, a notification, a log entry.
  - In the default Search window: off
  - Place in today's tree: Filters on every type › Dated on
- **Excluded elements** — id `ExcludedElements`
  - Role: filter
  - Description: Elements always kept out of the list.
  - In the default Search window: off
  - Place in today's tree: Filters on every type › Excluded elements
- **Listed from** — id `ListedFrom`
  - Role: filter
  - Description: Where the rows come from: what the window is given to list. The rest of its configuration narrows them.
  - In the default Search window: off
  - Place in today's tree: Filters on every type › Listed from
- **Included elements** — id `IncludedElements`
  - Role: filter
  - Description: Elements always in the list, whatever else narrows it.
  - In the default Search window: off
  - Place in today's tree: Filters on every type › Included elements
- **Has no parent of the types** — id `NoParentOfKinds`
  - Role: filter
  - Description: Only the elements with no parent of the types checked.
  - In the default Search window: off
  - Place in today's tree: Parents and children › Has no parent of the types
  - Its check boxes (each a row with its own on/off state, 28): task, task category, restrictive period, alarm, timer, chrono, quota, reminder, calendar block, calendar, history unit, notification, task relation, keyboard shortcut, app setting, workplace setup, md element, presence ratio target evolution, minimum length target evolution, window, prompt, answer, reasoning chain, search configuration, context, option, integer, action
- **Parents of** — id `ParentsOf`
  - Role: filter
  - Description: Only the parents of the elements given.
  - In the default Search window: off
  - Place in today's tree: Parents and children › Parents of
- **Parent distance** — id `ParentDistance`
  - Role: filter
  - Description: How far above those elements a parent stands to be listed: 1, the direct parents; 2, their parents alone…
  - In the default Search window: off
  - Place in today's tree: Parents and children › Parent distance
- **Involvement of** — id `InvolvementOf`
  - Role: filter
  - Description: The tasks the order involvement puts first: the evolutions given to them, then those relative to them, then the rest.
  - In the default Search window: off
  - Place in today's tree: Filters on every type › Involvement of
- **Group by added elements** — id `GroupByAddedElements`
  - Role: children
  - Description: The actions grouped by the added elements they act on.
  - In the default Search window: off
  - Place in today's tree: Parents and children › Group by added elements
- **Expand the results** — id `ExpandResults`
  - Role: children
  - Description: The top rows open, showing their children, from the start.
  - In the default Search window: off
  - Place in today's tree: Parents and children › Expand the results
- **Tree to navigate** — id `NavigationTree`
  - Role: children
  - Description: The rows laid out as a tree to navigate: recent, on, default, by group and by type, no node holding more than 15 rows, then every row flat to find it by its name. Off: every row flat.
  - In the default Search window: off
  - Place in today's tree: Parents and children › Tree to navigate
- **Search sorts, hides nothing** — id `SearchSortsOnly`
  - Role: sort
  - Description: The actions section's bar sorts the actions and hides none.
  - In the default Search window: off
  - Place in today's tree: Search › Search sorts, hides nothing
- **Arrange by dragging** — id `MenuCustomizing`
  - Role: display
  - Description: A press selects a row and activates nothing; a held press drags the selected rows into the order kept.
  - In the default Search window: off
  - Place in today's tree: Display › Arrange by dragging
- **A drop button per element** — id `DropButtons`
  - Role: display
  - Description: A button on every element to drop it from the list.
  - In the default Search window: off
  - Place in today's tree: Display › A drop button per element
- **Button saves open rows** — id `ButtonFollowsExpansion`
  - Role: display
  - Description: On: the left-side menu button that opened this window saves which rows are open (sub-tree rows included) each time one is opened or closed, and opens this window with them next time. Off: the button keeps the open rows it last saved; its right-click "Update" saves them, with the rest of the window.
  - In the default Search window: off
  - Place in today's tree: Display › Button saves open rows
- **Separators between groups** — id `Separators`
  - Role: display
  - Description: A horizontal line between groups of rows: in a background menu, between the window's own options and those of the section right-clicked (its actions or its added elements).
  - In the default Search window: off
  - Place in today's tree: Display › Separators between groups
- **Right-click checks it alone** — id `RightClickChecksAlone`
  - Role: display
  - Description: In a list with check boxes, a right-click on a row checks it and unchecks every other one; Shift + right-click opens the row's menu. Off: the right-click opens the menu, whose "check only this" does it.
  - In the default Search window: off
  - Place in today's tree: Display › Right-click checks it alone
- **Size** — id `Size`
  - Role: display
  - Description: The size a window opens at, in dp, each side at most a share of the room the app gives it: the room's own size where it is smaller. A window resized keeps its own size on this device; its head's "Use this size as the default here" writes it here.
  - In the default Search window: off
  - Place in today's tree: Display › Size
- **Entries, in order** — id `Entries`
  - Role: display
  - Description: The entries the menu lists, by name, in this order: one the menu has and this does not name is not listed. Empty: every entry the menu has, in its own order.
  - In the default Search window: off
  - Place in today's tree: Display › Entries, in order

### Applies to: task (page: Task Scheduler)

- **Sort by** — id `TaskSort`
  - Role: sort (orders the rows)
  - Description: The order of the tasks: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Tasks › tasks › Sort by
- **Row layout** — id `TaskRowLayout`
  - Role: display
  - Description: What a task row shows, in this order. Default: the row as the tree draws it. Set, a title in it is shown whole and the list scrolls sideways (Shift + wheel, or the bar under it) where a row is wider than it.
  - In the default Search window: off
  - Place in today's tree: Tasks › tasks › Row layout
- **In a task tree** — id `TaskInTree`
  - Role: filter
  - Description: Yes: only the tasks a task tree holds. No: only the tasks no tree holds any more, kept for what was done.
  - In the default Search window: off
  - Place in today's tree: Tasks › tasks › In a task tree
- **Root of a tree** — id `TaskTreeRoot`
  - Role: filter
  - Description: Yes: only the tasks at the root of a task tree, directly under "Task trees". No: every other task.
  - In the default Search window: off
  - Place in today's tree: Tasks › tasks › Root of a tree
- **Schedulable** — id `TaskSchedulable`
  - Role: filter
  - Description: Yes: only the tasks the scheduler can place — a task with no sub-task, still in a tree. No: the others.
  - In the default Search window: off
  - Place in today's tree: Tasks › tasks › Schedulable
- **Category** — id `TaskCategory`
  - Role: filter
  - Description: Only the tasks carrying the category chosen.
  - In the default Search window: off
  - Place in today's tree: Tasks › tasks › Category
- **On the calendar** — id `TaskOnCalendar`
  - Role: filter
  - Description: Yes: only the tasks with at least one block on the calendar. No: the tasks with none.
  - In the default Search window: off
  - Place in today's tree: Tasks › tasks › On the calendar
- **Every box from** — id `TaskBoxesFrom`
  - Role: filter
  - Description: Only the tasks with a block on the calendar still running at this instant (with "until", one block doing both).
  - In the default Search window: off
  - Place in today's tree: Tasks › tasks › Every box from
- **Every box until** — id `TaskBoxesUntil`
  - Role: filter
  - Description: Only the tasks with a block on the calendar starting by this instant (with "from", one block doing both).
  - In the default Search window: off
  - Place in today's tree: Tasks › tasks › Every box until

### Applies to: task category (page: Task Scheduler)

- **Sort by** — id `CategorySort`
  - Role: sort (orders the rows)
  - Description: The order of the task categories: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Tasks › categories › Sort by
- **Has rules** — id `CategoryHasRules`
  - Role: filter
  - Description: Yes: only the categories with at least one rule. No: those with none.
  - In the default Search window: off
  - Place in today's tree: Tasks › categories › Has rules

### Applies to: restrictive period (page: Task Scheduler)

- **Sort by** — id `PeriodSort`
  - Role: sort (orders the rows)
  - Description: The order of the restrictive periods: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Calendar › periods › Sort by
- **Default periods** — id `PeriodOriginSetting`
  - Role: filter
  - Description: Yes: only the periods the app comes with. No: only the periods you made.
  - In the default Search window: off
  - Place in today's tree: Calendar › periods › Default periods
- **Drawing** — id `PeriodDrawingSetting`
  - Role: filter
  - Description: Only the periods drawn on the calendar the way chosen.
  - In the default Search window: off
  - Place in today's tree: Calendar › periods › Drawing
- **Resilience of a task** — id `PeriodResilienceSetting`
  - Role: filter
  - Description: Only the periods the task chosen has this much resilience to: none (it may not run there), some, or all.
  - In the default Search window: off
  - Place in today's tree: Calendar › periods › Resilience of a task
- **On the calendar** — id `PeriodOnCalendar`
  - Role: filter
  - Description: Yes: only the periods with at least one block on the calendar. No: those with none.
  - In the default Search window: off
  - Place in today's tree: Calendar › periods › On the calendar
- **Every box from** — id `PeriodBoxesFrom`
  - Role: filter
  - Description: Only the periods with a block on the calendar still running at this instant.
  - In the default Search window: off
  - Place in today's tree: Calendar › periods › Every box from
- **Every box until** — id `PeriodBoxesUntil`
  - Role: filter
  - Description: Only the periods with a block on the calendar starting by this instant.
  - In the default Search window: off
  - Place in today's tree: Calendar › periods › Every box until

### Applies to: alarm (page: Task Scheduler)

- **Sort by** — id `AlarmSort`
  - Role: sort (orders the rows)
  - Description: The order of the alarms: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › alarms › Sort by
- **State** — id `AlarmStateSetting`
  - Role: filter
  - Description: Only the alarms that are on, or only those that are off.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › alarms › State
- **Rings on** — id `AlarmDays`
  - Role: filter
  - Description: Only the alarms that ring on at least one of the days checked.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › alarms › Rings on

### Applies to: timer (page: Task Scheduler)

- **Sort by** — id `TimerSort`
  - Role: sort (orders the rows)
  - Description: The order of the timers: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › timers › Sort by
- **State** — id `TimerStateSetting`
  - Role: filter
  - Description: Only the timers that are idle, running or paused, as chosen.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › timers › State

### Applies to: chrono (page: Task Scheduler)

- **Sort by** — id `ChronoSort`
  - Role: sort (orders the rows)
  - Description: The order of the chronos: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › chronos › Sort by
- **State** — id `ChronoStateSetting`
  - Role: filter
  - Description: Only the chronos that are idle, running or paused, as chosen.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › chronos › State

### Applies to: quota (page: Task Scheduler)

- **Sort by** — id `QuotaSort`
  - Role: sort (orders the rows)
  - Description: The order of the quotas: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: App › quotas › Sort by
- **Repeats** — id `QuotaRepeatsSetting`
  - Role: filter
  - Description: Yes: only the quotas whose loop repeats. No: only those that run once.
  - In the default Search window: off
  - Place in today's tree: App › quotas › Repeats

### Applies to: reminder (page: Task Scheduler)

- **Sort by** — id `ReminderSort`
  - Role: sort (orders the rows)
  - Description: The order of the reminders: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › reminders › Sort by
- **Repeats** — id `ReminderRepeatsSetting`
  - Role: filter
  - Description: Only the one-off reminders, or only the repeating ones.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › reminders › Repeats

### Applies to: calendar block (page: Task Scheduler)

- **Sort by** — id `BlockSort`
  - Role: sort (orders the rows)
  - Description: The order of the calendar blocks: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Calendar › blocks › Sort by
- **Blocks of** — id `BlockElements`
  - Role: filter
  - Description: Only the calendar blocks of the elements chosen.
  - In the default Search window: off
  - Place in today's tree: Calendar › blocks › Blocks of

### Applies to: calendar (page: Task Scheduler)

- **Sort by** — id `CalendarSort`
  - Role: sort (orders the rows)
  - Description: The order of the calendars: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: calendars › Sort by

### Applies to: history unit (page: Task Scheduler)

- **Sort by** — id `HistorySort`
  - Role: sort (orders the rows)
  - Description: The order of the history units: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: App › history › Sort by
- **Category** — id `HistoryCategorySetting`
  - Role: filter
  - Description: Only the history units of one stack: edits, selections, the calendar, the main one, window moves.
  - In the default Search window: off
  - Place in today's tree: App › history › Category
- **Made in** — id `HistoryWindowSetting`
  - Role: filter
  - Description: Only the history units made in the window chosen, or by the scheduler engine.
  - In the default Search window: off
  - Place in today's tree: App › history › Made in
- **Made in window** — id `HistoryMadeInWindowSetting`
  - Role: filter
  - Description: Only the history units made in this one window — by its id, an open window or a closed one.
  - In the default Search window: off
  - Place in today's tree: App › history › Made in window
- **Undone** — id `HistoryUndoneSetting`
  - Role: filter
  - Description: Yes: only the history units undone on their device (still redoable there). No: those not undone.
  - In the default Search window: off
  - Place in today's tree: App › history › Undone
- **Changed element types** — id `HistoryChangedKindsSetting`
  - Role: filter
  - Description: Only the history units that changed an element of one of the types checked.
  - In the default Search window: off
  - Place in today's tree: App › history › Changed element types
  - Its check boxes (each a row with its own on/off state, 14): task, task category, restrictive period, alarm, timer, chrono, quota, reminder, keyboard shortcut, window, workplace setup, md element, presence ratio target evolution, minimum length target evolution
- **Changed element** — id `HistoryChangedElementSetting`
  - Role: filter
  - Description: Only the history units that changed the element chosen, even one deleted since.
  - In the default Search window: off
  - Place in today's tree: App › history › Changed element

### Applies to: notification (page: Task Scheduler)

- **Sort by** — id `NotificationSort`
  - Role: sort (orders the rows)
  - Description: The order of the notifications: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › notifications › Sort by
- **From** — id `NotificationSourceSetting`
  - Role: filter
  - Description: Only the notifications that came from what is checked: a task to do now, a screen break, an alarm…
  - In the default Search window: off
  - Place in today's tree: Alarms and timers › notifications › From
  - Its check boxes (each a row with its own on/off state, 8): task to do now, screen break, sleep schedule, alarm, timer, reminder, keyboard shortcut, other

### Applies to: task relation (page: Task Scheduler)

- **Sort by** — id `RelationSort`
  - Role: sort (orders the rows)
  - Description: The order of the task relations: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: Tasks › task relations › Sort by
- **Section** — id `RelationSectionSetting`
  - Role: filter
  - Description: Only the task relations of one section of the task relations list.
  - In the default Search window: off
  - Place in today's tree: Tasks › task relations › Section

### Applies to: keyboard shortcut (page: Task Scheduler)

- **Sort by** — id `ShortcutSort`
  - Role: sort (orders the rows)
  - Description: The order of the keyboard shortcuts: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: App › shortcuts › Sort by
- **Rebound** — id `ShortcutReboundSetting`
  - Role: filter
  - Description: Yes: only the keyboard shortcuts bound to another chord than the one they come with. No: the others.
  - In the default Search window: off
  - Place in today's tree: App › shortcuts › Rebound

### Applies to: app setting (page: Settings)

- **Sort by** — id `AppSettingSort`
  - Role: sort (orders the rows)
  - Description: The order of the app settings: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: app settings › Sort by

### Applies to: workplace setup (page: Settings)

- **Sort by** — id `WorkplaceSetupSort`
  - Role: sort (orders the rows)
  - Description: The order of the workplace setups: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: setups › Sort by

### Applies to: md element (page: Task Scheduler)

- **Sort by** — id `MdSort`
  - Role: sort (orders the rows)
  - Description: The order of the md elements: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: md elements › Sort by

### Applies to: presence ratio target evolution (page: Task Scheduler)

- **Sort by** — id `PresenceEvolutionSort`
  - Role: sort (orders the rows)
  - Description: The order of the presence ratio target evolutions: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical. Involvement: the evolutions given to the tasks of "Involvement of" first, then those relative to one of them, then the rest.
  - In the default Search window: off
  - Place in today's tree: evolutions › Sort by

### Applies to: minimum length target evolution (page: Task Scheduler)

- **Sort by** — id `MinimumEvolutionSort`
  - Role: sort (orders the rows)
  - Description: The order of the minimum length target evolutions: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical. Involvement: the evolutions given to the tasks of "Involvement of" first, then those relative to one of them, then the rest.
  - In the default Search window: off
  - Place in today's tree: minimum evolutions › Sort by

### Applies to: window (page: Task Scheduler)

- **Sort by** — id `WindowSort`
  - Role: sort (orders the rows)
  - Description: The order of the windows: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: App › windows › Sort by
- **State** — id `WindowStatusSetting`
  - Role: filter
  - Description: Only the windows that are open, minimized to the window bar, or not open.
  - In the default Search window: off
  - Place in today's tree: App › windows › State
- **Duplicates** — id `WindowDuplicatesSetting`
  - Role: filter
  - Description: Hidden: one row per type of window rather than one per window.
  - In the default Search window: off
  - Place in today's tree: App › windows › Duplicates
- **Lists types** — id `WindowListedKindsSetting`
  - Role: filter
  - Description: Only the windows whose search configuration lists one of the types checked.
  - In the default Search window: off
  - Place in today's tree: App › windows › Lists types
  - Its check boxes (each a row with its own on/off state, 28): task, task category, restrictive period, alarm, timer, chrono, quota, reminder, calendar block, calendar, history unit, notification, task relation, keyboard shortcut, app setting, workplace setup, md element, presence ratio target evolution, minimum length target evolution, window, prompt, answer, reasoning chain, search configuration, context, option, integer, action

### Applies to: prompt (page: Claude Code logs)

- **Sort by** — id `PromptSort`
  - Role: sort (orders the rows)
  - Description: The order of the prompts: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: prompts › Sort by
- **Project** — id `PromptProject`
  - Role: filter
  - Description: Only the Claude Code log entries of the project chosen.
  - In the default Search window: off
  - Place in today's tree: prompts › Project
- **Written from** — id `PromptFrom`
  - Role: filter
  - Description: Only the Claude Code log entries written from this instant on.
  - In the default Search window: off
  - Place in today's tree: prompts › Written from
- **Written until** — id `PromptUntil`
  - Role: filter
  - Description: Only the Claude Code log entries written until this instant.
  - In the default Search window: off
  - Place in today's tree: prompts › Written until

### Applies to: answer (page: Claude Code logs)

- **Sort by** — id `AnswerSort`
  - Role: sort (orders the rows)
  - Description: The order of the answers: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: answers › Sort by
- **Project** — id `AnswerProject`
  - Role: filter
  - Description: Only the Claude Code log entries of the project chosen.
  - In the default Search window: off
  - Place in today's tree: answers › Project
- **Written from** — id `AnswerFrom`
  - Role: filter
  - Description: Only the Claude Code log entries written from this instant on.
  - In the default Search window: off
  - Place in today's tree: answers › Written from
- **Written until** — id `AnswerUntil`
  - Role: filter
  - Description: Only the Claude Code log entries written until this instant.
  - In the default Search window: off
  - Place in today's tree: answers › Written until

### Applies to: reasoning chain (page: Claude Code logs)

- **Sort by** — id `ReasoningSort`
  - Role: sort (orders the rows)
  - Description: The order of the reasoning chains: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: reasoning › Sort by
- **Project** — id `ReasoningProject`
  - Role: filter
  - Description: Only the Claude Code log entries of the project chosen.
  - In the default Search window: off
  - Place in today's tree: reasoning › Project
- **Written from** — id `ReasoningFrom`
  - Role: filter
  - Description: Only the Claude Code log entries written from this instant on.
  - In the default Search window: off
  - Place in today's tree: reasoning › Written from
- **Written until** — id `ReasoningUntil`
  - Role: filter
  - Description: Only the Claude Code log entries written until this instant.
  - In the default Search window: off
  - Place in today's tree: reasoning › Written until

### Applies to: search configuration (page: Task Scheduler)

- **Sort by** — id `SearchConfigurationSort`
  - Role: sort (orders the rows)
  - Description: The order of the search configurations: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: configurations › Sort by

### Applies to: option (page: Task Scheduler)

- **Sort by** — id `OptionSort`
  - Role: sort (orders the rows)
  - Description: The order of the options: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: options › Sort by

### Applies to: integer (page: Task Scheduler)

- **Sort by** — id `IntegerSort`
  - Role: sort (orders the rows)
  - Description: The order of the integers: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: integers › Sort by

### Applies to: action (page: Task Scheduler)

- **Sort by** — id `ActionSort`
  - Role: sort (orders the rows)
  - Description: The order of the actions: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: actions › Sort by

### Applies to: creation (page: Task Scheduler)

- **Sort by** — id `CreationSort`
  - Role: sort (orders the rows)
  - Description: The order of the creations: the sorting methods checked, the first one dominant. Relevance: the rows whose name is the search text first, then those starting with it, then the rest; with nothing typed, the list's own order. Name: alphabetical.
  - In the default Search window: off
  - Place in today's tree: creations › Sort by
