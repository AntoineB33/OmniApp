package org.example.project.scheduler.domain

import org.example.project.claudelogs.ClaudeLogCatalog
import org.example.project.claudelogs.ClaudeLogKind
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.CategoryKind
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState

/**
 * User rule 2026-11-02: **[child] is a child of [parent]**, both elements named as the Search window names its rows
 * ([SearchDomain.keyOf]: `Timer/timer-3`). Authoritative, persisted and synced, one row per link. Its [id] is made of the two
 * ([ElementTree.linkId]), so two devices making the same link make one row. The order among one parent's children is [rank]:
 * the rows of a sync come back in no order of theirs.
 *
 * **Carrying a category is being a child of it**: a category is an element, so an element's categories are its parents that
 * are categories, and there is no second list. A key naming what the account no longer holds is ignored, never removed: an
 * undo of the deletion brings the element back with its links (the rule of a category id on a task).
 */
data class ElementLink(val id: String, val parent: String, val child: String, val rank: Double = 0.0)

/**
 * User request 2026-11-29 (walked: *"sorted by the time the user gave them this category"*): **when the element [id]
 * names was given the category** - [id] is [ElementTree.linkId] of the category's key and the element's, whether the
 * category is carried by a link or by a task's own `categoryIds`. Authoritative: the history that said it is trimmed
 * (1000 units a category), so the time is kept here, written in the commit that gave it and, for a unit leaving the
 * history, from that unit (`SchedulerReducer.commitDelta`). Persisted and synced, one row each; never in a delta, so an
 * undo or a redo is exactly what it was. `SearchDomain.categoryGivenAt` reads it.
 */
data class CategoryTime(val id: String, val atMillis: Long)

/**
 * **The one reading of "parent" and "child" between elements.** Two things stay where they were, and this routes to them:
 * a task's children are its sub-list's tasks (the tree), and the categories a task carries are [org.example.project.scheduler.model.Task.categoryIds].
 * Every other relation is an [ElementLink].
 */
object ElementTree {
    fun linkId(parent: String, child: String): String = "$parent>$child"

    fun kindOf(key: String): Kind? = Kind.entries.firstOrNull { it.name == key.substringBefore('/') }

    private fun idOf(key: String): String = key.substringAfter('/')

    private fun taskIdOf(key: String): TaskId? = TaskId(idOf(key)).takeIf { kindOf(key) == Kind.Task }

    /** The panel a calendar block's key names (`calendar requirements.md`: an interval of an element); null for any other key. */
    private fun panelIdOf(key: String): String? = idOf(key).takeIf { kindOf(key) == Kind.CalendarBlock }

    /** The key of the calendar block [panelId] is: an interval of an element, a child of the categories it carries. */
    fun blockKey(panelId: String): String = Kind.CalendarBlock.name + "/" + panelId

    fun categoryKey(id: org.example.project.scheduler.model.CategoryId): String = Kind.Category.name + "/" + id.value

    /** What [key]'s window can be told to add under: everything but a "creation" row, which is a command and no element. */
    fun isElement(kind: Kind): Boolean = kind != Kind.Creation

    /** What can be told apart as an element to pick: the kinds of the account, the others coming and going on their own. */
    private val PICKED_KINDS =
        listOf(
            Kind.Category, Kind.RestrictivePeriod, Kind.Alarm, Kind.Timer, Kind.Chrono, Kind.Quota, Kind.Reminder,
            Kind.WorkplaceSetup,
        )

    /**
     * What a parent can be, as the "List of parents" searches it ([SearchDomain.parentsListConfig]): a task and every kind
     * of the account to pick, but a category, which has its own actions ("Add a category").
     */
    val PARENT_KINDS: List<Kind> = listOf(Kind.Task) + PICKED_KINDS.filter { it != Kind.Category }

