# Task tree, colours, clipboard and projections

Active invariants. Reasoning and post-mortems: `docs/adr/`. Dated log: `CHANGELOG.md`.
Global rules that always apply: `AGENTS.md`.

---

### Cycles are allowed (user 2026-12-20)

`ElementTree.canLink`, `SchedulerDomain.canAssignTaskId` / `canMoveTaskIntoList` and `TaskPathsDomain.canAddUnder`
do not refuse a task under its own descendant or under itself (PRD §1 Constraint 2 is gone; Constraint 1, one task
once per list, stays). One move is still refused: a task's LAST cells into its own sub-tree (`canMoveTaskIntoList`),
which would leave it nowhere the tree reaches. So **every walk of the tree must end on a cycle**: walk each list once, or stop where a path
meets a cell or task it already holds. The drawing (`visibleRows`, `CellListSection`) draws a row met again on its own
path and does not walk under it a second time; a deep copy copies a task met again without its children.

**What is under what has no loop all the same** (`docs/general/directed graph.md`; `TaskLoops`, 2026-12-30): the place that closes one is
drawn and counts for nothing. It takes no part of its list's time and gives its task none, and what it is under is planned where
nothing else is under that. It is the place that leads no further from the root than what it is under, so a task keeps the place it
is highest at, whatever order the tree is read in. Until then such a task's priority was 0 unless pinned; the user took that sentence
out. **Every reading of a task's places for a priority goes through `TaskLoops.placesOf`.** `TaskTreeCyclesTest` walks, draws, copies,
plans and undoes over a cycle.

### A refused change: its row's parent red, the change shown, nothing written (user 2026-12-20)

`docs/general/window_row.md` § *user edit errors*. **Every refusal of the reducer goes through `EditRefusal.refused`**:
the state as it was (no History Unit, nothing synced) carrying `editRefusal` (warning, why, and the change as it would
have been, `shown`) and the notice `categoryRuleError`. A new refusal goes through it; never a silent `return state` for
an edit the rules refuse. Today: a cross-list move (`canMoveTaskIntoList`), an assignment or Change Task pick twice in one
list, a path where the task already stands (`AddTaskPath`; several at once, `AddTasksPath`, skip one already there, as Paste does), a task's last cells moved into its own sub-tree (not shown:
made, no walk up to the root ends), a task's last place taken out, a category rule
contradicted, R96 too slow, an R71 rules text. **The UI half is `ui/EditRefusals.kt`**: a row makes its change through
`from(A, surface, parentOf)`. A refusal coming back is claimed: P (the row A hangs under where the change is shown) is red
through `RowProblem` (`ProblemFrame` round a task's row, the listed row's own `problem` in an actions section), the drawing
lays what the change changed (`ChangePatch`) over its live state (`displayed`; the calendar's blocks, `displayedCalendar`), and
the notice is taken down. All of it goes when A is hidden (a drawing disposed is `surfaceGone`), when what it changed has
changed since (`stale`), or when the next change is made; a gesture that writes nothing (`viewToo`: a selection, a row opened)
leaves it. One at a time. **What is written is worked out on the account, never on what is drawn** (`LocalHeldAccount`).
Unclaimed (no row above A), the notice (`MessagePopup`) says it. Wired: every intent of every drawing of the tree
(`TaskTreeView`; from the first level of an expanded result row, that row is P, `LocalRefusalHolder`), every change of an
actions section (`AddedActionList.changeUnder`), and what a row of one draws with callbacks of its own (`LocalChangeFromRow`:
the rules' field, the calendar). A menu that offers no refused pick makes no refused change. A text refused
while typed stays under its field. `UserEditErrorsTest`, `RefusedEditsOnRowsTest`.

### Every element is in one tree of parents and children

`scheduler/domain/ElementTree.kt`, user rule 2026-11-02. **The one reading of "parent" and "child" between elements**: never a
second copy of it on a kind of element.

- **A category is a parent of what carries it.** So an element's categories are no list of their own, and "Add a category" is
  "Add a parent" with the categories alone to pick. A task keeps `categoryIds` and its sub-list: `ElementTree.parentIntents`
  routes a task under a task to `AddTaskPath` / `RemoveTaskPath` and a task under a category to `SetTasksCategory`, and every
  other link is one `SetElementLinks`. Categories on another element count for no rule of priority.
- **An interval of an element carries a category itself** (`docs/scheduler/calendar requirements.md`: *"Any interval of
  element can be associated with a category"*; user 2026-12-06: a label, nothing the scheduler reads). A calendar block's
  categories are `TaskPanel.categoryIds`, read as its parents (`ElementTree.parentsOf`/`parentIndex`/`childrenOf` on
  `CalendarBlock/<panel id>`, `blockKey`), so "Add a category" on a block routes to `SetPanelsCategory` as a task under a
  category routes to `SetTasksCategory` — never an `ElementLink` beside it. A task cell category labels no interval.
  Giving or taking one is an EDIT of the interval, which makes it the user's (`madeTheUsers`, the next rule's blue).
  `PanelCategoryTest`.
- **What a row's arrow opens on is `ElementGraph`, whatever the row and the window** (user 2027-01-01: *"Use the graph everywhere"*;
  `docs/general/directed graph.md`: *"The children and parents of an element are given by this graph"*; `ElementGraphTest`, whose random accounts hold the
  tree, the rows opened in place and the pop-ups to one answer). `drawnCells` gives the cells of a list of the tree, and replaces `list.cellIds` in anything that
  DRAWS or walks the drawing (`visibleRows`, `CellListSection`); `rows` gives those of any other row (`elementChildRows`) and of a pop-up
  (`SearchDomain.underTreeRoot`). `ElementTree.childrenOf` is what is LINKED, for what edits the links: never read it to draw. Both take the path
  above, an element having different children at different places. What edits still edits the lists: a **borrowed** row (`isBorrowed`: there by the graph alone, its
  cell in another list) is taken out by its category (`EmptyCells.renderVia`), refused where a sub-list put it there, and takes no drop beside it.
  **Agent readings**: a category object is a label of a task's row, no row under it; what needs several elements nowhere together is under each.
- **`ElementTree.canLink` is the one rule of what may be a child of what.** Nothing is its own parent, nor the parent of what
  stands above it. A task has task children alone (the tree's `canAddUnder`), and may itself be a child of another kind of
  element. Nothing is a child of a task cell category. A "creation" row is a command, no element. A new refusal goes there.
- **Every row of the Search window but a "creation" row has an arrow** (`ElementChildren`, a task's row keeps `SearchSubtree`,
  whose blank cell is typed into). Under it stand the element's children, each with its arrow and a ✕ taking it out of this
  parent, then a blank field. **A double-click on the blank field opens a Search window coming from the element**
  (`SearchRowOpeners.onOpenChildSearch`, `Config.elementSource`), linked to the window it was asked from, **and the field
  becomes that window's search bar** (user rule 2026-11-19: *"The search bar with the cross button and the down arrow are
  supposed to be elements of a row. Some rows can get the down arrow as well when one of their field is double clicked, and
  the field gets the search bar function for the window that opens."*; `LinkedSearchBar`, `SearchRowOpeners.linkedWindow`):
  its text is that window's search, its ✕ in it and the window's ▾ beside it in the row, until the window closes. **A child row's
  RECTANGLE stands at its indent** — its background and selection outline, the blank field's too — not only what is in it
  (user rule 2026-11-15), as a task cell's indent stands outside its background; the actions section's rows under a group
  likewise (`ItemResultRow`'s `depth`). "Add a parent" has an
  element selector and, beside it, a button adding that element. **Its list starts with the task kind's creation row**
  (anomaly 2026-11-19, `AddedCommand.NewParentTask`): a task titled as typed (a unique "New task" when blank), made the
  parent of every added element it may be one of, in the same click. The open rows are kept with the window's sections
  (`SearchSplits.expandedElements`), by surface and path.
- **That window starts with its parent excluded** (`Filters.excludedElements`). "Excluded elements" and "Included elements"
  are filters of the "Every element" group, about any element. **An included element is in the list whatever would keep it
  out**: every other filter, an exclusion, an unchecked kind, the search text. So `results` asks it last, and adds the rows
  no kind listed. Each is a check-box drop-down listing the account's elements as it is scrolled (`ElementsDropDown`), what is
  checked and not reached yet at its head.
- **What a link DOES is the kind's.** Applying a workplace setup applies what stands under it (`workplaceFamily`), one setup at
  a time since each takes the keyboard. No other kind acts on its children yet.
- **A Claude Code log entry's children are read off the logs** (user rule 2026-11-05): a prompt's are its turn's reasoning
  chain and answer, a reasoning chain's is its answer (`ClaudeLogCatalog.childrenOf`, through `ElementTree.childrenOf`).
  Derived, never a link: never stored, never synced, no ✕.
- **A child row is selected as a row is** (anomaly 2026-11-05, `ElementChildSelection`): `ClickSelection`'s rule, Shift over
  its siblings, its menu's "add" on the selected children; selecting one takes the result list's selection away.
  The result list's ↑ and ↓ walk the rows as drawn, children included (`shownRowOrder`, over `elementChildRows`, what
  `ElementChildren` draws: one reading).

### The global root's sub-tree is the live tree

Anomaly 2026-11-19 (*"I clicked on the 'root' button in the left-side menu, expanded the root, but couldn't expand the
children, I couldn't select them and up/down arrow keys don't work as well"*; `RootWindowSubtreeTest`,
`InTaskTreeAnswerTest`).

- **`SchedulerDomain.hasLiveSubtree` is the one answer to "is this row's sub-tree the live tree"**: a task with a place
  in a tree, and the global root, which has none of its own (its cell is the inert root cell `firstTaskOccurrence` skips).
  The result rows and the actions section's "Children" each asked `firstTaskOccurrence == null` and took the root for a
  task cut from the tree: read-only.
- **A read-only sub-tree's gesture is held against its projection, not the live tree** (`reduceInSearchSubtree`): the
  root's projection cuts its list's link to the root cell, so against the live tree every gesture there, a selection
  included, read as a change and was dropped.
- **The root is in no title suggestion** (`titleSuggestions`): it names no task a cell can hold, and renamed "Task trees"
  it was offered for every "a" or "e" typed. **Nor is it ever placeable** (`isPlaceableTask`, which the schedulable
  leaves and the manual add now ask instead of each saying "not the root" on its own): with an empty tree it was a
  leaf, and the calendar's menus offered it.
- **`SearchDomain.isInTaskTree` is the one answer to "is this task in a tree"** (`TaskResult.inTaskTree`): the root, or a
  task some tree's path reaches. The edit menus' id rows (`TaskIdentityRow`) said it by their own rule and called the root
  in no tree. Their sub-tree takes the keyboard once pressed into, as every row's does.

### An md element is a markdown text associated with elements

User rule 2026-11-19: *"Add the md element type. In the action section for an element (like a task element), the user can
add md elements. It replaces the current text of a task element. Association between elements doesn't mean one is the
child of the other."* (`MdDomain`, `MdElementTest`).

- **An md element (`Kind.Md`, `MdElement`) is a text and its "associations" list (`of`: the keys of the elements it is
  about; `Associations`).** An association is no link of `ElementTree`: neither stands above the other, and nothing of the
  tree reads it. Found in Search by its whole text, named by its first line that says something.
- **Every element's actions hold "Notes (md elements)"** (`AddedAction.ElementMd`, `MdElementsEditor`): the md elements that
  have one of the added ones in their list or are in its list (`MdDomain.associatedWith`), each drawn as markdown and turned
  into its field by a click (`MdBlock`, written as typed, one History Unit per field); clicking rendered text puts the edit
  caret at the corresponding source position, across markdown formatting; its ✕ taking it off both ways
  (`SchedulerIntent.Dissociate`; the md element stays); and "Add an md element", about them all.
  An md element's own: Text, Associated with, New, Duplicate, Delete.
- **A task has no text of its own any more.** `MdDomain.liftTaskTexts` is the one place a task's text becomes an md
  element: on decode (what an older build wrote; the id `md-task-<task id>`, so two devices lift into one row) and wherever
  a task is made with a text (a paste, the default sub-tree). A copy carries a task's md texts as its `text:` (`copiedText`);
  a duplicated task is associated with what the original is. **A tree change that made md elements is ONE History Unit**
  (`TreeAndMdDelta`, through `treeChangeDelta`): the tree's diff carries no md element, and one Ctrl+Z takes both back.
- **A link between md elements is a markdown link to the md element's file, `[Name](name.md)`; `[>Name](name.md)`
  makes it a CHILD** (user rule 2026-12-09, *"replace [[A Text]] by [A Text](a-text.md)"*, after 2026-11-21's
  `[[Name]]` / `[[>Name]]`; `MdDomain.links`, `CHILD_MARK`). A link resolves by its file name, case aside
  (`MdDomain.Resolver`); one of no md element is a link to nothing yet. Drawn underlined, a child link with "▸" first.
  `[[Name]]` is what is typed to begin one (below) and what builds before 2026-12-09 wrote: still read, by name (title,
  else file name, else id), and written as the file link by decode (`MdDomain.healLegacyLinks`) and by a pick.
- **An md element's file is its title made a name** (`MdDomain.fileNames`): lower case, a `-` for every run of what is not
  a letter or a digit, its id when it has no title; a name an earlier md element of the account (or `CLAUDE.md`) holds is
  made unique with `-2`, `-3`… (user 2026-12-09). A function of the list, so every device names the same. **A file name
  that changes — a title edited, a name freed or taken — is followed by every link to it** in the same History Unit, and a
  link showing the old title shows the new one (`MdDomain.withLinksFollowingRenames`, the ONE place, inside the reducer's
  `SetMdElements`). A link to an md element deleted keeps its name, and names whatever md element takes it next.
  **The child is derived from the text, never stored**: `ElementTree.childrenOf` / `parentsOf` / `parentIndex` read it
  (`MdDomain.childIdsOf`, the one funnel), and no ✕ of the tree takes it out (`canUnlink`): the text does. **The md element with
  the child link is a category of the one it names** (`ElementCategories.of`, 2026-12-30), as the task a task is under is; taken
  off that one's categories, the link stays, a plain one (`MdDomain.withoutChildLinks`). A plain link makes neither a parent nor a
  child, and neither does an association.
- **`[[` or `[[>` typed in an md text shows the other md elements** (user rule 2026-11-25: *"there must be a pop-up window
  to show all the md files except the current one, with the md creation row at the top."*; `MdDomain.openLinkAt`,
  `completeLink`, `MdLinkPopup`). While the caret stands in a link on its line, a Search window of every md element but
  this one hangs from the field. Its editable search bar shows the whole target of a closed link even when the caret is
  in its middle, or the text up to the caret in an unfinished link; edits in either the bar or the md text update the
  other. The rows are typed as `Markdown elements` (`Kind.Md`), with the first creation row typed as `Creations`
  (`Kind.Creation`); neither is an `Option`. The search configuration defaults to these two kinds and filters the rows
  the caller supplies. A pick writes the whole `[[…` (its `]]` too) as the file link `[Title](title.md)`, its heading
  kept and its alias shown (`MdDomain.completeLink`); the creation row makes an md element of that target and links it,
  both in ONE History Unit.
  Clicking the field again moves the caret without dismissing the picker. In edit mode, the field's right-click menu also
  offers **Link an existing note** (begins `[[`) and **Create a child note** (begins `[[>`); the same picker then inserts
  the chosen link or creates the typed child. Sent away (Escape, a press outside), it stays away until another link is
  begun.
- **An account's md elements are ONE folder on the device, in step with the app both ways** (user rule 2026-12-09;
  `<state dir>/md/<account partition>`; a phone writes its own and reads nothing back, the web has none,
  `docs/PLATFORMS.md`; `MdFolderHandle`, `openMdFolder`). Each md element is its file (`MdDomain.folderFiles`): its text,
  links written as file links, then the six lists of `docs/general/md files.md` between two `omniapp:lists` comments, an
  empty one left out (`MdDomain.withLists`, `relations`: derived, never stored nor synced); and a `CLAUDE.md` guide. **How that
  document is read** (2026-12-30, six lists for nine): the siblings, children and parents of a file are the md elements beside it, right
  under it and right above it in the minimum-node category DAG, the only tree `docs/general/directed graph.md` has. They are read off the rows
  the Life context button shows (`SearchDomain.categoryTreeOf`), so a file never says another tree than the app. What is no md element (a
  category "Sport", a task) is a parent no file can name; two at the root are siblings where one sub-list holds them. The folder is
  written again whenever what its
  files say may have changed (App.kt, conflated, off the frame thread), and **what is changed there outside the app is
  read back on the system's event** (a `WatchService`, as the Claude Code logs; no timer): a file edited is its md
  element's new text, the lists ignored (`MdDomain.bodyOf`); a new `.md` file a new md element, **whose direct parents are the files its
  "Parents" list names** (2027-01-01, `MdDomain.readFolder`: there already, or read at the same time; the one list read, and of a new file alone); a file deleted deletes
  its md element; a file renamed is renamed back (`MdDomain.fromFolder`, intent `ApplyMdFolderChanges`, ONE History
  Unit, reduced against the state it reaches). One worker thread reads and writes, and reads back first: the app never
  writes over a change it has not read, and takes out only a file it wrote or read (`.omniapp-md-state` keeps what it
  last wrote across restarts, so a file edited while the app was closed is read back at the start). The folder is opened
  for the partition the state was loaded from (`TaskSchedulerViewModel.stateAccount`, null during a switch), so one
  account's notes never reach another's folder or state.
- **"Ask Claude Code"** (`AddedAction.MdAskClaude`, user rules 2026-11-21 and 2026-12-09): the press makes sure the
  account's folder is written and opens Claude Code in a terminal there (`openClaudeCodeOn`, desktop only), told by its
  system prompt that the user asks from the added md elements' files (user: *"with the text 'From [md file path]:'"*;
  the CLI prefills no prompt, so the user types the question).
- **An md element's text field leaves edit mode at the first press outside it** (user rule 2026-11-25,
  `MdBlock` through `leaveOnOutsidePress`), not only when it loses the focus: a press on a bare stretch of a window
  takes none. An empty one is drawn as "Empty — click to write.", so it can be clicked back into.

### A task tree IS a task under the root

User rule 2026-11-16: *"The type 'task tree' is redundant, since there already are task elements. … the default db must
have a task element, acting as the root where all different task trees diverge, and a second task element, acting as the
root of a task tree, child of the first task element."* — and, of the trees an older build stored beside the live one,
*"Why deleting them? I just want a unified logic."* (`TaskTreesAsTasks`, `TaskTreesAsTasksTest`).

- **One structure.** The global root task (`ROOT_TASK`, titled `Task trees` — `root` until user rule 2026-11-19: *"rename 'root' by something like task trees"*; `SchedulerDomain.ROOT_TASK_TITLE`, forced on every load so an account that said `root` reads the new name, and `ROOT_LABEL` is it) is where the trees diverge; each tree is a task
  directly under it, its tasks the ones under that task. There is no "task tree" kind of element, no selector above the
  tree, no "new task tree", no "All task trees" window, no stored tree beside the live one. A tree is created, copied,
  renamed and removed as a task is; its name is its task's title (the "Tree name" action renames that task).
- **A fresh account starts with the root and ONE tree under it** (`TaskTreesAsTasks.seeded`, from
  `TaskSchedulerViewModel.prepareLoadedState`): a task titled `tree-YYYY-MM-DD` (`defaultTaskTreeTitle`), structural,
  recording no History Unit. An account whose root already holds a task is left as it is.
- **The stored trees an older build wrote are brought in on decode** (`SchedulerStateCodec`'s heal, so a payload
  joined from synced rows heals the same way): the open tree goes under a task named after it, holding what the live
  tree held at its top, with the whole of the root's share; every other stored tree goes beside it under a task of its
  own **at a priority weight of 0** — it took no part in the plan and takes none until the user gives it a share. Its
  tasks are COPIES under ids of their own (a task shared with the live tree may hold other children there, and a task
  has one child list); a copy of a task the live tree holds leaves its completed-work record to the live one. Every id
  is a function of the tree's id and the old id — two devices write the same rows — and nothing is deleted.
- **An older build's task-tree History Unit (`TaskTreeDelta`) stays in the log and changes nothing** when walked: it
  would swap the live tree for one that has no place to stand.