    /**
     * The direct children of [key], in their order. A Claude Code log entry's come first, read off [claudeLogs]
     * ([ClaudeLogCatalog.childrenOf]: a prompt's reasoning chain and answer, a chain's answer), derived and never linked.
     */
    fun childrenOf(state: SchedulerState, key: String, claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY): List<String> {
        val links = state.elementLinks.filter { it.parent == key }.sortedWith(compareBy({ it.rank }, { it.id })).map { it.child }
        // User rule 2026-11-13: a node of the configurations tree has its search configurations as children, derived.
        // User 2026-12-18: a category's are the tree as the account reshaped it ([SearchDomain.ConfigurationShape]).
        if (kindOf(key) == Kind.SearchConfiguration) {
            val code = SearchDomain.configurationShapeOf(state).keptLayoutChildren(key)
                ?: SearchDomain.configurationChildIds(idOf(key)).map { Kind.SearchConfiguration.name + "/" + it }
            return (code + links).distinct()
        }
        // User rule 2026-11-21: an md element's children are the md elements its text links to as children (`[[>Name]]`),
        // derived from the text ([MdDomain.childIdsOf]), then its links.
        if (kindOf(key) == Kind.Md) {
            val md = state.mdElements.firstOrNull { it.id == idOf(key) } ?: return links
            return (MdDomain.childIdsOf(state.mdElements, md).map(MdDomain::keyOf) + links).distinct()
        }
        // User 2026-12-01: a context's children are the ▾ contexts opening from its lists ([ContextDomain.arrowsOf]), derived.
        if (kindOf(key) == Kind.Context) return (ContextDomain.arrowsOf(idOf(key)).map(ContextDomain::keyOf) + links).distinct()
        val derived = claudeChildren(key, claudeLogs)
        val own = if (derived.isEmpty()) links else (derived + links).distinct()
        val taskId = taskIdOf(key)
        if (taskId != null) {
            val listId = state.tasks[taskId]?.childListId ?: return own
            val titled = state.lists[listId]?.cellIds.orEmpty().mapNotNull { state.cells[it]?.taskId }
                .filter { state.tasks[it]?.title?.isNotEmpty() == true }
            return titled.map(SearchDomain::taskKey).distinct() + own
        }
        if (kindOf(key) != Kind.Category) return own
        val categoryId = org.example.project.scheduler.model.CategoryId(idOf(key))
        // …then the intervals carrying it ([org.example.project.scheduler.model.TaskPanel.categoryIds]), in time order.
        val blocks = state.panels.filter { categoryId in it.categoryIds }.sortedBy { it.startEpochMillis }.map { blockKey(it.id) }
        return state.tasks.values.filter { categoryId in it.categoryIds }.sortedBy { it.title.lowercase() }.map { SearchDomain.taskKey(it.id) } + blocks + own
    }

    /** The children [claudeLogs] gives a Claude Code log entry [key]: none for any other key. */
    private fun claudeChildren(key: String, claudeLogs: ClaudeLogCatalog): List<String> {
        if (kindOf(key) !in SearchDomain.CLAUDE_KINDS) return emptyList()
        return claudeLogs.childrenOf(idOf(key)).map { (kind, id) ->
            val childKind = when (kind) {
                ClaudeLogKind.Prompt -> Kind.ClaudePrompt
                ClaudeLogKind.Answer -> Kind.ClaudeAnswer
                ClaudeLogKind.Reasoning -> Kind.ClaudeReasoning
            }
            childKind.name + "/" + id
        }
    }

    /** The direct parents of [key], categories included: a task's are the tree's and what it carries, then the links'. */
    fun parentsOf(state: SchedulerState, key: String): List<String> {
        val links = state.elementLinks.filter { it.child == key }.map { it.parent }
        // User 2026-12-18: a search configuration's categories, as the account reshaped the tree ([SearchDomain.ConfigurationShape]).
        if (kindOf(key) == Kind.SearchConfiguration) {
            return (SearchDomain.configurationShapeOf(state).layoutParents[key].orEmpty() + links).distinct()
        }
        // User rule 2026-11-21: the md elements whose text makes it their child ([MdDomain.childIdsOf]).
        if (kindOf(key) == Kind.Md) return (MdDomain.parentIdsOf(state.mdElements, idOf(key)).map(MdDomain::keyOf) + links).distinct()
        // User 2026-12-01: a ▾ context's parent is the context of the list it opens from ([ContextDomain.openerOf]).
        if (kindOf(key) == Kind.Context) return (listOfNotNull(ContextDomain.openerOf(idOf(key))?.let(ContextDomain::keyOf)) + links).distinct()
        panelIdOf(key)?.let { panelId ->
            val carried = state.panels.firstOrNull { it.id == panelId }?.categoryIds.orEmpty().map(::categoryKey)
            return (carried + links).distinct()
        }
        val taskId = taskIdOf(key) ?: return links
        val parents = TaskPathsDomain.places(state, taskId).map { SearchDomain.taskKey(it.second) }.distinct()
        val categories = state.tasks[taskId]?.categoryIds.orEmpty().map(::categoryKey)
        return (parents + categories + links).distinct()
    }