- **What moved with time moves in each task** (user rule 2026-11-16: *"In a task element, the user can define the
  evolution of its presence ratio target and its minimum length target with any mathematical formula. By default, when
  a task element is created, if it is a descendant of the default task tree root, then the presence ratio target
  relative to any task parents are constants."*). See § *A task's numbers over time*. The dated trees' timeline, its
  blend, its keyframes and the links between trees' tasks are gone with the trees.

### A task's numbers over time

`TimeFormula`, `Cell.weightFormula`, `Task.minimumFormula`, `TimeFormulaTest`, `BreaksAndSlidingPrioritiesTest`.

- **A place's weight under its parent and a task's minimum are formulas of the instant.** `t` is the instant in days
  since 1970-01-01 UTC; `date(2026-12-01)` / `date(2026-12-01 08:30)` are instants read in the device's zone; `+ - * /
  ^`, `min`, `max`, `clamp`, `abs`, `sqrt`, `exp`, `ln`, `sin`, `cos`, `floor`, `ramp(t0, t1, a, b)` and `step(t0, a, b)`.
  Blank — the default for every task, created anywhere — is the constant of the weights table and of the minimum time.
  A formula that does not read is refused (`SetCellWeightFormula`, `SetTasksMinimumFormula`); one that reads as no
  finite number at an instant falls back to the constant there.
- **The weight replaces the first column of the place's weights**: the presence ratio target relative to that parent is
  the weight over its siblings', as for a constant weight. Edited per place in the Search window's "Presence ratio
  target", the minimum in its "Minimum length target", each saying what is wrong as it is typed and its value now.
- **It is absolute**: `t` never means "now", so time passing never changes what a formula says about an instant and never
  re-plans (`scheduler.md`). The formulas are in `schedulingSignature`, as the weights and minimums are.
- **The plan reads them where it places** (`SchedulerDomain.ruleStateAt`, `FormulaTimeline`): where a formula moves over a
  fill, the fill walks the rule state piece by piece, a piece ending at a formula's date (`TimeFormula.Parsed.breakpoints`),
  run by run inside a moving piece (`ScheduleFill.RuleStates`). Where none moves, one rule state for the whole fill, as
  before. The tree's percentages read the formulas at now (`absoluteTaskPriorities` with no instant).
- **A presence ratio target is an element: a presence ratio target evolution** (user rule 2026-11-19,
  `PresenceEvolution`, `Kind.PresenceEvolution`, `PresenceEvolutions`, `PresenceRatioFormulaTest`): the tasks that get
  it, what it is relative to — one task above them (`relativeTask`), or each one's own ancestor at a parent distance
  (`parentDistance`, 1: its parent) —, its time periods (none: always), its formula (the ratio, a fraction of the
  relative task's time) and its categories (its parents that are categories, `ElementTree`, as any element's). Persisted
  and synced, a row each. Where it reads at an instant, the task takes exactly that fraction of the relative task's
  share, spread over its sub-tree by the weights, and the rest of the relative task's sub-tree shares what is left by
  the weights; outside its periods the weights decide. Read in ONE place, `PresenceEvolutions.adjust`, from
  `absoluteTaskPriorities`. A presence formula the build of that morning wrote on a cell (`Cell.presenceFormula`) is
  lifted into an evolution relative to the cell's parent on decode.
- **ONE default evolution: the first task tree's** (user rule 2026-11-20, `PresenceEvolutions.defaults`, `DEFAULT_ID`
  `presence-default`): every task under the first child of the global root, relative to that child (the tree's root),
  always, its formula `priority` — each task's priority in the tree, by the weights, which the priority weight tables and
  the relative priority set. It replaced, the same day, one default per task relative to the global root. It is DERIVED:
  never stored or synced, listed with the stored ones (`PresenceEvolutions.shown`, the Search window's and the rows'
  list), and read by neither scheduler (`adjust` and `FormulaCoherence` read `state.presenceEvolutions` only). Edited in
  the rows, it is written as a stored evolution under its id, which then holds in its place — and changes no share until
  its formula changes, `priority` being what the weights say.
- **The minimum length target is evolutions too** (user rule 2026-11-20: *"The minimum time target evolution action
  should be the same thing"*): the same element with `target = Minimum` (`EvolutionTarget`, stored in the same list,
  persisted with its target — absent: a presence one), the search kind "minimum length target evolution"
  (`Kind.MinimumEvolution`), edited in the same rows (`EvolutionRows`) less "relative to". Its formula reads `minimum`,
  the task's minimum time; ONE default (`MINIMUM_DEFAULT_ID`): every task of the first tree, always, `minimum`. Read in
  ONE place, `PresenceEvolutions.minimumAt` from `SchedulerDomain.minimumMinutesAt` (the stored ones only); two giving a
  task a value at one instant, or a value below 0, is incoherent. A minimum formula an older build wrote on a task
  (`Task.minimumFormula`) is lifted into an evolution of it on decode.
- **Deleted with the bin beside "New"** (user rule 2026-11-20: *"Add a delete button"*; `PresenceEvolutions.deleted`, the
  added elements' "Delete" alike): a stored evolution is removed; a default one, derived, is marked gone — an evolution
  of no task and no formula under its id, which nothing lists or reads — so it stays deleted, on every device; Ctrl+Z
  brings it back.
- **`priority` is a presence formula's alone, `minimum` a minimum one's** (`TimeFormula.parse`/`problem`'s `target`): the task's share over
  the relative task's, by the weights alone (`absoluteTaskPriorities(withEvolutions = false)`); a weight or minimum
  formula reading it does not read.
- **A task's named inputs are authoritative integers for presence-ratio formulas** (`Task.inputValues`,
  `TaskInputDomain`, `TimeFormula`, `FormulaCoherence`): names start with a letter and contain only letters, digits or
  `_`; names are case-normalized and cannot shadow formula variables or functions. Values are 0–5, each task's own
  value. A presence-ratio formula may read only inputs defined on every task receiving that evolution; a missing input
  makes that evolution incoherent. These inputs are formula variables, not a built-in progression-to-priority rule:
  the user chooses the formula and relative task. Changing an input is a task edit, undoable, and is in the scheduling
  signature so formulas using it re-plan.
- **A target inside another relative to the same task is a target relative to that task** (`resolveNested`, read by
  `adjust` and `FormulaCoherence` alike): at `ratio(inner) / ratio(outer)`, its nearest targeted ancestor. So one
  evolution may give a task and the tasks inside it a target, as the default does.
- **Edited in rows only** (user rule 2026-11-19: *"I only want rows in the 3 sections of any Search window"*;
  `EvolutionRows`): the task group's "Presence ratio target" holds six rows — the **evolutions** (a field whose
  Search window lists every evolution — anomaly 2026-11-20, nothing excluded by default; those given to the group's tasks first, then those relative to one of them, then the rest (`involvementGroups`, by the sort `SortKey.EvolutionInvolvement` over the tasks of `Filters.involvementOf`, both configurations the field opens with, `evolutionsFieldConfig`, listed in its ▾'s "Currently on" — never an order no configuration says) —, its added elements list showing: what is added there, A, is what
  the rows below edit, the rows SELECTED there too — anomaly 2026-11-20, `onSelectedAdded`, held once the window closes until another is selected or the list changes; "New" makes one for the group's tasks and adds it), the **tasks that get it** (a field whose added
  elements are A's tasks), **relative to** (a field listing the tasks above every task of A, with a "parent distance
  [n]" row at the top), the **time periods**, the **formula**, the **categories** (a field whose added elements are the
  categories A carries). Then each incoherence, a row. "Minimum length target" is rows too: the time periods and the
  formula, written as ONE formula on the added tasks (`EvolutionRows` too, since 2026-11-20).
- **An incoherent goal is read as it was before the edit that made it incoherent** (user 2026-12-09, replacing rule
  2026-12-05's *"this optimization goal in particular is ignored"*: *"As long as this parent row is red, the
  element-value before it is red are still applied. Before, I wanted the schedulers to ignore an optimization problem
  when there is an error in the element-value pairs. I take this back."*; `FormulaCoherence`): coherence is read at every
  breakpoint and between them, never at now (so time passing never changes the verdict). Over 100 % relative to one task
  at an instant; under 100 % with nothing else under it to take the rest; a ratio outside [0, 1]; two evolutions giving
  one task a target relative to one task at once; a target inside another asking more than it (over 100 % of it, read
  relative to it); a relative task not above a task, or a parent distance it has no ancestor at; a formula that does not
  read; a negative minimum or overlapping minimum periods. Each names the goals it is about (`Problem.evolutionIds`).
  **The edit that makes a goal incoherent keeps, beside it, its version before** (`PresenceEvolution.applied`, set in
  ONE place, `FormulaCoherence.withAppliedVersions`, from `SetPresenceEvolutions`): the goal edited and every goal it is
  incoherent with (the targets that add up with it); a second red edit keeps the first one's; a fixed goal keeps none.
  Authoritative, persisted and synced with the goal. **The schedulers read the goals through ONE funnel**,
  `FormulaCoherence.read` (`PresenceEvolutions.adjust`, `PresenceEvolutions.minimumAt` / `SchedulerDomain.minimumMinutesAt`):
  each incoherent goal swapped for its kept version. A goal with none — new and incoherent at once, or made incoherent by
  no edit of the goals (a task moved under another) — or whose kept one is incoherent too, is still ignored WHOLE
  (`FormulaCoherence.readIgnored`): its tasks take what the weights give, as outside a period. Every task is scheduled,
  the instant schedule and the search alike. The action's row ("Presence ratio target", "Minimum length target") of a task
  one of whose goals is incoherent is red, open or not (`FormulaCoherence.problemsOf`, `rowProblem`); the account's other
  incoherences are red rows under it and over the calendar, each bubble saying why and whether it is read as before or not.

### The tree has ONE root, and it is a real cell

- There used to be two well-known tasks — a conceptual `task/root` whose single child was `task/main`, whose
  cells lived in `list/main`. The second level existed so sibling trees could hang beside `main`; named task
  trees held the account's several trees then, so it answered nothing and went. Since 2026-11-16 the trees ARE
  the tasks under the root (§ *A task tree IS a task under the root*). The survivor is
  `WellKnownIds.ROOT_TASK` (`task/root`, titled `Task trees`), and its child list `ROOT_LIST` (`list/root`) is the
  tree's top-level list — the one `SchedulerState.rootListId` names.
- **`SchedulerDomain.withRoot` is the ONE definition of that shape**: `SchedulerState.empty` builds through it,
  the codec heals every decoded payload with it, `SnapshotMerge.repair` repairs with it, and
  `SchedulerState.applyTree` carries it across a whole-tree swap (`keepingRoot`). A second place that spells
  the root out is a second answer waiting to drift.
- **The trees stored BESIDE the live one carry the root task, and `withRoot` never sees them**: the §4
  template's `TreeSnapshot` and every `TaskTreeEntry.tree`. `SchedulerDomain.withRootTask` is their half of
  the same rule — the root TASK forced to its title and its child list, and no root CELL (the template's root
  list is parentless by design; a stored tree grows its row from `withRoot` when it is loaded). The codec
  runs it over both on decode, because the id migration cannot reach a *title*: the release account's
  template still said `main`, and named every template-owned Change Task row after it (2026-09-20).
- **The root is DRAWN** (PRD §2): `ROOT_CELL` is a real cell of the tree, alone in `ROOT_CELL_LIST` one level
  **above** `rootListId`, pointing at `ROOT_TASK`. Real, not a synthetic header, so exactly one thing draws a
  task row, one thing decides the visible order, and the expansion set answers for it as for any other parent —
  collapsing it collapses the tree. Every drawing starts at `displayRootListId`, never at `rootListId`.
- **It is drawn COMPACT** (`TaskRow`'s `compact`): the expand arrow and nothing else — no title column, no
  percentage, no minimum time, no categories. It names nothing the user wrote, so a title and a percentage would
  restate what the row's position says. Do not give it a column back "for alignment": the tree's columns are
  shared by a **sub-list**, and the root row is the only member of its own. **It is as wide as every other row**
  (user rule 2026-10-20, reversing the content-wide strip): the whole band on top of the tree is the target a
  quick click selects it by, which scrolls the tree to its top.
- **It is the one cell that is not selectable and still has a contextual menu** (PRD §13), which is most of
  what the row is for. `TaskCellMenuActions.onEdit` is therefore **nullable** — the root has no task to edit
  — and the cell menu is gated on `selectable || isRootRow`, never on `selectable` alone.
- **A click still SELECTS it** (user rule 2026-10-19: *"clicking on the root cell should select it and scroll up to
  max like any other task cell"*): it becomes the main selection — alone, never in a range, a Ctrl set or Ctrl+A —
  and the tree's reveal brings it to the top. `isSelectableCell` stays **false** for it: that is the guard every
  action on the selection asks (edit, empty, cut, paste, move, drag-select), so a selected root acts on nothing.
  `TaskRow.selectsOnClick` takes the click, anywhere on its full-width band; a Shift/Ctrl-click from it is a plain click; ↓ and Tab leave it for the
  tree's first row (`RootCellTest`).
- **`rootListId` did not move onto it.** That field names the list of the tree's *top-level tasks*, and it is
  what the priority walk, the colour ring, the category scopes and the path labels all mean by "the root".
  The root cell is reached the other way round — it is the root list's `parentCellId`, and a **null** there is
  exactly what says "this drawing has no root row" (PRD §4's template, re-rooted at a parentless list of its
  own).
- **A real cell at the top is the whole danger**: every walk that climbs to the top of the tree now finds one
  more level whose sub-tree is *the whole tree*. Three answers must not change because of it, and each is a
  bug that shipped for the length of one test run:
  - `ancestorTaskIds` and `RelativePriorityDomain.ancestorCells` **stop** at it. Counting it made every task an
    ancestor of every cell, so `assignCollisionScope` refused **every** assignment — no cell could be pointed
    at any task again — and every category scope label grew a `root / ` prefix.
  - `absoluteTaskPriorities` **leaves it out** of the map. It answers `1.0` so the walk terminates, but it is
    what the percentages are a share *of*, not a row holding one: returning it puts a second `1.0` beside the
    tasks dividing that `1.0` up, and everything summing the map counts the tree twice.
  - It is **not a render-via** (`renderViaOf`). A render-via names *which occurrence of a mirrored parent* a row
    is drawn under, and the root can never be mirrored; the top-level rows keep the `null` via they always had,
    which is what lets the tree, a Search sub-tree and the template highlight one selection alike.
- `pruneDetachedTree` seeds `ROOT_CELL_LIST` as well: the root cell hangs above `rootListId` and off every
  detached parent, so without that seed the first edit boundary prunes the row the tree is drawn under.
- **The id rename is a load-time migration, and it runs on the parsed JSON** (`SchedulerStateCodec`), not on
  the typed model — because `task/main` is named from relative-priority pin keys, task-relation keys, a
  category rule's legacy `scopeTaskId`, every stored task tree, the default sub-tree, and the **whole tree
  snapshot inside each history unit**, which is a separate row and a separate decode call. It rewrites an id
  only where the string is the whole value or the whole map key: cell ids embed their list's id
  (`cell/list/main/3`) and must survive byte for byte, or every expansion, selection and rule scope stops
  resolving.
- **The whole-tree category scope is written blank, never as the root's id.** `legacy.isBlank()` has always
  meant "the whole tree", so a blank survives a downgrade; `task/root` would be unresolvable to a pre-rename
  build, which would drop the rule.

### A sub-list belongs to the task id, not to the cell

- Every cell pointing at a task shows the **same** sub-tree — that is what mirroring is. So re-pointing a cell at
  another id must **not** delete the task it left: a titled, cell-less task that still holds a populated sub-list
  is a **detached parent** (`SchedulerDomain.isDetachedParentTask`), kept by `purgeOrphanTasks` and seeded into
  `pruneDetachedTree`'s walk. Assigning that id back restores its sub-tree. Near its limit the server forgets it with
  its sub-tree, as history (`server-quota.md` § *Near the limit, the server forgets*): a device that holds them keeps
  them, so the restore works there; a device that never held them gets the title back alone.
- **The blank title is what collects.** A blank-titled task is never a detached parent — that single rule is what
  collects a blanked parent's sub-tree, and what keeps a peer's blanking sticking through `SnapshotMerge.repair`. Do not
  make the retention key on anything else. Since 2026-12-01 emptying a cell no longer blanks its task: it takes the
  row away and the task keeps its title (§ *Taken out of a tree is not deleted*).
- **A sub-list's id is derived from the task id; its placeholder CELL is not.** `<task>/children` names one
  list for the life of the account, but every cell — the placeholder a freshly minted sub-list carries
  included — comes off `SchedulerState.allocateCellId`, because **a cell id is minted once, ever**. A cell
  keeps its id when it is dragged elsewhere, so a hand-built `cell/<task>/children/0` re-minted with the
  sub-list overwrote that cell where it now lived (drag a child out, empty the parent so `pruneDetachedTree`
  takes the sub-list, name the task again): one cell id in two lists, blanked, its `parentListId` naming the
  wrong one — and `siblingTaskIds`, so `canAssignTaskId` and `eligibleAssignTaskIds`, then answered about
  the other list and let the same task id be put twice in one sub-list (Constraint 1).
- **Naming a cell is also its ARRIVAL in its sub-list's weight table**, so `applySetCellTitle` seeds the
  cell's weight row from that list's **default row** (`priorities.md`) at the instant the cell stops being
  textually empty — never when the placeholder was minted, and never on a rename.
- **Expansion is keyed by the CELL but the sub-list belongs to the TASK**, so a cell's `expanded` entry goes
  stale the moment it is given a different task's (or a brand-new, empty) sub-list. `applySetCellTitle` drops
  the cell where it **mints** that sub-list — a freshly minted sub-list is never shown expanded. A rename mints
  nothing and keeps its children on screen. Nothing puts the cell back: **creating a task never expands it**,
  the default-subtree graft included (below).
- **Whether there IS a Change Task menu is `changeTaskMenuEntries`' own answer, handed over as an empty
  list** — no caller may re-derive it from a row count. A lone "New task" row is a real menu (the cell's task
  has a past to abandon) and a lone "New task" row is also exactly what the old `entries.size > 1` guard read
  as "collapsed", so the two are indistinguishable from outside. The rule it applies: the menu appears only
  when some task **other than the cell's own unchanged one** is offered, or — with no such rival — when that
  unchanged task `taskHasTimelineHistory`, and then as the "New task" row alone. "Unchanged" is read against
  the session's `treeBefore`, not just `state.cells[cellId]`, and that is the whole of the rule: the id a cell
  *passes through* mid-session is a choice, and hiding it would take away the row that says a typed title was
  **reused** (PRD §4 *Creation* — the only way to a second task of an existing title, and the release tree
  holds five "planning"s), the purple row a **pick** must keep to render as selected, and the previous id that
  has to come back after "New task". What the row count hid instead was the cell's own path, drawn under a
  cursor that was pointing straight at it — read on the release account as a second, dead task with the same
  path (2026-09-23).
- **What the Change Task menu hides is exactly PRD §4 *Filtering*: the cell's own list, and its ancestor
  PATH** (`assignCollisionScope`). Not the ancestors' whole **sub-trees** — a task already recurring
  elsewhere under the same ancestor is *mirroring* (Constraint 3), not a collision, and Constraint 1 forbids
  a repeat within one **list**, which two sub-lists under one parent are not. The wider rule shipped for two
  and a half months and hid the id menu for a **third** of the (empty cell, existing title) pairs of the
  release tree, so typing a title the account has offered nothing to point at. What survives is Constraint
  2: the candidate's own structural sub-tree must not hold one of the cell's ancestors, or it would become
  its own descendant. `canMoveTaskIntoList` asks that same question of a drop — a menu that refuses what
  dragging the cell there performs is the second copy of a rule, and it is the copy that was wrong.
- **A Change Task menu row's PATH is walked over the cells, never over `Task.childTaskIds`**
  (`shortestTaskTreePaths` — one BFS, so the first path reached is the shortest, and each LIST is entered
  once). That denormalized field only tracks freshly-typed children, so a task that arrived by a move, a
  paste or an id assignment had no link into it and the BFS died at the root: **153 of the 163 tasks in the
  release account's tree were named by their bare title**, which turned the 64 tasks called "planning" into
  64 identical rows and flattened the menu's first sort key to the constant 1. It is asked once per menu and
  handed to the sort and to every row's label — it is a whole-tree walk, and the sort asks it per comparison.
- **A path is read against a named root, and on the §4 template's projection that name is the template**
  (`DEFAULT_SUBTREE_ROOT_LABEL`, keyed on `SchedulerState.isDefaultSubtreeProjection`). A template-owned task
  is named from the drawing it lives in, so with the root task's own title its row read exactly like a path
  through the account's tree — `planning / write good prompt`, which the account's tree has nowhere — and the
  user went looking for it there (2026-09-20). A task the ACCOUNT holds is still named from the account
  (`namingSource`), so the two kinds of row now say which tree they are about.
- A task **the tree does not hold** is named by its child titles under the `[dead]` mark
  (`DEAD_TASK_ROW_PREFIX`), never by a path (PRD §4) — and sorts **last**, after every row that has one. The
  mark carries the whole statement: "no path" is not one a reader makes, and a row reading `planning` next to
  one reading `root / planning` looks like a shorter path, not like a task that is not in the tree — which is
  how a live row came to be read as a dead one (2026-09-23). "Does not hold" is `shortestTaskTreePaths`, the same predicate
  `tasksInTree` and the greying of "go to task" use, so it also covers a task stranded *inside* a detached
  parent (which `taskHasCells` calls present). Those are precisely the rows whose "go to task" is greyed, and
  ranking them by a nominal path length of 1 put them FIRST — under the cursor, offering the one answer that
  cannot work.
- **An id row of the Change Task menu right-clicks to "go to task", and it is GREYED, never dropped, when the
  task is nowhere in the tree.** The whole point of the menu is that it offers tasks the tree does not show —
  a detached parent, a task kept alive only by its records — so "there is nothing to go to" is a normal answer
  about a perfectly real row, and hiding the entry would read as "this row has no menu". `null` from
  `firstTaskOccurrence` is that answer, said as a disabled row here and as the `MessagePopup` notice on the
  calendar (`EditMenuRowActions`, the one carrier: no actions ⇒ no menu at all, which is every **title
  suggestion** — a title several tasks share names no one task to go to). Three things it must not become: it
  goes through **`RevealCell`** like §8's "go to task tree", never a fresh selection path; the
  secondary press is **consumed** by `contextMenuModifier`, so opening the menu never also *picks* the id under
  it; and the reveal follows the surface's own `state`/`onIntent`, so in a Search sub-tree and the §4
  template it lands on that window's rows — which is why it is named "go to task" and not "go to task tree".
- **Neither edit-mode menu may bury the one under it, and the two answer that differently**
  (`EditModeMenuBlock`, the one block every naming field renders through — so no caller decides this). The
  **identity** menu keeps every row it is given and **SCROLLS** past `EDIT_MENU_IDENTITY_VISIBLE_ROWS` of
  them; the **title suggestions** are **truncated** at `EDIT_MENU_SUGGESTION_LIMIT` by a plain `take`. That
  is not an inconsistency: a suggestion is a guess the field offers, so eight of them is the whole offer,
  while an id row names a task the user may be looking for — dropping the ninth would hide it with no way
  back. So never `take` the identity rows, and never make the suggestions scroll. The sections are stacked in
  a fixed order, which is the whole reason a bound is needed at all: an id menu that listed a hundred matching
  tasks pushed **Title suggestions** off the screen entirely, and a user with no reason to scroll that far
  never learned it was there.

### Copying a cell

→ ADR 0012. Two shapes, **one reader**: the readable sub-tree text `renderCopiedNodes` writes (Ctrl+X and
the menu's "deep copy") and the bare **task-id reference** `taskIdReferenceText` writes (Ctrl+C and the menu's
"copy task id (ctrl c)"). `parseTreeText` reads both, and nothing else parses a clipboard.

- **The clipboard text is for a PERSON to read**, not only for the app to parse: a tab-indented title line per
  task, its fields as named `- <field>: <value>` lines one level deeper, the task text **verbatim** in its own
  indented block. Do not re-pack it into flags and appendices for a shorter payload — that shape shipped, and it
  put a form-feed and a `\n`-escaped note in the user's clipboard.
- **A copy carries everything the cell's Edit window holds** (the screen switch, the schedule unit, the text)
  plus its minimum time and its weight row, so Ctrl+V restores the task and not just its title.
- **Its CATEGORIES travel by NAME** (`- category: <title>`, one line each so a title may hold a comma). A
  paste therefore lands on the category of that name where the account has one and mints it where it has not
  — the same create-or-attach the row's own field does, never a second rule about what a category name means.
- **The priority-weight TABLE of every sub-list the copy walks travels with it** — the parent node carries the
  sub-list's weight columns, each child carries its own value row. A copy that restored the rows without the
  header would re-normalize every percentage at the destination.
- **The task-id reference is the id and nothing else** — one `OmniApp task id: task/user/41` line per task
  (`TASK_ID_REFERENCE_PREFIX`), deliberately a sentence no other application writes, so a paste can tell it from
  text the user copied elsewhere. Three rules hold it together. The shape is decided **before** the ids are read
  (`isTaskIdReferenceText`): a payload the app plainly wrote but whose id it never mints is a **no-op**, never a
  task *titled* after the reference line, which is what falling through to the title-tree parse made of it. Such a
  node may only **Mirror** (`CopiedNode.reference`) — Restore would rebuild the task under the blank title that
  deletes and Fresh would mint an untitled clone, so an unknown or unassignable id changes nothing at all. And a
  title that reads like one is **escaped** (`escapeTitleField`), exactly as a title that reads like an attribute
  line is.
- **The three copy switches do not reach it.** They say what a copy of a *task* carries; an identity has no
  fields to leave out (and `copyIncludeIds` off would leave nothing to write at all).
- **It carries the task id too**, so a paste lands on the SAME task, not a clone. Three identities
  (`PasteIdentity`): the id names a live *titled* task this cell may hold ⇒ **mirror** it (a sub-list belongs to
  the task id, so its own sub-tree shows and the clipboard's children/fields are never written over it); the id is
  free ⇒ **restore** the task under that very id, and `reserveTaskId` walks the counter past it; no id, or one
  `canAssignTaskId` refuses ⇒ a **fresh** task, as before. An id that is not the `task/user/<n>` the app mints is
  rejected at parse time — never build a task over `task/root`, the tree's own root.
- **Ctrl+V REPLACES the cell it lands on**: the cell is re-pointed at the pasted task (never a rename of the task
  that was there), which leaves that task a detached parent its id can bring back.
- **The attribute names ARE the format**: they exist once (the `ATTR_*` constants) and the parser matches those
  same constants. A second copy is how a writer and a reader drift apart.
- Fields belong to the **node**, never to the title — two tasks sharing a name must not share a minimum time.
  A title that reads like an attribute line is escaped (`\- text:`).
- **Paste stays a no-op for foreign text**: an unknown attribute, an unparseable value, a real tab inside a
  title, or an indent jump ⇒ `null` ⇒ the reducer returns the state unchanged. A plain tab-indented title tree
  still pastes, with its min-times left null.
- The pre-1.6.0 form-feed shape is still **read** (a clipboard outlives a rebuild), never written.
- **The cell menus are the one thing an outside press still closes, through the app-root observer**
  (`transientMenuDismissal`,
  `popups.md`), never through their own `DropdownMenu`. A focusable popup CONSUMES the outside press for its
  own `onDismissRequest`, which is exactly the press that had to go on and select the next cell — so both cell
  menus (the row's and the percentage column's) pass `PopupProperties(focusable = false)` and register with
  the host instead. They publish no bounds: a press inside a `Popup` never reaches the observer, so every
  press it sees is already a press outside the menu.
- **A right-click selects nothing and deselects nothing** (`docs/general/window_row.md` § *Row selection*, 2026-12-23): its menu acts on
  the row it is on, or on the whole selection when that row is in it.
- **The menu and Ctrl+C must agree about what "the cell" is**: a right-click INSIDE a multi-selection copies the
  whole block (`contextMenuCopyTargets`), exactly as Ctrl+C does; outside one, that cell alone. Copying only the
  cell under the cursor while a dozen sat selected is what shipped and was wrong.
- **The gestures divide by WHAT and by how much, and nothing else**: the menu's **"copy id (ctrl c)"** and
  **Ctrl+C are one gesture** — the identity alone; "deep copy" is the tasks themselves down to the window's
  number (1 = the cells alone, which is what the old menu "copy" was); and **Ctrl+X is the ENTIRE sub-tree**
  (`FULL_SUBTREE_DEPTH`) **plus the §4 deletion** of the same cells (one history unit, "Cut" — which is what
  frees the ids a later Ctrl+V restores). Do not re-point Ctrl+X at the account depth: a number set for one deep
  copy would then silently truncate every later cut.
- **The account's `deepCopyMaxDepth`** (default/reset 20, persisted + synced, one History Unit) is the
  **deep-copy window's** number — the window opens on it and writes it back when it copies.
- **What a copy carries is the account's too** — `CopyOptions`: `copyIncludeIds`, `copyPriorityTables`,
  `copyIncludeText` (all default on, persisted + synced, not Undo/Redo units), the deep-copy window's three
  switches. They govern **every** copy of a task, Ctrl+X included; scoped to the window they
  would be unreachable from the everyday gesture.
  - Tables off ⇒ the weight lines are replaced by `- priority in its sub-list: <n> %`, `cellShare` stored as the
    node's **single weight** (so the paste path is untouched and the shares rebuild themselves), rounded at copy
    time so a second round trip changes nothing.
  - Ids off ⇒ the payload is foreign **by construction**: it pastes as new tasks and IS seeded with the §7
    template. That is the switch's meaning, not a leak in the gate.
- **only "deep copy" opens the window**, which prints one path down to the depth. That path
  follows the deepest branch measured over the **whole** depth asked for — measured over the remainder, every
  branch ties and the path jumps around as the number changes — and, over several copied cells, starts from
  whichever of them reaches furthest.

### The selection and Edit Mode belong to the TREE, not to the pointer

- **In Change Task, every keystroke that names nothing is a NEW task** (user rule 2026-11-03: *"It must be one per
  keystroke. The bouncing is for when it is sent to the server."*; `reduceUpdateEditText`, `EditKeystrokeTasksTest`). A, then
  AB, then ABC are three ids, so with the line on the cell the calendar reads A, AB, ABC. Rename stays one id. A blank text
  makes none.
  - **The task the cell leaves keeps what is behind the line; the run the line is in goes on under the new task on that
    keystroke** (`applySetCellTitle`), with no wait for a plan. What is ahead of the line leaves with it.
  - **Nothing behind the line, nothing kept**: on a cell the line is not on, each letter's task is purged by the next, so
    a row reaches the server only for a stretch of the timeline (`server-quota.md`).
  - **Escape, and Ctrl+Z after Enter, rewrite it as the first task alone, whenever pressed**: `EditDrafts`,
    `withTimeGivenBack`. Time cannot live in the tree diff, it keeps passing after Enter, so the unit names the tasks and
    the base, and undo moves whatever they hold by then, records included. Redo leaves it on the base. A cell that held
    nothing has nothing to give it to, and it leaves with them.
  - **Reusing a task** (a typed title, a picked row) ends the last draft: what it held is the reused task's
    (`discardDraftTask`), never a stray task of the same title. The drafts before it keep theirs.
  - The session stays local until it ends (`sync-and-accounts.md`), and the save and the push stay debounced.

- **A cell in Edit Mode shows a rectangle, over every window, and no menu under the row** (user rule 2026-11-02;
  `ui/CellEditPopup.kt`, `CellEditPopupRulesTest`, `CellEditPopupTest`). It stands below the cell, else above, each where it fits whole; fitting neither,
  in the larger of the two rooms and as tall as it — **never on the cell's line**, so it never hides the cell's cross
  and arrow (user rule 2026-11-13; `cellEditPopupBounds`; it stood at the cell's left or right, or over it, before).
  A field that opens such a window ("List of parents") shows its cross and arrow once clicked, as a cell shows them in
  Edit Mode alone (`PopupSearchField`). One switch, "switch task" on (the
  default) or "rename" off, the session's Mode through `cellEditModeOptions`; none on a cell being created. Under it, a
  Search window (`SearchPicker`) with no head, no added elements and no actions, nor what serves them: the kinds,
  the configurations arrow, and no row opens a sub-tree. **They are hidden, not missing** (user rule 2026-11-11): the
  picker is a Search window whose header and two right sections its background menu shows again (`WindowMenu`,
  `CellEditPopupHost.PICKER_SPLITS`, kept by `CellEditPopupHost.splits` for the run); its header, having no frame, is
  `SearchPopupHead` — the title and a ✕ that cancels the Edit Mode — and its rows' "add" is offered while its added
  elements are shown.
  - **A task row of a Search window's result list in Edit Mode shows the same rectangle** (anomaly 2026-11-11, *"it
    doesn't open the search window, but it does when it is in the task tree window"*; `SearchRowEditPopupTest`). The
    row publishes its edit as a tree cell does (`PublishCellEditPopup`), with no cell (`cellId = null`) and its own
    draft (`CellEditPopupRequest.rename`, `RowRename`): no switch, stuck to Rename, every task listed to look through,
    Escape abandons the rename. **The switch between renaming and changing the id is a tree cell's alone** (user rule
    2026-11-12): a child shown under its expanded parent (`SearchSubtree` → `TaskTreeView`, the tree's own session) has
    it; a result row never does, its task in the tree or not (a cell's Edit Mode opened from the row was tried and
    taken back the same day). **A task element's actions hold "Children"** (same rule; `AddedAction.TaskChildren`,
    `TaskChildrenActionTest`): one block per added task, its children drawn as an expanded row draws them
    (`SearchSubtree`, given to the actions section through `LocalTaskChildren`) — tree cells with that switch, their
    own keyboard and selection surface (`ACTIONS_SURFACE`); a task with no child says so and points to "Add under".
  - **The bar IS the task cell** (user rule 2026-11-04; it was a second field holding the draft until then): the Search
    window draws no bar of its own in a picker, so its completion list comes first, under the switch. The cell has the
    bar's cross (`SearchBarCross`, the same code), just after its title's column — inside the column it wrapped or
    covered a title as wide as the column; it empties the draft and the caret stays in the cell. **After the cross,
    the bar's configurations arrow** (user rule 2026-11-04, `ConfigurationTreeArrow`): what it sets is the Edit Mode's
    Search window's configuration, kept by `CellEditPopupHost.searchConfig` from one Edit Mode to the next for the run
    of the app, all of it but the text, which is the cell's draft (`withDraft`, `change`). The caret never leaves
    the cell on its own: a focus-on-open would lose the first letters typed (below).
  - **It is a layer of the content area, never a `Popup`**: a non-focusable one cannot be typed in, a focusable one eats the
    outside press Forced Exit needs. So the rectangle is an `outsidePressPart` of the cell's edit, and gives the frame
    focus back to the cell's window, which the content area's own press observer drops.
  - **It is the one drawing for all three trees**: `state`/`onIntent` are the drawn tree's, the rows the account's
    (`namingSource`), the list `SchedulerDomain.assignableTaskIds` (`canAssignTaskId`'s question, read once a session).
  - **One click on a result is `PickTaskFromMenu` then `ExitEdit(Stay)`**, taken on the Initial pass (`pickOnClick`), so
    nothing inside the row answers it. A right-click still opens the row's menu. In Rename no row acts: the field is
    naming the cell's own task. Enter on a result picks it; Escape cancels the edit from anywhere in it.
  - **The list is task elements alone, sorted by title, the task kind's creation row first** (user rule 2026-11-04,
    `SearchDomain.pickerRows`, `PICKER_SORTS`): the creation row stands there whenever the cell can change task, whatever
    is typed, and one click on it is `SelectCreateAssignTask` then `ExitEdit(Stay)` — the cell's task id replaced by a
    new one of the same title, the only way to a second task of a title. The separate "New task" row above the results
    (`changeTaskMenuEntries`' answer) is gone.

- **A finger's Shift+click is the selection's two DOTS** (user rule 2026-10-04, `TaskTreeView`,
  `SelectionHandlesTouchTest`): while the last press in the tree was a finger's, the rows drawn selected (the one
  highlight funnel, `shouldShowSelectionHighlight`) wear a dot on the first one's top-left corner and the last one's
  bottom-right. Dragging a dot moves that end and keeps the other — through the ordinary `DragSelectCells`, so the
  range is a range like a mouse's. The dot is tracked, not the finger, and snaps to the nearest row boundary. The
  gesture is the tree's outer box's, on the Initial pass: it takes only a press within reach of a dot, and a mouse
  press hides them (decided per event, `docs/PLATFORMS.md`). There is no touch Ctrl+click.

- **A selected cell of ANOTHER sub-list is drawn selected on the row the click swept**
  (`SchedulerDomain.shouldShowSelectionHighlight` + `selectionHighlightVias`, 2026-10-03). `selection.renderVia` is
  the occurrence the MAIN selection is drawn under, which is the via of the main's sub-list only. For a selected cell
  of another sub-list the row is read off the visible order — inside the Shift range (range anchor ↔ main) when there
  is one, else the occurrence nearest the main selection; the parent its list names only when it has no visible row.
  That parent alone is wrong for a MIRRORED sub-list, which is drawn under another occurrence of its parent task
  (account 3: the empty cell above the range's anchor stayed undrawn). The map is empty — one pass over the
  selection — while the selection lies in one sub-list. Asking every selected cell for the main's via is what made Ctrl+click and Shift+click across two
  sub-lists select (the reducer never restricted them) and draw nothing — and a selection nobody can see is one
  the user cannot use. A mirrored cell of the main's own list still highlights in the clicked copy alone.

→ PRD §3/§4/§7. `reduceClick` and `reduceFocusWindow` (`state/SchedulerReducer.kt`).

- **One selection per section of each window** (`SectionSelection`), and two clicks alone end a row's (`docs/general/window_row.md` § *Row
  selection*): one in the same section but not in a row, and a left-click on another row of that section. Ctrl and Shift add to it.
  A click elsewhere, a chord or `reduceFocusWindow` leaves it. A window closed, or a pop-up made a window, forgets it; a search
  keeps it. The rows of a ▾ configuration window cannot be selected.
- **A press anywhere outside the edited field and its Edit Mode menus COMMITS and ends the session**
  (`ExitEdit(Stay)`, PRD §4 *Forced Exit*, user spec 2026-09-30 — it reversed "a click elsewhere keeps the
  rename open"). Decided by the ONE root press observer (`TransientMenuHost`, `ui/PopupWindows.kt`): `TaskRow`
  registers its edit with `rememberOutsidePressEditor` and marks the title field and the inline menu block with
  `outsidePressPart`, and the rectangle above; what draws in a `Popup` (an id row's menu) never reaches the observer
  and so is inside by construction. The press is never consumed, so a press on another cell commits here and
  selects there. Never a per-surface outside-click handler, and never `CancelEdit` — a stray click must not
  throw the draft away. A field whose edit mode is its FOCUS (the task-tree name field with its menus, every
  search bar) goes through the same observer: `rememberFocusOutsidePressEditor` /
  `leaveFocusOnOutsidePress` clear the focus on a press outside — a press on something that takes no focus
  (a window's background, the calendar) otherwise leaves the caret, and the menus, where they were.
- **The session survives; the FOCUS follows the keyboard.** `LocalTreeKeyboardOwned` (published by
  `TaskTreeView` from its own `keyboardOwned`) is what the edited cell reads: it takes the caret while this
  tree owns the keyboard and gives it back when it does not, so keystrokes aimed at the window the user just
  went to never land in the rename they left open — and coming back puts the caret straight back in it. A
  composition local, like `LocalTransientMenuHost`, so all three drawings of the tree get it at once; never a
  flag each surface has to remember to pass on. Losing focus on its own (a chord moving focus, no press) never
  ends the session — only a press outside does (above).
- **A Mode pick hands the caret back to the field — every pick, the current mode included**
  (`cellEditModeOptions`, which ends each option in `onModePicked`). The switch took the focus,
  and the state cannot give it back: re-picking the current mode is a reducer no-op. So the
  pick bumps a counter that is a key of the cell's ONE focus effect (the `LocalTreeKeyboardOwned` one above),
  which waits a frame for the popup to leave and requests focus. Do not add a second `requestFocus` call
  site for it — it would skip the `keyboardOwned` gate.
- **Clicking the cell that is being edited is not "another cell"**: `applySelectionChange` ends the session
  only for a *different* `clickedCellId`, which is what lets a click back into the field resume the rename.
- **The first letters typed onto a selected cell are never lost, however late the frame is — and the REDUCER
  is what guarantees it.** A key handler reads the state of the last *composition*, and Compose delivers key
  events without recomposing between them, so on a frame the app owes elsewhere (a fill, a derivation, a
  save) the second and third letters of a burst are typed against a snapshot that still says "no session
  open" and arrive as further `BeginEdit`s carrying their own `initialText`. Each used to start a FRESH
  session, so a burst kept only its last letter. `reduceBeginEdit` therefore **absorbs** a keystroke offered
  to a session already live on that cell — it is `UpdateEditText` by another route, and is reduced as exactly
  that — and treats a text-less re-entry (a stale second Enter or double-click) as a **no-op**, because
  restarting would recapture `treeBefore`, the baseline `Escape` and a Rename switch revert to, over the
  half-typed title. Do not answer this in the UI by comparing snapshots or by throttling: only the reducer
  sees the true current state, which is the whole reason the rule lives there (`EditModeKeystrokeRaceTest`).
- **The same race has a second window, and it is the only thing `treeSelfFocused` is for**: between the
  session appearing in the state and the cell's field taking the caret, a printable key falls through to
  whatever is focused — still `TaskTreeView`'s own `Column`, which writes no text — and was simply dropped.
  `Modifier.onFocusChanged { it.isFocused }` on that Column is exactly that window (any child holding the
  focus, the edit field included, makes it false), and a printable key inside it is dispatched as one more
  `BeginEdit` on the live session rather than swallowed. It must stay a dispatch of that same intent: a
  second way to write into a session is a second copy of the rule above.
- **The race has a THIRD window, and it is the edit FIELD's own buffer: the field is composed off the
  draft, during composition, never synced into from a `SideEffect`.** `BasicTextField` keeps an internal
  buffer seeded from the `value` it was COMPOSED with, and re-seeds it only when a later composition hands
  it different text — so anything a `SideEffect` publishes arrives a frame late, and the field is focusable
  in that frame (the effect that requests its caret runs on the same one). The field used to be composed
  EMPTY and filled in afterwards, so on a late frame the first key to reach the focused field overwrote the
  letter that opened the session *and* every letter the reducer had absorbed after it — the whole burst, not
  one letter. The two rules above cannot reach this: they put the letters in the state correctly, and the
  field simply never asked for them. `displayTitle` **is** `editSession.draftText` for the row being edited,
  so the field owns its CARET and nothing else: seed the remembered `TextFieldValue` from the draft and
  repair a mismatch *before* the value reaches `BasicTextField`. A second writer of the same text with its
  own idea of when to publish is exactly the shape this keeps out.
- Residue, named so it is not rediscovered as a new bug: a letter the `treeSelfFocused` branch absorbs in
  the gap between a composition being applied and that composition's focus request running is one the
  field's buffer has not seen, and the field can overwrite it if the user types again before the next
  frame. It costs one letter, not a burst, and closing it means a second `requestFocus` call site — which
  the ONE focus effect in `TaskRow` deliberately refuses.

### A list scrolls from all around it

**The wheel, a touchpad or a finger scrolls a list from anywhere in its area** (`Modifier.scrollsFromAround`,
`ui/ScrollsFromAround.kt`), not only over its rows: the space beside and below the tree's cells (`TaskTreeView`); the head, bar,
margins and scrollbar of a Search window's section (user rule 2026-11-12 for the actions, lost the day after, back 2027-01-02); the
title kept over its rows, which is no row of the list. What is inside takes the turn or the swipe first, so nothing scrolls
twice; at the list's end it goes on to what holds it, never to the section beside it.

**Never a plain `scrollable` of the list's own state around it** (anomaly 2027-01-02: in the tree, a swipe made before the one before
had ended was lost). A scroller told that it is under way takes the press that catches it, and two on one state then stop each
other: `ScrollFromAround` is that state in everything else, and never says so. `ScrollsFromAroundTest`.

The tree's scrolling column is deliberately exactly as wide as its widest row — the rows must not stretch to the window. Never
make it `fillMaxSize` to get this: that stretches every row. One rule, so all three drawings of the tree (the tree window, a
Search sub-tree, the default sub-tree) have it.

### Every nested drawing draws the tree's guide-lines and walks as the tree does

Anomaly 2026-11-19 (*"I expand the task element 'AI' in the default search window. I don't see the vertical line on
the left for children rows. However, the vertical line shows when I expand the child task element"*; *"I select the
child of 'AI', then click the keyboard top arrow, but it doesn't select 'AI'. However, it works from the grand-child to
the child"*):

- **The guide-lines are `nestingGuideLines`, the one drawing**: one vertical line per level above a row, under the
  arrow of the row that level hangs from. The tree's cells (`taskSheetGuideLines`), a Search row's sub-tree, an open
  element's children, the actions section's actions under their group and an open action's content and the menu tree's
  folders all draw them through it, **each level one `NESTING_STEP` in** (the tree's 16 dp; anomaly 2026-11-19: the
  actions stepped 14, an element's children 24, the menu's folders 9).
- **A Search row's sub-tree hangs one level under its row** (`TaskTreeView`'s `baseDepth` = 1, `SearchSubtree`'s
  `underRow`): its first level is indented and lined as a tree cell's children are — ONE `NESTING_STEP` in from the
  row, its line in the gutter left of them. Drawn at depth 0 it had none, while its second level had one. Never lined up
  under the row's arrow: that arrow stands after the row's kind section, so the children stood a whole kind section
  further right (user, the same day: *"The children are too much to the right"*).
- **The arrows walk across a row and its sub-tree** (`TaskTreeView.onWalkPastEdge`, `SubtreeEnter`;
  `SearchSubtreeWalkTest`): ↓ on an expanded row selects its first cell, ↑ on the row under one its last; ↑ on the
  sub-tree's first cell selects the row, ↓ on its last the row under it. The tree's own walk goes through the same
  places; the window's ↑/↓ had skipped the sub-tree and the sub-tree's had stopped at its edges. **→ walks as ↓**, in a
  Search list as in the tree (anomaly 2026-11-19: the list ignored it while its sub-trees walked on it). **← goes to the
  direct parent** (user rule 2026-11-24): the row whose expansion shows the selected one — the parent cell
  (`SchedulerDomain.parentRowOccurrence`, `SelectionNavigate.Parent`), the root row for a top-level task, the Search row a
  sub-tree's first level hangs under (`TaskTreeView.onWalkToHolder`), the action row for an open action's "Children", the
  element (or result row) an element child hangs under (`ShownRow.parentChild`). A row no expansion shows (a Search
  result row, the root row, a tree of its own without one) walks up as ↑. Shift+← still extends the range as Shift+↑.
- **The same walk through the trees an open row's CONTENT draws** (the actions section's "Children", one tree per task;
  `RowContentWalk`, `LocalRowContentWalk`; `ChildrenActionWalkTest`; user, 2026-11-19: *"↑ on its first child must go
  to the row above, which is the parent"*): ↓ on the open action row enters its first tree, ↑ on a tree's first cell
  goes to the tree before or to the action row, ↓ on its last to the next tree or the row under. Entering, the list's
  rows show no selection. **A list reads only the keys it holds itself** (`listSelfFocused`; the row being renamed
  excepted): a tree or a field inside a row's content keeps its own arrows.

### The pinned parent row

User requirement (`docs/general/window_row.md`, 2026-12-07): *"the parent of the highest row that has its upper bound at or under
the upper bound of the scrolling window is frozen at the top in standard row height."* The row read is the first whose
TOP is at or under the viewport's top — a row the top cuts is not it, however much of it still shows; its direct parent
is drawn over a band of one normal row height (`TASK_ROW_MIN_HEIGHT`) at the top. A multi-line parent shows its
**bottom** band only. All of this lives in `TaskTreeView`, so all three drawings have it.

- **ONE row, by ONE function, in every list of the app** (`pinnedParent`, `PinnedParent.kt`; anomaly 2026-11-19:
  *"both 'Calendar: Calendar' and 'Calendar' are showing on the top"*). The Search window's result list and actions
  section read it through `pinnedListRow`: an item is ONE row however tall (an open action with its fields), hanging
  under the nearest item above of a smaller depth (an action under its group) — except an item that **holds rows**
  (`holdsRows`: an expanded task row's sub-tree, an element opened by its arrow, the "Children" action's trees), whose
  rows hang under its head and count while any of them is under the top. Never stack the ancestors. `PinnedParentTest`.
- **A menu's folder is the parent of its items** (`MenuSearchRows`' depth): it is pinned over them as a tree row is,
  drawn by the menu's own row, a press scrolling back to it.

- **The parent is read off `SchedulerDomain.visibleRows`, never off a child's via.** A via names the parent
  cell but not that cell's own via, and the root row is no via at all.
- **A row's band is keyed by its PATH (`VisibleRow.path`), never by its occurrence.** A mirrored sub-list is
  drawn under every cell of its task, so every row below the mirror's first level repeats the same (cell, via).
  The release tree has six such pairs under a mirrored "english". Keyed by occurrence, the twins overwrote each
  other's bands. The empty row under the first "writing" then read as sitting where its twin further down was,
  and "writing" was pinned over "eye incision". The drag's `resolveRowAt` and the reveal read bands by path
  too. The reveal takes the pinned copy's own path when the copy was pressed, and otherwise the first row
  showing the selected occurrence (the selection cannot tell twins apart).
- **The copy is the tree's own row drawing** (`CellListSection` with `pinnedCellId`), never a second row
  implementation. It stays inert where two copies would fight: no Edit Mode and no min-time input (one field per
  session), no contextual menus (the press that opens one scrolls the copy away), no children, and a no-op
  `onRowBounds`. The real row's band must never be overwritten by the copy's.
- **Every row reports its band**, including the root strip, a placeholder and the row being edited. The pinned
  parent may be any of them, and a band that stops updating while its row is edited goes stale on the next
  scroll. `resolveRowAt` still walks only the selectable occurrences.
- **The reveal leaves one normal row height above a row it scrolls in from above.** That band is where the
  row's own parent gets pinned, so a smaller margin puts the revealed row under the copy. Selecting the copy is
  one such reveal, and a press on a copy that is already the main selection bumps the reveal's key itself,
  because it changes no selection.

### The row menu names the tree's own edits

User 2026-11-28: a new user right-clicks a task to rename it, add under it or delete it, and the keys alone did those.
The tree row's menu (`taskCellMenuActions`) has **"rename (enter)"** (Edit Mode in Rename), **"add a sub-task"**
(`SchedulerIntent.AddSubTask`: the row opened through `reduceToggleExpand` — so the default sub-tree it owes is paid —
then its sub-list's trailing empty row in Edit Mode through `reduceBeginEdit`) and **"remove from this list (del)"**
(Delete's own `EmptySelectedCells`; "delete (del)" until 2026-12-01, healed in a stored menu by `healedEntries`). Not on the root row; a read-only Search sub-tree refuses
AddSubTask as it refuses BeginEdit. In `ContextDomain.ROW_MENU_ENTRIES` before "edit task": a menu whose "Entries, in
order" the user changed lists them only once added there.

### Taken out of a tree is not deleted

User rule 2026-12-01: *"make sure that deleted would mean the user removed the id of the task from anywhere in the db.
The user can remove a task from a task tree easily and still add it to the calendar, but completely wiping it out should
need some navigations in a tree of rows."* (`TakenOutVsWipedTest`.)

- **Delete, Backspace, Ctrl+X and the row menu's "remove from this list (del)" take ROWS away** (`applySetCellTitle`'s
  `keepTask`, the tombstone's branch): the task keeps its title, its id, its other cells, its sub-tree (a detached
  parent, out of the tree with it). **An Edit Mode ending on an erased text does the same** (`rowTakenAwayOnBlank`:
  Rename typed through a blank title live; the title comes back and the row goes). Re-pointing a cell (Change Task, a
  pick) leaves the task it held in the account too.
- **`purgeOrphanTasks` keeps every titled task the user made.** It collects a blank-titled task and what an open Edit
  Mode typed through and left (`SchedulerEditSession.draftTaskIds`: A, then AB — the keystrokes' tasks, `server-quota.md`),
  nothing else. Tasks grow by a press, never by typing or by time.
- **A task out of every tree is still laid on the calendar by hand** (`SchedulerDomain.isAddableTask`: a titled leaf,
  the root aside — the calendar's "add…" lists it, under "Tasks taken out of every tree"), and **the planner hands it no
  time** (`isPlaceableTask` is unchanged: a cell or a set). Search lists it ("In a task tree › no (taken out of every
  tree)"), by its last path.
- **The one way a task leaves the account: its actions › Copy, create & delete › Delete** (`AddedAction.TaskDelete`,
  `SchedulerIntent.WipeTasks`): every cell holding it, its blocks and recorded time, the links and presses naming it, its
  md associations, other tasks' references (children ids, sets). What is under it stays, out of the tree. **One History
  Unit** (`CompositeDelta`, persisted as `composite`; an older build skips it): blocks and time first, then the tree, then
  links and presses; undone in reverse, so Ctrl+Z brings it all back. "Deleted" in the app means this, and a deleted
  task is listed nowhere.

### Task colours

→ ADR 0013. `TaskColorSpace` is the whole of the rule, `TaskHueMemo` holds the previous answer and the
debounce, and `TaskPalette` is the only place a hue becomes something to paint with. Both the tree's cell and
the calendar's panel read the **same** hue for a task — a second derivation is how the two surfaces start
disagreeing about what colour a task is.

- **EVERY TASK HAS ITS OWN COLOUR UNTIL THERE ARE MORE THAN 256³ TASKS** (user rule 2026-10-01, corrected the same
  day from "tasks to schedule" to every task), **placed in the sRGB CUBE** (`TaskColorCube.colors`, from where
  `TaskColorSpace` put each task — the order and the previous-answer stability stay its):
  1. the **tasks to schedule** (the ring, `TaskHue.leaf`) **first, as far apart as the cube allows**: a `k³` lattice
     spanning the cube, `k` the least with `k³ ≥` their number (step `255/(k−1)`), laid along a path that steps to a
     neighbour every time (`snakeAxes`) in the circle's order — so **tree neighbours are lattice neighbours**, a
     secondary rule paid for with the order alone, never with the spacing;
  2. **then the others**, at the lattice's CELL CENTRES (the points furthest from every lattice point), each at the
     free centre nearest its own place on the circle — among its sub-tree's colours;
  3. **anything left**, at the free colour nearest its place along the curve through all `256³` colours
     (`TaskColorCurve`, a 3-D Hilbert curve). Every colour is checked against those given out, so no two tasks share
     one while there are at most `256³`.

  There is ONE reading — the colour itself, OPAQUE (`TaskPalette.sheetColors` = `accentColors`): a pale tint, a 30 %
  wash or a lightness step per depth each crushed the cube into a corner and merged colours. `TaskColorCubeTest` and
  `TaskColorCurveTest` hold it.
- **What is drawn ON a task's colour takes the colour of highest WCAG contrast with it**
  (`TaskPalette.foreground`, `TaskColorCurve.bestForeground`: black or white — the ratio is monotone in the
  foreground's luminance, so one extreme is always the maximum; the worst background still reads ≥ 4.58:1). In the
  tree that is the **expand arrow alone** (below: the task's colour is the swatch under it); the rest of the cell
  rests on the sheet and reads the sheet's colours. `LocalTaskCellForeground` / `onTaskCell(default)` are still what
  every column and slot of the cell reads — the cell provides `null`, so they fall back to `default`; a new column
  must keep reading it, so the cell stays the one place that decides. The menus the
  cell opens have their own surface and never read it. A name chip and a menu
  row (`TaskTitleLabel`, `EditMenuRow`). A surface's own remark about a task (the picker's red / orange) is said
  BESIDE the name, never in its letters. On the calendar see `calendar.md` § *A task panel is opaque*.
- **The tasks with an empty sub-tree own the circle, spread as far apart as they can be.** `n` of them take
  the `n` hues `i/n` — the arrangement maximising the smallest distance between any two. They are the many,
  and they are what the calendar shows.
- **Their ORDER around the circle is the tree's own depth-first order**, which is what makes "the closer two
  tasks are in the tree, the closer their colours" true. It is free: every order spreads them equally well, so
  the order can be spent on the tree at no cost to the separation. A branch is a contiguous run of the circle.
- **Every other task then takes what is left, as far from all the others as it can get** — one at a time, most
  constrained first (narrowest sub-tree arc, ties by walk order), each landing at the point of **its own
  sub-tree's arc** furthest from every colour already given out. The arc is the smallest stretch holding every
  leaf below it, widened by **half a ring step** at each end — without that half-step the parent of a single
  leaf would have nowhere to go but that leaf's own hue. The maxima are exactly the gap midpoints plus the
  arc's two ends, so the search is an enumeration: never a scan, a grid or a repulsion loop.
- **Where several answers tie, the one closest to the PREVIOUS answer wins.** Ties are the normal case (the
  circle has no origin; a gap has two equally distant halves) and breaking them arbitrarily repaints the whole
  tree on every edit. Both the ring's **rotation** and each parent's **pick** are settled that way, and
  `hues(state, previous)` is a **fixed point of itself** — feed an answer back in and it comes back unchanged.
- **One `TaskHueMemo` per tree, and it CACHES.** `TaskHueMemo.account` serves the task tree and the calendar
  both, so the identity above holds by construction rather than by two call sites agreeing; the PRD §4 template
  gets its own (sharing one would make each tree the other's "previous answer"). The cache key is
  `cells`/`lists`/`tasks` alone — the advance tick replaces the state object every second (records live on the
  tasks), and re-walking the tree on each one is the per-tick cost ADR 0009 forbids.
- **The colours follow the tree with a DEBOUNCE** (`rememberTaskHues`, 400 ms; the first composition is
  answered at once). Typing a title or pasting a sub-tree walks through a dozen intermediate trees.
- **The walk visits each LIST once and a colour belongs to the TASK** — a sub-list belongs to the task id, so
  re-walking a mirror per occurrence is exponential *and* would leave the calendar panel, which knows only the
  task, with several colours to pick from. The **first** occurrence reached names the task and walks its
  sub-tree; a later one adds nothing, though the branch it is mirrored into still counts it as one of its own
  when that branch's arc is measured (which is why an arc can wrap round the circle). The visited set doubles
  as the cycle guard.
- **Only populated cells take part** — an empty placeholder takes no colour and no room on the circle.
- **The depth is no longer what tells two tasks apart** — the placement is, and a parent is kept off every hue
  its own sub-tree holds. `TaskHue` still carries it, but the palette no longer spends it on lightness (since
  2026-10-01): a darker parent could land on another task's exact colour. Do not go back to averaging an
  arc (that made `Book` and `Draft` the identical hue), and do not "fix" a collision by perturbing a hue.
- **WHEREVER A TASK IS NAMED, IT IS NAMED THE SAME WAY** — the string from
  `SchedulerDomain.taskTitleLabel`, the tint from `TaskPalette` (`ui/TaskTitleLabel.kt`). There is no surface
  that prints a task's title and leaves it uncoloured; the rule is not "the tree and the calendar", it is
  every place the app says a task's name. Thirteen sites had drifted into six spellings of `(untitled)` and
  two of them had lost the colour entirely.
  - **The tint is a BACKGROUND, never the text colour**, and that is the only reason the rule can be
    universal. The foreground stays free for what a surface has to say about the row *here* — PRD §7's task
    picker writes a task the now-line forbids in red and one it merely scales in orange — so "which task is
    this" and "what is true of it here" never compete for one channel.
  - **There is one reading of the colour** (2026-10-01): opaque, the same on every surface, light or dark —
    the name on it carries its own contrast. `sheet` / `accent` remain as names of that one colour.
  - **Three drawings, one rule**: the **block** form tints the whole row — an `EditMenuItem` row. The
    **chip** form (`TaskTitleLabel`) tints a name sitting among other things — a bubble, a list row, the two
    ends of a task-relations pair. The **swatch** form is the tree's `TaskRow` (below). A drawing that leaves
    a name uncoloured is the drift the file exists to stop.
  - **The one sanctioned exception is the priority-weight window's pie legend**, whose SWATCH is its slice's
    colour and not its task's. The slices cannot be keyed by task: the rule above spreads childless tasks in
    depth-first order, so the leaves of one sub-list — exactly what that chart draws — are a contiguous run of
    neighbouring hues, and the pie would be a single smear. The legend's **name** is still tinted; only the
    swatch answers the other question.
- **IN THE TREE, THE TASK'S COLOUR IS THE SWATCH UNDER THE EXPAND ARROW, never the row's background** (user
  rule 2026-10-01: *"Color background for tasks is great for the calendar, but for the task tree it becomes a
  bit of a nuisance"*). `TaskSheetExpandArrow(background = …)` paints the arrow's 20 dp box — which is there
  with or without children, so every task's row carries it — and the arrow takes `TaskPalette.foreground`. A
  row drawn without the arrow (a relative-priority chain link) shows a bare swatch in its place. The row's
  background is the sheet's, so no state of the cell ever hides the colour — drag-move and non-selectable
  included.
- **THE SELECTION IS SAID IN THE BACKGROUND: a grey, and a darker grey for the main selection** (same rule,
  reversing "the outline alone" — that existed only to keep a full-row tint visible, and there is none now).
  `SheetColors.selectedFill` / `mainSelectionFill`; `moveDragFill` is darker than both and wins while a cell
  is dragged.
- **A ROW UNDER THE POINTER THAT IS NOT SELECTED WEARS A VERY LIGHT GREY** (user rule 2026-11-16, *"Add a very light
  gray for rows I hover with the mouse that are not selected, and increase a little bit the gray level of selected
  rows"*): `SheetColors.hoverFill`, lighter than both selection greys (darkened the same day), through ONE rule —
  `hoverFill` / `hoverLook` in `ui/TaskSheetChrome.kt`, read by a tree cell's background and by `selectionLook` (every
  Search window row). A selected, edited or dragged cell is never changed by a hover.
- **THE THREE STATES ARE THREE DRAWINGS, and the ranking is one function**: `taskCellOutline` (in
  `ui/TaskSheetChrome.kt`, beside the colours) turns the three overlapping flags into one `TaskCellOutline`,
  and `fill`/`borderWidth`/`borderColor` draw it — sheet + 1 dp `grid` unselected, `selectedFill` for a cell
  of the selection, `mainSelectionFill` for the main selection, sheet + 2 dp `editBorder` for Edit Mode. The
  flags are **nested** in the state (the edited cell is also main, which is also in range), so the ranking,
  never the caller, is what keeps them apart: read `isEditing` first. Edit Mode keeps an **outline in its own
  hue** and not a third grey because it is not a third degree of selection but the state where the keyboard
  writes into the cell. Three surfaces draw task cells — and the Search window's non-task rows
  (`resultRowModifier`) read the same three properties — so the rule may not be re-answered at a call site;
  `TaskCellOutlineTest` holds it, including that the four drawings are pairwise different.
- **The uniform §8 event blue survives as the fallback**, for a panel whose task the tree gives no colour. A
  no-screen / inactivity period takes no task colour at all: it is not a task.
- **Colours are DERIVED, never persisted or synced** — recomputed from the tree, like the percentages.
- **A period is drawn as an OUTLINE so every colour stays available to the tasks** (ADR 0002/0013): a wash —
  or the vertical-line marking that preceded the outline — over an inactivity period, a sleep window or a
  screen break repaints the task panels such a period may legitimately hold, and costs the palette a corner of
  the circle.

### A task's paths (the task edit window)

User spec 2026-09-26. `scheduler/domain/TaskPathsDomain.kt`; the window's **Paths** section.

- **A path is a CELL of the live tree** holding the task, read as the path down to its list. Removing one
  (`RemoveTaskPath`) unbinds that cell alone — never a blank title, which deletes the task everywhere — and is
  refused for the task's LAST place (deleting a task is the tree's own gesture). When the removed cell is the one
  the task's sub-list names as its parent (`CellList.parentCellId`), the list is handed to another of the task's
  cells, so "the parent of this list" still finds the task.
- **Adding one (`AddTaskPath`) is Change Task's own two steps** on the parent list's bottom placeholder — assign,
  then name — under the tree's own rule (`SchedulerDomain.canAssignTaskId`: never twice in a list, never under its
  own sub-tree). The field only offers places that rule allows (`TaskPathsDomain.candidates`).
- Both are applied at once, each one tree History Unit — structural, unlike the window's Save-held sections — and
  both are refused while a cell is in Edit Mode. The walk is held on the tree fields, never per tick.

### Which tasks the tree holds

→ PRD §7. `SchedulerDomain.tasksInTree` — what `periodKindTaskRows` is drawn from (the period edit window's rows
until 2026-10-01, when a Search window replaced them). (It was the membership of the "All tasks" window, removed 2026-09-25 with its sorter and its "similar
titles" figure: the Search window and the per-object windows its rows open replace it.)

- **A mirrored task is held ONCE.** Cells are read off `state.cells` through `isPopulatedCell`, exactly as
  `absoluteTaskPriorities` and `RelativePriority.occurrenceChains` count them. A blank-titled (deleted) task and
  a detached parent are not held.
- **"In the tree" is `firstTaskOccurrences`, NOT "has a cell" — one predicate, for `tasksInTree` and for what
  "go to task" is greyed on.** They are different answers, and the gap is not exotic: a **detached parent keeps
  its whole sub-tree**, so the tasks inside it still have cells the tree can reach from nowhere (5 of them on the
  release account, all inside 4 detached parents). `firstTaskOccurrences` is one walk for every task (ADR 0009),
  and the *same* walk as `firstTaskOccurrence`.

### An id row that names a task is the Search window's task row

→ `ui/SearchWindow.kt` `TaskIdentityRow`, user rule 2026-10-03. Every identity (id) row of an edit-mode menu that
names a task — a tree cell's Change Task menu, the weight table's, the calendar's "Edit task" and elements windows, the
task picker, the Search window's naming fields — is drawn as the Search window's task result row: the tree's `TaskRow`
with the same `TaskPathBox` and `SearchSubtree`, configured down to the **expansion arrow**, the **title** and the
**path**. The arrow opens the task's sub-tree under it, read-only; one click anywhere else is the pick (on the press,
once). No Edit Mode, no list of the other paths, no percentage, minimum time, categories, check box or kind; the
right-click keeps "go to task". `EditMenuItem.taskId` marks such a row; `LocalTaskIdentityRow`, provided once by the
app over the live state with the trees' paths measured when the trees change, draws it — without a provider (tests,
previews) the row is the plain text row. A row naming no task (New task, a title suggestion, a category, a reminder)
stays the text row. **A field that picks a task CELL lists the same task id once per path**: each row carries its own
path (`EditMenuItem.taskPath`) and shows only that one — the category rule's task cell field
(`CategoryRules.taskCellEntries`, `ScopeEntry.parentPath`).

### A field that names an element is a configured task cell

→ `ui/NamingCell.kt`. User rule 2026-10-03, after the Search window's "Changed element" filter showed its title
suggestions before it was ever entered.

- **Every field outside the tree that names an element is `NamingCell`** — the tree's own `TaskRow`, configured: ONE
  press enters Edit Mode, Enter / Tab / Escape and a press anywhere else leave it, and ONLY in Edit Mode does it draw
  the `EditModeMenuBlock` (identity rows: picking one commits; title suggestions: picking one only fills it). Today:
  the "Changed element" and category filters of the Search window, the "Set of tasks" action's "add a task", the
  category actions' "Add category" / "Remove category" and "Add a rule"'s "Relative to" (and the category
  edit window's), "Add under…" (Search action and task edit window, `AddUnderField`), the task cell's categories
  field, the Categories window's "Add a category", a period's "Kind of period", and the calendar's "Edit task" Task
  field and elements window's element field — the two whose typed text is itself a value, mirrored as it is typed
  (`NamingCell.onDraftChange`) so their Save / Add read what is on screen.
- **A field that may name something new** gives a `namingCreateRow` for the draft — the tree cell's "New task" row in
  its own words — rather than a button under the field.
- **Never draw an `EditModeMenuBlock` under a plain text field** for a new naming field: that is the shape whose
  menus show before the field is entered. Still drawn that way (2026-10-03), each for a behaviour `NamingCell` does not
  have yet: the calendar's "Pick a task" (its arrows walk a list above the field and Enter commits the highlight), the
  three reminder editors and the task-tree name field (a Change / Rename **Mode selector**).

### A task's set of tasks, and the tasks with no path

→ `docs/scheduler_score.md` § *Sets of tasks* (what a set does to the score). `Task.fulfilment`, authoritative.

- **A task is kept while something keeps it** — a cell, a last path, a task tree, … — **or while its set holds a
  task that is kept** (`SchedulerDomain.keptWithTheirSets`, a fixpoint inside `purgeOrphanTasks`). That is how a
  task with no path lives: "watch videos explaining chemistry in Spanish" is in no tree, but it fulfils "listen to
  Spanish", which is. Since 2026-12-01 every titled task the user made is kept anyway (§ *Taken out of a tree is not
  deleted*); the set still decides what the planner hands time to.
- **A task in no tree that holds a set is schedulable** (`SchedulerDomain.isInTreeOrFulfils` — the one predicate for
  `schedulableLeaves`, `isPlaceableTask`, the calendar's manual add and the reducer's `advanceSchedule`).
- **A task that gets children hands its set to them**: a child linked under a parent with a set takes it when it has
  none of its own (`linkChildUnderParent`).
- **The Search window's actions**: on a task, *Set of tasks* edits the set (`SetTaskFulfilment`; a target is added
  at 100% with a `NamingCell` and its percentage edited on its line) and *Fulfilled by* lists the tasks whose set
  holds it, each opening its own Search window. **Creating a task** from the Search window makes a task with no path
  (`CreatePathlessTask`) and adds it to that window (below, "New").
- **The decode heals** a set: blank ids, the task itself, and percentages ≤ 0 or NaN are dropped, the rest clamped to
  100%.

### The Search window, and a task's last path

→ PRD §7 *Search*. `scheduler/domain/SearchDomain.kt` decides what is found and keeps the last path;
`ui/SearchWindow.kt` draws it.

#### Everything a list draws is in a row, and nothing is squished

- **Every text and control of a list is inside one of its rows** (anomaly 2026-12-10: *"Under the row 'v Open or remove
  from the list', there is something that is not a row"*; `docs/general/window_row.md`: *"A row can vary in height"*). An open
  action's controls are drawn INSIDE its row (`ItemResultRow`'s `under`): a press between them is the row's, its menu the
  row's. A list's places and rows say so in the semantics (`ListPart`); `EverythingInRowsTest` draws a Search window, every
  action open, scrolls its actions section to the end, and fails on a text or control under a place and in no row.
- **No text is narrowed below a word** (anomaly 2026-12-10: the countdown's Start, one letter a line): controls that share
  a line wrap to the next one where the room ends (`FlowRow`: the countdown and its buttons, the alert chips), and the
  row grows. The same test fails on a text broken inside a word, at widths down to 560 px.

#### What counts as in a tree, and the last path

- **"In a task tree" means under the root** — a title-bearing cell reachable from it (`shortestTaskTreePaths`'s
  walk). There is one structure (§ *A task tree IS a task under the root*).
- **"Root of a tree"** (user rule 2026-11-14, use case *"display all the root cells of every tree"*;
  `Filters.taskTreeRoot`, `Setting.TaskTreeRoot`, `ElementTreeTest`): the task filter that keeps the tasks standing
  directly under the global root of the live tree (`treeRootsByTask`: a task is in its own `TaskResult.treeRoots`), or
  none of them. Not "Has no parent of the types: task", which finds the global root alone — a tree's root has it as its
  task parent (user rule 2026-11-13). The global root is a search row where it can be what is asked: "Has no parent of the types: task" and a list of
  parents (`Filters.parentsOf`), where every tree's root lists it (anomaly 2026-11-14). Local view state: stored `taskTreeRoot`, absent = any.
- **A path is the titles from the root down to the PARENT**, each segment the title of a parent element
  (`ElementTree.parentsOf`), so its first segment is the **global root task's own title** (anomaly 2026-11-16: the
  path read "tree-2026-10-20 / Very Short Term" while the parent of "Very Short Term" is the task "root"; it began
  with the active tree's name, then with the top task's tree name, user rule 2026-11-13 — neither an element above
  the task). A task only a stored tree holds begins with that tree's name: no live element stands above it. The task's own title is the row's first section; repeating it
  would spend the width the two sections fight over.
- **`Task.lastTreePath` is AUTHORITATIVE** — once the cells are gone nothing can recompute it (the history is
  capped) — so it is persisted and synced with the task. It holds **titles, not ids**: the ancestors are
  routinely purged in the very gesture that cuts the task.
- **It is stamped in `SchedulerReducer.reduce` and nowhere else** (`SearchDomain.withLastTreePathsStamped`),
  on the account's own before/after states — never inside `reduceInSearchSubtree`/`reduceInDefaultSubtree`, whose
  re-rooted trees read as every task leaving. A task in some tree before and in none after gets the
  **shortest** path it had (so several occurrences cut in one gesture keep the shortest); a task back in a tree
  loses its stamp; a blank-titled task (a cell being emptied, which the boundary purges) is never stamped.
- **Only what cannot be derived is stamped.** A task stranded under a stamped task — the sub-tree of a
  detached parent — reads its path off that ancestor (`SearchDomain.strandedPaths`: the ancestor's stamp, its
  title, the titles between), so the parent is stamped and the tasks under it are not, unless one's own
  shortest path was shorter. Stamping them all rewrote every task under a renamed parent — Change Task is the
  default mode, so a rename detaches — and put `ServerQuotaTest` over its egress budget (519.6 MB against 512;
  510.6 before the feature, 511.0 with this rule). A stranded task whose derivation breaks later (its
  ancestor purged or its cell moved) is stamped with the path it could be told at, at that boundary.
- **Only at edit boundaries.** While `editSession` or `searchEditSession` is open nothing is stamped, and
  the reduction that closes one is measured from the session's `treeBefore`. Renaming a parent passes through
  a blank title between keystrokes; read mid-session, its whole sub-tree would leave and come back, and every
  task in it would be rewritten — and pushed — twice.
- **Forgetting is the ordinary purge.** No rule of its own: a task leaves by the one way a task leaves (§ *Taken out
  of a tree is not deleted*: its actions' Delete, or an edit's abandoned draft), and its path with it. Do not add a
  second retention rule for the path.
- **Cheap when nothing structural moved**: the tree fields are compared by identity, the tasks by title and
  sub-list only, and the membership walk is memoized on the identity of what it reads (each boundary's
  "after" is the next one's "before"). It runs on every reduction, the off-thread re-plans included.
- **Listing every path is bounded, membership is not.** `allPathsInAnyTree` walks a shared list once per path
  reaching it (that is what a mirrored parent's paths are), capped per task and by a visit budget, level by
  level so a cut drops the longest paths first. It is display-only; the stamp and the "not in any tree" logo
  read the exact walk. The window holds it on the tree fields, never per keystroke or per tick.

#### The rows

- **The rows are not cells.** Every row has one fixed height and the list's full width, so a row answers a
  cell's gestures in the form that fits — select, walk, open (`Enter`), `Ctrl+C`, the §13 menu's
  task entries — and never grows into an Edit Mode. Every action goes through the handler the rest of the app
  already has (`taskEditWindows`, the one `goToTaskTree`, `deepCopyWindows`, `categoryWindows`,
  `openElementSearch` for a period kind, an alarm or a reminder): the window adds no second path to any of them.
- **The title prevails over the path** (`TaskResultRowLayout`): the title is measured first against
  everything but the logo and the thinnest path box, and the path box gets the rest. A `Row` cannot express
  this — it measures unweighted children first, which is the opposite priority.

#### The configuration and its sorting

- **The query, the checked kinds and the filters are local-only view state** (`SearchDomain.Config`, kept by
  `App` on the window's placement row — `popups.md`): an open window comes back with them after a restart,
  and they never sync. A window opened from the lateral menu starts from the default configuration, or from
  the one a ☆ button saved (`CustomMenuButton.config`) — which is how a search is kept. The selection is Compose-only.
- **ONE configuration, held by `App`, edited by two windows.** The Search window shows its text and types;
  its **▾ tree** sets every configuration of it — those two and the per-kind **filters** (`SearchDomain.Filters`) —
  as a pop-up, or as the **Search configurations window** its pop-up becomes when dragged by its head
  (`ConfigurationTreeWindow`, `popups.md`; one leaf's control is `ui/SettingEditor.kt`'s `SettingEditor`). Neither
  keeps a copy, so a filter set in one narrows the other's list at once. (The configurations window by group and
  type, `ConfigurationSearchWindow`, is gone since 2026-11-22: user, *"It is obsolete."*) A filter applies to its own kind's rows only, and every one has an
  "any" that filters nothing; the Search window's button counts the ones that are on.
- **The sorting is ONE ordered list of methods** (`SearchDomain.Config.sorts`, `SortMethod` = kind-or-all +
  key + direction), dominant first; every Sort by
  is only a check-box view onto it (checking appends, `withSortMethod`; dragging is `movedSortMethod`). It is
  applied as **stable sorts from the least dominant up** over the default (relevance) order, which therefore
  settles every tie. A method of one kind **permutes that kind's rows within the places they hold** — never a
  comparator that returns "tie" across kinds, which is not transitive and breaks the sort's contract. A row
  with no value for a key goes last in either direction. The keys that read more than one row (priorities,
  counts) are computed once per `results` and **only when a method asks for them** — never under the default.
- **A creation row has two types** (user rule 2026-10-30): the creation kind and the kind it makes. It is listed when
  either is checked, once (`withCreatedKindRows`), but not by a kind one of whose filters is on.
- **A configuration's default sorting is read off the configuration, never off its sorting** (`defaultSortsOf`): one
  makeable kind and nothing else — no text, no filter on — is creation row first (`CREATION_FIRST_SORTS`); every other
  configuration has none, and the "Default" button — at the head of the sorting list, and on the General Sort by — is grey. `Config.sortFollowsDefault` is true from
  the window's opening and each "Default" click until the user changes the sorting; while it is, every edit takes the
  new configuration's default — through `withDefaultSortFollowed` in `App.setSearchConfig`, the one funnel, an undo
  excepted. A configuration with no default keeps its sorting. The logs' kinds and nothing else default to **the date, newest first — ONE method about every row** (`SortKey.Date`): a date common to a
  prompt, an answer and a reasoning chain is never three per-kind methods, which order each kind only in its own places.
- **The Search window is the same on every page** (user rule 2026-10-31): same kinds, configurations and sorting
  methods. A page differs only by what its menu button opens with (`pageDefaultConfig`; the Task Scheduler's, the
  default Search window, has every type of its selector checked — user rule 2026-11-11); `Config.page` says where the
  window is drawn and decides nothing else. A window checking a log kind has the logs read, wherever it stands.

#### The kinds of result

- **All the text of a log entry's row has its kind's colour** (`logEntryColor`: prompt, answer, reasoning chain), in the
  results and the added elements. A Search row has no background colour of its own and no square: only the selection's greys.
- **A history unit, a task tree, a task relation, a keyboard shortcut** are kinds too (`itemResults`): the
  unit's label (its id is its stack and its place in it, `historyUnitOf`), the tree's name, the Task relations
  window's OWN rows (`TaskRelationsDomain.rows` — never a second reading of the marks), the shortcut's action and
  chord. Opening one opens the window that owns it.
- **A history unit is filtered by the ELEMENTS it changed, not only by where it was made** (user rule 2026-10-03).
  What a unit changed is read off its delta (`Delta.changedElements`), each element named as the Search window names its
  own rows (`ChangedElement.key` = `keyOf`'s `Kind/id`): a task's fields, cells and blocks and records; an alarm, timer,
  chrono, category, task tree, shortcut; a period kind (its drawing, the kind, a period of it, `sleep` for the sleep
  schedule); a reminder tag; a window's layout and — for a Search window — its configuration, whichever window it was
  changed from. A selection, an expansion, a focus move names none. Computed, never stored; the element is kept by key,
  so one deleted since is still one to look for.
  - **"Changed element types"** is the app's one check-box drop-down (`CheckBoxDropDown`) over
    `HISTORY_CHANGED_KINDS`: several types at once.
  - **"Changed element"** is **a task cell, configured** — the tree's own `TaskRow`, as the priority-weight table's
    rows are, except that ONE press enters Edit Mode (user rule 2026-10-03: a filter field has nothing to select);
    Enter / Tab / Escape or a press outside it leave it,
    and its menus exist **only while it is in Edit Mode** (the first version drew a bare field with the menus always
    showing — 2026-10-03). No expand arrow, minimum time, percentage, Mode selector or "New task" row; emptying it
    clears the filter. Its menus are the one `EditModeMenuBlock`: an identity menu (the elements whose title or id IS
    the text — picking one sets the filter) and title suggestions (picking one fills the field), for the checked types
    only, every changeable type when none is
    (`SearchDomain.changedElementMenus`). Each type answers with its own fields' readings: a task with the cell's id
    menu (`SchedulerDomain.taskIdentityMenuEntries`, the cell's matcher and label without a cell) and
    `titleSuggestions`, a reminder with the reminder editors', every other type with the Search window's own rows.
  - The external keys (`search/`, `window/`, `menu`) are `ExternalKeys`', which `App` records with — never a second
    spelling.
- **An interval of an element and a bound of an interval are kinds too, and their list has no end** (user 2026-12-16,
  *"in the timeline, there are intervals of elements, so there are infinite sub intervals of those elements … in W, there
  is an infinite amount of intervals of element rows, and bounds of intervals of element rows"*; `Kind.Interval`,
  `Kind.IntervalBound`, `ElementIntervals`). An element's **stretches** are its panels as the calendar states them
  (`statedPanels`: a task's runs, a period's) merged where they overlap or touch, per element; every sub-interval of a
  stretch is an interval too. `ElementIntervals.endless` lists the stretches, then depth by depth the sub-intervals whose
  ends cut a stretch in 2^depth parts and no shallower depth listed (down to a second); the bounds are the stretches' ends,
  then each depth's new cuts. A list asks `ElementIntervals.PAGE` rows and as many more each time its end comes in view
  (`SearchWindow`'s `endlessCount`, the integers' near-end); **the endless kinds are listed after every other row**
  (`ENDLESS_KINDS`, `isEndless`), or nothing would come after them — a sorting orders the part listed. The default W
  checks every type, so it ends with them. **"Not included in others"** (`Filters.notIncludedInOthers`, a filter of the
  intervals) keeps the stretches and their ends alone: a finite list. A row's id is the element's key and its ends
  (`Read@start-end`), the same row in every window; opening it opens the calendar at its start. Computed, never stored,
  memoized on the panels' identity.
- **"Check boxes"** (user 2026-12-16, *"set the display mode to 'check box' mode, and W will show … a check box on the
  left"*; `Config.checkBoxes`, `Setting.CheckBoxes`, a display setting): each row of the results has a check box at its
  left, **checked while the row is one of the window's added elements**; pressing it adds the row or takes it out
  (`ItemResultRow`'s `onCheckBox`) — the elements the window's actions act on. A drop-down's options keep their own boxes.
- **Each element has its own display mode** (user 2026-12-16, *"Every element defines display modes in the action section,
  like a 'check box' mode"*; `AddedAction.ElementDisplayMode`, `ElementDisplayModes`, synced `displayModes`): "Display
  mode" in the actions of any element — a plain row or a check box — one of `ANY_ELEMENT_VALUE_ACTIONS`, so its right-click
  has "every element's value" and its pairs give it to other elements. An element in "check box" has its box in every list
  (`checkBoxKey`), the window's "Check boxes" off; that setting draws every row of its window with one.
- **Every value of a default configuration has its default, and so on** (user 2026-12-16, *"For every action in the app,
  there is an option to apply it to other elements, but it must also have an option to set the default value. This means
  that even the default value has a default value and so on…"*; `DefaultLevels`, synced `defaultLevels`): the rule a task's
  naming system had (`NewTaskDefaults.naming`) for every kind with a default configuration. Level 0 an element, level 1 the
  "New …" row (the `new…Defaults` fields), level n ≥ 2 the "New …" row `Kind@n`; a level with no row follows the next,
  the app's at the end. **A level is shown and written through level 1's actions** (`AddedActionList` reads the account
  with that level in level 1's fields, `DefaultLevels.atLevel` turns the writes into its row): no action has a copy. A
  value's right-click (`DefaultLevels.defaultKindOf`) has "its default value" (a window of the next level's "New …" row,
  filtered to that action), "make it its default value" and "back to its default value", moved by the same reading and
  giving as "every element's value"; a write to another level is computed on that level (`AddedCommand.OnState`), so
  nothing else of the source level goes with it. A "New …" row's values are read as its default configuration's
  (`SearchDomain.defaultOf`); an alarm's or reminder's time there is when a new one is set (`NewElementTimes`).
- **The values every element has have defaults too** (user 2026-12-16, *"By default, a task element is associated with an
  md file"*; `ElementDefaults`): display mode, "Associations", parents and notes on every "New …" row and its levels,
  stored by the row's key (`Creation/Kind[@n]`) in the stores an element's are in — no second store. A level with none
  follows the next, the app's at the end; `heldValues` marks one held empty. An element's **display mode and notes
  follow** its kind's default until it has its own: a task's notes are an md file of its own, empty by the app's default,
  **made the first time it is written** (never an md row per task in advance, `server-quota.md`), its ✕ leaving it none.
  **"Associations" and parents are relations, given** to an element when it is made (`ElementDefaults.settleNew`, after
  every reduction, free while no "New …" row holds one; parents through `ElementTree.parentIntents`, a task's being its
  places and categories). A level row keeps its own id in the actions window: typed defaults read the shifted fields,
  these four its key.
- **Every element has an "associations" list, of any elements** (`docs/general/window_row.md` § *Elements*: *"a list shows which have
  this element in associations"*; `Associations`, `AssociationsTest`): no parent and no child, never itself, and **one way** since
  2026-12-30: what A has in its list does not have A in theirs. "Associations" (`AddedAction.ElementAssociations`) is that list, "In
  the associations of" (`ElementAssociatedIn`) those that have it in theirs; each is edited from either side, any type, and is a value of
  any element (`ANY_ELEMENT_VALUE_ACTIONS`), given to other elements by its pairs. **One funnel, `Associations`**: an md element's
  list is its `of`, any other's is its synced `associations` rows. Its notes and its timers go with an element whichever of the two has
  the other (`either`). A row written before said both ways, and is read as one in each list (`eachOther`); a pair with an md element
  stays in the md element's.

- **A window is a kind too** (`Kind.Window`), and the one kind whose rows are not the account's: `App` hands
  them in (`SearchDomain.WindowEntry`, built by `searchWindowEntries` off `WindowFrameHost.registrations` — the
  same list the window bar draws — plus **every window the device ever had**: each lateral-menu window and copy by
  its placement row, each per-object window by its row, and each window only this device's history still names,
  `SearchDomain.madeInWindow`; user rule 2026-11-22). Every instance is its own row, keyed by its frame id; the
  detail says "open", "minimized" (reduced to the window bar) or "not open", then — for a Search window — its
  configuration in one line (`windowConfigurationSummary`: types, search text, filters on), which "Where to search ›
  Description" reads. `windowStatusOf` reads the part before the first " · ": never compare the whole detail.
  Filters: State, Duplicates, **Lists types** (`windowListedKinds`, read off `WindowEntry.listedKinds`); sorts:
  state, **id** (`windowIdOrder`: type, then the number as a number). Opening one opens the window or brings it
  back, never closes it — a closed one opens again as it was (a copy by its row, a per-object window on its object
  under its own number). Never stored, never synced.
- **A window's id is never reused** (user rule 2026-11-22, `ui/WindowIds.kt`, `WindowIdsTest`): every new number
  goes through `App.allocateWindowNumber` — above the floor on the local `WindowIds` placement row, every placement
  row and every frame id the device's history names. A lateral-menu window's original id is given again only to the
  window it was (closed, asked for with the configuration it had); otherwise a new copy. The per-object windows
  share ONE count (`WindowIds.OBJECTS`, `ObjectWindowMemory.newNumber`). Never hand out a number another way.
- **What was done in ONE window** (user rule 2026-11-22): a history unit's window is its stamp (`window` +
  `instance`), read as a frame id by `WindowIds.frameIdOf` — the one table both ways with `objectWindowOfFrame`,
  which `App`'s stamp reads. "Made in window" (`Filters.historyMadeInWindow`, picked among the window rows) keeps
  this device's units made in that frame id; "Made in" stays the TYPE. A history row's detail names the window by
  its id (`Search#3`). "Changed element = a window" is something else: the changes TO the window (its
  configuration, its layout), not what was done in it. Every window's head menu, and a Search window's background
  menu, has **Copy id**.