    /**
     * [parentsOf] of every element at once, as sets: what a filter over a whole list asks ([SearchDomain.Filters.noParentOfKinds]),
     * the tree walked once instead of once per row. An element with no parent has no entry.
     */
    fun parentIndex(state: SchedulerState): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        fun add(child: String, parent: String) = out.getOrPut(child, ::LinkedHashSet).add(parent)
        for ((task, parents) in TaskPathsDomain.allParents(state)) parents.forEach { add(SearchDomain.taskKey(task), SearchDomain.taskKey(it)) }
        for (task in state.tasks.values) task.categoryIds.forEach { add(SearchDomain.taskKey(task.id), categoryKey(it)) }
        for (panel in state.panels) panel.categoryIds.forEach { add(blockKey(panel.id), categoryKey(it)) }
        for (link in state.elementLinks) add(link.child, link.parent)
        for ((child, parents) in MdDomain.parentIndex(state.mdElements)) parents.forEach { add(child, it) }
        for (context in ContextDomain.CONTEXTS) ContextDomain.openerOf(context.id)?.let { add(ContextDomain.keyOf(context.id), ContextDomain.keyOf(it)) }
        for ((child, parents) in SearchDomain.configurationShapeOf(state).layoutParents) parents.forEach { add(child, it) }
        return out
    }

    /**
     * User rule 2026-11-13, the **parent distance**: what stands above [keys] by level — the first holds their direct
     * parents (distance 1), the next the parents of those not met yet (distance 2)… An element is at its SHORTEST
     * distance, once; the levels end where nothing new stands above. [parents] is [parentIndex].
     */
    fun parentLevels(parents: Map<String, Set<String>>, keys: Collection<String>): List<Set<String>> {
        val seen = HashSet<String>()
        val levels = ArrayList<Set<String>>()
        var frontier: Collection<String> = keys
        while (true) {
            val next = LinkedHashSet<String>()
            for (key in frontier) parents[key].orEmpty().forEach { if (seen.add(it)) next.add(it) }
            if (next.isEmpty()) return levels
            levels += next
            frontier = next
        }
    }

    /**
     * The parents of [keys] at a distance of exactly [distance] ([parentLevels]: each at its shortest); null: at the
     * highest distance — the last level. Anomaly 2026-11-16 (*"I set the parent distance to 2 for this list, however I
     * still see the direct parent"*): a distance is one level, not every level up to it.
     */
    fun parentsWithin(parents: Map<String, Set<String>>, keys: Collection<String>, distance: Int?): Set<String> {
        val levels = parentLevels(parents, keys)
        return (if (distance == null) levels.lastOrNull() else levels.getOrNull(distance.coerceAtLeast(1) - 1)).orEmpty()
    }

    /** The highest parent distance of [keys]: how many levels stand above them; 0 with no parent. */
    fun highestParentDistance(state: SchedulerState, keys: Collection<String>): Int = parentLevels(parentIndex(state), keys).size

    /** Everything under [key] at any depth, nearest first, each once; [key] itself only where a merge made a loop. */
    fun descendantsOf(state: SchedulerState, key: String): List<String> {
        val seen = LinkedHashSet<String>()
        val pending = ArrayDeque(childrenOf(state, key))
        while (pending.isNotEmpty()) {
            val next = pending.removeFirst()
            if (seen.add(next)) pending.addAll(childrenOf(state, next))
        }
        return seen.toList()
    }

    /**
     * **What may be a child of what**, the one rule. docs/general/window_row.md (user 2026-12-20): *"Any element can be
     * associated with any element, as children, parents, or neither one of them"* — itself and what stands under it
     * included, so a cycle is allowed ([below] is kept for the callers' signature).
     *
     * User rule 2026-11-12: *"The task element can only have other task elements as children, but in the action section, any
     * element can be linked to any element."* So a task under a task is the tree's, through its own assignment rule — the
     * tree holds tasks alone — and any other element under a task is a link, which the actions section's "Add a parent"
     * makes ([childrenOf] lists both). A task under a category is carried by the task ([parentIntents]), and a task cell
     * category is carried by one occurrence of a task, never by the task: no task is its child. [below] is what stands
     * under [child], for a caller asking about several parents.
     */
    fun canLink(state: SchedulerState, parent: String, child: String, @Suppress("UNUSED_PARAMETER") below: Collection<String> = emptyList()): Boolean {
        val parentKind = kindOf(parent) ?: return false
        val childKind = kindOf(child) ?: return false
        if (!isElement(parentKind) || !isElement(childKind)) return false
        if (parentKind == Kind.Task && childKind == Kind.Task) {
            return TaskPathsDomain.canAddUnder(state, TaskId(idOf(child)), TaskId(idOf(parent)))
        }
        if (parentKind == Kind.Category) {
            val category = state.categories.firstOrNull { it.id.value == idOf(parent) } ?: return false
            if ((childKind == Kind.Task || childKind == Kind.CalendarBlock) && category.kind != CategoryKind.TaskId) return false
            if (child in childrenOf(state, parent)) return false
        }
        // User 2026-12-18: the configurations tree is the user's to reshape — under its root and its categories, any element
        // not there already; nothing under a configuration itself, nor under what a window computes ("Currently on"…).
        if (parentKind == Kind.SearchConfiguration) {
            if (!SearchDomain.isShapedConfigurationNode(parent) || child in childrenOf(state, parent)) return false
        }
        return state.elementLinks.none { it.parent == parent && it.child == child }
    }

    /** [links] with [child] at the end of [parent]'s children; as they were when it stands there. */
    fun linked(links: List<ElementLink>, parent: String, child: String): List<ElementLink> {
        val id = linkId(parent, child)
        if (links.any { it.id == id }) return links
        val rank = (links.filter { it.parent == parent }.maxOfOrNull { it.rank } ?: 0.0) + 1.0
        return links + ElementLink(id, parent, child, rank)
    }

    /** [links] without [child] under [parent]. */
    fun unlinked(links: List<ElementLink>, parent: String, child: String): List<ElementLink> = links.filterNot { it.parent == parent && it.child == child }

    /**
     * Whether the row of [child] under [parent] can be taken out from there: the last place of a task in the tree cannot,
     * nor what the Claude Code logs make a child.
     */
    fun canUnlink(state: SchedulerState, parent: String, child: String, claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY): Boolean {
        // What the logs make a child (a prompt's answer) is read off them, so no ✕ takes it out.
        if (child in claudeChildren(parent, claudeLogs)) return false
        // Nor what a configuration holds itself (its check boxes) or a window computes; a category's children are the user's
        // to take off (user 2026-12-18, [SearchDomain.ConfigurationShape]).
        if (kindOf(parent) == Kind.SearchConfiguration && !SearchDomain.isShapedConfigurationNode(parent) &&
            idOf(child) in SearchDomain.configurationChildIds(idOf(parent))
        ) return false
        // Nor what an md text makes a child (`[[>Name]]`): the text says it, and is where it is taken out.
        if (kindOf(parent) == Kind.Md && kindOf(child) == Kind.Md) {
            val md = state.mdElements.firstOrNull { it.id == idOf(parent) }
            if (md != null && idOf(child) in MdDomain.childIdsOf(state.mdElements, md)) return false
        }
        val taskId = taskIdOf(child) ?: return true
        if (kindOf(parent) != Kind.Task) return true
        val places = TaskPathsDomain.places(state, taskId)
        return places.size > 1 && places.any { SearchDomain.taskKey(it.second) == parent }
    }

    /**
     * The intents that make [parent] a parent of each of [children] ([on]) or no longer one. A task under a task goes
     * through the tree, a task under a category through what it carries, and every other link is one list edit. What
     * [canLink] refuses is left out, so one refused child does not stop the others.
     */
    fun parentIntents(state: SchedulerState, children: List<String>, parent: String, on: Boolean): List<SchedulerIntent> {
        val kept = children.filter { child ->
            if (ElementDefaults.isCreationKey(child)) {
                // User 2026-12-16: a "New …" row holds the parents a new element is given ([ElementDefaults]), as links.
                ElementDefaults.levelOfKey(child) != null && (!on || kindOf(parent)?.let(::isElement) == true)
            } else {
                kindOf(child)?.let(::isElement) == true && (!on || canLink(state, parent, child))
            }
        }
        val parentKind = kindOf(parent)
        val tasks = kept.mapNotNull(::taskIdOf)
        val out = ArrayList<SchedulerIntent>()
        val inTree =
            when (parentKind) {
                Kind.Task -> {
                    val parentId = TaskId(idOf(parent))
                    tasks.forEach { task ->
                        if (on) {
                            out += SchedulerIntent.AddTaskPath(task, parentId)
                        } else {
                            TaskPathsDomain.places(state, task).firstOrNull { it.second == parentId }
                                ?.let { out += SchedulerIntent.RemoveTaskPath(it.first) }
                        }
                    }
                    true
                }
                Kind.Category -> {
                    val carried = tasks.filter { (org.example.project.scheduler.model.CategoryId(idOf(parent)) in state.tasks[it]?.categoryIds.orEmpty()) != on }
                    if (carried.isNotEmpty()) {
                        out += SchedulerIntent.SetTasksCategory(carried, org.example.project.scheduler.model.CategoryId(idOf(parent)), on)
                    }
                    true
                }
                else -> false
            }
        // An interval under a category carries it itself ([SchedulerIntent.SetPanelsCategory]: the edit makes it the user's).
        val blocks = if (parentKind == Kind.Category) kept.mapNotNull(::panelIdOf) else emptyList()
        if (blocks.isNotEmpty()) {
            out += SchedulerIntent.SetPanelsCategory(blocks, org.example.project.scheduler.model.CategoryId(idOf(parent)), on)
        }
        val loose = (if (inTree) kept.filter { taskIdOf(it) == null } else kept).filter { panelIdOf(it) == null || parentKind != Kind.Category }
        // User 2026-12-18: a child the code gives a category of the configurations tree is taken off it, or put back, in
        // the account's row of what was taken off ([SearchDomain.UNLINKED_CONFIGURATIONS_ROW]); any other child is a link.
        val code = SearchDomain.layoutChildKeys(parent)?.toSet().orEmpty()
        val (shaped, rest) = loose.partition { it in code }
        if (shaped.isNotEmpty()) {
            val before = SearchDomain.unlinkedConfigurations(state.contextDefaults)
            val ids = shaped.map { linkId(parent, it) }
            val after = if (on) before - ids.toSet() else before + ids
            if (after != before) out += SchedulerIntent.SetContextDefaults(SearchDomain.withUnlinkedConfigurations(state.contextDefaults, after))
        }
        val next = rest.fold(state.elementLinks) { links, child -> if (on) linked(links, parent, child) else unlinked(links, parent, child) }
        if (next != state.elementLinks) out += SchedulerIntent.SetElementLinks(next)
        return out
    }

    /** The categories [key] carries, by title: what its row says. A task's say it in their own column. */
    fun categoryTitles(state: SchedulerState): Map<String, List<String>> {
        val titles = state.categories.associate { categoryKey(it.id) to it.title }
        val linked = state.elementLinks.filter { it.parent in titles }.groupBy({ it.child }, { titles.getValue(it.parent) })
        val carried = state.panels.filter { it.categoryIds.isNotEmpty() }.associate { panel ->
            blockKey(panel.id) to panel.categoryIds.mapNotNull { titles[categoryKey(it)] }
        }.filterValues { it.isNotEmpty() }
        return if (carried.isEmpty()) linked else carried.entries.fold(linked) { out, (key, own) -> out + (key to (own + out[key].orEmpty()).distinct()) }
    }

    /**
     * `docs/general/directed graph.md`: **the "direct parents" list of each element** that has one, by key: the elements it must stand right
     * under ([CategoryLayout]) — those "Parents" adds, but the category objects, which are its categories. One the account no longer
     * holds is none. Of a task, those that are no task: under the others it is in the tree (user 2027-01-02: a task's direct parent need be no task).
     */
    fun linkedParents(state: SchedulerState): Map<String, List<String>> {
        val links = state.elementLinks.filter { it.child != it.parent && kindOf(it.parent) != Kind.Category }
        if (links.isEmpty()) return emptyMap()
        val held = SearchDomain.resolve(state, links.map { it.parent }.distinct(), { emptyMap() }).mapTo(HashSet(), SearchDomain::keyOf)
        return links.filter { it.parent in held }.groupBy({ it.child }, { it.parent })
    }

    /** [linkedParents], and what each element, a task too, is right under by its formula ([GraphFormulas.Graph.placesOf]). */
    fun directParents(state: SchedulerState): Map<String, List<String>> {
        val linked = linkedParents(state)
        val placed = GraphFormulas.graphOf(state)?.placed.orEmpty()
        val all = if (placed.isEmpty()) linked else linked + placed.mapValues { (key, of) -> (linked[key].orEmpty() + of).distinct() }
        // (a task right under an element that is no task has its places in the tree beside it)
        return if (all.keys.none { kindOf(it) == Kind.Task }) all
        else all.mapValues { (key, of) -> if (kindOf(key) == Kind.Task) (GraphFormulas.parentsOf(state, key) + of).distinct() else of }
    }

    /** **Every element above another in the graph**, by key: its categories and its direct parents, and what is above those. */
    fun ascendants(state: SchedulerState): (String) -> Set<String> {
        val parents = directParents(state)
        val categories = categoriesAbove(state)
        if (parents.isEmpty()) return categories
        return { key ->
            val all = LinkedHashSet<String>()
            val from = arrayListOf(key)
            while (from.isNotEmpty()) from.removeAt(from.size - 1).let { k -> (categories(k) + parents[k].orEmpty()).forEach { if (all.add(it)) from += it } }
            all
        }
    }

    /**
     * **Every category an element is in**, by key: those it carries (a task, an interval, any element linked under one), and
     * those the user put these under. One the account no longer holds is none. What a [CategoryDag] is made of.
     */
    fun categoriesAbove(state: SchedulerState): (String) -> Set<String> {
        // An element that is a category of another is one too, while the account holds it (`docs/general/directed graph.md`).
        val held = state.categories.mapTo(HashSet()) { categoryKey(it.id) }
        val inTree = ElementCategories.allTreeCategories(state)
        held += SearchDomain.resolve(state, (state.elementCategories.map { it.parent } + inTree.values.flatten()).distinct(), { emptyMap() }).map(SearchDomain::keyOf)
        val direct = HashMap<String, MutableList<String>>()
        fun add(child: String, parent: String) {
            if (parent in held) direct.getOrPut(child, ::ArrayList).add(parent)
        }
        for (task in state.tasks.values) task.categoryIds.forEach { add(SearchDomain.taskKey(task.id), categoryKey(it)) }
        for (panel in state.panels) panel.categoryIds.forEach { add(blockKey(panel.id), categoryKey(it)) }
        // (any other link is a direct parent: [directParents])
        for (link in state.elementLinks) if (kindOf(link.parent) == Kind.Category) add(link.child, link.parent)
        for (link in state.elementCategories) add(link.child, link.parent)
        // (of a task right under another element too, the one it is under in the tree is one of its places, and not above it in the others)
        val right = directParents(state)
        for ((task, parents) in inTree) if (SearchDomain.taskKey(task) !in right) parents.forEach { add(SearchDomain.taskKey(task), it) }
        // (a child link names an md element there is: held)
        for ((md, parents) in MdDomain.parentIndex(state.mdElements)) direct.getOrPut(md, ::ArrayList) += parents
        return { key ->
            val all = LinkedHashSet<String>()
            val from = arrayListOf(key)
            while (from.isNotEmpty()) direct[from.removeAt(from.size - 1)]?.forEach { if (all.add(it)) from += it }
            all
        }
    }

    /**
     * What the element selector of "Add a parent" lists: every element of the account, as key and name. The windows, the
     * history and the logs come and go on their own, so they are reached by the Search window's own lists instead.
     */
    fun pickable(state: SchedulerState): List<Pair<String, String>> {
        // The rows a Search window lists ([SearchDomain.kindRows]), the global root among them — not a second listing of
        // the tasks that drifted from it (it kept a blank title and missed a stored tree's tasks).
        val tasks = SearchDomain.kindRows(state, Kind.Task, "", { emptyMap() }, withRoot = true)
            .sortedBy { it.name.lowercase() }.map { SearchDomain.keyOf(it) to Kind.Task.label + ": " + it.name }
        val items = PICKED_KINDS.flatMap { kind -> SearchDomain.kindRows(state, kind, "", { emptyMap() }).map { SearchDomain.keyOf(it) to kind.label + ": " + it.name } }
        return tasks + items
    }

    /** The setups applying the setup [id] applies: itself, then what stands under it, each once. */
    fun workplaceFamily(state: SchedulerState, id: String): List<WorkplaceSetup> {
        val byId = state.workplaceSetups.associateBy { it.id }
        val key = Kind.WorkplaceSetup.name + "/" + id
        val under = descendantsOf(state, key).filter { kindOf(it) == Kind.WorkplaceSetup }.mapNotNull { byId[idOf(it)] }
        return (listOfNotNull(byId[id]) + under).distinctBy { it.id }
    }

    /**
     * The Search window a double-click on the blank field under [parent] opens, on [page]: its kind (a category has children
     * of every kind), [parent] excluded from the list as no child of itself, and [SearchDomain.Config.elementSource] saying
     * where it comes from, for "Add a parent".
     */
    fun childSearchConfig(parent: String, page: String): SearchDomain.Config {
        val config = SearchDomain.pageDefaultConfig(page)
        val kind = kindOf(parent)?.takeIf { it != Kind.Category }
        return config.copy(
            kinds = kind?.let(::setOf) ?: config.kinds,
            filters = config.filters.copy(excludedElements = setOf(parent)),
            elementSource = parent,
            // A kind the page does not hold (a workplace setup's children on the Task Scheduler page) is offered all the same.
            pageTypesOnly = config.pageTypesOnly && (kind == null || kind in config.offeredKinds),
            // User rule 2026-11-25: the creation row at the top — its parent excluded is no filter of the user's, and a
            // category's children of every kind still lead with what makes one.
            sorts = SearchDomain.CREATION_FIRST_SORTS,
            sortFollowsDefault = false,
        )
    }
}