- **EACH Search window has its own Search configurations window** (anomaly 2026-10-06; the Added elements
  configurations window alike): its ▾ pop-up dragged by its head (`PopupDetacher.detach`) brings back the one whose `ConfigurationSearch.target` is that Search
  window, else opens one — the original where it is not open, else a copy (`App.openConfigurationsOf`, through
  `openNewWindow`). Never re-point an open one at another Search window: that took the first window's own away. A
  window whose Search copy was closed falls back on the original (`configTargetOf`).
- **A configurations window keeps of its own only what is still read** (`SearchDomain.ConfigurationSearch`: its
  `target`, and the Added elements configurations window's kinds and switch), local-only. What only the window by group
  and type stored — its bar, its feature pages, its frozen kinds, its retracted groups — is read past in an older
  payload (`FeaturePagesTest`). "On" is `Filters.isOn`, the one statement the Search window's filter count reads too.

#### A row is a tree cell: selection, menu, opening

- **"Row layout" changes the order and the choice of a row's parts, never their drawing** (user rule
  2026-11-22, `Config.rowLayout`, `RowPart`, `RowLayoutTest`; stored as `taskRowLayout`). **Every row's since 2026-11-29**
  (user: *"Why only tasks?"*): `Setting.RowLayout` is about every type; a row draws the parts it has and skips the others
  (`RowPart.tasksOnly`: the share of the parent, the path, the percentage, the minimum time, the task's named inputs,
  the logo). A row that is no
  task (`ItemResultRow`) reads the window's layout from `LocalRowLayout` (each Search window provides its own, so a menu
  opened from a row has its own) and draws its kind section, arrow, name, details and categories by its own code; the
  parts that are a text — **id**, **when given its category** (`categoryGivenLabel`), **in the added elements of**
  (`addedHolders`) — are said once for both kinds of row (`LocalRowPartText`, `TaskRow`'s `partText`). The parts are passed to `TaskRow` (`parts`),
  which emits the very lambdas its default row draws — the kind is `rowLeading`, the path `afterTitle`, the logo
  `rowTrailing`, the share of the parent `RelativePriorityDomain.cellShare` — so a part is never drawn by a second code.
  With a layout the title is uncut (no column width, no red arrow) and every task row of the list scrolls sideways
  through ONE `ScrollState`, each at least as wide as the widest row's parts (`RowLayout.minWidth`, reported by
  `onPartsWidth`), so the bands line up and `HorizontalScrollThumb` under the list scrolls them all. Empty = the default
  row below, unchanged.
- **A task row IS the tree's cell code** (`SearchTaskRow` → `TaskRow`, with two slots the tree leaves empty:
  `rowLeading` for the kind, `afterTitle` for the path box). **The title prevails over the path box**
  (`TitleThenSection`): the title takes what it needs, the path box the rest down to `afterTitleMinWidth` — a
  long title squeezes it to a thin box, never to nothing, and is itself clipped with the tree's red arrow. A
  plain `Row` weight cannot say this (it gives the weighted section only what the rest left, which was zero). Its colour and figures are the LIVE tree's
  (`rememberTaskHues(state)`, `absoluteTaskPriorities`). Its **Edit Mode is stuck to Rename**, opened by typing on
  the selected row or double-clicking its title, and commits `RenameTask` — **task-level**, so a task no cell
  holds (cut and kept by the timeline, or only in a stored tree: `withTaskRenamed` renames it in every tree
  holding the id) is renamed too, and its sub-tree is never touched. A blank rename is refused.
- **An expanded task row shows its sub-tree as the tree's own cells**: `TaskTreeView` over
  `projectSearchSubtree(childList)` — the live tree re-rooted at the task's real sub-list, with the window's own
  `searchExpanded` / `searchSelection` / `searchEditSession` (in memory only), wrapped in
  `InSearchSubtree`. **The cells open there are each window's own** (`searchExpanded` by window id, `subtreeWindowKey`;
  anomaly 2026-11-19: one set for every window, which a window reopened from its menu button showed whatever it kept),
  kept with the window's open rows (`SearchSplits.expandedCells`) and so by a restart and by "Button saves open rows". **A task with no live cell (cut, kept by the timeline) has a read-only sub-tree**: the
  reducer refuses Edit Mode there and any gesture that would change the tree. Bounded in height, it scrolls
  inside the list. A task only a stored tree holds has no live sub-tree to open. **The global root's row draws the
  top-level tasks themselves**, not the inert root cell the tree is drawn under (anomaly 2026-11-16: a nameless short
  row, that cell collapsed): the projection cuts the top-level list's link to the root cell, and the capture puts it
  back (`withoutRootCellAbove`, `SearchWindowTest`).
- **While the search BAR holds the focus, no row is selected** (the tree's rule for its selector's field); ↓ or
  Enter move into the list, ↑ on its first row goes back. Leaving a row being renamed commits it.
- **A result row's right-click "add" replaces "edit"** (user rule 2026-10-01): a task row's menu — the cell's own,
  with `TaskCellMenuActions.onAdd` in the place of `onEdit` — and the menu of a category, a period, an alarm, a timer, a
  chrono and a reminder (which no longer open on the right-click) put the element into the added elements, once
  (`SearchDomain.withAdded`), since this window is the one that edits it. **EVERY row's menu has "add" and "add and
  remove others"** (user rule 2026-10-03 — the history unit's, task tree's, task relation's, shortcut's and window's had
  only an "open in …" in their place). The rows a lateral window of the app still owns (task tree, task relation,
  shortcut, window) keep "open in …" / "show window" UNDER the two; a history unit has none: its own window is the
  Search window holding it (`openElementSearch`, also what "Open each" does), whose **"Information" action**
  (`AddedAction.HistoryInformation`) shows every fact the History window showed of it — the row's (category,
  position, current / applied / undone, window, time) and its information window's (label, chrono id, debug clock,
  every detail line), each with "copy", and "Copy all" — read through the History window's own `historyEntryInfos` /
  `historyUnitEntry`, never a second list. **Each of those texts is ONE line however long** (user rule 2026-10-08;
  `HistoryTextLine`, the one drawing — `HistoryInfoLine` and the "Set of rules" block both go through it): cut with
  an ellipsis, an arrow to expand it shown only where something is cut, and its copy button. Expanded, the two
  buttons stay on screen while the section scrolls: they are moved down the line by what its clipping ancestors hide
  of it above (`stickyOffsetPx`, read off the line's own place on screen — never a scroll state threaded down to it),
  and stop at the line's end. A "creation" row's right-click opens that same menu too (anomaly
  2026-10-03: it made its element straight away, so the row could not be added — which is how a default configuration
  is edited); its third entry, "create", is what the right-click used to do. A tree cell's
  "edit task" opens the Search window holding that task (`openElementSearch`).
- **Every row of the app has ONE right-click menu** (user rule 2026-11-25): `taskCellMenuActions`, the one list of
  its entries, for the tree's cells (its empty placeholders included), a Search window's task rows, element rows,
  action rows, the children under an element's arrow and the blank row ending them. In order: "start this task now"
  (a schedulable leaf), "add" / "add and remove the others" (or an added element's "remove" entries), the surface's
  own ("open in …"), "edit task" (a tree cell), then the four every row shows, **greyed, never hidden**, where the row
  has nothing to do: **"copy id (ctrl c)"** (`SearchDomain.copiedId`: a task's reference, any other element's key),
  **"copy path"** (the path down to the row clicked, the row included, the tree's label first — each segment its title,
  its id where it has none, `SearchDomain.pathSegment`; `SearchDomain.cellPathLabel` for a cell, the row's own path for
  a task row, the elements it is drawn under for a child, the menu's name for a menu's entry), **"deep copy"** (user 2026-11-26: every
  element's, not a task's alone — a Search window on it, its "Deep copy" group pinned, whose rows say what the copy
  carries; an element that is no task copies with its children, `ElementTree.childrenOf`, `SearchDomain.elementsCopyText`;
  what only a task carries is listed where a task is added, `DEEP_COPY_TASK_ACTIONS`; **on every row of the app**, user
  2026-11-27 *"'deep copy' must work on any row in the app, right?"*: a row with no deep copy of its own — an option, an
  action, the calendar, a window, a task no live cell holds, an empty row, a menu's own row — shows the same rows while
  the entry is hovered, over itself (`TaskCellMenuActions.self`, `SubRowDeepCopy`); a row of an actions section over it
  and every row under it, closed ones included (`actionRowTree`, `actionListRows`' `expandAll`)) and **"collapse"** (user 2026-11-26,
  was "collapse sub-trees"; "retract with every sub-child" is gone): its row's field holds how many levels from the row
  stay as they are (the row is level 0, its children 1), every open row from there down closing — **0 by default**:
  the row and all under it; 1: the row stays open on its children, whose children are retracted
  (`SearchDomain.collapses`, `SchedulerIntent.CollapseSubtrees.keepLevels`, one value for the app while it runs). **A
  click in the field is the field's**, never the entry's (`pickOnRelease`'s skip over the row's control). A saved "Entries, in order" naming the old entries is healed on load
  (`SearchDomain.healedEntries`). A
  Search window's rows retract in that window's open rows (`SchedulerState.searchExpanded`, its element rows' keys),
  never the tree's. **"go to calendar", "go to task tree" and "add default sub-tree" are not on the menu**: they are
  a task's actions in the actions section (`AddedAction.TaskGoToCalendar`, `TaskGoToTree`, `TaskAddDefaultSubtree`).
  Ctrl+C in a Search list copies the ids of the selected children, else of the selected rows. **A menu's entry is such a
  row** (anomaly 2026-11-25): its "add" puts it in that menu's own added elements, kept by its NAME
  (`SearchDomain.optionKey`, `elementKeyOf`: an entry's row id is its place in the menu).
- **A deep copy says what the rows HOLD, not only their titles** (user rule 2026-11-27, *"I want the app to easily get
  the user any info they want"*, the example *"for any row, the user wants to see its state everywhere in the app"*,
  handed to Claude Code by a deep copy): **`SearchDomain.actionValueText` is the one funnel** saying what an action holds
  for an element as text. An element's copy writes its kind's values under it ("- label: value", `elementStateLines`),
  an action row's says its value beside it or a row per element where they differ (`actionRowValues`), a context-state
  pair and its "states" row say the state whatever its type (`SubRowSpec.copyDetail`). An action given a state
  `actionStateOf` groups by must have its text there (`AnyInfoTest`'s guard); a title says nothing, the row's name does.
  "State in each context" tells contexts apart by the setting's value too, not on / off alone (`SearchDomain.settingValue`).
- **What can be copied of a row can be searched** (user 2026-11-27, *"can you guarantee that any random request … the user
  will be able to get the result list?"*): `SearchDomain.factsOf` is the one list of a row's facts ("label: value"), read
  by its deep copy and by "Where to search › Facts" (`SearchField.Facts`); the bars' formula and regular expressions
  combine them. A new fact goes there, never into a filter of its own beside it. A history unit's: its time, its device
  (kind from `SearchDomain.deviceKinds`), what it changed, and each search configuration it changed and where
  (`Delta.changedConfigurations`, derived). Not answered: counting or grouping rows, a fact never recorded (`FactsSearchTest`).
- **A task row is a tree cell to the user.** Its menu is built for the path the right-click landed on (the row, its
  path box, or a line of its list of paths): deep copy acts on THAT occurrence (`SearchDomain.occurrenceAtPath`,
  walked on the right-click, never per keystroke), and "copy path" copies that path.
- **No row is shown selected until the user chooses one**, in every Search window, framed or not (anomaly 2026-11-25:
  a framed window's first row looked selected while its sections, reading the user's selection, showed none). The
  lists a key picks from keep their first row: a menu's or a drop-down's, the left-side menu, a picker.
- **The outline is the row's, never around what it opens** (anomaly 2026-11-25): the row itself wears it (`ItemResultRow`'s
  and `SearchTaskRow`'s `outlined`, a tree cell's `addedOutlined`), not the box that also holds its children; a child is
  outlined only if it is itself in the added elements — what an added row opens is not added.
- **A row of the search section whose element is in the window's added elements is outlined** (user rule 2026-11-25,
  `addedOutline`, apart from the selection's look): a result row, a child row under an element's arrow, and a cell of
  a task row's sub-tree (`LocalAddedOutlined`, provided by each Search window to what it draws — its actions section
  and added list, Search windows of their own, provide none). An Edit Mode's pop-up is a Search window like any.
- **"add" adds to the window the row is in** — an Edit Mode's pop-up included (user rule 2026-11-25): into ITS added
  elements, hidden or not (the pop-up opens with them hidden; its background menu shows them).
- **Contexts: what defines the rows a place shows** (user rule 2026-11-25, *"It is only search configuration elements that
  define what row is shown in a window. What is built in code is the default values of context-values of search
  configuration elements."*). `ContextDomain.CONTEXTS` is the one catalog of the places that show rows — a Search window
  opened on nothing, each right-click menu by the name it is drawn under (`RIGHT_CLICK_MENUS`, `ContextCatalogTest`
  finds every `ActionMenu` of the code there), a drop-down, a list of integers, every window that is no Search window
  (`FRAMES`, user rule 2026-11-27: its "Size", `popups.md`) — each with the default configuration the
  code gives it, the one place such defaults are built. A context is an element (`Kind.Context`). What the user changes
  of a default is synced (`contextDefaults`, `persistence.md`); a place opens with `ContextDomain.configOf`. An added
  search configuration's action **"State in each context"** groups the contexts by its state — on, then off; off
  everywhere is one group — each group a **context row**, opening a Search window whose added elements are those
  contexts (`contextsSearchConfig`), and a **state row**, "on"/"off" and the configuration's own control, a change made
  in every context of the group (`ContextDomain.withChange`, field by field), one History Unit.
- **A check box is a row; when it was checked is a fact** (user request 2026-11-27). Every item of a check-box
  configuration is a search configuration row of its own (`CHECK_BOX_OPTIONS`, `checkBoxOptionRows` — the drop-downs
  read the same lists); what a unit checked is read off its delta by the one `Delta.configurationChanges`, and said on
  the checked row's facts (`checkFacts`) and the unit's. A context's facts hold its first `CONTEXT_FACT_ROWS` rows,
  computed by `results` over the account (a caller's given rows are not known there); never one level deeper.
- **Every window opens in a context, with that context's defaults** (user rule 2026-11-27, *"When a window opens, every
  search configuration element for this window gets the corresponding value by default."*). Every window and field the
  code opens is one of `SearchDomain.WINDOW_CONTEXTS` (History, calendar "add…"/"edit…", notifications, list of parents,
  the ▾ tree, an element's own window…), saying it in `Config.context`. Its builder starts from that context's code
  default (`contextDefault`) and adds only what the opening says (an instant, elements, a pinned row) — never a
  configuration typed out beside it. **`ContextDomain.opened` is the one funnel**: it puts the account's default of the
  context under what the opening says, field by field — at `openWindowOnItsPage` (a Search window), `rememberInsideConfig`
  (a field's window), the ▾ and the Edit Mode picker. Each drop-down named in the code is a context of its own
  (`DROP_DOWNS`, `ContextCatalogTest`) inheriting "default of a drop-down" as the account has it (`parentOf`), what it
  changes laid over that. Known limit: a named drop-down set back to the code's value of a field follows its parent's.
- **A ▾ has a context per list it opens from; a category sets configurations in its contexts** (user 2026-12-01: *"A
  context element is associated to the context of apparition of a window"*, *"there is a category called something like
  check box list … defines that every context associated to it set to on [Right-click checks it alone]"*). The ▾ of a list
  in the context X opens in `arrow:X` (`ContextDomain.arrowContextId`, `SearchDomain.arrowSearchOf`; three ▾ deep, deeper
  the configurations tree's own), inheriting the configurations tree's default as the account has it (`parentOf`). X is
  `arrow:X`'s parent in the element tree ("opens from", `openerOf`, derived in `ElementTree`), so Children of / Parents
  of read it. A link from a category to a context gives the category's configuration (`ContextDefault` row
  `category:<id>`, set by the category's action **"Settings in its contexts"**) to that context, laid between its
  inherited default and its own change (`ContextDomain.configOf` with categories). Every place READS
  `ContextDomain.effectiveDefaults(state)` (`LocalContextDefaults`, `configOf(state, …)`, "State in each context"); every
  write goes to the account's own rows (`state.contextDefaults`). A context's own **"Their search configurations"**
  changes the added contexts' defaults field by field. The app ships **check box list** (`APP_CATEGORIES`), put in at
  load (`TaskSchedulerViewModel.prepareLoadedState`), given **every drop-down drawn with check boxes**
  (`CHECK_BOX_DROP_DOWNS`; `CheckBoxListTest` reads the code: a new one is added there or the test fails); one a later
  build names is given once (`app-given:<category>` row), never again once the user takes it off. What a context's list would show now is `SearchDomain.contextRows`,
  the one funnel of its "Row N" facts and of **"Rows it lists"**. `PizzaWalkTest`.
- **Every element says what each press on its row does, in each context** (user rule 2026-11-26, *"each element has in
  the action section the behavior of when [it] is clicked, when it is double-clicked etc…"*): the action **"Clicks and
  keys"** (`AddedAction.ElementPresses`, offered for any added row) groups the contexts by what click, click on the
  arrow, Ctrl/Shift+click, double-click, right-click, Enter, a held press and hover do on a row of the kind
  (`PressDomain.groups`) — the same everywhere is one group — each group its context row (opening those contexts, added)
  and one line per press. What a press does is said in `PressDomain` alone: the double-click's commands
  (`PressDomain.doubleClickOpens`, which `SearchRowOpeners` reads) and what opening does (`PressDomain.opening`, matched to
  `SearchRowOpeners.open` by `PressDomainTest`). A context's "Arrange by dragging" changes it there.
  **What opens a window is set there, by the user** (user rule 2026-11-29: *"Any button/field that open a window do it
  because they have this behavior defined in their action section or the action section of the window itself, so it is
  something the user can change"*; `PressBinding`, `SchedulerState.pressBindings`, `RowButtonPressTest`): its first group,
  **these elements' own** (in every context), says what **a click on its button** does — no button (the default), opens
  it, or opens a pop-up window — written for every added element at once, one History Unit. A row whose element has one
  draws the button at its right ("open", "▾ window"; `RowPressButton`, none while "Arrange by dragging" is on); the pop-up
  is a Search window stuck to it (`ButtonSearchPopup`), opening on nothing listed and nothing added
  (`PressDomain.EMPTY_POPUP`), and what is set in it is the button's (`PressBinding.config`, its bar's text left out). The
  other presses' lines are still said, not set: each becomes a binding the same way when the user asks for one.
- **A menu's entries are one search configuration** (user rule 2026-11-25, *"one search configuration that basically just
  set the elements in the right place"*): **"Entries, in order"** (`Config.entries`, entry ids) — on in every row menu's
  context (`ContextDomain.ROW_MENUS`, default `ROW_MENU_ENTRIES`), whose list names what the menu lists and where; the
  code gives each entry its id (`MenuAction.id`, "remove 3" is "remove") and what it does, never where it stands.
  **Every right-click menu has its list** (user rule 2026-11-25, *"Make sure the logic is the same everywhere"*,
  `ContextDomain.MENU_ENTRIES`): a label that changes keeps one id ("Maximize" / "Restore", "✓ all pages"), a section's
  background entries are "section …", and rows that stand for data (a task's paths, the time steps, the calendar's
  choices) share their group's id, the group standing where it does. `MenuEntriesCatalogTest` fails on an entry of the
  code no menu names — it would never be shown. A context that sets none (a drop-down) lists what it is given. An added menu entry's action **"Default
  presences"** (`ContextDomain.presences`) groups the contexts naming it, those whose entries leave it out (each group's
  switch puts it in, at the end, or takes it out) and those that set none; each group's context row opens them.
- **The Edit Mode menus' rows have the one menu too** (`TaskIdentityRow` for a row naming a task, `EditMenuRow` for the
  others, all greyed). PRD §4's "go to task" left them with "go to task tree".
- **The blank row ending an element's children is a row like its siblings** (user rule 2026-11-25): pressed, it is
  selected (`ElementChildSelection.selectRow`), the arrows walk onto it (`shownRowOrder` lists it, its `row` null), ←
  goes to the row it ends, its right-click opens the one menu (copy path alone live), and Enter is its double-click —
  the Search window whose bar it becomes. It stands for no element: "add" and Ctrl+C take nothing from it.
- **Every row's selection is the tree's** — the outline (`taskCellOutline`), no fill.
- **A list holds still** (anomaly 2027-01-02, on a phone's screen: after a long swipe, opening one action brought the list back to
  its top, what was opened out of view). **It scrolls when its selection MOVES** — a click, the keys, `Alt+←/→` — once for each move
  (`RowMove`), by just enough to bring the row to the nearer edge (`LazyListState.showRow`): under the title kept over the list where
  the row hangs from one, its top first where it is taller than the list. A row clicked was seen: one taller than the list stays
  where it is, and one holding the rows it opens moves for its own line alone. Rows opened, closed, come or gone scroll nothing: a
  keyed list keeps its first row in view where it was, and one read at its very top stays there. **Another question starts at its
  top** (`ListRead`: the kinds, the filters, the sorts, the tree; or none of the rows there were, as another element's actions), or at
  the row the user selected where it is still listed; a row taken off by its own ✕ asks nothing new, and what is typed has its own
  rule (`popups.md`, *Typing in a search bar*). A window drawn again is scrolled where it was left. Before, every change of the NUMBER
  of rows scrolled to the selected row, or to the first. `ListHoldsStillTest`.
- **What ends a row's selection is said above** (§ on the tree: two clicks, one selection per section; `docs/general/window_row.md`). It
  replaces what was asked on 2026-11-03 and 2026-11-16: rows can be selected in several windows and sections at once. Until a row is
  selected again, none is — not the first one the list otherwise falls back to (`deselected`).
- **"A click adds the row"** (user 2026-12-05, `Config.clickAdds`, on in the calendar's "add…" alone): a left click on
  an element's row — a result row or a child row under a node — adds it to the added elements, a second click takes it
  out, a Shift+click adds the range (`SearchDomain.withClicked`); a right-click and a tree cell's first press never do.
  A node of a tree to navigate (a type node, the global root standing for "Task trees") is opened by the click, never
  added. While it is on, a selected row is not shown added beside them (the rule below is the one of a click that
  selects). **A pin may name an action** (`SearchDomain.actionPin`): it opens that action's row in the group of the most
  added elements listing it (`widestActionRow`), and stays the action's as the added elements change — the "add…"
  context pins "Add to the calendar", "edit…" "Blocks on the calendar". `CalendarAddClickAddsTest`.
- **A click on a type node opens it, in every list** (user 2026-12-05, `PressDomain.TYPE_NODE_OPENS`): a node is a way
  in, and a new user clicks once. Its double-click and Enter still toggle it. Where a window is opened to change what it
  lists, its context has "Expand the results" on (`WINDOW_CONTEXTS`; not the pickers and fields).
- **Every row the user selected is in the added elements while it is selected** (user rule 2026-11-15: *"Every selected
  row must appear in the added elements list. If a row is not selected anymore and the user didn't right-click it and
  select add or add and remove others, then it is removed from the added elements list."*; `SearchWindow`'s
  `selectionShowsAdded`, `shownAddedRows`, `AddedListSearchTest`). The added elements shown — the list, its count and the
  actions over them — are those added (`Config.added`), then the result rows selected, each once; selecting writes
  nothing to the configuration, and only "add" / "add and remove the others" keeps a row once it is no longer selected.
  Only rows the user selected (a click, the keys), never the row a new question starts at. A press in another section
  keeps them selected. Not in the added list itself, the
  actions section, a drop-down's options, the left-side menu nor a cell's picker, whose rows add nowhere or elsewhere.
  **A row is any row of the list** (anomaly 2026-11-19: *"I select a task element, but nothing happens in the action
  section and 'added elements' list section"*): a result row, a cell of an open row's sub-tree (its task, while that
  sub-tree holds the window's selection), a child row under an open element (`subtreeSelected`, `childSelected`). Only
  the result rows counted, so in the Task trees window — every task a cell under the root — no selection reached them.
  **The added elements list never clears the selection surface it shares with its window** (same day: *"It blinks when
  I select a row"* — drawn for the first row a click gave it, the list's own "a new question starts at the top" cleared
  it, the cell no longer counted, and the row went).
- **A double-click on a result row never opens a window** (user rule 2026-10-01): on a task row's title it enters
  Edit Mode (the tree's rule), on any other row it ADDS the element to the added elements (`addKeys`) — a "creation"
  row and a workplace setup excepted, which are commands: a creation row makes its element, a workplace setup is
  applied and that is all (anomaly 2026-11-03: applying went through `showCreated`, the "New" path, and added it).
- **The row menu's "add and remove the others"** (`ADD_REPLACING_LABEL`, beside "add" in both menus — the task cell's
  `TaskCellMenuActions.onAddReplacing` and `ItemResultRow`'s): the selected rows become the WHOLE added list, every
  element added before leaving it (`addSelected(replacing = true)`).
- **Opening a row — `Enter`, or its menu's entry — opens the Search window holding that element alone** (`popups.md`, user rule 2026-10-01; it
  was the element's own window). Its editing is that window's actions, one block per added element for a timer, a chrono and a
  reminder (an alarm's settings are shared fields, below): "Edit" draws the
  Alarms window's rows (`AlarmWindow(embeddedSubjects)`) or the reminder's editor
  (`ChoresManagerWindow(embeddedSubjects)`), never a second editor; each re-seeds from the list whenever it is not the
  one it last pushed (the Alarms window's rule), which lets several stand side by side. No "+ New" inside the editor;
  the section's own "New" action makes one (below); the default configurations stay one link away.

#### Actions of every kind, and the instants

- **"New" and "Duplicate" are actions of every kind a user makes** (user rule 2026-10-01; task, category, period,
  alarm, timer, chrono, quota, reminder): "New" makes one through `App.createElement` (the "creation" row's path)
  and **adds it to the asking window's list** — every kind (user rule 2026-11-01, undoing the 2026-10-04 one that opened
  a new window) — with only the macro groups holding it open and the section started at the first of them
  (`SearchDomain.withOnlyGroupsOf`, `App.showCreated`); the left-side menu's New, which asks from no window, opens a
  Search window on it — and "Duplicate" copies every added one of the kind, its title + `" copy"`
  (`SearchDomain.duplicateIntents`: `DuplicateTasks` — one unit, the copy in the original's list with its settings, not
  its sub-tree —, `DuplicateCategory` / `DuplicatePeriodKind` — `" copy 2"`, … where the name is taken, since those
  names are unique; a period's copy keeps every task's resilience as it stood to the original —, and one more row of
  the alarms / timers / chronos / reminders, a timer or chrono copy idle). What "Duplicate" made joins the window's
  added elements (`newElementKeys`). The full Alarms window is still the
  calendar's alarm/timer edit entry.
- **"Set to the current time" is an action of the alarms and of the reminders** (user rule 2026-10-02;
  `AddedAction.AlarmTimeNow` / `ReminderTimeNow`, `AddedCommand.AlarmsTimeNow` / `RemindersTimeNow`): every added one's
  `timeOfDayMinutes` becomes the clock's, to the minute, as ONE list edit through the list's own intent (`SetAlarms`,
  `SetChores`) — an alarm's days, and an isolated ring's date, are left alone; none to change is no intent.
- **"Every box from" / "Every box until" are INSTANTS, and a row is kept when it has a box TOUCHING the window they
  make** (user rule 2026-10-11: *"the fields 'Every box from' and 'Every box until' should be both set to the date
  and time of the right-click"*; `Filters.taskBoxesFrom` … `periodBoxesUntil`, `SearchDomain.boxInWindow`,
  `withBoxesAt`, `SearchAddedElementsTest`). A box touches `[from, until]` when it is still running at `from` and has
  started by `until`; both at one instant is the box that instant is in. The calendar's "edit…" sets the four of them
  to the right-click (`calendarAtConfig`, and `App.openCalendarSearch` where the window is already open); "add…"
  does not. Until then they were two DAYS and meant "every box of the element lies within them" — under which two
  bounds at one instant could keep nothing.
  - **A row the "is on the calendar at" filter keeps is in the window where that instant is** (`CalendarBoxes.passes`'
    `vouchedAt`): it IS on the timeline there, also where its box is one the calendar derives and the state holds no
    panel for (a layer band, the idle time, a screen break). Without it "edit…" would drop exactly those rows.
  - **Each field has "Pick on the calendar"** (*"a button … that brings focus to the calendar and allows the user to
    click somewhere, which brings focus back to the Search configurations window and set the field to the date and
    time of the click"*; `BoxBoundField`, `CalendarElementDrag.instantPick`, `SearchDomain.withBoxBound`): the
    calendar takes the focus, the next press on a day column is the instant — on the Initial pass and consumed, so no
    block is grabbed and no menu opens — and the focus comes back. A right-click on the calendar gives the pick up.
  - **Persisted shape** (local view state): `taskBoxesFromMillis` … `periodBoxesUntilMillis`; the day strings an older
    build stored are still read — "from" as that day's first instant, "until" as its last, on this device's clock.

#### The grouped configurations

- **A SEARCH CONFIGURATION HAS ONE OF FIVE CATEGORIES** (user rules 2026-11-13; `SearchDomain.SettingRole`, `roleOf`,
  `ParentDistanceTest`, `SearchConfigurationStatesTest`). Four by what it does to the result list of its window — it
  keeps rows out (**filter**), orders them (**sort**), changes how every row is drawn (**display**), or changes the
  children the rows have in that list (**children**) — and the fifth, **group**, for one that *"has search
  configuration children but doesn't change the search configuration itself"*: a node of the ▾ tree ("Recently
  changed", "Sorting", a page, a type). `roleOf` is the one statement of the four; a row of the search over search
  configurations says its category. The nodes are rows of that search too (`CONFIGURATION_NODE_PREFIX`,
  `configurationCategories`), their children derived from the tree (`ElementTree.childrenOf`, never links, never
  taken out). "Reset" is a command and no state: it has none. The window's parts ("hide the header"…) are NOT search
  configurations (the user's word): they are the entries of the background menu, which is a Search window of them.
- **AN ADDED SEARCH CONFIGURATION WITH NO SUCH CHILDREN SHOWS ITS STATE FOR EACH WINDOW ID** (user rule 2026-11-13;
  `AddedAction.ConfigurationStates`, `SearchDomain.settingOf`, `SearchWindowState`, `ConfigurationStatesAction`,
  `AddedActionHandlers.searchWindows`). One block per Search window: its id, its title, and the configuration's own
  control (`SettingEditor`, the one drawing) holding that window's state. The windows: every open Search frame
  (the "unfocused notif" among them), written through `App.setSearchConfig`; every menu button's saved Search window
  (`button:<id>`, shown greyed, not written from there); every ▾ window with an id. A group has no such action.
- **A ▾ WINDOW HAS AN ID WHILE IT IS OPEN OR SAVED, AND ITS CONFIGURATION IS KEPT WITH THE WINDOW IT HANGS FROM** (user
  rules 2026-11-13: *"saved in the sense that this window has also its own ▾ window or search configuration"*; *"when
  the app opens again A appears the same as before, with the right changes in the search configurations"*;
  `ArrowSearches`, `listedArrowIds`, `LocalArrowOwner`, `LocalArrowRoot`, `SearchDomain.Config.inside`,
  `App.setSearchInside`, `SearchConfigurationStatesTest`). Its id is its owner's and "▾" (`Search#2▾`, `Search#2▾▾`),
  a category's pop-up its owner's and the category (`Search#2▾/sort`). The configuration of every ▾ window of a
  Search window, at any depth, is a field of THAT window's configuration (`Config.inside`: the id without the window's
  → the stored configuration; one that holds what a ▾ window opens with is not kept). So it is on the window's
  placement row and comes back with it after a restart, and a menu button's "Update" keeps it — it is part of the
  window's whole state (`searchWindowState`), never of the search that brings a window back (`searchConfigurations`).
  **Every change of one is a History Unit** (user rule 2026-11-13: *"Every typing must create a history unit"*), a
  run of keystrokes in one bar one unit, as in a Search window's own bar (`SearchDomain.insideTypedIn`). `Search` never claims the ▾ windows of `Search#2`.
- **A SEARCH WINDOW DRAWN INSIDE ANOTHER HAS AN ID TOO, AND ITS OWN CONFIGURATION IS KEPT WITH THAT WINDOW** (user
  rules 2026-11-13: *"They don't appear in the system tray, but they still have an id"*; `embeddedSearchId`,
  `RegisterEmbeddedSearch`, `ArrowSearches.embedded`, `rememberInsideConfig`). Its id is the window's it stands in and
  its part: `/actions` (the actions section), `/field:<row>/<field>` (a field's list, "List of parents"),
  `/list:<name>` (a drop-down's or a menu's list). Each has its OWN ▾ window (`Search/actions▾` is not `Search▾`).
  Its own configuration — the "List of parents"' bar and parent distance, a list's sorting — is in the same
  `Config.inside` as the ▾ windows', while it is no longer what the window opens with: it survives a restart and a
  button's Update, and each change is a History Unit. **A drop-down or a menu is NAMED where it is called**
  (`OptionSearchMenu`'s `name`, first parameter of it and of `ActionMenu`, `ChoiceDropDown`, `CheckBoxDropDown`,
  `EnumPicker`, `KindsDropDown`, `ElementsDropDown`): a literal that says what list it is ("task cell menu", "sort
  by", a `Setting`'s name) — never a place in the code, which changes from one build to the next and would orphan
  what was kept. Two lists of one name in one window share one kept configuration: the same list. **What is typed in a
  drop-down's or a menu's bar is not kept** — it finds an entry for that opening, and the list opens empty-barred at
  the next. Outside any Search window (the lateral menu, the calendar) a list has no window to be kept with: its
  configuration lasts while it is open. The Added elements configurations window stands inside the Search window it
  acts on: the same ids, the same kept configurations.
- **THE CONFIGURATIONS A CONTEXT IS ABOUT COME FIRST IN THE ▾ TREE** (user rule 2026-11-13: *"the user should very
  easily see the search configuration element about the parent distance"*; `SearchDomain.contextSettings`,
  `configurationTree(config, opened)`). What the window was opened with says its context: the filters it set, and what
  goes with them — the "List of parents" gets "Parent distance", "Parents of" and its drop buttons. Since 2026-11-16
  they are the window's **"Default for this"** (its own node at the root, after "Recent", "Currently on" and "Relevant
  here"), what is on now "Currently on"; a window opened on nothing has its page's default. **What the window is
  about, on or off**, is "Relevant here", said by the
  code that draws it and never stored (`configurationTree`'s `relevant`; user rule 2026-11-14, *"this search
  configuration is something relevant for the left-side menu, so it should be accessible intuitively in the down arrow
  of the left-side menu"*): the left-side menu's is "Arrange by dragging" (`LATERAL_MENU_RELEVANT`).
- **THE PARENT DISTANCE** (user rule 2026-11-13; `Filters.parentDistance`, `ElementTree.parentLevels` /
  `parentsWithin` / `highestParentDistance`): how far above the elements of "Parents of" a parent stands to be
  listed — 1 by default (the direct parents), n for the parents at a distance of **exactly** n (anomaly 2026-11-16,
  *"I set the parent distance to 2 for this list, however I still see the direct parent"*), an element standing at its
  shortest distance; `PARENT_DISTANCE_HIGHEST` (0) for the highest distance there is — the last level. Its field opens a Search window of
  **integers** (`Kind.Integer`, `SearchDomain.integerResults`, `IntegerRows`): "highest parent distance (5)" then 1, 2,
  3… **with no end** — rows come by pages as the end nears (`SearchOptions.onNearEnd`), and the scrollbar's thumb is
  sized as if the list stopped at the highest, shrinking as the user scrolls past it (`ListScrollbar`'s `openEnd`,
  `openEndRows`). Like an option, an integer is a row the field gives (`isPickedRow`); the account holds none.

- **A configuration is a filter or a sort of a KIND, or about the whole search** (`Setting.section`). (The
  configurations window that grouped them by how many rows of the results they apply to — `configurationGroups`,
  its shared fields, its counts, its switch — is gone since 2026-11-22: the ▾ tree is where they are set.)
  - **A period has filters of its own** (user rule 2026-10-11: *"filter to only periods that have … resilience to …,
    filter to only periods that have the drawing …"*; `Setting.PeriodDrawingSetting`, `PeriodResilienceSetting`,
    `SearchAddedElementsTest`): **"Drawing"** keeps the periods drawn one way (`PeriodKindConfig.drawing`, the
    period's own), and **"Resilience of a task"** keeps the periods a chosen task has none / some / all of its
    resilience to (`ResilienceLevel`, `Task.resilienceFor`) — it says nothing until both the level and the task are
    given, nor about a task that is gone. Local view state like every filter (`periodDrawing`, `periodResilience`,
    `periodResilienceTask` in the stored configuration, absent = not asked).
  - The Added elements configurations window keeps its own "Only the types in the added elements" (the same stored
    field); `showFiltersOn` is still read past in a stored configuration and no longer used.

#### The grouped actions

- **THE ACTIONS ARE GROUPED FROM EVERY ELEMENT DOWN TO EACH ONE** (user rule 2026-10-10: *"there should be the action
  groups that include all the actions that can be applied to all the elements, then a group for less elements and so
  on… when there are only two quota elements, there must be three groups: the one for both quota (remove them from the
  list, default configurations for a quota element etc…), the one for the first quota in the list (progression, title
  etc…) and the one for the second quota"*; `SearchDomain.actionGroups`, `ActionGroup`, `SearchAddedElementsTest`).
  - **A group is a set of added elements and the actions drawn over THAT set** — the editors are the same ones, handed
    the group's members as their added elements, so nothing is drawn by a second implementation. An action added to
    the lateral menu from a group carries that group's elements.
  - **What a row's arrow opens is ROWS UNDER IT, never controls in the row itself** (user 2026-12-13; docs/general/window_row.md): an
    open action's controls are its child row (`SubRow.body`, `bodyRowOf`), drawn alone; a new action gets it with no code
    of its own. `UiContract` reports a row that breaks it.
  - **EVERY group of elements opens with ONE micro group holding "Open all" and "Remove from list"** (user rule
    2026-10-13: *"Both 'Open all' and 'Remove from list' buttons must be in the first micro group of each macro
    group"*; `AddedAction.OpenEach`, titled "Open or remove from the list"). Both act on the group's own elements
    (`onOpenEach` / `onClear` take them) — the group of every element, a kind's, each element's and the lone
    element's alike (the last two had neither until then; one element reads "Open"). It is **a micro group like any other: the
    search bar sorts it with them** (user rule later that day: *"it should be affected by the search bar matching
    sort"* — it was held first whatever the bar held for a few hours); first is where it stands while the bar is
    empty. "Remove every element from the list" is no longer an action
    of its own (`RETIRED_ACTIONS`). **Open, it lists a row per button** (user 2026-12-12, `SUB_ROW_ACTIONS`); as an item of the lateral menu the group shows "Open" alone — there is no list
    there to take anything off.
  - **A row of the added elements can leave ITS groups open alone** (user rule 2026-10-13, widened 2026-11-02 to every
    macro group holding it, the rule of a new element: "show only its actions", `SearchDomain.withOnlyGroupsOf`,
    `SearchAddedElementsTest`). It is about the row under the pointer, whatever is selected. Every other macro group is
    retracted and those are opened (`collapsedActionGroups`, so it is kept with the window); a group INSIDE a group keeps its
    arrow; the actions section is expanded if it was retracted, and scrolls to the group once the others are laid
    out retracted (`AddedActionsSection`'s `reveal` → the group's `BringIntoViewRequester`).
  - **A press on a TITLE is a press on its arrow** (user rule 2026-10-13: *"Clicking in the title of a macro group
    in the action section must be the same as clicking its expansion arrow button. Same thing for the title of the
    sections of the Search window and the calendar window."*; `Modifier.togglesSection`, beside every `SectionArrow`
    that has a title: a group of actions and the group inside it, the Search window's three sections, the
    Configuration Search window's groups, the calendar's "Configuration" and — user rule 2026-10-14, *"the title of
    both sections must be clickable"* — the calendar grid's, its month label (`WeekView(onCollapse)`). A retracted
    section is its arrow alone, so it is the arrow that expands it). It is handed the arrow's own handler —
    never a second answer to the press. A section retracted to a strip has no title, and the calendar's grid never
    had one: their arrow is the way back.
  - **Escape in a search bar puts back what it held when it took the keyboard** (user rule 2026-10-13: *"In a
    search bar, when pressing escape, it should revert the search bar content to when the user entered edit mode"*;
    `Modifier.revertsOnEscape`, one answer for the Search window's bar, the actions section's, the two configuration
    windows' and the notification filter's). The text is remembered at the focus's arrival and forgotten when it
    leaves; Escape with nothing changed is not consumed. NOT the task picker's bar, whose
    Escape closes it.
  - **A group of notifications has "Calendar": a calendar window showing them as chips** (user rule 2026-10-13;
    `AddedAction.NotificationCalendar`, `AddedActionHandlers.onOpenNotificationsCalendar`,
    `CalendarNotificationsTest`). A set action, so it stands once, in the widest group of notifications — the group
    of every element when they are all notifications — and reads its notifications off that group's members. The
    calendar already showing exactly those is brought back; else a new calendar window opens (`popups.md`).
  - **AN ELEMENT'S ACTIONS ARE A TREE OF PLAIN CATEGORIES** (user 2026-11-28, *"a new user … They don't know in
    advance where to look, and they don't necessarily read fast"*; `SearchDomain.actionCategoriesOf`, `withDeepCopyGroup`,
    `TaskActionsTreeTest`): in a group about one kind (one element's, or the kind's of several), its actions stand under
    categories — tagged groups like "Deep copy". A task's are its own (`TASK_ACTION_CATEGORIES`: Open & go to, Calendar,
    How long it takes, Priority, Sub-tasks & place in the tree, Categories, Copy, create & delete). Any other kind's are its own
    few where its settings are many (`KIND_ACTION_CATEGORIES`: When it rings, How it rings, When it reminds, Its loop,
    Notifications), then the three every element shares (`SHARED_ACTION_CATEGORIES`: Calendar, holding Checked blocks;
    Copy, create & delete, holding Deep copy; Categories, parents & notes). What says what the element is stays at the
    top. A category that would hold one row is not made; a creation row's group and the default configuration's are
    left flat. Every node holds at most 15 rows, every kind's top at most 11. The actions' search bar still finds a row
    inside a category (`shownActionGroups` filters inner groups). A new action goes in a category, or the test lists it
    as reached by none.
  - **Two sorts of action** (`SearchDomain.isSetAction`): about a SET as such — the general ones, New / Duplicate /
    Delete, the bulk commands (`SET_ACTIONS`), an app setting's — and an element's OWN configuration (its title, where
    it stands, its settings). A set action is listed once, in the widest group it applies to; an own one in each
    element's group.
  - **The groups**: every element (the general actions, and the set actions of a kind every element is); each kind
    holding several but not all (its set actions); then each element in
    the list's order — its own configuration, **what says where it stands first** (`LEADING_ACTIONS`: a quota's target
    progression, a timer's or chrono's run, an alarm's state), then its title and the rest — with its kind's set
    actions when it is the only one of its kind.
  - **The added elements list is a Search window too** (user rule 2026-11-13: *"Make the 'added elements' list also a
    Search window."*; `SearchWindow`'s `addedList`, `AddedSearchRows`, `ADDED_LIST_SEARCH`, `AddedListSearchTest`). Under
    the section's head ("Added elements · n", its arrow), the very `SearchWindow`, its search section alone: its rows are
    the window's added elements in the order they were added, **named by the very rows a search lists** (anomaly
    2026-11-15, *"the added elements list is empty"*: the global root, which a "list of parents" lists, was added and
    `resolve` named nothing — it listed the tasks without the root; `SearchDomain.kindRows` is now the one row source of
    `results`, `resolve` and `ElementTree.pickable`), **drawn by the result rows' own code** (a task row with
    its path, percentage and sub-tree; any other with its arrow and children), its bar keeping those whose name answers
    it, its own ▾ and configuration, kept with the window under `<window>/added` (`Config.inside`). Each row has its
    drop button (off the list, never off the account). **A row's menu holds, where a result row's holds "add"**:
    "remove" (the selected rows), "remove the others", "show only its actions" (the row under the pointer) — a task
    row's after the task cell's own entries (`TaskCellMenuActions.extra`); "add" from a sub-tree's cells or an element's
    children adds to the window the list is drawn in. A double-click on a row opens it (it is added already); a task
    row's enters its rename, as a result row's. The rows open and the scroll stay the window's (`SearchSplits.expandedAdded`,
    its `added/` elements, `scrolls`), given to the list and told back (`addedListElements`, `withAddedListElements`).
    **One sub-tree of the two lists shows a selection of cells at a time**: the list reads the window's selection
    surface (`AddedSurface`). **Its rows are GIVEN to the one search, never listed beside it** (anomaly 2026-11-14,
    *"Sorting and filters from the ▾ of the added elements list do nothing"*; `SearchDomain.results`' `given`,
    `AddedListSearchTest`): the kinds checked, the bar, the filters and the sorting of its own ▾ are applied by the code
    that applies them to a searched list — the first copy filtered by the bar alone. As it opens it holds every kind and
    no sorting, so it is in the order added; no row offers to make an element. **Since 2026-11-29 nothing gives it its
    rows: its configuration does** (user rule: *"what is in the list only depends on its search configurations, which
    here would be: filter to only the rows that got added in window [window id]; sort on the date the user added it in
    window [window id]; activate the mode 'added elements list'"*; `SearchDomain.ADDED_LIST_DEFAULT`,
    `CategoryRowsAndAddedInTest`): **Added in window** (`Filters.addedIn`, "this window" = `ADDED_IN_THIS_WINDOW`, the
    window it stands in; or another window's frame id, read off its `WindowEntry.added`), **Sort by › when added to the
    window** (`SortKey.AddedOrder`, the default sort of any list asking "Added in window"), and **Added elements list**
    (`Config.addedListMode`: its row menu's remove / remove the others / show only its actions in place of "add"). Each
    can be turned off like any configuration: off, "Added in window" lets the list search the account. Any Search window
    may ask "Added in window". A list stored before reads the three (`SearchDomain.healedAddedList`, on
    `StoredConfig.addedListMode` absent).
  - **"Added in window › any window" asks what the windows are** (user request 2026-11-29, walked: *"those that appear in
    'added elements' list sections that are hidden but in an open window that doesn't have a tab in the system tray"*;
    `Filters.addedInWindows`, `AddedWindowTrait`, `AddedList.matches`, `CategoryRowsAndAddedInTest`): check boxes in its
    row — open / not open, with a tab in the window bar / without (a pop-up, the left-side menu, a window drawn inside
    another), its added elements shown / hidden (neither retracted to its arrow nor taken off). Two of one pair are
    either one; the pairs are all asked; none checked, every window. Each window says it in `App`'s one list
    (`SearchWindowState.tab`, `.addedShown`): a frame has its tab, its parts read off `App`'s `searchSplits`; a window
    drawn inside another says its parts as it registers (`RegisterEmbeddedSearch`'s `parts`); a ▾ window not changed
    reads as it opens (its added elements off). The window the list stands in is read only where it is what is asked.
  - **The actions section has its own added elements and its own actions over them** (user rule 2026-11-13, the use
    case *"right-click on the element with the 'list of parents' field and select 'add' … right-click on the background
    of the action section, select 'show the actions'"*; `AddedActionList`, `ACTIONS_SECTION_OWN`, `ActionSectionHost`,
    `ContextPairs`, `contextPairRows`, `ActionContextsTest`). A row of the section has the row menu ("add", "add and remove the
    others"): it is added to **the section's own list** (`Kind.Action` rows, by key; one whose row is gone is not
    listed), kept with the window under `<window>/actions` (`Config.inside`: its added rows, its own actions section's
    bar and open rows — the rows open in the section itself stay `Config.toggledActionRows`, two lists, two sets). The
    section has **no background menu of its own** (user rule 2026-11-21: *"The right-click menu of the background of the
    three sections of the search window must be only for the whole search window, even if the three sections are search
    windows themselves"*; `isSearchSection`): a right-click on its background, as on the added elements list's, is the
    whole window's. Holding added rows, it opens with its actions and added elements shown. **An added action has "Contexts and states"** (`AddedAction.ActionContexts`): the elements it acts
    on gathered by the state it has for them (`SearchDomain.actionContexts`, `actionStateOf`) — *"if the same state …
    is set the same for the task elements A, B and C, then the context element will have the values A, B and C, and the
    state element will be the exact 'list of parents' element the user would find in the action section of A, B or
    C"*: each context names its elements, and under it stands the action's own editor over them, so a change there is
    made for them all. **Each pair is two fields, "context" and "states"** (anomalies 2026-11-26, *"I don't see the field
    named context and the field named states … it doesn't open a little pop-up window B listing all the contexts in the
    search result section of B and all the selected contexts in added elements list section of B"*): the context field,
    clicked, opens pop-up window B (`PopupSearchField`, `SearchDomain.contextFieldConfig`) — every context in its results
    (`CONTEXT_KINDS`), the pair's contexts in its added elements; what B adds or removes is the pair's. The states field
    is the action's editor over the pair's contexts of the action's kind. **The contexts are EVERY element of the action's
    kind, the account's** (anomaly 2026-11-26, *"in 'Contexts and states' for the element 'Minimum Time', I must find the
    minimum time of all task elements. If the user never changed minimum time, then there will only be two pairs"*;
    `SearchDomain.actionContextPairs`, `ActionContextPairsTest`), never only the window's added ones: the largest group
    first, then the other groups — a task whose minimum time changed is a second pair, B of the first one task less.
    **No "no state" pair** (user 2026-12-09, *"This is a variable specific to timer elements, right? If one of the
    element selector row the user adds elements that are not timers, the parent row of those pairs of element-value
    should be red with an error message and a text explaining the problem in an info bubble"*, replacing rule
    2026-11-26's pair over every element of the other kinds): an element of another kind put in a pair turns the row
    red. Only an action about any element ("Parents", "Notes") lists the account's every element, off the UI thread once
    the state has settled (500 ms without a change). **No pair without contexts is listed** (anomaly 2026-11-27, *"the third
    contexts-states pair hasn't any context, so why is it appearing?"*): **the + at the end of the row listing the pairs**
    (user 2026-12-09, *"There should be a bin button for every pair, and a + button to add a new pair"*;
    `NEW_PAIR_BUTTON`; the row menu's "create a context-state" too) adds one, empty, last (`withNewPair`); B giving it
    contexts adds no other (`withPairValues`), and an element B adds to a pair is moved out of the one it was in. **Each
    pair ends on a 🗑** (`PAIR_BIN_BUTTON`, `withoutPair`): the pair holds nothing and is drawn no more, kept at its place
    so every later pair stays the one the account holds there; its elements are in no pair (the row red) until moved. An
    action about a set as such keeps its group's elements. A context field names its pair's contexts while few, else counts them
    by kind. **Each pair is a row of the actions section** (user rule 2026-11-26, *"it doesn't really seem to be real rows
    … there should be three rows, each with two children … when it can be rows it must be rows"*; `ActionListRow.sub`,
    `SubRowSpec`, `contextPairSpecs`): under the open "Contexts and states" row, a row per pair titled by every one of its contexts' names, none summarised (user 2026-11-26: *"give the list of
    all the contexts as the title"*, `SearchDomain.contextPairTitle`),
    its state beside, and under it a **"context"** row (the field opening B) and a **"states"** row (the action's
    editor). **A row whose controls are all it has carries them on itself**, after its title, with no arrow (user
    2026-11-26, *"Put the contexts selector field after 'contexts', instead of having to expand"*; `SubRow.inline`: a
    `SubRowSpec` with controls and no rows under it) — "context", "states", "state" alike; the list scrolls them (no page of twenty any more). **So are "State in each
    context", "Clicks and keys" and "Default presences"** (`SUB_ROW_ACTIONS`): a row per group of contexts, its state or
    nothing beside, with its "context" row (a link opening a Search window of them) and its "state" row (the control) or,
    for the presses, a row per press with what it does beside — none draws text of its own under its action row. **A change of a pair's contexts is a change of
    the account, written at once while it makes sense** (user rule 2026-11-27, *"If the user changes it, then it is … a
    question of what are the contexts of this pair, which are now changed. Of course if the change makes no sense (with a
    warning message in 'Contexts and states'), then the change is not saved when the 'Contexts and states' row is
    retracted or the window is closed"*, and *"Apply immediately"*; `SearchDomain.contextPairsOutcome`,
    `actionStateWrites`, `ContextPairsWriteTest`): every context moved into a pair is given that pair's state — what its
    elements held — through the commands the action's own editor writes with, and the account's pairs are then those. It
    makes no sense, the row red saying why and nothing written, while an element is in no pair or in two, one of
    another kind is in a pair, a new pair gathers elements holding different states, or the action's state cannot be
    given (one that shows the element; a category's rules; a formula). **The whole red row explains itself in its info
    bubble** (user 2026-12-09; `RowProblem`): why, and that while it is red nothing of the change is written — every element keeps
    its value before, which the app and the schedulers read.
    The pairs shown are set back to the account's whenever it changes, and are not kept past the row retracted. **Elements in no pair** (user rule 2026-11-26: one taken out of a pair's
    contexts in B): the "Contexts and states" row is drawn red, *"not complete: … in no context-state"* beside it
    (`ActionListRow.problem`, `SearchDomain.contextsInNoPair`), until a pair holds them again — the action's kind, and,
    (user 2026-12-09: no pair holds the elements of another kind). **Its rows' menus**: "copy path" (the
    titles of the rows it hangs from) and "collapse" (the open rows under it; greyed where none is) act on the section's
    rows; "deep copy" of any of its rows — "Contexts and states" and its pairs among them — shows, while hovered, the
    "Deep copy" rows an element's has but what only a task carries (user 2026-11-27, *"Shouldn't the deep copy open a
    window to select what kind of deep copy I want?"*; `SubRowDeepCopy`, the account's settings), and copies those rows,
    closed ones included, a tab further in per level, title " — " what stands beside, a pair's contexts' keys as its ids
    (`subRowsCopyText`); it is greyed on every other row of the section. **A list cut by a narrow section keeps its
    scrollbar at the shown right edge** (user 2026-11-26; `SideCut`, the result list's bar moved by the cut; the tree
    window's configuration column scrolls on its shown width). **The kind's
    elements are listed again only when what they are read from changes** (`SearchDomain.contextSourceOf`, their paths
    unread): listed on every state change with every other element besides, the editor held the UI thread 33 s of the
    release app's first 77 and no menu could be scrolled or opened (anomaly 2026-11-26). (A same-day
    attempt made the contexts the app's places and the state whether the action is listed there; rejected.) What tells two elements apart is read per action: "Parents" by the element's parents; an action
    about a set has one context; **an element's own configuration is read off the element** (anomaly 2026-11-14, *"groups
    elements only for 'Parents'"*; `ownActionState`): a title, an alarm's time, days, state, ring and alert, a timer's
    duration, a quota's amount, loop, restarts and resilience, a reminder's cadence, a category's name, rules and kind, a
    task's minimum time, resilience, schedule unit and text, a period's drawing — the elements holding the same value
    are one context. **What is not read there stays one context per element** (an action that shows the element itself:
    its run, its progression, its paths, its children, a log entry's text) — never two differing elements shown as
    one; a new action whose control shows a value is given its line there. An action row is no element of the account: no "Parents" of its own.
  - **Pairs of an element selector and a value selector are one mechanism; "Contexts and states" is one of them** (user
    rule 2026-12-09: *"In the action section of W, the value of V associated with an element E can be changed by the user
    in the action rows associated to E. A value selector row allows this, but if the user wants to apply this value to
    other elements at once, a button would show all pairs (element selector - value selector) of the app, starting with
    the pair involving E"*, and *"'Contexts and states' is just an example where the element selector selects contexts
    and the value selector selects states"*). **Every action row whose value is read off each element has an "every
    element's value" row in its right-click menu** (user 2026-12-16: *"Replace the point buttons by a right-click option (a row in the right-click menu)"*; `everyValueRow`, the action's row's and its controls' row's menu; `SearchDomain.hasValuePairs`: `ownActionState` reads it — never a per-action opt-in, so an
    action given its line there gets the row): clicked, the row opens and lists under its controls the action's pairs —
    exactly "Contexts and states"' (`rememberContextPairs`, `contextPairSpecs`, `contextPairsOutcome`: the same pairs, the
    same B, the same writes at once, the same red warning, the + and the bins) — **the pair holding
    the row's own elements first** (`actionContextPairs`' `first`), then the others by size. Pressed again
    it hides them; shown or not is view state. **Every value the user can change is covered** (user rule 2026-12-09, *"must
    be done for everything the user should be able to change, except maybe some exceptions … the user can change the title
    of several 'quota' elements this way"*): an action of a kind is read off the element (`ownActionState`) and given
    (`actionStateWrites`) — name, title, inputs, fulfilment and "Fulfilled by", a category's "progress only on", a period's
    notices and timeline switch, a workplace's title, OS and windows, a note's "Associated with" included — **or is named in
    `SearchDomain.NO_VALUE_ACTIONS` with why**: a command; "Start now" (it reads whether it can act); a form adding a rule
    of the user's (a total of time, a goal); what moves by itself (a quota's progress — a timer's or chrono's **run** is a value: its start button's two states, running or stopped — user 2026-12-10, *"The start button is a two state button"*; idle or paused is the reset button's, an action); the element's place in the tree and its
    relations to siblings (children, paths, relative priority, weights); what each place of a task holds (task cell
    categories); a chord (two shortcuts cannot share one); what is one for the account (the sleep schedule, the period
    combinations, the calendar's switches, a new task's defaults); what was recorded (history); a list of pairs itself. A
    new action in neither fails `EveryValueWritesTest`. **"Parents" and "Notes" are about any element and each element
    holds its own** (`ANY_ELEMENT_VALUE_ACTIONS`): their pairs gather every element of the account, listed and grouped off
    the UI thread once the state has settled,; moving an element into one gives it that pair's
    parents or notes. **An element is in one pair**: one added to a pair in B is taken out of the one it was in
    (`withPairValues`; user walk 2026-12-09, *"run every timer created earlier that day"*). **Any element is dated at its
    creation** (`SearchDomain.createdAt`, the earliest unit whose delta created it — `Delta.createdElements`, never
    stored): "Dated from", "Dated on", the date sort and its "Created" fact read it; a reminder has none (no unit records
    its list). No button either on a row under an action (a pair's own "states" row never offers its pairs again). **Every list of pairs is drawn through one shape** (`pairRowSpec`): a row
    titled by its elements, their shared value beside, its "context" row then its value rows — "Contexts and states", the
    button's, "State in each context", "Clicks and keys", "Default presences". Only "Contexts and states" and the button
    edit which elements a pair holds (B); the other three's "context" row is a link opening a Search window of them
    (`EveryValuePairsTest`).
    **A pair is listed closed, its title on one line** (user 2026-12-09, *"When shown, they must not be expanded by
    default, and only 1 line of height"*; *"Names, then a count"*): `SubRowSpec.closedByDefault` (the `closedParts` set
    then holds the rows OPENED), and its elements' names drawn as many whole as fit, then "and N more"
    (`SearchDomain.namesOnOneLine`, `NamesOnOneLine` measuring; every name stays in the context field and the deep copy).
    **A timer's "Run" is three rows** (user 2026-12-09, *"the row is on 3 lines when it could be 3 rows instead"*):
    Countdown (its buttons, `TimerRun`), Elapsed (`TimerElapsed`) and Ends (`TimerEnds`) — the two in
    `PART_ACTIONS`, never listed on their own, given through `NudgeTimerRemaining` — each line drawn by the Alarms window's
    own `TimerRowEditor` (`RunPart`, its countdown fields one text line tall), Elapsed and Ends with the button at their
    end (the countdown's two B stand beside its two buttons, in pop-ups: *B* below), its
    controls staying on the row while its pairs are listed under it (`SubRowSpec.inlineWithRows`). They REPLACE the run's
    three lines in the section (user 2026-12-10); a lateral-menu item made from "Run" still draws the whole run. A pair's
    "states" row acts on that pair's elements alone. A timer that never goes below zero cannot be given an elapsed time
    longer than its run, or an end already past: red, said why. **Every combination is checked, not a sample**
    (`EveryCombinationTest`): every value with pairs, every element moved into every other pair, read back there — or a
    red row said why. A value read as the scheduler reads it (a task's resilience: its
    effective values, not the stored map); an element holding another value with nothing written for it is red, never a
    pair that silently stays.
  - **B: an action for several elements at once** (user rule 2026-12-10, *"If the user wants to do an action for several
    elements at once, but it is not a value, a button B will show a single element selector as a child of the action
    row"*; *"I mean every action rows that do actions"*). **A value's B is its pairs** (above). **An action row that does
    something has B, the "on other elements" row of its right-click menu** (user 2026-12-16, *"Replace the point buttons by
    a right-click option"*: no B is ever a point or a button drawn on a row; `onOthersRow`, `RightClickRows`;
    `SearchDomain.SELECTOR_ACTIONS`, `hasElementSelector`: a command, a form adding a rule over its
    elements, a change of their parents or categories, a duplicate, a delete — and, user 2026-12-16 (*"Every input component
    allowing the user to trigger an action … has a right-click option"*), every action that is no value
    (`isValueAction`) unless `NO_SELECTOR_ACTIONS` names it with why ("New", one for the account, read-only…;
    `ValueGroupsTest` fails on an action in neither)): clicked, an
    **"elements" row** is listed under it (`ElementSelectorField`, the pair's "context" field: pop-up window B, the chosen
    elements in its added elements list; **its type filter is the action's kind, its creation row first** (user 2026-12-12:
    *"only show timer elements and a timer creation element"*; `elementSelectorConfig`), every kind where the action is
    about any element: a filter of its ▾, so another kind is chosen only once the user widens it), the row's own elements first, and **the row's own control then acts on every
    element of it** (*"the value changer applies to all the rows selected"*). **One of another kind turns the row red,
    said why in its bubble, and the row does nothing** (`SearchDomain.selectorProblem`), a menu's B row and a run's "Reset" row
    the same. **Every red row is one mechanism** (user 2026-12-12: *"the same code used everywhere, simply the logic of
    finding out if there is an error and the associated error message is specific to the context"*): a context gives a check
    answering a `RowProblem` (the warning, why, what happens meanwhile) and nothing else — `selectorProblem`,
    `contextPairsOutcome`, `FormulaCoherence.rowProblem` — carried by the row (`ActionListRow`, `SubRowSpec`, `MenuAction`,
    `SearchOptions`, `BRow`: `problem`) and drawn by `ui/RowProblems.kt` alone. Never a red text of its own beside a control.
    **A red row carries the buttons that solve it** (user 2026-12-16, *"The red row can also get buttons to solve the issue"*;
    `RowProblem.fixes`, `RowFix`): the check names what is wrong (`RowProblem.keys`: the elements of another kind), and
    the place holding the row's elements gives the fix (`withFix`), drawn after the warning by `ProblemText` and pressed
    as a control, never as the row: a selector's **"Take them out"** (the elements of another kind), pairs' **"Back to the
    account's values"**. A goal's incoherence has none yet: what solves it is an edit of a formula the app cannot guess.
    What is wrong with a text being typed stays under its field.
    **A row with several B shows them in pop-ups, never as children** (*"the countdown row of a timer which can have a
    resume and a reset button"*; `RunButtonB`, `BPopup`, `LocalRunButtonB` wrapping the timer's and chrono's run
    buttons, `RunButtonWithB`): each button's right-click menu has its B as a row, which opens the pop-up. The start button's B, its pairs — two values, running or stopped (`SearchDomain.runValueIntents`) — and the
    reset button's B, its "elements" row and **the "Reset" row acting on them** (*"the value changer row appears also in
    the pop-up window"*; `runResetIntents`). *"The three states variable is computed from two variables (the start and
    reset button)"*: idle, paused, running are no value of their own. **A field's menu of steps has B too**, one "on other
    elements" row before its steps (2026-12-10 it was a B on each step; user 2026-12-16 made B a menu row; `NudgeMenu`'s
    `others`, `NudgeOthers`): clicked, its "elements" row under it, every
    step then given to each element of it — a timer's countdown and elapsed fields, an alarm's time — where the field
    stands in an actions section (`LocalSelectorContext`); a form's field kept by its window until it saves, or one for
    the account, has none. No B on what a B shows (a pair's rows, the "elements" row). A selector's field is given a width
    of its own: the row's title keeps its room beside it. View state: shown or not, and the chosen elements, are not kept.
    `ElementSelectorTest`, `ElementSelectorSceneTest`.
    What is drawn in the section is inside it: its fields' windows are `<window>/actions/field:…`, its own actions
    section `<window>/actions/actions`.
  - **The section is a Search window whose results are actions** (user rule 2026-11-12: *"The action section is
    simply a Search window with the two other sections hidden, a header hidden, and the right-click menu giving the
    right-click menu of the Search window it is embedded in. All the actions are action elements, so they must be rows,
    some have children, but none are expanded by default."*; `ActionRowsTest`). Each group is a row whose children are
    its actions; each action a row whose children are its controls (`ActionRow`; a timer's or chrono's lowest one keeps
    its buttons on its title line). **Every row is closed by default**: what is kept is the rows toggled from that
    default (`Config.toggledActionRows`, `SearchDomain.isActionRowOpen`) — it replaced the retracted groups of
    2026-10-10 (`collapsedActionGroups`, read no more), which were open by default. "Show only its actions" opens the
    groups holding the element and closes the others, written as toggles. Three **search configurations** of the ▾ tree
    (General) lay it out, kept with the window: **Group by added elements** (`actionsGrouped`, on: the
    groups from the largest set of added elements to the smallest; off: one flat list of action rows, each naming its
    elements beside its title), **Expand the results** (`actionsExpanded`, off: on, the top rows open, never their
    children) and **Search sorts, hides nothing** (`actionSearchSortsOnly`, on: the behaviour below; off, the bar
    filters — an action listed only if it answers, a group while one of its actions or its own title does,
    `SearchDomain.shownActionGroups`). A right-click on its background is ITS OWN menu (it showed the enclosing window's until 2026-11-13 in the text only: the code always gave it its own).
  - **A row of an actions section can be PINNED** (user rule 2026-11-25: *"add the right-click option to pin the row. It
    expands the row, and whenever the list updates (change in the added elements list …), if the row is accessible via row
    expansion it will be expanded (as well as its ancestors) and the list will scroll so that the view is as high as
    possible with the pinned row at the top. Pinning a row unpins the previously pinned row of the list. It is preserved
    with the id of the window."*; `Config.pinnedActionRow`, `SearchDomain.actionRowPath`, `withPinnedActionRowOpen`,
    `withActionRowPinned`, `ActionSearchRows.onPin`, `SearchWindowEverywhereTest`). The row menu's "pin this row" /
    "unpin this row" (entry id `pin`, after "show only its actions"). The pinned row is an id ([ActionGroup.id] or
    `microGroupId`). **It follows its row into the group it moves to** (anomaly 2026-11-26, checked on the desktop: a
    second task added, the "Deep copy" rows moved from the task's group to the group of both, and the pin opened
    nothing; `SearchDomain.followedActionRow`): the same action, or the same tagged group, in a group of the same sort,
    pinned from then on under its new id. A group of elements pinned is about them and follows nowhere. Where nothing
    lists it, nothing moves. **Pinned from its menu, the row is opened, never scrolled** (anomaly 2026-11-26: the scroll
    took the row from under its open menu, which was placed afresh on its first entry, "add", and the row lost its
    selection): the scroll is for a change of the added elements and the window opening. **A menu's entry renamed is no
    new question** (same anomaly, its root, checked on the desktop: "pin this row" turned to "unpin this row", the "Listed
    from" holding the entries' names changed, and the menu started over on "add"; `SearchWindow`'s `questionFilters`): where
    the rows come from is what restarts a window's selection, not what they are called. **The rows a pin opened close
    again at the next change of the added elements once no pin needs them** (anomaly 2026-11-26: *"I unpinned the row,
    but it is still open when the added elements is different"*; `Config.pinOpenedRows`, `withPinOpeningsUndone`) — never
    a row opened by hand. The scroll is the section's reveal (the
    row at the very top, its parent just out of view). Kept with the window's configuration, so with its id.
  - **A row is pinned while the added elements answer a condition, and unpinned once they no longer do** (user
    2026-12-09: *"there should be an action to define if an action row should be pinned by default when the added elements
    list check a condition, and unpinned when not. For example, by default, when the added elements list is empty and the
    user clicks on an md row in the search result section, the action section has the text row pinned"*; `Config.pinWhen`,
    `Setting.PinWhen` "Pinned by the added elements", `SearchDomain.withConditionalPins`, `PinWhenTest`).
    A search configuration, so a context's default and set in the window's ▾ as in the actions section's: rules "[1, 2, 3
    or any] [type] pins [action]", read against the added elements as shown (the selected rows among them) as the window
    opens and at each change of them. The first rule that holds pins its action wherever its row stands (`actionPin`, the
    pin then the ordinary one above); where none holds, a pin a rule set is dropped and the rows it opened close as any
    pin's. A pin by hand of anything else stays. **Every context's default: one md element pins its "Text".**
  - **The deep copy window is a group of rows** (user rule 2026-11-25: *"Transform the deep copy window into a search
    window where every action is a row"*; `SearchDomain.DEEP_COPY_ACTIONS`, `ActionGroup.tag`, `DeepCopyActionEditor`).
    In the group of the added tasks, a "Deep copy" group inside it holds one row per control the window had: Maximum
    depth, Copy the entire sub-tree, the "what a copy carries" switches — **"Copy the titles"** among them (user 2026-11-27,
    *"all the tree with only the id for each node"*; `CopyOptions.includeTitles`, `SchedulerState.copyIncludeTitles`: off, a
    node with an id is its id alone, a task its id reference, a row standing for none keeping its title) — Exclude tasks with title, Copied down to,
    Copy to the clipboard, Reset. They are the account's settings, written as changed (one History Unit per stretch,
    `DEEP_COPY_SETTINGS`). A row's menu "deep copy" opens a Search window on the selection's tasks with that group pinned
    (`App.openDeepCopySearch`). **The account's weight table and relative priority open the same way** — a Search window
    on a task of the sub-list / the cell's task, its "Priority weights" / "Relative priority" row pinned
    (`openWeightSearch`, `openRelativeSearch`, `SearchDomain.actionRowId`). The default sub-tree's keep their windows: a
    Search window acts on the account's tree.
  - **The section has a SEARCH BAR, which sorts the actions inside each group and moves no group** (user rule
    2026-10-11: *"The actions are separated into macro groups (for each set of elements the actions will apply to)
    and micro groups ('add to calendar' actions, 'Combinations' actions (for periods), etc…). The search bar sorts
    the micro groups by the matching of the micro group titles, but doesn't sort the macro groups."*;
    `Config.actionSearch`, `SearchDomain.actionSearchRank`, `sortedByActionSearch`, `SearchAddedElementsTest`). A
    macro group is an `ActionGroup`; a micro group is one action under its title, with whatever its editor holds.
    **Every action is a micro group, and every micro group's title is drawn the same** (user rule 2026-10-11: *"give
    to every micro group the same typo … right now Configuration is bold, but not Add to the calendar … Put them all
    in micro groups. A micro group can have only one action."*; `MicroGroupTitle`): the title on its own line, the
    editor under it — no action sits beside its label any more (`STACKED_ACTIONS` is gone) — and the group inside a
    group of elements (a kind's default configuration) takes that same title style.
    The ones whose title answers the bar come first, the best answer first (the same words, starts with, contains,
    holds every word); then the ones ANY OTHER TEXT of which answers it (user rule 2026-10-11: *"sort the micro groups
    with any text, not just the title … But only the microgroup are sorted, not inside the microgroups"* — a button,
    a field's label, a note: `SearchDomain.actionSearchWords`, kept beside the titles, so an editor that gains a
    button gains its word there; not the account's own texts — element names, field values); the rest follow in the
    order they stood in. Nothing inside an action is reordered. **It hides nothing** — that is the configurations
    window's filter, `Config.actionQuery`, a different field. Opened by the calendar's "add…", the bar holds "add
    to calendar" (`CALENDAR_ADD_ACTION_SEARCH`, in `calendarAddConfig` and where "add…" re-points an open window).
    Local view state (`actionSearch` in the stored configuration, absent = empty).
  - **The contents of the added elements holding the bar's text come first** (user rule 2026-11-02: *"If the word is
    not showing on the text displayed in the cells of the search result list, I click 'select all' and 'add', then
    write it in the search bar of the action section. There, the first elements must be the contents of each added
    element, with the word highlighted."*; `SearchDomain.actionGroups` with the logs, `contentActionOf`,
    `ClaudeLogsTest`). The one exception to "moves no group": each element holding every term (the logs' match,
    `ClaudeLogSearch`) has a group of its own before all the others (`ActionGroup.contents`), in the list's order, holding
    the action that shows its content, which leaves its element's group for as long — moved, not doubled, and the
    others stand as they stood. A kind whose search reads more than its row shows gains its action in `contentActionOf`;
    today that is the three logs kinds alone. **One group per element, never one for them all.** The section was a
    `LazyColumn` by group: as a plain column, 500 added entries of 3 KB, all open, held the UI 2 s per keystroke. Since
    2026-11-12 every row is closed by default (a title), and the section is a plain column again so that its scrollbar is
    exact (below); what an OPEN row holds is laid out with it, so nothing that can be long may share a group still.
  - **"Add to the calendar"'s end has a button called "Default" where the added elements have a length of their
    own** (user rule 2026-10-11: *"If the added elements list is only a 15min screen break, then add a default button
    next to the 'ends' field to set it to 15 minutes"*; widened 2026-10-14: *"for a timer element […] a button named
    'default' to set the end of the block at 3 seconds after the start if the sound is set to 3 seconds. […] Find as
    many elements as possible where it is relevant"*; `SearchDomain.placementDefaultLength` over `elementOwnLength`,
    `CalendarPlacementEditor`): a 5- or 15-minute screen break's length (a 20-second one is shorter than the shortest
    block the calendar lays, so none), a task's minimum execution time, the Sleep schedule's sleep time for "sleep" and
    its period's length for "before bed", an alarm's and a timer's ring sound (`soundSeconds`; a silent one has none).
    Several added elements get it when every one has a length and they all agree. Always labelled "Default"; beside the
    length, and beside the day-and-time when the end is stated that way. The length field here offers SECONDS too
    (to the second); a quota's length field does not (`QuotaDomain.QUOTA_LENGTH_UNITS`).
    **A screen break longer than its name implies cannot be laid where it reaches past now**
    (`placementBreakViolation`: *"spans over more than 15 minutes and has a part in the future part of the
    timeline"*): "Add" is off and the line under it says why. Wholly behind the line it is history rewritten, and
    allowed; shorter than its name is not what the rule refuses.
  - **"Blocks on the calendar" lists the blocks and edits them IN PLACE** (user rule 2026-10-11: *"replace the
    current button with a drop-down list showing all the blocks (with check boxes and a select all). When the user
    clicks on one, it is added under 'Blocks on the calendar' as two fields (start and end date/time). The user can
    edit them, which updates the calendar. A remove button allows the user to remove all the blocks displayed
    here."*; `CalendarBlocksEditor`, `SearchDomain.blocksOfAdded`, `blockEditIntent`, `blockRemoveIntents`). The
    drop-down is the app's one check-box list over the blocks the added elements have on the calendar
    (`calendarBlocks`: what a hand placed). A checked block stands under it with its start and end; an edit goes at
    once through the block's own intent — the one a drag of it commits (`UpdateTaskPanel`, the tag's element save,
    `calendarRingMoveIntent`) — so it is a History Unit like a drag. A tag and a ring are an instant (one
    day-and-time); an isolated ring keeps its day. **"Remove" takes the blocks shown OFF THE CALENDAR**: panels and
    tags removed in one unit, an isolated ring's row deleted, a timer no longer a block (it goes on running). Which
    blocks are checked is `Config.pickedBlocks` (local view state). The "Search the blocks" button it replaced is
    gone from the action; `blocksSearchConfig` and the handler behind it remain for whoever still opens that search.
    - **A PATTERN's occurrences are listed too, over a stretch that grows as the list is scrolled** (anomaly
      2026-10-11: *"In the Sleep period actions … I see only one block. Since it is a pattern that repeats
      infinitely, they must not all showing in the drop-down list, but more must show as the user scrolls down"*;
      `SearchDomain.patternBlocks`, `CheckBoxDropDown`'s `onNearEnd`): the nights of the Sleep schedule and its
      periods before bed (`CalendarBlock.derivedKind`), and the later occurrences of a panel the user made repeat —
      from today on, thirty days at a time, each scroll to the bottom of the list bringing thirty more (up to three
      years). Until then only what a hand had placed was listed, so a schedule showed the one night ever dragged.
      **Touched, an occurrence leaves its pattern**: edited it is `PlaceDerivedPeriod` (a night) or the repeating
      panel's exception, and stays listed under the id the edit gives it (`blockIdAfterEdit`); removed, the schedule
      skips that night (`SetSleepSchedule`) or the pattern that occurrence. NOT listed: an alarm's daily rings and a
      reminder's future tags, which repeat too.
    - **A row reads where its block IS, also while it is held and after a release that renames it** (anomaly
      2026-10-11: *"The date/time of the start/end of a block doesn't update as it gets changed in the calendar"*).
      While a block is held on the calendar nothing is saved, so the fields read the hand's span
      (`CalendarElementDrag.heldInCalendar`, or the button's `blocks` + `deltaMillis`). And a release can give the
      block another id — a night dragged out of the Sleep schedule, an occurrence out of its pattern, several
      panels committed as one — so the checked set FOLLOWS it (`SearchDomain.pickedBlocksFollowing`: a checked block
      gone at the very change a block of the same element appears is that block, moved).
    - **A rule's period reads the span the calendar DRAWS it over** (anomaly 2026-10-11: *"I still have the Sleep
      block starting today at 5:15, even though in the calendar it starts at now line"*;
      `SearchDomain.blockDrawnSpan`). Cut in several pieces it reads from the first to the last, and an edit of one
      field keeps the DRAWN value of the other. The
      schedule gives tonight's window its whole span, and the calendar cuts it where the line is at a screen
      (`calendar.md`); the row and the list entry of a night or a period before bed take the drawn span where the
      calendar shows the block, the rule's span off the days it shows. Its edit still names the occurrence by the
      rule's span (`PlaceDerivedPeriod`'s "from").
    - **The drag is a button of this action** (user rule 2026-10-11: *"remove the 'Drag on the calendar'. Add a
      button 'drag on the calendar' next to the 'remove' button, which allows the user to drag every block selected
      and shown"*; `HeldDragButton`, the one held-button implementation): held, the checked blocks follow the pointer
      over the calendar. Only blocks on the days the calendar SHOWS can be held — they are taken as the calendar
      draws them — and the section says so where some are not. `AddedAction.DragOnCalendar` is no longer listed
      (`RETIRED_ACTIONS`) but stays in the enum: a lateral-menu item made from it earlier still draws its editor.
  - **Each group has its expansion arrow** (user rule 2026-10-10; `ActionGroupBlock`, the sections' own
    `SectionArrow`): retracted, a group is its heading alone — its inner default configuration with it, which has an
    arrow of its own when the group is open. What is retracted is the Search window's configuration
    (`Config.collapsedActionGroups`, by `ActionGroup.id`: the element, the kind, "all", a kind's default — local view
    state like the rest of it, absent from an older stored configuration = all open), and an id the section no
    longer lists is dropped at the next press (`withActionGroupToggled`).
  - **One added element is ONE group**: its own configuration, then its kind's buttons ("New"…), then the general
    actions — **without "Remove all"** (*"it can be done by clicking on the cross"*) and without "Open each".
  - **The group of several elements of a kind also holds ONE FIELD FOR ALL OF THEM, and the kind's DEFAULT
    CONFIGURATION** (user, the same day: *"the first group should have the configurations for the default
    configurations of the quota elements. There must also be a title field to rename every added quota elements at
    the same time, among other things"*): after its set actions, every own action that is one field over the elements
    it is given (all but `PER_ELEMENT_ACTIONS` — what is drawn a block per element, or names one); then, under a
    smaller heading inside the group, the editors of what a new element starts with (`ActionGroup.inner`, drawn over
    the kind's creation row, which is what they read the default through) — unless that creation row is added, which
    then has its own group. A field stands once per group it is in; typing sessions are named after the elements
    they write, so two fields typed one after the other are two History Units.
  - **Every input among an action row's controls offers the row's right-click rows** (user 2026-12-16, *"Every input
    component allowing the user to directly change the value of a variable … has a right-click option"*): the actions
    section gives them around the controls (`LocalOthersRows`), read by every input with a menu of its own — a field's
    steps (`NudgeMenu`), a text field's menu (`OwnWindowContextMenuRepresentation`). **A timer's countdown fields are
    three values** (`TimerCountdownHours/Minutes/Seconds`, `countdownActionOf`, parts of its run): each field's
    right-click has its "every element's value", and clicked, the pairs of that field are listed under the countdown row,
    one field's at a time; a countdown typed below zero cannot be given to one above it (red, said why).
  - **Several timers have ONE countdown** (user 2026-12-16, *"in the group that involves the three timers, if one of the
    timers has a different minute count, the minute field is empty there"*; `GroupCountdown`): their run is no longer
    per element; first under "Run", each field their shared value or empty, typed or stepped on them all, its start/pause
    and reset on them all.
  - **Elements sharing a value make a group** (*"If timer A and B suddenly share the same minute count but not timer C,
    and there was no group involving only timer A and B, then this group is created"*; `SearchDomain.valueGroups`,
    `ActionGroup.shares`): of a kind with three or more added elements, each set of two or more sharing a value the
    rest do not, unless that set is a group already, its title saying what they share. Read in the account the section
    shows (`ActionsSource`'s `values`), again each second while one of the added timers runs (display-only); a value
    read to the second (`NO_VALUE_GROUP_ACTIONS`) makes none.
- **A group's title field** (user rule 2026-10-02; it was "the groups are listed by REACH, and a group has ONE title field"). A group is
  the set of added elements its actions apply to ("Every element", then one per kind); the top right section and the
  window of them all list them by how many that is, the most first (`SearchDomain.sortedByReach`, stable — ties keep
  `addedActions`' order). "Title" (`AddedAction.AlarmTitle` / `TimerTitle` / `ChronoTitle` / `ReminderTitle`,
  `SharedTitleField`) shows the title every added element of the kind shares, else nothing
  (`addedTitles` → `sharedTitle`, the STORED title); typing writes it to all of them at each keystroke through the
  list's own intent (`AddedCommand.Titles`, one `editKey` per typing session, so one History Unit); **Escape gives
  each back the title it had when the typing began**, and ends the session, as does the field losing the focus.

#### An element's own rows

`docs/general/window_row.md` § *Elements*; 2026-12-29; `ElementsCustomizedTest`.

- **An element's action rows are laid out from their own right-click menu** (`ElementActionRows`): "hide this row" (a category's: all
  of its rows), "move this row up" / "down", "show the hidden rows". Kept per element, read in one place
  (`SearchDomain.shownActionGroups`, its `laidOut`). A row of several elements is hidden where all of them hide it. The row a window is
  pinned on is always shown, and a row the order does not name stays after the one it follows by default: a new action is never lost.
- **"Lists of elements"** (`ElementTitledLists`, `ElementLists`, `ElementListsTest`, 2026-12-30: *"any lists of elements with any title"*):
  as many as the user makes on any element, each a title and the elements put in it, given to other elements by their pairs. What they mean is
  the user's: nothing in the app reads them.
- **"Elements in this category"** lists what has the element as a category and edits it (`ElementCategories.membersOf`,
  `SetCategoryMembers`), a category object or any other element; it writes what "All its categories" of those elements writes.
- **"Priority"** (`ElementPriorities`) is any element's that is no task: stated, or an equal part of what its categories have left, 0 under
  none. Nothing the scheduler reads. "Timers" lists the timers associated with the element, and makes one of its own (`AddTimerTo`).
- **An arrow's pop-up lists what the category DAG has under the row in any window**, not only one laid out as that DAG
  (`expandedPopupConfig`, `underTreeRoot`); an element that is nobody's category shows its own children.
- **A "New …" row selected is shown in the added elements as any other**, faint. "Types" rows alone are not: they stand for no element.

#### One field for all of a kind

- **NO KIND'S GROUP HAS AN EDITOR PER ELEMENT WHERE ONE FIELD CAN SAY IT FOR ALL** (user rule 2026-10-02, *"don't do
  that just for alarms"*). The timers', chronos' and reminders' "Edit" (the Alarms window's rows / the reminder editor,
  embedded once per added element) are gone like the alarms': **timers** — Duration, Rings for, Below zero, Alert
  (`AddedCommand.TimersEdit`, one `SetTimers`), beside Title and Run; **chronos** — Title and Run; **reminders** —
  Every (the formula field + the unit, `withReminderEvery`: the reminder editor's own arithmetic), Time, Constrained
  in (ONE picker over all of them: `AddedActionHandlers.onEditReminderConstraint`, the constraint window's subject
  being their ids joined), Alert (`AddedCommand.RemindersEdit`, one `SetChores`). Text fields are `SharedTextField`
  (the shared value else empty; every parsing keystroke to all; Escape restores each). **Every such kind has its bin**
  (`AddedCommand.Delete(kind)`: alarms, timers, chronos, reminders as one list edit, categories by `DeleteCategory`);
  what it deleted leaves the added list. **Categories** — Name (a name is unique, so the
  field is the ONE added category's and is greyed with several), Rules (ONE list, a row per scope:
  `CategoryRules.sharedRuleRows` — the share they all give it else empty, a typed share written to every one, the bin
  taking it off every one that has it), Add a rule (one scope + share, given to each), Share of its sub-list, Delete;
  `CategoryEditor` remains only as the default sub-tree's category window. **Periods** — Combinations is ONE list of
  every rule naming an added period, each once (`PeriodCombinationsSection(kinds)`). The one thing still listed per
  element is a task's **Paths**: the places a task stands in are that task's own, with nothing two tasks could share.
- **The alarm group has NO editor per alarm** (anomaly 2026-10-02: *"one field for all the alarms at once — that's
  the point of adding several"*). `AddedAction.AlarmEdit` (the Alarms window's rows embedded, one per added alarm) is
  gone; each setting is an action of its own over every added alarm, written as ONE `SetAlarms`
  (`AddedCommand.AlarmsEdit`): **Time** and **Rings for** (`SharedAlarmTextField`: the shared value else empty,
  every parsing keystroke written to all, Escape restores each), **Days** (a day is lit when every alarm rings on
  it; `withDaysChange` — never leaving an alarm with no day), **Repeat** and **State** (lit when shared), **Alert**
  (`sharedAlert` shows a channel on only when all have it; `withAlertChange` writes only what was pressed), and
  **Delete** — the bin (`AddedAction.AlarmDelete`, `AddedCommand.Delete`): every added alarm off the account
  in one `SetAlarms` (a History Unit), and off the added list; the other kinds follow (above).
- **A cell of a drawing's TOP-LEVEL list has NO render-via** (anomaly 2026-10-07;
  `SchedulerDomain.resolveSelectionRenderVia`, `SearchWindowTest`): the first check there, before the prior
  selection is asked, is `parentListId == state.rootListId -> null`. A Search sub-tree is the tree re-rooted at a
  task's sub-list (`projectSearchSubtree`) and draws that list's cells under no via; the resolver named the list's
  parent cell — the result row's own, an ordinary selectable cell, where the tree's is the root cell and so no via —
  and the selection and the edit session then pointed at an occurrence nothing draws: a first-level cell of an
  expanded row took the press, showed no selection and never entered Edit Mode, while every deeper cell worked.

#### Rows and the added list

- **A result row gives its room to the PATH** (user rule 2026-10-07: "there is so much space, but the paths section is
  shrinked because it lacks space"): the kind section is as wide as the widest kind the list HOLDS
  (`rememberKindSectionWidth`, never above the old fixed 104 dp — a list of tasks alone left a hundred pixels blank
  after "task"), and a result row's percentage, minimum time and categories are only as wide as what they show
  (`LocalTightRowColumns`, read by the cells themselves so the row stays the tree's one drawing). The tree, and a
  result row's own SUB-TREE, keep the full columns: there every row lines up under the one above.
- **ONE surface of the Search window shows a selection at a time** (anomaly 2026-10-07; `SearchWindow`'s
  `selectionSurface`): a sub-tree's selection is the state's (`searchSelection`, ONE for every sub-tree) and a row's
  is the window's own, so a press on a cell and then on its row left both drawn. The window names the sub-tree the
  last gesture went to (`"result/<task>"`, `"added/<task>"`; taken on the GESTURE — `SearchSubtree.onTakeSelection` —
  and on the focus, since a sub-tree that already holds the keyboard gains none); only that sub-tree is given the
  selection to draw (`showSelection`), the rows of its list draw none meanwhile, and a row selected — a press, the
  keyboard, a new question — takes it back. Sticky: a press in another window changes nothing. Drawing only: the
  stored selections and their history units are untouched. **The actions section is a surface too** (anomaly
  2026-11-16, *"two rows selected, one in the search result list, one in the action section"*;
  `LocalSectionTakesSelection`, `OneSelectionInSearchWindowTest`): a row the user selects in it names `"section/"`,
  and its "Children" sub-trees `"actions/<task>"`; the result rows then draw no selection, main or Ctrl/Shift — but
  stay selected, so what they list in the added elements and the actions stays (user rule 2026-11-15).
- **A task element of the ADDED list expands as a result row does** (user rule 2026-10-07): its expansion arrow
  (`TaskSheetExpandArrow`) and, expanded, the same `SearchSubtree` — the tree's own view over the task's sub-list.
  Which rows are expanded is kept with the window's sections (`SearchSplits.expandedResults`, `expandedAdded`, the
  `WindowSections` row, 2026-10-31): not in the configuration, so opening a row is no History Unit and no menu button
  loses its window. The sub-tree's selection and edit session are the Search
  sub-trees' shared ones (`projectSearchSubtree`).
- **The task tree's pinned parent row applies in the result list and in the added list** (user rule 2026-10-07; § *The
  pinned parent row*). Two halves of ONE rule, the direct parent of what shows under the top band:
  `pinnedItemIndex` reads the list's layout and the list draws the HEAD of the expanded element whose sub-tree shows
  there once its own row left the top (the result list's is the row's own drawing, `SearchTaskRow(headOnly)` — never
  in Edit Mode, and a press on it scrolls its real row back); and the sub-tree, a `TaskTreeView` inside a list that
  scrolls, reckons ITS pinned row from where the list cuts it (`clipTopWindowY`) and tells the list when it pins a
  deeper parent (`onPinnedParent`), which then pins nothing over it. **A press on the pinned copy scrolls the list
  UP to its real row, as in the tree** (user rule 2026-10-07): an element's own copy by the list's one reveal (§ *A list
  holds still*) — at the root of the list it lands at the very top, with no parent to leave a band for — and a sub-tree's copy
  through the tree's own reveal, which leaves one row's band above for the row's parent and hands the list what its
  own scroll could not give (`TaskTreeView.scrollOuterBy`). **Where a revealed row must land depends on whose child
  it is** (anomaly 2026-10-07): a row with a parent IN the sub-tree lands under one row's band of the tree, at the
  top the user sees (the list's cut, else the sub-tree's own); a FIRST-LEVEL row hangs under the LIST's row, so it
  lands under that row's band where the list pins it (`outerBandPx` — the result row is taller than a tree row, and
  the tree's band left the cell a few pixels under the pinned copy) and right at the sub-tree's top where the list's
  row is still in view — never under a band for a parent the sub-tree does not have. **The two scrolls run
  together**: one after the other, the row came up in two movements.
  **An added task element's arrow sits on its task's colour**, as every tree row's does (`taskColors`).
- **A cell of an expanded row's sub-tree has "add" and "add and remove the others" on its menu** (user rule
  2026-10-07; `TaskTreeView.onAddTasks` -> `CellListSection`'s `TaskCellMenuActions.onAdd` / `onAddReplacing`): the
  right-clicked cell's task, or the block's when it lands inside a multi-selection (`contextMenuCopyTargets`, as
  "copy task id" reads it), into the window's added elements (`addKeys`); a placeholder holds none. Null in the
  account's tree: no such entries there.
- **The added elements are SELECTED like the result rows, and their right-click menu acts on the selection** (user
  rules 2026-10-02 / 2026-10-03): `ClickSelection` again (a click selects one row, Ctrl+click adds or takes one,
  Shift+click the range from the anchor; the last one clicked wears the thick outline), Compose-only, and a right-click
  selects its row alone unless it is already selected. The menu: **"remove"** (`SearchDomain.removing`) and **"remove
  the others"** (`keepingOnly`) — off the list, never off the account; the second is not offered once the selection is
  all the list holds. The row's ✕ and double-click are unchanged.

#### Other kinds, and the configuration windows

- **"app setting" is a kind too** (`Kind.AppSetting`, user spec 2026-10-02): one row per `SearchDomain.AppSettingEntry`
  — "Sound setting" is the first — added and opened like any element (its row opens the Search window holding it
  alone), and its controls are ACTIONS on the added elements: "Global volume" (`AddedAction.SoundVolume`) is a slider
  over `SchedulerState.soundVolume`, enabled while the sound setting is added, written on release
  (`SchedulerIntent.SetSoundVolume` — a setting: persisted, synced, one History Unit per drag). The engine mirrors it to
  `platform/AppVolume`, which the players read: the desktop voice and ring scale their own 16-bit samples
  (`scaledPcm16Le`, never the shared tone cycle), the phone sets the track's and the synthesizer's volume. A new
  setting is one more `AppSettingEntry` and its actions — never a window of its own.
- **The element edit windows' sections are actions** (2026-10-01): a period's drawing (one drop-down over every added
  period), combinations (each period's own section), "Search its tasks" (`resilienceSearchConfig`) and Delete (the
  account's own periods only); a category's "Name and rules" (`CategoryEditor`); a task's "Paths" (each place, ✕ but
  on its last).
- **"creation" is a kind too** (`Kind.Creation`, user spec 2026-09-26): one row per kind the user makes
  (`SearchDomain.CREATABLE` — not history units, task relations or shortcuts). Opening it (double-click, Enter,
  right-click) makes one through the SAME path that kind's own "+ New …" uses — the account's default
  configuration, the same intents (`App.createElement`) — and opens its window; never a second way to build an
  element. A new task is the top level's placeholder named ("New task", `CreateTask`) and opens in its edit window;
  a new window is a Search window of the window TYPES (`WINDOW_TYPES_CONFIG`).
- **The window rows may be one per window TYPE** (`Filters.windowDuplicates` = hidden, "Duplicates" in the
  Configuration Search window). A type is a per-object window's `ObjectWindowKey.Kind` — so the default timer's
  window is not a timer's — a lateral-menu window's kind (its copies included), else the frame id's base; every
  per-object type is listed even with no window of it (`WindowEntry.placeholder`, never listed as a window). A type
  row reads open when any window of it is, minimized when every one is, and opens one of its windows, else the
  type itself when it needs no object.
- **The Configuration Search window lists EVERY configuration of the Search window, drawn the way that window
  draws it** — the type selector is the same field with a drop-down (`KindsDropDown`), and the Search window's
  Reset is a setting of its own (`Setting.ResetSearch`, "Reset"), distinct from the Configuration
  Search window's own Reset in its top section.
- **The Search window's Reset goes back to the configuration it OPENED with, then cancels it all** (user rule
  2026-10-02, `SearchDomain.resetConfig` — the one rule for the window's button and the `ResetSearch` setting): while
  the configuration differs from the opening one, a click restores that one WHOLE (text, types, filters, sorts, added
  elements — the calendar's "edit…" list comes back); when it does not, a click cancels the whole configuration
  (`CLEARED_CONFIG`: NO FILTER — every kind checked so every element is shown, no text, nothing added; user rule
  2026-10-15), so the next click brings the opening one back; greyed when that changes nothing. Not the default
  `Config()`, which checks the tasks alone (anomaly 2026-10-15: the History
  Search button's window, reset as it opened, went to "tasks only", and no click brought its history units back). The opening configuration is `App`'s `searchOpenedConfigs` (Compose-only): what the
  window's row held when it opened (`openNewWindow`, a ⧉ copy), re-taken when the calendar's "add…"/"edit…" moves an
  existing window to a new right-click, and — for a window still open at a restart — what it held then.
- **The configuration windows' Reset (`ResetButton`) clears ITS OWN search field and types**, and never touches the
  Search window's configuration it lists.
- **The settings sections are COMPACT, and shrinking one hides its content** (user rule 2026-10-06): the
  Configuration Search window, the Added elements configurations window and the actions section are drawn inside
  `CompactFields` (`ui/CompactSection.kt`). There the app's one text field is one task cell tall
  (`CompactTextField`, behind the same `OutlinedTextField` every window calls — never a Material field imported by
  name), and a drop-down face or a button is as tall (`fieldFaceVerticalPadding`, `buttonVerticalPadding`): a new
  control beside a field reads those, never a padding of its own. The content is laid out at
  `COMPACT_SECTION_MIN_WIDTH` at least and cut at the section's edge (`keepsWidthAbove`), and a button, a chip, a
  setting's name and an explanation (`NoteText`) are ONE line — a text that wraps makes the section taller as it
  is narrowed, which is the anomaly. **The search section's HEADER is one of them too** (user rule 2026-10-07): the
  section's padding is the actions section's. The result list under it is not: its rows are the tree's.
- **The search section's header is the bar alone, and at its right a downward arrow** (user rule 2026-11-04, replacing
  the kinds' drop-down, Reset and "All configurations"; `ConfigurationTreeArrow`, `SearchDomain.configurationTree`,
  `ConfigurationTreeTest`). Hovered (pressed, without a pointer), it opens the **configurations tree** in a pop-up, an
  end node being the configuration itself with its control (the configurations window's `SettingEditor`). **A category
  hovered reveals its children in a pop-up of their own**, hung from its row at its left, else its right, else below,
  else above (`MenuSide.SUBMENU` (gone 2026-12-18: `placeByGeneralMd`)) — over its grandparents' pop-ups if that is where the room is: **no pop-up moves or
  changes size when a child opens** (user rule 2026-11-04; it was one window of columns, which grew and moved).
  **It vanishes once the pointer has left the arrow, the pop-up and all of its descendants** (user rule 2026-11-04,
  `MenuHoverTracker`, `MenuHoverTrackerTest`): each part reports the pointer entering and leaving it (`reportsHover`),
  a menu opened from inside one included (the desktop's menu surface reports to `LocalMenuHover`, so a drop-down of a
  configuration's control holds it), and a part gone with the pointer over it counts as left. A grace of
  `GRACE_MILLIS` covers the crossing from one part to the next; it is one wait per leaving, never a poll. Opened by a
  press, where there is no hover, it closes as a menu does. **Every configuration is in it**: a change made anywhere
  a configuration is set — the tree, the configurations window, the bar — is stamped with its time
  (`SearchDomain.withChanged`).
- **ONE CODE FOR THE SEARCH BAR** (user rule 2026-11-14: *"There must be only one code for the search bar"*;
  `SearchBar` in `CompactSection.kt`, `OneTextFieldTest`). Every field the user types in to find something in a list
  under it is `SearchBar`: one task cell tall wherever it stands, named by its label in grey while empty, its cross at
  its right end (`SearchBarCross`), Escape handing back what it held (`revertsOnEscape`) — the Search window's, every
  ▾ pop-up's, the two configuration windows', the added search bars, the notification filter's, the task picker's, a
  field that opens a Search window (`PopupSearchField`), the task link window's. What differs from one to the next is
  its modifier alone (width, focus, the keys it gives a meaning), `cross = false` until a field's window is open, and
  `escapeReverts = false` where Escape closes what the bar stands in. A task cell that is its rectangle's bar draws the
  cross itself. **No file names Material's `OutlinedTextField`** but
  `EnterLeavesField.kt`, the app's own field (anomaly 2026-11-14: the ▾ pop-up's bar did, and was a taller field with
  no cross); it takes `keyboardActions`, so none needs to.
- **EVERY CONFIGURATION OF THE ▾ TREE IS ROWS OF ONE HEIGHT** (user rule 2026-11-14: *"I want every element has rows
  with the same height"*; `ConfigurationLeafRow`, `treeColumnWidth` / `treePopupWidth`, `SettingRowHeightTest`). A
  configuration is ONE row, a result row tall (`RESULT_ROW_HEIGHT`, since 2026-11-27: it is a result row), as it opens;
  what the user adds to it (a search bar, the formula) adds rows of a task cell's height to its control, the row growing
  with it. Three things hold it, and the test renders every configuration off screen and measures:
  **(1) a pop-up is as wide as its column** — a column holding a configuration is `TREE_LEAF_CONTENT_WIDTH` (564 dp since 2026-11-28, its label column 260 dp to hold the layout's longest path above a name; 512 dp from 2026-11-27, 520 until 2026-11-16:
  the longest label on one line, `TREE_LABEL_WIDTH`, and the widest control), one of categories alone 200 dp; the
  root's is always the wide one, so it never changes width as one types (anomaly 2026-11-14: a column asked for 600 dp
  inside a pop-up 200 or 320 dp wide, got some 55 dp per control, and every text wrapped a word a line).
  **(2) No line of explanation under a control** — it is the hover bubble of an ⓘ (`InfoMark`) or of the field itself
  (`InfoHint`): which bar is bar 1, how a formula reads and what is wrong with it, a bound's format.
  **(3) A control is one task cell tall**: a compact field of one line is EXACTLY that (`CompactFieldDecoration`: an
  empty one was 2 dp taller than a filled one, one with a cross 4 dp), and a switch is `CompactSwitch`. A new
  configuration whose control is taller fails the test: make it rows. **And it is no wider than it must be** (user
  rule 2026-11-14: *"The width is too big"*, at 728 dp): a type is named by a short word before a configuration's name
  (`SearchDomain.treeNameOf`: "periods", "history"), a label is a few words, a button a word with its meaning in its
  hover ("Pick"), a day-and-time field as wide as `YYYY-MM-DD HH:MM`, a level by its word. A longer label or a wider
  control widens every pop-up of the tree: shorten it first.
- **ONE ✕, ONE DROP-DOWN** (user rule 2026-11-14: *"unify them"*; `CrossButton` in `CompactSection.kt`,
  `ChoiceDropDown` / `CheckBoxDropDown`, `OneTextFieldTest`). Every cross that TAKES SOMETHING AWAY — a bar's text, a
  filter back to "any", a row off a list, a sorting method, a date, a parent, a quota's row — is `CrossButton`: round,
  grey, set back and deaf while disabled; never `FrameButton("✕")`, never a `Text("✕")` with its own click. The cross
  that CLOSES A WINDOW is another control, `WindowHeadButton` (a window's head and a pop-up's, `SearchPopupHead`); a
  tab's stays its own. A list of choices to pick ONE from is `ChoiceDropDown` (the alert's sound
  and the recurrence unit were drawn by hand). Two faces stay hand-drawn, each for a reason the shared one cannot
  give yet: the edit menu's mode selector (its list must not take the focus) and the sleep time's (no frame, never the
  keyboard).
- **THE ROOT OF THE ▾ TREE: WHAT THE USER IS AFTER IS ONE CATEGORY AWAY** (user rule 2026-11-14: *"it must be easy with
  a very intuitive navigation … directly have the children of 'task scheduler', and then an element called something
  like 'other feature pages'"*; `SearchDomain.configurationTree`, `TreeGroup`, `treeGroupOf`, `ConfigurationTreeTest`).
  Since 2026-11-16 (*"The search of a search configuration from the down arrow must be a very intuitive and easy tree
  navigation"*, a sketch), in order: **"Recent"** — "Here", what was changed in this window, the last first (none
  while nothing was), then every configuration, the last changed first (`Config.settingsChangedAt`, local-only, no
  part of the search); **"Currently on"** (`activeSettings`) — **"Types" in it while one type the selector offers is
  unchecked, "Only this page's types" while it narrows them** (user rule 2026-11-26, *"A search window with every search
  configuration off is supposed to list every single element of the app"*: every type checked is no type set; before,
  "Types" was on wherever the kinds were not a plain `Config`'s, the tasks alone). **Every feature page's Search button
  opens with nothing on** (*"I want every search configuration off for the default 'Search button' in all feature
  pages"*): every kind checked and offered, the default sorting, the page only where it stands (`pageDefaultConfig` =
  `clearedConfig`, its Reset too); until then each page offered its own types alone, the logs newest first. **Each of the three sections' titles counts the rows at the root of its list** (user rule 2026-11-26, *"not all the
  rows from row expansion"*): "Search · n" (no creation row; a tree's list uncounted), "Actions on the added elements ·
  n" (its top rows: the groups, or the actions where ungrouped), "Added elements · n"; **"Relevant here"**, what the window is about whatever
  it holds (the code's `relevant`); **"Default for this"**, what the window was opened on (`contextSettings`; a
  window opened on nothing, its page's default) — **every setting "Currently on" would list for that configuration**, the
  two reading one list of the window's own settings (`ownSettingsOn`, anomaly 2026-11-19) — and **each group ends with its own "Default for this"**, the part of
  it in that group (*"if somewhere in the app the search bar by default matches case, then in down arrow > search >
  matching > default for this, the user can find matches case"*); none of these four where it would be empty; **the
  groups of what is about every row** — "Search" (its "Matching" under it, `TreeSubNode`, `subNodeOf`), "Types",
  "Sorting", "Parents and children", "Filters on every type", "Display" (there is no "General": it was one list of
  twenty-five); **the types of the window's own page**, each holding its filters then its order, with no page node
  above them; **"Other feature pages"**, each other page with its types under it; and then **the flat list, after
  all the other rows** (user rule 2026-11-14: *"It allowed me to directly get the search configuration I want by
  typing its name in the first pop-up"* — never take it out of the root): every category below the root named by its
  path (*"including those that just redirect to children search configurations"*; id `all:` + its own, no row of the
  search over configurations), then every configuration. **A configuration listed away from its own category says
  the way to it** — "Recent", "Currently on", "Relevant here", "Default for this", the flat list — drawn small above
  its name (`ConfigurationLeaf.pathed`, `homePathOf`: *"This search configuration will show in its row the path
  search > where to search"*). Reset is one of those rows alone.
- **THE ▾'S CATEGORIES ARE THE LAYOUT THE USER GAVE** (user rule 2026-11-28, designed from
  `search-configurations-for-tree.md`; `SearchDomain.CONFIGURATION_LAYOUT`, `LayoutNode`, `homePathOf`,
  `NavigationTreeTest`, `ConfigurationTreeTest`). Between "Default for this" and the flat list, the root holds: **Find by
  text** (Matching; Where to search › In children), **Which elements** (Include & exclude; Date & calendar; By parent),
  **Order**, **Display** (Interaction & menus), **Tasks & targets**, **Calendar**, **Alarms, timers & alerts**, **App &
  history** — each type under one of these four by its plural name — and **Other pages** (Claude Code logs, Settings);
  a window of another page has its own page's category at the root, out of "Other pages". **The layout is the one
  statement of where a configuration stands**: the tree, the path a row shows away from its place (its first place in the
  layout) and the categories' info bubbles are read from it. A configuration may stand in several places (Order and
  Display both hold "Arrange by dragging"); every one but Reset stands somewhere, and a new one fails
  `NavigationTreeTest` until it is placed. Each category ends with its own "Default for this" where some of it is on by
  default. The groups ("Search", "Sorting", "Parents and children"…), their sub-categories and the type families of
  2026-11-27 are gone with it. The sections above that describe the groups describe the tree before this.
- **EVERY TOP CATEGORY HAS A WALKED REQUEST, AND A WALK IS A TEST** (user 2026-11-28, *"start walks"*):
  `docs/new-user-walks.md` tells each request's thinking and hovers; `NewUserWalksTest` holds them as data and fails when a
  walk no longer reaches its configuration, takes more than three hovers, or a top category has none. A change to
  `CONFIGURATION_LAYOUT` that moves a configuration updates its walks. A request the tree cannot answer is fixed in the
  tree, then walked there.
- **A FILTER IS NAMED BY WHAT THE USER IS AFTER, AND NO CHOICE LOOKS LIKE AN ANSWER IT IS NOT** (user request
  2026-11-28, walked on *"the sorted history units about window opening or closing"*): App & history › History (or ›
  Windows) › **What was done to a window** › opened, closed; History › Sort by › date. What a window's layout change was
  is said once (`WindowChange` in `persistence/WindowLayoutText.kt`), read by the unit's label and by the filter. A
  choice that only resembles the request ("window navigation", the focus moves) says what it holds; a choice the user
  thinks of by another word says it ("no (taken out of every tree)", user rule 2026-12-01). The ▾'s bar reads a "Sort by" by its methods. A filter of one type
  keeps the creation rows of that type alone. `RandomRequestsTest`.
- **A QUESTION A NEW USER ASKS IS ANSWERED BY TICKS ALONG THE TREE, NOT BY A TYPED RECIPE** (user rule 2026-11-28:
  *"very intuitive navigation for a new user … They don't know in advance where to look, and they don't necessarily read
  fast"*). Walked on *"the rows with a check box the user checked on a Sunday"*: Search › ▾ › Which elements › Date &
  calendar › **Checked on** › Su — one category per thought ("which rows" → "when"), the filter named by the user's own
  verb. Before it, the answer needed Types = search configuration, Where to search › Facts and the bar
  `"Checked: on" sunday` (which also matched a box unchecked on a Sunday and checked another day). "Checked on" and a
  row's "Checked" facts read the one index `SearchDomain.checksOf`. `RandomRequestsTest`.
  **The other half of the walk is typing in the ▾'s bar** (user 2026-11-28: *"The flat list after the tree structure was
  to enable the user to find any search configuration by its title with the search bar"*): the user types their own
  words, so a bar's words are each found in any part of a row read (`SearchDomain.textsAnswer`: "Checked on" by its name,
  "sunday" by its chip), and "checked on sunday" lists "Checked on" alone. Info bubbles are not read by the ▾: measured,
  "checked" then answered 42 rows.
  Walked again on *"every context whose list's 3rd row has a title starting with d and h as 5th letter, sorted by the
  last character of their id"*: ▾ › Which elements › Types › context; ▾ › Find by text › **Letters at places** (also in
  Which elements), In "row 3 of its list", box 1 `d`, box 5 `h`; ▾ › Order › Sort by › "id, from its last character".
  Before it, the answer was the regular expression `^Row 3: d...h` over Facts. Numbered boxes, not a pattern: a slow
  reader sees the places. Its "row N" reads the one `contextRowFacts`; the ▾'s bar finds it by "5th letter" or "starts
  with" (its buttons). `RandomRequestsTest`.
- **A LIST OF ELEMENTS CAN BE A TREE TO NAVIGATE TOO: THE GLOBAL ROOT, THEN A NODE PER TYPE** (user rule 2026-12-01:
  *"Add anything in the timeline. What do you think should appear in the 'add' window? The global root, then a parent
  for the periods etc…?"*; `SearchDomain.navigationTreeOf`, `NavigationTree`, `Kind.Type`, `AddWindowTreeTest`,
  `docs/new-user-walks.md` § *Add anything to the timeline*). "Tree to navigate" on in a Search window of elements, while
  no bar holds text, lays **the rows its configuration keeps** out as: the global root ("Task trees", its sub-tree the
  live tree) where task rows are kept, then each other type a **type node** named by its plural, holding its creation
  row first and then its rows in the list's order. Typed into, every row flat. A type with its creation row alone keeps
  it at the root; one type stays flat; tasks no tree reaches stand under "Tasks taken out of every tree" — a row the
  configuration keeps is never dropped. A type node is no element: no search lists one, it never joins the added
  elements, its rows carry no ✕ and end on no blank field, and its click on the arrow, double-click and Enter show or
  hide its rows (`PressDomain.TYPE_NODE_OPENS`). What a node holds reaches the rows through the one reading of children
  (`elementChildRows`' `typeRows`, which `ElementChildren` and `shownRowOrder` both read). On in the calendar's "add…"
  (168 flat rows → 6 on a real account); not in the task tree's sub-trees, a picker, a drop-down, the actions section
  or the added list.
- **"MINIMUM-NODE CATEGORY DAG" ("Tree by categories" until 2026-12-28): THE ROWS LAID OUT BY CATEGORY INSTEAD OF BY PARENT** (user 2026-12-22: *"Add the search
  configuration that for the tree system replaces parent-children with a minimum-node DAG, based on the categories
  associated with the elements"*; `Config.categoryTree`, `Setting.CategoryTree`, `SearchDomain.categoryTreeOf`,
  `CategoryTreeTest`). The rows the configuration keeps are laid out through the md files' own DAG (`CategoryDag`,
  `ElementTree.categoriesAbove`): each element once in it, what is above it being its categories and what those are in. **A
  category stands under its own categories wherever it is** (`CategoryDag`'s `over`, 2026-12-30: *"Every element in the DAG must have
  all the elements in its "category" list to be in its ascendants"*), and may stand under others; of two that are each in the other,
  which no DAG can satisfy (refused as an edit since 2027-01-02, but two devices can make it), the first is above. That costs seldom a node more than there could be (`CategoryDagTest`). A node is its
  category's own row, drawn under each node right above it ("also in …" names the others) with how many elements it holds;
  what has no category stays at the root. **No other row opens on anything**, a task's sub-tree included, and wears no arrow.
  Typed into, every row flat. It is a `NavigationTree` like "Tree to navigate", over which it wins, and is left out of the
  same lists. A category stands at several nodes, so a node's rows are found by `nodeKeyOf`, never by the row's key. On in
  the Life context button's window (every md element, `LIFE_CONTEXT`).
- **A DIRECT PARENT HAS THE ELEMENT RIGHT UNDER IT IN THAT TREE** (user 2027-01-01, `docs/general/directed graph.md`: *"Every element in the
  "direct parents" list of an element must appear among its direct parents"*; `ElementTree.directParents`, `CategoryLayout`, `DirectParentsTest`).
  What "Parents" adds to an element that is no task, a category object aside, is such a parent, and no category: with two, the element is
  right under each, and nowhere else. The md files' lists follow. Where the element has a category that is not above the parent, the parent is
  drawn once more under it with only what needs both (`Split`), and not in its own place where nothing is left there. This replaces, for these,
  "no other row opens on anything" above. `ElementTree.ascendants` (categories and direct parents) is what an "anti-category" list reads;
  `categoriesAbove` is the categories alone. **Agent readings**: a child link stays a category; a sub-list stands whole under each direct
  parent one of its members has; parents in a circle are gone into by the first listed.
- **THE FORMULA OF AN ELEMENT SAYS WHERE IT STANDS** (user 2027-01-02, `docs/general/directed graph.md`: *"Any element can have formulas to define how
  to be placed in the graph"*; `GraphFormula` is what it says and its text, `GraphFormulas` what it does; `GraphFormulasTest`, `FormulaFieldTest`). "Formula" in an
  element's actions shows and takes the whole of it. Words: ascendants, descendants, direct parent, children, siblings, each `any (…)`; "siblings only"; "other
  descendants"; no > and > or.
  - **The old lists are parts of it, each kept where it was**: a formula is cut at its "and"s (`GraphFormulas.stated`). A category, a direct parent, a "never above / below",
    the others a task takes in and the sub-list are read from and written to their own rows, so no account was converted and two devices that change two parts are both
    heard. Only a part none of them holds (an "or", what must be below) is a `GraphRule.Kind.Formula` row, keys for names. Never keep a part twice.
  - **Such a part places the element** right under each element it names, above, where the whole is true (`Graph.placesOf`), the "no" lists included; not again
    under one it is under already. `TaskLanes.Under.eachOf` gives these places to the scheduler and the priorities, `ElementTree.directParents` to the category tree. What the
    tree or "Parents" places stays there, and its formula is only checked.
  - **It is true wherever the element stands**: an edit that makes a part false is refused (`GraphRules.settle`); one already false (a merge of two devices) is let be.
  - **Elements that would each have to be under the other are refused** (user 2027-01-02: *"it is impossible. When the user creates such formula, it isn't applied and an error
    message appears"*; `GraphFormulas.impossible`), through any number of others and by the old lists too. An "or" with a way out is no circle: it is found by what can be placed
    after what (`Graph.rank`). A loop made in the task tree or by "Parents" is drawn as before (`TaskLoops`; user 2026-12-20: *"Any
    element can be associated with any element, as children, parents"*), and one that two devices merged is let be.
  - **A deleted element is no longer in any formula** (user 2027-01-02: *"Only if the user deleted it without using default rules that would modify the formulas"*; `isGone`). No default
    rule modifies formulas yet: one that does goes before this.
  - **The direct parent of a task is any element** (user 2027-01-02). A task is a place in the tree, a category object a `Formula` row, anything else a link as "Parents" makes it. They are
    its places side by side: a link to a note was read as a category before, above it everywhere. What is right under no task has no time of the root of all trees.
  - **Agent reading**, for the user to overrule: a place has one direct parent, so "P and Q" is refused there.
  - **Quick add: "Direct children"** in an element's actions (user 2027-01-02: *"only when the direct parent is P, which adds it to all the occurrences of P as well"*;
    `SchedulerIntent.QuickAddChild`, `GraphFormulas.withParent`). A child added to P has "direct parent P" in its formula, the rest of it kept; added to Q too, "P or Q"; taken out
    there, it no longer has it. One unit. What is above P can change with no error. **Where P's children are in a sub-list, it joins it unless the box is unticked**
    (`siblingsList`: the one most of them are in); one already in another sub-list the user made stays in that one. Adding a row in the task tree says the same of a task.
    **Known limit**: a task added without its siblings, undone and redone, joins them (`SiblingsAsSubLists.afterEdit` reads a redo as an arrival).
  - **Not covered**: what the ascendants *start with*; an "or" one side of which needs two unrelated elements above at once; where an ancestor has several
    ways up, what is above it is read from all of them. The priority of an element that is no task does not read these places (`ElementPriorities`).
- **CATEGORY SUB-LISTS SHAPE THAT TREE** (user 2026-12-28, `docs/general/directed graph.md`; `CategoryLayout`, `ElementCategories`,
  `CategorySubListTest`). `CategoryLayout` is the one layout; the notes' lists are read off the tree it makes
  (`MdDomain.relations`). With no sub-list it is `CategoryDag`'s, node for node. A sub-list is laid as one element, whose categories
  are those ALL its members have, in a node of its own: its category's row once more where something else is under it, a node
  naming its members where no category is left. A category that is in a sub-list has that place alone, so what is of two such
  categories is under both. What the DAG of the tasks has under others (`TaskDag.hostKeys`) stands under those. A category only some members have is not said by the tree. A row the configuration keeps is never
  dropped. A category here is any element (`ElementCategories.of`), a task of a task included. **A task's parent in the tree is its category** (user 2026-12-29; `ElementCategories.treeCategories`), read off the tree
  and stored nowhere else; taken out of the categories, the task leaves it. A task under several parents has none of them: it needs one, and would need all.
  The sub-lists made of the task tree's siblings (`SiblingsAsSubLists`, id `tree/…`) are not read here (`ElementCategories.inCategoryTree`): their
  tasks share a parent, not a category. **"one at a time (category sub-list)"** in a task row's menu makes or extends one of the selected
  tasks, or of the row and those beside it (`ElementCategories.oneAtATime`); greyed where two sub-lists would be joined.
  **Agent readings**, for the user to overrule: a sub-list of one is none; an element in another sub-list is refused, not moved, unless that is the one its siblings made of themselves (`tree/…`).
- **THE ▾'S TREE IS A SEARCH CONFIGURATION, AND NO NODE OF IT IS LONG** (user rule 2026-11-27: *"set to on (and add if
  didn't exist) search configurations for some contexts, so that in some contexts the elements are organized in an
  intuitive tree structure … Make sure there are not lots of elements in one node"*; `Config.navigationTree`,
  `Setting.NavigationTree`, `MAX_TREE_NODE_ROWS`, `TypeFamily`, `bounded`, `NavigationTreeTest`). **"Tree to navigate"**
  lays the ▾'s rows out as the tree above; off, every configuration flat. It is on in the ▾'s context
  (`CONFIGURATION_TREE_CONTEXT`), off in a page's Search button. **No category holds more than 15 rows, the root
  included**: the root's flat list is listed only while a bar holds text (`shownConfigurationNodes`, `isFlatEntry`;
  anomaly 2026-11-27, *"Are you sure you satisfied my prompt?"* — it listed some 140 rows under the root's categories),
  so a name typed in the first pop-up still finds its row right there. What can be grouped by meaning is — a page of more than 6 types lists them by family (Tasks,
  Calendar, Alarms and timers, App, Claude Code logs, Settings), "Sorting" the order of every row then a node per family,
  "Recent" its "Here", "Elsewhere" and "Every configuration, last changed first" — and `bounded` cuts what is still too
  long into parts in its order ("1–15" where the order is the point, else "first – last"). A new node or configuration
  that makes a node longer fails the test: group it by meaning first.
- **A MENU'S CONFIGURATION SAYS WHAT IT LISTS** (anomaly 2026-11-21: *"in 'Default for this', I only find type: option
  … that would mean every single option element of the app should appear in the right-click menu of the calendar"*;
  `SearchDomain.optionListConfig`, `optionKey`, `MenuSaysWhatItListsTest`): every drop-down's and right-click menu's
  Search window (`OptionSearchMenu`, `ActionMenu`) searches no type and holds its entries as its "Included elements",
  each an option by its name (`optionKey`; `resolve` names it by its key), so its ▾'s "Default for this" and "Currently
  on" say what it lists; its rows are those that configuration keeps (included, not excluded). Never "Types: option",
  which is every option of the app. Its entries are given afresh at each opening; what is kept of its configuration is
  only what its ▾ set otherwise. Superseded the same day by *Listed from*, below.
- **A window's rows are its configuration's answer** (user 2026-12-09, replacing *Listed from* of 2026-11-21: *"I went
  to a window S that is the search configuration of window O, looked at 'Currently on' in S, and saw Types: option even
  though O listed elements that are not only option elements"* — *"Types: … by default should be very rare"*). **A
  Search window lists only what its configuration says**, and what it says is never a label beside rows drawn
  otherwise: every way a caller gives rows is a **filter** of the configuration, listed in its ▾'s "Currently on" and
  "Default for this", turned off there like any (then the window searches the account), and narrowed by the rest of it
  through `SearchDomain.results`:
  - the left-side menu — **In the left-side menu of › this page** (`Filters.menuOf`); its items are `Kind.MenuItem` rows;
  - a drop-down's, a right-click menu's, a list of integers' entries — **Entries of its field** (`Filters.optionsOf`,
    `SearchDomain.entriesKept`); no type set ("Types: option" said nothing true of a menu of tasks or windows);
  - the added elements list — **Added in window** (`Filters.addedIn`); the actions section — **Actions of window**
    (`Filters.actionsOf`);
  - a field that picks a task — **Can be picked here** (`Filters.pickable`): on where the configuration says nothing
    (`SearchDomain.withCallerDefaults`, the one place a caller's rule enters a configuration), off when the user turned
    it off — every task listed then, and a pick the field cannot take does nothing;
  - a ▾'s configurations tree — its own configuration's search of the type "search configuration"
    (`shownConfigurationNodes`), **Children of** (`Filters.childrenOf`) its root (`CONFIGURATION_ROOT_KEY`, the ▾
    context's default) or, for a category's pop-up, that category — set by the arrow that opens it
    (`SearchDomain.underTreeNode`, docs/general/window_row.md: *"The caller defines the search configuration of the window it
    summons"*), never a list handed in (user 2026-12-18). Every configuration of the tree is an element with its
    parents (`ConfigurationTreeRows.of`); "Currently on", "Recent"… are the window's, their children read off it. A ▾
    configuration stored before is healed to its caller's (`healedTreeParent`) unless its change times say the user
    cleared it.
- **The configurations tree is the user's to reshape** (user 2026-12-18: *"claim 3 comes from the objective of the app to
  allow the user to do anything"*). Its shape is `CONFIGURATION_LAYOUT` with the account's links under its root and
  categories (`ElementLink`s, as any element is given a child) and without the code's children the user took off (the
  `ContextDefault` row `configurations-tree:unlinked`, link ids in its `added`): `SearchDomain.ConfigurationShape`,
  the one reading of it — the ▾ draws it (`configurationTree(…, shape)`), `ElementTree` gives its parents and
  children, `parentIntents` writes it. What a window computes ("Currently on", "Recent", "Default for this") and a
  configuration itself take no child (`isShapedConfigurationNode`). `ConfigurationTreeIsConfigurationTest`.
  `RowSourcesAreFiltersTest` fails on a new row-source parameter of `SearchWindow` with no filter of its own, and on any
  return of "Listed from".
- **Rows pinned at the top, and the row a filter starts at** (user 2026-12-09: *"It should be something like 'Types
  from row [2]: [type]'"*). A configuration says which rows stand at the top before its answer — **Rows pinned at the
  top** (`Config.pinned`: the search bar `"bar"` by default, the left-side menu's page selector besides; said in
  "Currently on" and "Default for this" like any setting) — and "Types" and the search text say from which row they
  apply (`Config.filtersFrom`, their editor's "from [n]"; the default is the first row after the pinned ones, and is not
  stored). Every other filter starts after the pinned rows. A pinned row at position *n* is kept or dropped only by the
  filters starting at or above *n* (`SearchDomain.pinnedRows`). The search bar is shown exactly while its row is pinned:
  hiding it through the window's parts unpins it. A configuration an older build stored is healed on load
  (`Config.decode`: "Types: option" or "integer" with no "Entries of its field" → its entries, every type;
  `healedLateralMenu`; `ContextDomain.migrateMdLinkKinds` for the md link picker).
  The actions section's configuration is its own (its types and filters kept, `keptOfSection`).
- **The three lists of a Search window are one search, each in its context** (user 2026-12-05: *"the three lists of a
  search window are supposed to be a single unified code, with simply different contexts associated to them"*): the
  results search the account; the added elements list is the same search with "Added in window: this window" on
  (`ADDED_LIST_CONTEXT`); the actions section the same search with "Actions of window: this
  window" on (`ACTIONS_SECTION_CONTEXT`, `Filters.actionsOf`). Its rows are that filter's answer in `results`
  (`actionsOf`, `SearchDomain.ActionsSource`: the window's added elements and the configuration laying their actions
  out — grouped, open rows, the section's bar), never rows handed to the window. "This window", for a section, is the
  window it stands in; another window's id lists that window's actions, laid out as this one lays them. The groups and
  their rows are made in `ActionsSource` alone (`groups`, `baseRows`); what an open action lists under it is laid in by
  the section that draws it (`decorated`), as an open element's children are. A section stored before reads its
  context's filter; one the user turned off is written "" and stays off. `ActionsSectionIsASearchTest`.
- **The section heads and "Show the search configuration" are background entries** (user 2026-12-20: *"In the right-click
  menu of a window, add the option to hide or show the header of each section, and the option to show the search
  configuration (useful when there is no search bar row)"*; then *"One entry."* and *"The title of the section with the
  number of rows and the expansion arrow"*). **One** entry, "Hide / Show the section headers" (`SearchPart.SectionHeads`,
  `SearchSplits.sectionHeadsRemoved`), takes off or puts back the head of every section at once: its title, its count,
  its fold arrow. **A head hidden, its arrow is gone: a folded section is opened by dragging its line** (user 2026-12-20)
  — a folded search section draws nothing beside its line, and the right side's line stays a draggable separator even
  with both its sections folded. "Show the search configuration" (`SHOW_SEARCH_CONFIGURATION`) opens the ▾ window of
  the window's search, pinned (`ConfigurationTreeArrow`'s `openAsked`); with no bar row, that ▾ stands unseen where the
  bar would, a row of no height, so the window placed beside it hangs from the bar's place. A window whose bar is a field
  outside it (a picker, a field's pop-up) offers no such entry: its ▾ is that field's. The left-side menu offers neither
  the header nor the section heads. Both entries are named in the menus' "Entries, in order" (`ContextDomain.SEARCH_PARTS`).
  `SearchPartsMenuTest`.
- **A window's attributes are its caller's word** (docs/general/window_row.md § caller: *"The caller defines the search
  configuration of the window it summons and other attributes"*; user 2026-12-20: *"By default, they all say that the
  header of the sections are hidden, and there are no margins between the rows and the sides of the pop-up windows"*):
  `SearchSplits.sectionHeadsRemoved` and `SearchSplits.marginsRemoved` are null where nothing was said, and the window
  resolves them — **a pop-up window** (no frame, not the left-side menu, and a pop-up surface, a summoned window or a
  picker) hides its section heads and has no margins (no `POPUP_CONTENT_PADDING`, no section padding); every other window
  keeps both as it always had (`sectionHeadsRemovedFor`, `marginsRemovedFor`). The window tells back the resolved values,
  so a window's layout stored before 2026-12-20 (eight flags) reads "not said" (`WindowSections.hidden`: each attribute
  two flags, said and value).
- **A faulty change is still a change, in the same context** (user 2026-12-05: *"I remove what I said when I said that
  it switches to a new context, the context is the same and a faulty change is still a change."*): a field's change is
  written to the account whether or not it makes an error; what is incoherent is said where it is edited. (A same-day
  attempt held such a change in a context of its own, `held:<row>/<field>`; withdrawn.)
- **WHERE TO SEARCH** (user rule 2026-11-16, *"Every Search window"*; `Filters.searchIn`, `searchChildren`,
  `childSearchIn`, `childDistance`, `SearchDomain.fieldsMatch`, `WhereToSearchTest`): what of a row the bars are
  matched against — its id (its key without its kind), its name (the only one by default, as before), its description
  (`descriptionOf`), the labels of its buttons (`buttonLabelsOf`: a configuration's control, any other element's
  actions) — and its children's, those exactly `childDistance` levels below it (`ElementTree.childrenOf`), as
  "Search › Where to search › Children" checks. **One funnel**: `results` reads it for every list, a given one
  included; the ▾'s own field reads its tree the same way (`filterConfigurationNodes`'s `filters`). Set otherwise
  than by default, a part is "Currently on" (`whereSettingsOn`); the name, checked by default, is no news. A
  configuration stored before it reads the names alone.
- **EVERY SEARCH CONFIGURATION HAS A DESCRIPTION, IN ITS INFO BUBBLE** (user rule 2026-11-16, *"the description of a
  search configuration is displayed in an info bubble when hovering over it"*; `SearchDomain.configurationDescription`,
  `settingDescription`, `nodeDescription`): every configuration and every category of the ▾ tree, the one text its
  bubble shows and "Where to search › Description" reads. A new configuration or node gets its sentence
  (`WhereToSearchTest` fails on a category without one); a type's filter not named there says what it keeps and,
  as before, that it lists that type alone (`filterHint`).
- **"RECENT › ELSEWHERE": WHAT THE OTHER ▾ TREES DID** (user rule 2026-11-16; `SearchDomain.Elsewhere`,
  `RecentElsewhereTest`): "Changed state recently" — the configurations the other Search windows changed (every
  window `App` lists, `ArrowSearches.searchWindows`, but the one this tree configures), each at the last time one did;
  "Looked into the children" — the categories the other ▾ windows stayed on (`LOOKED_INTO_DWELL_MS`: a hover crossing
  one is no look; `isLookedIntoWorthy`: never "Recent", "Currently on", "Relevant here", a "Default for this"),
  each opening as itself, named by its path; then both, the last first. Read as the tree opens, never on a tick. What
  was looked into is local-only view state on the `OpenPopups` row (`PopupMemory.lookedInto`), bounded, never synced
  and no History Unit: a hover is no edit.
- **THE ▾ IS A SEARCH WINDOW LIKE ANY: ONE LOGIC, ONLY ITS DEFAULTS DIFFER** (user rule 2026-11-16, *"I want the same
  logic everywhere, what changes are the default values in search configurations in some contexts"*;
  `SearchDomain.shownConfigurationNodes`, `ConfigurationTreeRows`, `results`' `configurationRows`,
  `ArrowSearchSameLogicTest`). What a pop-up of the tree lists is its own search's answer through `results` — its
  types, bar, where to search, matching, filters and sorting all act on it — over the tree as the configurations' rows
  (a category's pop-up: its children, a given list). The ▾'s defaults (`CONFIGURATION_SEARCH`): the search
  configurations, sorted by **"tree order"** (`SortKey.TreeOrder`: each row's place in the tree it comes from, a
  given list's own order; `defaultSortsOf` gives it to any search of the search configurations alone), its bar reading
  names and buttons (a day chip "Su" said "sunday"; user 2026-11-28), and children's names, at **any** depth (`CHILD_DISTANCE_ANY`: a category found by what it holds). Another type
  checked lists its rows too (`ConfigurationOther`). There is no second filter of the tree beside it (the field's
  own filter, `filterConfigurationNodes`, is gone). **"On" is "not a plain Search window's default"** (`Config()`):
  the types checked and the sorting count, so ▾ › ▾ › "Currently on" and "Default for this" say what fills and
  orders the ▾. A ▾ search stored before reads its default sort, the tree's order (`ArrowSearches.of`). `treeGroupOf` is the one statement of the group of a configuration: a few are named, any other — so any
  added later — goes by its category (`roleOf`). **Every type's "Sort by" is in "Sorting"** too, the order of every
  row first, then this page's types, then the others'; so a type with an order and no filter (option, integer,
  action…) has no node of its own. **A configuration standing among other types' says its type** ("tasks: Sort by",
  `ConfigurationLeaf.qualified`): no two rows of one pop-up read the same. A category may hold
  categories and configurations both (since 2026-11-16: "Search" holds "Matching", its own, then "Default for this"). The tree depends on the window's page and on nothing else
  of what it searches — never cut to the types it searches (anomaly 2026-11-11). The rows of the search over search
  configurations are the nodes of every page's tree (`configurationCategories`). A ▾ pop-up kept under the retired
  "General" node (`▾/general` in `Config.inside`) is dropped when the configuration is read.
- **Every row of the actions section is laid out, so its scrollbar is exact** (user rule 2026-11-12: *"it already knows
  exactly what are all the elements"*, `AddedActionList`): the section is a plain column, its height the sum of its rows',
  changing when a row opens, closes or is resized or the list changes — never by scrolling, and right from the start.
- **The title of what the actions section shows stays in view** (user rule 2026-11-12): a group's heading and an open
  action's title are headers (`ActionRows.Row.header`); the last one the scroll has passed is drawn again over the top of
  the column, pushed up by the next as it comes, so a press on the title that hides it is always on screen, however tall
  the action (the calendar element's grid). An action whose title line is its editor's (`ownsItsTitle`) and a group inside
  a group are one row. **The pinned title pressed keeps its place**: what it hid goes and the column scrolls to the title, under
  its group's own (2027-01-02: it ended hidden behind it).
- **The wheel, a touchpad or a finger anywhere in the actions section scrolls its list** (§ *A list scrolls from all around it*):
  its sides, its scrollbar, its bar — wherever no child scrolled with it (the calendar keeps its own wheel). The section's
  padding is inside that area (`contentPadding`), so the gap by the separator line is part of it.
- **The actions section's bar has the same arrow** (user rule 2026-11-06, `AddedActionsSection`'s `configurationArrow`),
  as a task cell's Edit Mode has. **The bars' right-click menu is the field's own**: match case and whole word (in it
  2026-11-04 → 2026-11-06) are in the configurations alone.
- **"Use regular expression"** (user rule 2026-11-06, `Filters.regex`, `TaskTreeSearch.Options.regex`): every bar is
  read as one expression, case by "Match case", whole words by "Match whole word"; an invalid one matches nothing. The
  kinds' own search is then not asked (it reads text): every row is read and the expression decides, as for the bars
  below.
- **"Search bars"** (user rule 2026-11-06, `Config.extraQueries`, `Config.queryFormula`, `SearchBarFormula`): bars
  added to the window's own (bar 1), and a formula over them — *"“main search bar” AND (“search bar 2” OR “search bar
  3”)"*: by number or name, AND / OR / NOT, parentheses, side by side an AND. Blank or not understood (said under it):
  every bar at once. A blank bar asks nothing. A bar answers a row as `SearchDomain.barMatches` says (its terms in the
  name, a log entry's whole text; with a filter of the bar on, as the filter reads). Only bar 1 is highlighted.

#### The three sections

- **Three sections** (user spec 2026-09-27): the search on the left half; on the right, the **actions on the added
  elements** above the **added elements**. **Both separators are dragged** to share the room (user rule 2026-10-01,
  `SectionSeparator` + `draggedSplit`) — **up to the edges of the window** (user rule 2026-10-07: no least width or
  height any more; they were 220 dp and 90 dp). A section squeezed to an edge is CUT (`clipToBounds` on each section:
  unclipped, its text wrapped letter by letter and drew over its neighbour). **A split is applied at layout and told
  at the end of the drag** (anomaly 2026-10-21, *"the lines move slower than the mouse"*): the left and top-right
  sections are sized by `sectionShare` (the share read in the layout phase, the other section weighted to the rest),
  and `onSplitsChange` is called from the separator's `onDragEnd` — a split read in composition, or told at every step,
  recomposed the whole window per pixel (~100 ms a step on a real account) and the line trailed the pointer. The same
  holds for the calendar's and the task tree window's line (`sectionWidth`). **Narrowed, a section is cut, never squeezed** — its title
  too (user, the same day: "the titles … are still getting squished"): the three titles are ONE line that does not
  wrap (`softWrap = false`), and the result list and the added elements list are laid out at
  `COMPACT_SECTION_MIN_WIDTH` at least and cut at the section's edge (`keepsWidthAbove`), as the header and the
  actions already were — squeezed, their rows stacked their text letter by letter. And **their joint drags both at once**
  (`SectionJoint`, under the four-way arrow); the splits are Compose-only view state,
  starting at half, never persisted. **Each section is retracted to its head and expanded again by a little arrow in
  it** (`SectionArrow`, the tree's own expansion arrow; user rule 2026-10-04; Compose-only like the splits): the search
  retracts to a strip as wide as its arrow, the two right sections to their title line; a retracted section gives its
  room to its neighbour, and the joint goes with it — but **the line beside a retracted section is still dragged**
  (anomaly 2026-10-21, as the task tree's and the calendar's): a drag of it brings the section back at the size the
  drag gives it, from where the line stands, in the same gesture. Only a line between two retracted sections is a
  plain divider. `SearchSectionsTest`. **The window's background right-click menu hides and shows the header and each
  of the three sections** (user rule 2026-11-11, `SearchPart`, `WindowMenu`; the header's menu is the same, `popups.md`): four entries, "Hide …" / "Show …" —
  the window's header (its head: the title and the buttons, `AppWindowFrame(showHead)`), the search, the actions, the added
  elements. Without its head the window is still reached by the window bar, the chords and its edges. A section hidden is not
  retracted: nothing of it is drawn, not even its arrow, and its neighbour takes the room (no line, no joint). **Shown
  again, a section is expanded**, never back as its arrow alone. Kept with the window as the retractions are (`SearchSplits.hiddenFlags`, after the three retracted flags; a
  layout kept before lists three and hides nothing).
  `SearchPartsMenuTest`. **Every Search window has that menu** (user rule 2026-11-11: *"They both supposed to be Search
  windows"*): the cell's Edit Mode picker (opening with its header and two right sections hidden), and the configurations
  pop-up of the "▾" (`ConfigurationTreeArrow`: header and right sections hidden as it opens). **Every pop-up of the tree,
  the root's and each category's, IS the `SearchWindow`** (user rule 2026-11-15, *"Yes, rebuild it"*; `TreeSearchWindow`,
  `SearchTreeList`): drawn in no frame, its list the tree, its head, bar, ▾, background menu, actions and added elements
  a Search window's own — drawn through `App`'s embedded Search window where there is one, so its actions have the app's
  handlers. **Its rows ARE the window's result rows** (user 2026-11-27: *"I right-click a row, and I get only 'add'… why
  are those rows not looking the same as the rows in the search result list?"*; `TreeRows`, `TreeRowSpec`,
  `TreeRowMenuTest`): every category, configuration and row of another type is drawn by `ItemResultRow` through the
  window's `TreeRows.row` — its look and height, its one row menu ("add", "add and remove the others", "copy id", "copy
  path", "deep copy"…, the element's `elementMenu`), its double-click adding it, its description as its name's bubble.
  What the tree adds is passed to that row, never drawn beside it: a configuration's control (`trailing`, at the name
  column `TREE_LABEL_WIDTH` so the controls line up), its path above its name (`namePath`), a category's hover arrow
  before its name and its pop-up shown as the selected row. A column of search configurations alone says its kind once
  (`kindShown`, as an actions section). It had its own row (`AddableTreeRow`, a menu of "add" alone; `SettingRow`) until
  then — never draw one again. Its height is its tree's (`TreeColumn`'s `onFit`); its right sections shown, it widens.
  Until that day it was `SearchPopupParts`, a look-alike whose right sections were placeholders — never draw one again. Each is a layer of its own, which the root's press observer never sees: its content
  reports a press itself (`dismissesMenusOnPress` → `TransientMenuHost.onPressInPopup`), closing the menus and no edit —
  anomaly 2026-11-11, a click on its background left the background menu open.
  The actions section has no "All
  configurations" button any more — every action is listed in it. **ONE way to add: a row's right-click menu "add"**,
  on the SELECTED rows, in the list's order, and **Ctrl+A in the list selects every row** (user rule 2026-11-03: *"Remove
  the check boxes on the search result list, and "Select all" and "add" button, as they are redundant with right-click
  and ctrl+a."*; `SearchSelectAllTest`). No row and no sub-tree cell has a check box, and the search section has no
  "Select all" or "Add" — they were the second way of 2026-10-01. The result rows are selected with `ClickSelection` (the window bar's tabs' rule:
  a click selects one row, Ctrl+click adds or takes one, Shift+click the range from the anchor); the selected row (the
  thick outline, the state's, walked by `Alt+←`) is the last one clicked, the others take the thin outline; the
  multi-selection is Compose-only and the keys (or any one-row selection) drop it. **A right-click selects its row
  alone unless it is already selected**, so the menu acts on the selection it was opened on — a tree cell's plain
  click keeps the selection on its first press and collapses it when it resolves (`forceClear`), and its right-click
  is that first press. None is selected while the bar or a sub-tree holds the focus.
  **A keyed gesture calls the LATEST handlers** (`rememberUpdatedState` — `TaskRow`'s gesture, the result rows',
  the path box's): a row's gesture is started once, and a raw handler read inside it closes over the composition
  that started it. The Search window's `select` compared the clicked row with THAT composition's selected key, found
  it "already selected" and never moved the main selection (anomaly 2026-10-01); `select` now always dispatches and
  the reducer answers "no change" against the live state. The added list is `Config.added` — result KEYS (`SearchDomain.keyOf`), each
  once, local-only with the rest of the configuration — and its rows are rebuilt by `SearchDomain.resolve` the way
  the result list builds them; a key whose element is gone lists nothing.
- **"Open each" is not listed for ONE added element** (user rule 2026-10-07; `SearchDomain.actionsFor`,
  `CalendarBlocksSearchTest`): the Search window's actions section drops it while the list holds exactly one — that
  element's own row opens it. The Added elements configurations window, which lists every action there is, keeps it.
- **Opening a row is `SearchRowOpeners.open`**, for the result list and for the added elements' "Open each" in both
  windows that offer it — the one mapping from a row to its window, never a second copy.

#### What the actions do

- **An action's blocks stand one under the other wherever it is held** (anomaly 2026-11-02: *"the Lowest countdown group
  title is overlapped by the text of the group when expanded"*; `AddedActionEditor`, `ActionEditorLayoutTest`). An action
  may draw several blocks, and a `Box` around it lays them on one another, so the column is in `AddedActionEditor`, the
  one way to an action: the section's "Lowest countdown" and "Highest count", and the lateral menu's `MenuActionItem`.
- **The actions act through the app's own intents** (`SearchDomain.addedIntents`): a tree edit over several tasks
  is ONE intent and one Undo/Redo unit (`SetTasksCategory`, `SetTasksMinimumTime`); the alarms' switch rides
  `SetAlarms`; a timer's or a chrono's run is its row's own run-state intent per element (a unit each since
  2026-10-01). The **Added elements configurations** window (`ui/AddedElementsConfigurationWindow.kt`) lists every
  action (`SearchDomain.addedActions`) exactly as the Configuration Search window lists the settings — a name bar,
  the kind drop-down, "only the types in the added elements" — and acts on the added list of the Search window
  that opened it; the top right quarter draws the same sections for the kinds the list holds.
- **The calendar's two actions belong to what can be on the calendar** (user rule 2026-10-05). "Add to the calendar"
  and "Blocks on the calendar" are general actions, but the top right quarter lists them only while the added list
  holds a task, a period, a reminder, an alarm or a timer (`SearchDomain.actionsFor`, `CALENDAR_ACTIONS`).
  - **"Add to the calendar" states a start and an end the way a quota's loop does** — the SAME fields
    (`ui/QuotaEditors.kt`'s `DayField` / `TimeOfDayField` / `LengthField`, drawn by `CalendarPlacementEditor`), never a
    second drawing of them: a start, and an end that a switch states as a length after the start or as an instant of
    its own. They are `Config.placement`, local-only with the rest of the configuration. The length is 1 hour until said
    otherwise (`DEFAULT_PLACEMENT_LENGTH_MILLIS`) — never a blank that stands for something; a panel and a period
    take the end, a tag and a ring are an instant. An end not after the start lays nothing.
  - **A blue outlined block is a Search row** (`Kind.CalendarBlock`), and what makes a block blue is asked of the
    calendar's own reading — `SchedulerDomain.panelOutline(panel) == User`, a reminder tag (`reminderTagOutline`), an
    isolated alarm and a timer put on the calendar (`ringOutline`) — never restated in `SearchDomain.calendarBlocks`.
    A block names its element by that element's Search key (`CalendarBlock.owner`), which is what
    `Filters.blocksOf` keeps; the row's id is the panel's (or `alarm:` / `timer:` + the ring's), so a moved block is
    the same added row. Opening one is the calendar's "edit…" at its start.
- **The actions' filter is the Search window's** (`Config.actionQuery`, user rule 2026-10-01): the Added elements
  configurations window's bar edits the configuration of the Search window it acts for, and the same filter narrows
  that window's top right quarter (which says so, with "Show all"). The kind drop-down and "only the types in the
  added elements" stay the configurations window's own. Stored with the configuration; an older payload has none.
- **The task actions are the cell menu's and the task edit window's** (user rule 2026-10-01): start now, edit, go
  to task tree, go to calendar, copy task ids, deep copy, collapse sub-trees, add default sub-tree; then add under,
  resilience, schedule unit, text — besides add/remove a category and minimum time. They reach the SAME handlers
  (`AddedTaskHandlers`: `ForceTaskStart`, `taskEditWindows`, `goToTaskTreeAt`, `deepCopyWindows`; "go to calendar"
  through `LocalCalendarGoTo`). Start, go to task tree and go to calendar are about ONE task and are live only
  while the list holds exactly one. A cell entry acts on each task's first live cell (`addedTaskCells`). Each edit
  window section over several tasks is ONE intent and one Undo/Redo unit (`SetPeriodResilience`, `SetTasksText`,
  `SetTasksScheduleUnit`, `AddTasksPath`); resilience and the schedule unit go to the schedulable leaves only, and a
  schedule unit longer than a task's minimum time leaves that task's alone (the reducer's guard). The resilience
  action's period field is `Config.resiliencePeriod`. Not offered: removing one path (it is about one cell) and
  defining a new kind of period (not a task's).
- **Reset, on the added DEFAULT periods** (user rule 2026-10-01; `AddedAction.PeriodReset`,
  `SchedulerIntent.ResetPeriodKinds`): a period is named by its id — the kind's fixed name, never its title — and a
  default one (`PeriodKinds.isUserDefined` false) goes back to how the app ships it: its drawing override dropped, and
  its combination rules put back by `PeriodKinds.combinationsReset` (a shipped rule found by its RULE id even if edited
  past naming the kind, re-added if deleted; a rule of the user's naming only default kinds dropped; one that also
  names a kind of the account's own kept — it is that kind's configuration too). The tasks' resiliences are the
  tasks' and stay. One History Unit (since 2026-10-01, every account setting is one). The button is greyed while `modifiedDefaultPeriods` is empty.

#### The filters

- **The tasks' "Schedulable" filter** (yes / no / any, user rule 2026-10-01; `Filters.taskSchedulable`): PRD §9's
  schedulable, read through `SchedulerDomain.isPlaceableTask` — a leaf that still lives in the tree, the predicate
  "start this task now" asks — so a parent, a task only a stored tree holds and a cut one are "no".
- **The restrictive periods' "Default periods" filter** (yes / no / any; it was "Origin": built-in / yours, and
  the stored names `BuiltIn`/`Yours` are kept) keeps the kinds the app ships or the account's own.
- **The "can be added to the calendar at" filter has THREE states** (user rule 2026-10-07; `SearchDomain.CalendarAddFilter`,
  `Filters.calendarAddOn` + `calendarAddKeeping`, `CalendarAddFilterTest`): *what can be added without removing
  anything where the user right-clicked*, *what can be added* (what the calendar's "add…" opens on), *no filter* — a
  drop-down in the Search configurations window, beside the instant it has always had. **"Without removing anything"
  is asked of the ADD ITSELF** (`calendarAddKeepsEverything`): the drafts "Add to the calendar" would lay
  (`calendarDrafts`, over the action's own start and end, `Config.placement`) are put through the reducer that lays
  them, and every panel that was there must still stand over all it stood over, every record be as it was. Never a
  second reading of what refuses what. Asked of every row of the list, so on the state cut down to what the span can
  touch (`calendarAddSurroundings`: the panels within a day of it, no history, no re-plan). A row that lays no panel
  (a ring, a timer, a "creation" row) removes nothing.
- **"Can be added" lists EVERY schedulable task, in a Sleep period as anywhere; a period that refuses a task keeps it
  out of "without removing anything" ONLY** (anomaly 2026-10-07; `calendarAddable`, `calendarTaskStandsIn`,
  `CalendarAddFilterTest`, `SearchCalendarFilterTest`). The user, on "add…" over a Sleep period listing the creation
  row alone: *"all the schedulable tasks (those without children, except the root) must appear in the result list.
  If the filter was 'can be added without removing anything', then the result list would only show the task
  creation element, since the current configurations don't allow any task during a sleep period."* The resilience
  test (`PeriodKinds.multiplier` over `calendarKindsAt` above 0) had been part of "can be added"; it is the stricter
  state's, beside the reducer's answer — the ONE reading of "what refuses what" that state does make, because the
  periods the calendar derives (the schedule's Sleep window, a break) are in no panel the add's reducer could be
  seen to remove. "Add to the calendar" lays what "can be added" lists (`calendarDrafts` asks the same
  `calendarAddable`), the task over the period included.
- **The "without removing anything" state reads the periods AS THE CALENDAR DRAWS THEM** (anomaly 2026-10-07;
  `SearchDomain.calendarKindsAt`, `SearchDomain.drawnPeriodKindsAt` injected by `App` off `CalendarLayersHolder.periods`,
  `CalendarAddFilterTest`). The stored panels cannot say it alone: the schedule's Sleep window is stored over its
  whole night, and the rules cut it where the line crossed it at a screen from what the devices observed, which is
  not in the state — read stored, a right-click at 03:14 at the screen found no task that could be added. Outside
  the span the calendar shows, the stored panels answer. A window still standing AHEAD of the line goes on refusing
  the tasks it refuses — in that state only (the bullet above).
- **The calendar filters** (tasks and restrictive-period kinds): on the calendar at all, every box from a day,
  every box until the end of a day. A day bound needs a box: an element with none fails it. A task's boxes are
  `SchedulerDomain.calendarBoxesOfTask` (its records and every panel placed for it — the scheduler's past reads the
  same funnel); a period kind's are the panels whose `restrictiveKind` it is. Gathered once per `results`, and only
  while one of them is on.
- **The stored configuration is JSON with every field optional**; `decode` still reads the first shape (a line
  of kind names, then the query), and an unknown value falls back to "any".

### The default sub-tree

PRD §4/§7: one per account, grafted under every task the user **creates**. Off by default
(`defaultSubtreeEnabled`), authoritative, and outside `schedulingSignature` — a template schedules nothing
until it is applied to a real cell.

- **The template IS a real task tree** (`DefaultSubtreeTemplate`: a `TreeSnapshot` in the same shape a
  `TaskTreeEntry` stores, rooted at the same `WellKnownIds`). Do not turn it back into a tree of titles — a
  template row must be a real `Task`, or four of the five §13 menu entries have nothing to act on and "edit
  task" has nowhere to write.
- **The window IS the task tree — the same code, not the same look.** `scheduler/ui/TaskTreeView.kt` is the
  ONE tree, drawn **three times**: by `TaskSchedulerScreen` over the account's state, by
  `ui/DefaultSubtreeWindow.kt` over `projectDefaultSubtree()`, and by `ui/SearchWindow.kt` over
  `projectSearchSubtree()`. So it has every gesture and the **full five-entry §13 menu**. A second
  implementation is what shipped before, and it silently lacked the menu entirely. Add a tree feature in
  `TaskTreeView` and all three get it.
- **Nothing is dropped but the switch is added**: the percentage (the row's share **within the template**) and
  the minimum time are both shown and both meaningful, and the switch is one more column after them. Do not
  add a bin button: **the blank title is what deletes**, here as in the tree.
- **Two projections, and the split is the point** (`state/DefaultSubtreeProjection.kt`):
  `projectDefaultSubtree()` merges the live tree UNDER the template so a bound row resolves and the ordinary
  Change Task menu can offer live tasks; `defaultSubtreePriorities()` uses the template's cells/lists **alone**
  because `absoluteTaskPriorities` iterates every cell it is given and would otherwise divide the template's
  shares by the whole account. Ids cannot collide (child lists are `{taskId}/children`, cells come off a shared
  counter) except at the root, which the template shadows.
- **The fold back keeps only what is reachable from the template's root**, and that reachability is the whole
  safety property. The projection re-roots at the template, so the live tree's own top level is
  **unreachable** inside it and `pruneDetachedTree` deletes the account's entire tree in there; what protects
  the tree is that `withDefaultSubtreeCapturedFrom` never *reads* that wreckage. Do not replace this with a
  promise that some cleanup behaves — the guarantee is "only what the template's rows reach is written back",
  nothing weaker.
- **The walk splits at a task the live tree owns, and the live side is written BACK to the live tree.** A row
  pointing at an existing task draws that task's own sub-list — one task id, one sub-list — so editing under
  it is editing the account's tree, exactly as editing under a mirrored cell in the tree is. The template
  still copies **no part** of such a task (that is what would go stale); it keeps the binding, and the task
  plus everything below it crosses to the live half. A task minted under such a row is the **live tree's**:
  which side of the walk reached it is what decides ownership, and the live side never consults
  `ownedByLive`. The id **counters** are written back to both sides.
- **Every intent the window raises is wrapped in `InDefaultSubtree`** — except Undo/Redo, which belong to the
  app's stacks where the window's own `DefaultSubtreeDelta` units are waiting. One gesture is **one** Main
  unit; the inner reductions' units evaporate with the projection. That unit carries **both halves**
  (`DefaultSubtreeDelta.live`, usually empty): a gesture that reached the account's tree through a row
  pointing at a live task moved two things at once, and undoing one of them alone would leave the other
  standing. It is a plain `TreeDiff` applied by the tree's own machinery, and it is absent from every unit
  written before it existed — which is exactly what a template-only unit means.
- **`defaultSubtreeIsEmpty` lives on the STATE, not on the template.** A bound row's title lives on the *live*
  task it points at, so asking the template alone calls it untitled and skips a template that is anything but
  empty.
- **"Does this row carry a switch?" is `SchedulerState.isTitledDefaultSubtreeRow`, never `cell.taskId !=
  null`** — the window that draws the switch, the intent that flips it and the settle's "ends in a titled row"
  all ask that one function. Two rows answer no that the shorthand answered yes about. A row **emptied** keeps
  pointing at its now blank-titled task, and when it was the cell directly above the list's trailing
  placeholder it *becomes* the bottom cell (`applySetCellTitle` drops that placeholder — the inverse of
  Auto-Expansion), so deleting every row of a sub-list leaves one cell that is a placeholder to the tree and
  drew a switch here (2026-09-20, account 3); and the rows under a **bound** row are the LIVE tree's, whose
  cell ids `boundCells` is not keyed by — a switch flipped there wrote an entry the next fold dropped. The
  predicate resolves the title through the live tasks, exactly as `defaultSubtreeIsEmpty` has to.
- **A node's switch is `boundCells`.** Off ⇒ every grafted cell mirrors the row's own `taskId`; on (the
  default) ⇒ a fresh task per graft, carrying the row's title, fields, minimum time and weight row.
- **Every template sub-list is titled cells ending in ONE empty cell**, kept by the tree's own
  `evaluatePostEditCleanup` — never a template-only rule. The window runs it at its edit boundaries, but a
  switch-off row's task belongs to the LIVE tree, which can lose it with no template edit at all (a cancelled
  "New task" draft, a task-tree switch). `SchedulerReducer.settleDefaultSubtree` — after every reduction and on
  decode — empties a cell whose task resolves nowhere and runs that cleanup over the projection, so such a row is
  removed (with its switch), never drawn as an empty row in the middle of its list. The **ending** is healed
  there too: a sub-list whose last row is titled (`isTitledDefaultSubtreeRow` — a blank-titled task is not a
  title, and reading it as one re-folded the whole template on every reduction while
  `ensureTrailingPlaceholder` rightly did nothing) has nowhere left to type, so a placeholder is put back — on
  load as well as after any reduction, because the build that let a bound row eat one wrote that state to disk.
  It returns the same instance when nothing dangles and nothing ends titled; keep both checks to one lookup per
  template cell and per template list, they run on every tick.
- **An id row is NAMED from the tree the task LIVES in, never from the projection being drawn**
  (`changeTaskMenuEntries`' `namingSource`, `TaskTreeView`'s parameter of the same name — the shape
  `colorSource` already has, for the same kind of reason). A path answers *which* task of this title this is,
  which is a fact about the account; both projections re-root the state, so read off the drawing every live
  task is named by where the drawing puts it — PRD §7's Search roots at a task's own sub-list, and the template
  shadows `ROOT_LIST` — or falls back to its child titles or its bare title. On the release account that is **sixty-odd rows all
  reading "planning"** (2026-09-17), the very flattening the path exists to prevent, and the row bound to the
  user's own task was labelled `main / planning / writing` after its place in the TEMPLATE instead of
  `root / long term / socialize / english / writing`, where it lives. So the path **and the titles along it**
  are read from the naming source — sharing `WellKnownIds.ROOT_TASK` means the root segment is otherwise
  titled by whichever tree is drawn — and only a task the account's tree does not hold (a template-owned row)
  is named from the drawing, which is where it lives. What is **offered** and what is **filtered** stay
  questions about the drawn tree: the cell, its siblings and its ancestors are the ones the user can see.
- **Renaming such a row renames the TASK** — the row draws the live task's title because it *is* that task,
  so the rename lands wherever the task is drawn. It was a silent no-op until 2026-09-21, for the same reason
  the sub-tree edit was, and that is now settled rather than open.
- **Emptying one is the exception, and must stay one.** A blank title is what deletes (PRD §4), so blanking it
  through the mirror would delete the user's task out of the account. Emptying **unbinds the cell** instead,
  the same branch a §8 tombstone takes (`applySetCellTitle`'s `keepAsTombstone`,
  `mirrorsLiveTaskInDefaultSubtree`). It used to do the damage the other way round: it blanked the live task's
  title, the cleanup then dropped the list's trailing placeholder (an emptied cell becomes its list's bottom
  one), and the fold put the live title back — the row was still there reading "writing", and the placeholder
  it had eaten was not (2026-09-17, account 3).
- **"Is this cell one of the template's?" is `SchedulerState.isDefaultSubtreeProjection`, never the cell id.**
  The template and the live tree can hold the SAME cell id — both start from the same bare tree, so
  `cell/root/0` is in each of them on a fresh account — and asking `defaultSubtree.tree.cells` alone says yes
  about the account tree's very first cell, which changed what Delete did to the real tree. The flag is set by
  `projectDefaultSubtree()` and by nothing else; it is never encoded, synced or persisted.
- **A row pointing at an existing task shows that task's OWN sub-tree** — a sub-list belongs to the task id —
  drawn by the tree as the ordinary mirror it is, and **edited** as one (above). What the GRAFT must not do is
  write the template's children into that task's sub-list: the row mirrors, so the template's own children are
  not applied under it.
- The chrome still lives in **one** place — `ui/TaskSheetChrome.kt` (`SheetColors`, `INDENT_STEP_DP`,
  `taskSheetGuideLines`, `TaskSheetExpandArrow`, `TaskSheetTitleBounds`).
- **The promise is made once, at `endEditSession`**, and only when the session **created** the task
  (`taskId !in session.treeBefore.tasks`). Not per keystroke (each one re-runs the naming), and not when the
  session reused an existing task (its sub-tree already came with the id). A sub-list that already holds a
  cell is never seeded.
- **Asking for a sub-tree while a cell is being edited ends that session first** (`ToggleExpand` is a PRD §4
  Forced Exit, like clicking another cell). Otherwise the arrow opens the just-named task onto its bare
  placeholder. The promise is made in the forced exit and paid by the toggle that follows it.
- **The graft leaves the cell it promised COLLAPSED.** Creating a task is not asking to see the template unfold
  under it: the row just typed would jump down the screen behind a block of rows the user did not write, on
  every single creation. `applySetCellTitle` already dropped the cell from `expanded` where it minted the
  sub-list, so `endEditSession` adds nothing back — only the gestures that *mean* to open it do (the arrow,
  Tab into the child, "add default sub-tree", which is the asking and therefore still expands).
- **The graft drives `applySetCellTitle` / `applyAssignTaskId`**, so occurrences, `childTaskIds`, the title
  index and auto-expansion stay owned by the code that already owns them. Never a second copy of those rules.
- **THE TEMPLATE IS OWED, NOT WRITTEN — and that is the whole of why the rule can be universal.** It
  appears under **every** new task id, in all three drawings of the tree and including the rows the graft
  itself lays down, so what it describes has no bottom. What a task stores is therefore a **promise**
  (`Task.pendingDefaultSubtree`): the template lists whose rows are owed here.
  `materializeDefaultSubtree` pays it the first time a gesture **opens** the cell (the expand arrow, Tab
  into the child), so an account holds exactly what has been looked at, and looking is what makes the next
  round exist.
  - Written eagerly it does not terminate. The §4 window dispatches against `projectDefaultSubtree()`,
    where the template **is** the tree, so a row typed there is a new task id and the whole template landed
    under it — and that copy was part of the template the *next* row pulled in. Four rows had become 41
    tasks nested `planning / AI / planning / AI / …`, and the `AI` row's id menu offered a second `AI`
    nobody had written (2026-09-21, account 3). The fixtures never caught it because `withTemplate` builds
    its rows with the switch still off.
  - **One gesture writes one round.** `applyDefaultSubtreeTemplate` lays the owed lists' rows and descends
    no further; each row it writes owes, in order, **its own template row's child list and then the
    template's root** — the copy of that row's sub-tree, and the "it is a new task id too" part. It calls
    the editing primitives *directly*, never the `SetCellTitle` intent, so nothing re-enters the reducer.
  - **A task that owes the template is still a LEAF**, which is what keeps it schedulable. A tree whose
    every task were born a parent would have no leaves at all, and the scheduler places leaves.
  - **The switch is read when the promise is PAID**, not when it was made — PRD §7's "whether the policy is
    *currently* applied". The promise itself waits. It is dropped **unpaid** once the sub-list holds a row
    of its own: the user built that sub-tree, and the template has nothing to add to it.
  - **Opening is two history units**: the rows (`TreeMutationDelta`, "Default sub-tree") and then the
    toggle. `ToggleExpandDelta` undoes by expanding again, so it can carry no tree mutation — the same
    shape a forced exit followed by the expand arrow already had.
  - §13's **"add default sub-tree"** writes its round there and then: that one is the asking, so it does
    not wait to be opened. It is one round like any other.
- A binding the live tree cannot honour (a task only the template knows, deleted, another task tree, or
  Constraint 2) falls back to a new task — the task is not in this list, so dropping the row would lose it
  silently. **Constraint 1 is the one exception and it SKIPS**: the list already holds that very task, so the
  row has nothing to add, and a clone would put its title in twice over a task already sitting there. Asked
  as `templateTaskId in siblingTaskIds(working, target)`, never as the whole of `canAssignTaskId` — the two
  refusals mean opposite things here.
- **Only a paste of FOREIGN text seeds** — the gate is the clipboard's **id**, not `PasteIdentity`. An id
  means the app wrote that text, so what is landing is a task's own content: a copied sub-tree comes back as
  itself whether it lands as a Mirror, a Restore, or a Fresh clone (`canAssignTaskId` refused the id here).
  Only a payload with **no id at all** — another app's tab-indented list, or a pre-1.6.0 clipboard — is a task
  the user is creating. `graftDefaultSubtree`'s empty-sub-list guard then keeps the clipboard's own children
  from being seeded over. The other internal `applySetCellTitle` callers still never graft.
- **The §13 menu's "add default sub-tree" is the explicit answer** (`AddDefaultSubtree`), and it is
  deliberately unlike the graft: it ignores the on/off switch (that switch governs the *automatic* graft, and
  this is the asking) and it does not care whether the task is new. It acts on `contextMenuCopyTargets` — the
  whole block inside a multi-selection, exactly as "copy" does — as one Main history unit. Offered only where a
  template exists.
- **"Is this row populated?" is `SchedulerDomain.isTextuallyEmptyCell`, never `cell.taskId != null`** —
  the whole-tree half of the rule `isTitledDefaultSubtreeRow` states for the template, and it binds every
  step of the graft: which cell is skipped as empty (`defaultSubtreeApplicationTargets`), which trailing row
  the template is typed into (`applyDefaultSubtreeTemplate`), and whether a sub-list counts as already built
  (`graftDefaultSubtree`, `materializeDefaultSubtree`). A row **emptied** keeps pointing at its now
  blank-titled task and *becomes* its list's trailing placeholder, so the shorthand found no row to type into
  in a sub-list whose last one had been emptied — and the whole reduction wrote nothing (2026-09-21,
  account 3: "add default sub-tree" did nothing at all).
- **It lands under the CELL THE MENU WAS OPENED ON, beside whatever that cell already parents — never on
  its descendants** (`defaultSubtreeApplicationTargets`, which is now a filter and no longer a walk). It used
  to fill the sub-tree's *leaves* instead, on the reading that a template says how a piece of work breaks
  down, so asking for it on a cell already broken down asks for it on the pieces. That is not how the gesture
  reads: right-clicking `why / how to measure improvement` wrote the rows into a grandchild two levels below
  it, a row the user never named (2026-09-21, account 3). To seed a piece, right-click the piece — this entry
  acts on what was clicked, like every other §13 entry. Each target is expanded, or rows landing at the
  bottom of its sub-list would be invisible.
- **A task is filled once, by id.** One sub-list serves every occurrence, so two selected cells pointing at
  one task are one sub-list: filling it twice would write the template in twice.

### Task trees are tasks (formerly "live alternatives, not backups")

Until 2026-11-16 the account held named trees beside the live one, one of them on screen at a time
(`SelectTaskTree`, `CreateTaskTree`, links between their tasks). They are tasks under the root now
(§ *A task tree IS a task under the root*); what remains of them is the decode that brings them in.

---

