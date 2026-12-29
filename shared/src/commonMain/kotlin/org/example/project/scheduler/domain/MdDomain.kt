package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.planQ

/**
 * User rule 2026-11-19: *"Add the md element type. In the action section for an element (like a task element), the user can
 * add md elements. It replaces the current text of a task element. Association between elements doesn't mean one is the
 * child of the other."*
 *
 * **An md element is a markdown text** ([text]), **associated with the elements it is about** ([of], their Search keys,
 * `Kind/id`). An association is no link of [ElementTree]: neither is a parent nor a child of the other, and nothing in the
 * tree of parents and children reads it.
 */
data class MdElement(
    val id: String,
    val text: String = "",
    /** The keys of the elements this one is associated with, in the order it was associated with them. */
    val of: List<String> = emptyList(),
)

object MdDomain {
    /**
     * User rule 2026-11-20: the md element the scheduler's menu showed alone until 2026-12-22, *"one called life context"*. A fixed
     * id, so two devices that make it make the same row; made at the first press of its button ([withLifeContext]).
     */
    const val LIFE_CONTEXT_ID: String = "md-life-context"
    const val LIFE_CONTEXT_TEXT: String = "# Life context"

    /** [elements] with the Life context md element, or null when it is there already (renamed or not: its id says it). */
    fun withLifeContext(elements: List<MdElement>): List<MdElement>? =
        if (elements.any { it.id == LIFE_CONTEXT_ID }) null else elements + MdElement(LIFE_CONTEXT_ID, LIFE_CONTEXT_TEXT)

    /** The first free `md-N`. */
    fun mintId(used: Collection<String>): String {
        val taken = used.toHashSet()
        var n = 1
        while ("md-$n" in taken) n++
        return "md-$n"
    }

    /** What a Search row names it by: its first line that says something, without the markdown marks in front of it. */
    fun title(element: MdElement): String =
        element.text.lineSequence().map { it.trim().trimStart('#', '-', '*', '>', ' ').trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()

    /** The md elements associated with [key], in the account's order. */
    fun associatedWith(state: SchedulerState, key: String): List<MdElement> = state.mdElements.filter { key in it.of }

    /** The md elements associated with any of [keys], each once. */
    fun associatedWithAny(state: SchedulerState, keys: Collection<String>): List<MdElement> {
        val wanted = keys.toHashSet()
        return state.mdElements.filter { md -> md.of.any { it in wanted } }
    }

    /** [elements] with a new md element of [text] associated with [keys], under [id]. */
    fun added(elements: List<MdElement>, id: String, keys: List<String>, text: String = ""): List<MdElement> =
        elements + MdElement(id = id, text = text, of = keys.distinct())

    /** [elements] with [id] no longer associated with any of [keys]: the element itself stays, an md of its own. */
    fun dissociated(elements: List<MdElement>, id: String, keys: Collection<String>): List<MdElement> =
        elements.map { if (it.id == id) it.copy(of = it.of - keys.toSet()) else it }

    /** The id the text a task held is lifted into: a function of the task, so two devices lift it into the same row. */
    fun liftedId(taskId: TaskId): String = "md-task-" + taskId.value

    /**
     * User rule 2026-11-19, *"it replaces the current text of a task element"*: **the text a task holds is moved into an md
     * element associated with it** — on decode (what an older build wrote) and wherever a task is made with a text (a paste,
     * the default sub-tree, a copy). [taskIds] null walks every task. A task whose lifted element is already there (another
     * device lifted it) only loses its text. The ONE place a task's text becomes an md element.
     */
    fun liftTaskTexts(state: SchedulerState, taskIds: Collection<TaskId>? = null): SchedulerState {
        val ids = taskIds ?: state.tasks.keys
        val texted = ids.mapNotNull { id -> state.tasks[id]?.takeIf { it.text.isNotEmpty() } }
        if (texted.isEmpty()) return state
        val present = state.mdElements.mapTo(HashSet()) { it.id }
        // On decode another device may have lifted the same text already; a task made with a text later is given a new one.
        val lifted =
            texted.filter { taskIds != null || liftedId(it.id) !in present }.map { task ->
                val id = liftedId(task.id).takeIf { it !in present } ?: mintId(present)
                present += id
                MdElement(id = id, text = task.text, of = listOf(SearchDomain.taskKey(task.id)))
            }
        val tasks = state.tasks + texted.associate { it.id to it.copy(text = "") }
        return state.copy(tasks = tasks, mdElements = state.mdElements + lifted)
    }

    /** What a copy of the tree carries as a task's text (`- text:`): its md elements' texts, one after the other. */
    fun copiedText(state: SchedulerState, taskId: TaskId): String =
        associatedWith(state, SearchDomain.taskKey(taskId)).map { it.text }.filter { it.isNotBlank() }.joinToString("\n\n")

    /** A copy of a task ([from]) is associated with what it is associated with ([to] beside it). */
    fun withCopyAssociated(state: SchedulerState, from: TaskId, to: TaskId): SchedulerState {
        val fromKey = SearchDomain.taskKey(from)
        val toKey = SearchDomain.taskKey(to)
        if (state.mdElements.none { fromKey in it.of }) return state
        return state.copy(mdElements = state.mdElements.map { if (fromKey in it.of && toKey !in it.of) it.copy(of = it.of + toKey) else it })
    }

    /**
     * User rules 2026-11-21 and 2026-12-09. **A link is a markdown link to the md element's file, `[Shown](file.md)`; a
     * child link has [CHILD_MARK] first in its text, `[>Shown](file.md)`**: the md element whose file it names is a child of
     * the one whose text holds it (user 2026-12-09: *"In an md text, replace [[A Text]] by [A Text](a-text.md)"*). The file
     * is the md element's in its account's folder ([fileNames]), so Claude Code, Obsidian or any markdown reader follows it.
     *
     * Obsidian's `[[Name]]` / `[[>Name]]` (`[[Name|shown]]`, `[[Name#heading]]`), what is typed to begin a link and what
     * builds before 2026-12-09 wrote, is still read, resolved by name ([Resolver.byName]); a pick in the link pop-up
     * ([completeLink]) and decode ([healLegacyLinks]) turn it into the file form.
     *
     * [target] is the file name when [file], else the name; [heading] `#…` or ""; [shown] what the text draws; [range]
     * where the whole link stands in the text.
     */
    data class MdLink(
        val target: String,
        val child: Boolean,
        val shown: String,
        val range: IntRange,
        val file: Boolean = false,
        val heading: String = "",
    )

    /** What makes a link a child link: first in its text, `[>Name](name.md)` (`[[>Name]]` in the old form). */
    const val CHILD_MARK: Char = '>'

    private val LEGACY_LINK = Regex("""\[\[([^\[\]\n]+?)]]""")

    /** `[text](name.md#heading)`: a file of the folder itself, no folder, no scheme. Groups: mark, text, file, heading. */
    private val FILE_LINK = Regex("""\[(>?)([^\[\]\n]*)]\(([^()\s/\\#]+\.md)(#[^()\s]*)?\)""", RegexOption.IGNORE_CASE)

    /** Whether [text] can hold a link at all: the cheap test before a parse. */
    private fun mayLink(text: String): Boolean = "[[" in text || text.contains(".md", ignoreCase = true)

    /** The links [text] holds, in its order. A link with no name (`[[>]]`, `[[ ]]`) is text. */
    fun links(text: String): List<MdLink> {
        if (!mayLink(text)) return emptyList()
        val out = ArrayList<MdLink>()
        if ("[[" in text) LEGACY_LINK.findAll(text).forEach { match -> legacyLink(match)?.let(out::add) }
        if (text.contains(".md", ignoreCase = true)) {
            FILE_LINK.findAll(text).forEach { m ->
                if (out.none { m.range.first in it.range }) {
                    out += MdLink(m.groupValues[3], m.groupValues[1].isNotEmpty(), m.groupValues[2].trim(), m.range, file = true, heading = m.groupValues[4])
                }
            }
        }
        return out.sortedBy { it.range.first }
    }

    private fun legacyLink(match: MatchResult): MdLink? {
        val inner = match.groupValues[1]
        val child = inner.startsWith(CHILD_MARK)
        val body = if (child) inner.drop(1) else inner
        val target = body.substringBefore('|')
        val name = target.substringBefore('#').trim()
        if (name.isEmpty()) return null
        val heading = if ('#' in target) "#" + target.substringAfter('#').trim() else ""
        val shown = body.substringAfter('|', "").trim().ifEmpty { target.trim() }
        return MdLink(name, child, shown, match.range, heading = heading)
    }

    /** The link to [file] written in the text: `[shown](file#heading)`, [CHILD_MARK] first for a child. */
    fun link(shown: String, file: String, child: Boolean, heading: String = ""): String =
        "[" + (if (child) CHILD_MARK.toString() else "") +
            shown.replace('[', '(').replace(']', ')').replace('\n', ' ').trim() +
            "](" + file + heading.trim().replace(" ", "%20") + ")"

    /**
     * User rule 2026-11-25 (*"In an md file, when writing [[ or [[>, there must be a pop-up window to show all the md files
     * except the current one, with the md creation row at the top."*): **the link being written at the caret** — `[[` (or
     * `[[>`) at [caret] on its line, not closed before it. If the link is already closed, [typed] and [nameEnd] cover
     * the whole target even when the caret is in its middle; otherwise they cover what is typed up to the caret.
     */
    data class OpenLink(
        val start: Int,
        val nameStart: Int,
        val nameEnd: Int,
        val closingStart: Int?,
        val child: Boolean,
        val typed: String,
    )

    fun openLinkAt(text: String, caret: Int): OpenLink? {
        if (caret < 2 || caret > text.length) return null
        val start = text.lastIndexOf("[[", caret - 2)
        if (start < 0) return null
        val between = text.substring(start + 2, caret)
        if ('\n' in between || ']' in between || '[' in between || '|' in between || '#' in between) return null
        val child = text.getOrNull(start + 2) == CHILD_MARK
        val nameStart = start + 2 + if (child) 1 else 0
        if (caret < nameStart) return null
        val lineEnd = text.indexOf('\n', caret).takeIf { it >= 0 } ?: text.length
        val closingStart = text.indexOf("]]", caret).takeIf { it >= 0 && it < lineEnd }
        val targetEnd = closingStart ?: caret
        val nameEnd = listOf('#', '|')
            .mapNotNull { delimiter -> text.indexOf(delimiter, nameStart).takeIf { it >= nameStart && it < targetEnd } }
            .minOrNull() ?: targetEnd
        return OpenLink(start, nameStart, nameEnd, closingStart, child, text.substring(nameStart, nameEnd))
    }

    /** [text] with an open plain (`[[`) or child (`[[>`) link inserted at [caret], and the caret after its marker. */
    fun startLink(text: String, caret: Int, child: Boolean): Pair<String, Int> {
        val at = caret.coerceIn(0, text.length)
        val marker = if (child) "[[>" else "[["
        return (text.substring(0, at) + marker + text.substring(at)) to (at + marker.length)
    }

    /** [text] with [link]'s target replaced by [name], preserving its closing brackets and heading or alias. */
    fun replaceLinkTarget(text: String, link: OpenLink, name: String): Pair<String, Int> {
        val next = text.substring(0, link.nameStart) + name + text.substring(link.nameEnd)
        return next to (link.nameStart + name.length)
    }

    /**
     * [text] with the open [link] written as the link to [file] ([link]), `[shown](file)` — its heading kept, its alias
     * (`|…`) shown in place of [shown] — and the caret after it. A closed link is replaced whole, brackets included.
     */
    fun completeLink(text: String, link: OpenLink, shown: String, file: String): Pair<String, Int> {
        val end = link.closingStart?.plus(2) ?: link.nameEnd
        val rest = link.closingStart?.let { text.substring(link.nameEnd, it) }.orEmpty()
        val heading = rest.substringBefore('|').trim().takeIf { it.startsWith('#') }.orEmpty()
        val alias = rest.substringAfter('|', "").trim()
        val written = link(alias.ifEmpty { shown }, file, link.child, heading)
        return (text.substring(0, link.start) + written + text.substring(end)) to (link.start + written.length)
    }

    /** What a link to [element] shows: its title, else its id. */
    fun linkName(element: MdElement): String = title(element).ifEmpty { element.id }

    /**
     * What the links of [elements]' texts point at, worked out once for them all: a file link by its file name
     * ([fileNames]), case aside; a link of the old form by name ([byName]).
     */
    class Resolver(val elements: List<MdElement>) {
        val names: Map<String, String> = fileNames(elements)
        private val byFile: Map<String, String> = names.entries.associate { it.value.lowercase() to it.key }
        private val byId: Map<String, MdElement> = elements.associateBy { it.id }
        private val byTitle: Map<String, MdElement> by lazy {
            val out = HashMap<String, MdElement>()
            for (md in elements) out.getOrPut(title(md).lowercase()) { md }
            out
        }

        /** The id of the md element whose file is [file] (`name.md`), case aside. */
        fun idOfFile(file: String): String? = byFile[file.trim().lowercase()]

        /** The md element a name points at: by its title, else its file's name, else its id — case aside. */
        fun byName(name: String): MdElement? {
            val wanted = name.trim().removeSuffix(".md").lowercase()
            if (wanted.isEmpty()) return null
            return byTitle[wanted]
                ?: (byFile["$wanted.md"] ?: byFile[slug(wanted) + ".md"])?.let(byId::get)
                ?: elements.firstOrNull { it.id.lowercase() == wanted }
        }

        fun idOf(link: MdLink): String? = if (link.file) idOfFile(link.target) else byName(link.target)?.id
    }

    /** The md element a link's [name] points at ([Resolver.byName]). Null: no md element of that name (yet). */
    fun resolve(elements: List<MdElement>, name: String): MdElement? = Resolver(elements).byName(name)

    /** The Search key of an md element ([SearchDomain.keyOf]'s form). */
    fun keyOf(id: String): String = SearchDomain.Kind.Md.name + "/" + id

    /**
     * The md elements [md]'s text makes its children (`[>Name](name.md)`), each once, in the text's order, never itself.
     * Derived from the text, which is what is stored and synced: [ElementTree] reads an md element's children and parents here.
     */
    fun childIdsOf(elements: List<MdElement>, md: MdElement): List<String> =
        if (!mayLink(md.text)) emptyList() else childIdsOf(Resolver(elements), md)

    private fun childIdsOf(resolver: Resolver, md: MdElement): List<String> =
        links(md.text).filter { it.child }.mapNotNull { resolver.idOf(it) }.filter { it != md.id }.distinct()

    /** Every md element's children by its text ([childIdsOf]), as `child key → parent keys`: the md part of [ElementTree.parentIndex]. */
    fun parentIndex(elements: List<MdElement>): Map<String, Set<String>> {
        if (elements.none { mayLink(it.text) }) return emptyMap()
        val resolver = Resolver(elements)
        val out = HashMap<String, MutableSet<String>>()
        for (md in elements) {
            if (!mayLink(md.text)) continue
            for (child in childIdsOf(resolver, md)) out.getOrPut(keyOf(child), ::LinkedHashSet).add(keyOf(md.id))
        }
        return out
    }

    /** The md elements whose text makes [mdId] their child. */
    fun parentIdsOf(elements: List<MdElement>, mdId: String): List<String> {
        if (elements.none { mayLink(it.text) }) return emptyList()
        val resolver = Resolver(elements)
        return elements.filter { mayLink(it.text) && mdId in childIdsOf(resolver, it) }.map { it.id }
    }

    /**
     * User rule 2026-12-09: **the file each md element is in its account's folder**, `a-text.md` for the title "A Text":
     * its title ([title]) in lower case, a `-` for every run of what is not a letter or a digit; its id where it has no
     * title. A name another md element (earlier in the account's order) or [CLAUDE_GUIDE_FILE] holds already is made unique
     * by `-2`, `-3`… A function of the list, so every device names the files the same way; a link names its file
     * ([MdLink.file]), so a name that changes is followed by the links to it ([withLinksFollowingRenames]).
     */
    fun fileNames(elements: List<MdElement>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val taken = HashSet<String>()
        taken += CLAUDE_GUIDE_FILE.removeSuffix(".md").lowercase()
        for (md in elements) {
            val base = slug(title(md)).ifEmpty { slug(md.id) }.ifEmpty { "note" }.let { if (it in WINDOWS_RESERVED) "$it-note" else it }
            var name = base
            var n = 2
            while (!taken.add(name)) name = "$base-${n++}"
            out[md.id] = "$name.md"
        }
        return out
    }

    /** [text] in lower case, a `-` for every run of what is not a letter or a digit, none at either end. */
    fun slug(text: String): String {
        val out = StringBuilder()
        for (c in text.lowercase()) {
            if (c.isLetterOrDigit()) out.append(c) else if (out.isNotEmpty() && out.last() != '-') out.append('-')
        }
        return out.toString().take(100).trim('-')
    }

    /** Names Windows refuses for a file, whatever its extension. */
    private val WINDOWS_RESERVED: Set<String> =
        setOf("con", "prn", "aux", "nul") + (1..9).flatMap { listOf("com$it", "lpt$it") }

    /** The guide Claude Code reads first in the folder ([folderFiles]); never an md element's file ([fileNames]). */
    const val CLAUDE_GUIDE_FILE: String = "CLAUDE.md"

    /**
     * [text] with every link of the old form (`[[Name]]`) written as the link to its file (`[Name](name.md)`), its
     * child mark, heading and alias kept; one that names no md element yet links the file its name would have.
     */
    fun withFileLinks(text: String, resolver: Resolver): String {
        if ("[[" !in text) return text
        val legacy = links(text).filter { !it.file }
        if (legacy.isEmpty()) return text
        val out = StringBuilder()
        var at = 0
        for (l in legacy) {
            out.append(text.substring(at, l.range.first))
            val file = resolver.idOf(l)?.let { resolver.names[it] } ?: (slug(l.target).ifEmpty { "note" } + ".md")
            out.append(link(l.shown, file, l.child, l.heading))
            at = l.range.last + 1
        }
        out.append(text.substring(at))
        return out.toString()
    }

    /** [elements] with the links of the old form written as file links ([withFileLinks]); the same list when none has one. */
    fun healLegacyLinks(elements: List<MdElement>): List<MdElement> {
        if (elements.none { "[[" in it.text }) return elements
        val resolver = Resolver(elements)
        return elements.map { md -> withFileLinks(md.text, resolver).let { if (it == md.text) md else md.copy(text = it) } }
    }

    /** Decode's heal: what an older build wrote (`[[Name]]`) is read as the file links it means ([healLegacyLinks]). */
    fun healLegacyLinks(state: SchedulerState): SchedulerState {
        val healed = healLegacyLinks(state.mdElements)
        return if (healed === state.mdElements) state else state.copy(mdElements = healed)
    }

    /**
     * User rule 2026-12-09 (*"If the user writes a name to a md element that gives a md file name that already exists,
     * then the file name changes to be unique"*): **[new] with every link to a file whose name changed from [old] —
     * a title edited, a name freed or taken — pointing at its new name**, and showing the new title where it showed the
     * old one. A link is read against [old] (what it meant when written), so it keeps naming the same md element. The ONE
     * place this is done: every change of the md elements goes through it (`SchedulerReducer`, `SetMdElements`).
     */
    fun withLinksFollowingRenames(old: List<MdElement>, new: List<MdElement>): List<MdElement> {
        if (old === new || new.none { it.text.contains(".md", ignoreCase = true) }) return new
        val oldNames = fileNames(old)
        val newNames = fileNames(new)
        val oldById = old.associateBy { it.id }
        // Old file name (lower case) → new file name, old shown, new shown.
        val moved = HashMap<String, Triple<String, String, String>>()
        for (md in new) {
            val was = oldNames[md.id] ?: continue
            val wasShown = oldById[md.id]?.let(::linkName) ?: continue
            val now = newNames.getValue(md.id)
            val nowShown = linkName(md)
            if (was != now || wasShown != nowShown) moved[was.lowercase()] = Triple(now, wasShown, nowShown)
        }
        if (moved.isEmpty()) return new
        return new.map { md ->
            if (!md.text.contains(".md", ignoreCase = true)) return@map md
            val text = FILE_LINK.replace(md.text) { m ->
                val to = moved[m.groupValues[3].lowercase()] ?: return@replace m.value
                val shown = m.groupValues[2].let { if (it.trim() == to.second) to.third else it }
                link(shown, to.first, m.groupValues[1].isNotEmpty(), m.groupValues[4])
            }
            if (text == md.text) md else md.copy(text = text)
        }
    }

    /**
     * What the end of an md element's file lists (`docs/general/md files.md`, user 2026-12-22): [categories] by title, the
     * rest md element ids in the account's order.
     */
    data class Related(
        val categories: List<String> = emptyList(),
        val linkedFrom: List<String> = emptyList(),
        val associated: List<String> = emptyList(),
        val siblings: List<String> = emptyList(),
        val children: List<String> = emptyList(),
        val parents: List<String> = emptyList(),
        val categorySiblings: List<String> = emptyList(),
        val categoryChildren: List<String> = emptyList(),
        val categoryParents: List<String> = emptyList(),
    )

    /**
     * **What each md element's file lists** ([Related]), through the one tree of elements ([ElementTree.parentIndex]: a
     * child link of a text, a link of the tree, a task's sub-tasks…). A plain link and an association are no path.
     * **"Associated"**: the md elements associated with this one ([Associations]), said on either of the two.
     *
     * As `docs/general/md files.md` is read, so the user can overrule it:
     *  - **"in an app"** (user 2026-12-22: *"the relations the user can make (add an md file as a child to another)"*): **a
     *    child** is the nearest md element down such a path (every element between them is no md element), a parent the nearest
     *    one up, **siblings** have a direct parent in common. A category is no step of it;
     *  - **"in a category DAG"**: [CategoryDag], the one the app makes. Siblings are the files of the same node or of nodes
     *    with a parent in common; children and parents those of the nodes directly below and above. A category the user put
     *    under another brings the files under it into that one too.
     *
     * Derived, never stored.
     */
    fun relations(state: SchedulerState, resolver: Resolver = Resolver(state.mdElements)): Map<String, Related> {
        val mdKind = SearchDomain.Kind.Md.name
        fun isMd(key: String) = key.substringBefore('/') == mdKind
        fun isCategory(key: String) = key.substringBefore('/') == SearchDomain.Kind.Category.name
        val index = ElementTree.parentIndex(state)
        val parents = index.filterKeys { !isCategory(it) }.mapValues { (_, ps) -> ps.filterNot(::isCategory) }
        // The other elements an md element is reached from: only through them does a path from one md element to another run.
        val via = HashSet<String>()
        val queue = ArrayDeque(state.mdElements.map { keyOf(it.id) })
        while (queue.isNotEmpty()) for (p in parents[queue.removeFirst()].orEmpty()) if (!isMd(p) && via.add(p)) queue.addLast(p)
        val below = HashMap<String, MutableList<String>>()
        for ((child, ps) in parents) {
            if (!isMd(child) && child !in via) continue
            for (p in ps) if (isMd(p) || p in via) below.getOrPut(p, ::ArrayList).add(child)
        }
        val order = state.mdElements.withIndex().associate { it.value.id to it.index }
        fun idOf(key: String): String? = if (isMd(key)) key.substringAfter('/').takeIf { it in order } else null
        fun Collection<String>.inOrder(): List<String> = distinct().sortedBy { order.getValue(it) }

        val children = LinkedHashMap<String, List<String>>()
        val up = HashMap<String, MutableList<String>>()
        val linkedFrom = HashMap<String, MutableList<String>>()
        for (md in state.mdElements) {
            val seen = hashSetOf(keyOf(md.id))
            val found = HashSet<String>()
            val walk = ArrayDeque(below[keyOf(md.id)].orEmpty())
            while (walk.isNotEmpty()) {
                val key = walk.removeFirst()
                if (!seen.add(key)) continue
                if (isMd(key)) idOf(key)?.let(found::add) else walk.addAll(below[key].orEmpty())
            }
            children[md.id] = found.inOrder()
            for (c in found) up.getOrPut(c, ::ArrayList).add(md.id)
            for (to in links(md.text).mapNotNull(resolver::idOf).distinct()) linkedFrom.getOrPut(to, ::ArrayList).add(md.id)
        }

        val categoriesOf = ElementTree.categoriesAbove(state)
        val titles = SearchDomain.categoryTitlesOf(state, state.mdElements.flatMapTo(LinkedHashSet()) { categoriesOf(keyOf(it.id)) })
        // With the sub-lists the user made (`docs/general/DAG.md`): in one, its siblings are the others of it, and only them.
        val nodes = CategoryLayout.of(
            state.mdElements.map { keyOf(it.id) }, categoriesOf, ElementCategories.inCategoryTree(state), titles, work = CategoryDag.workFor(state.planQ()),
        ).nodes
        val associated = HashMap<String, MutableList<String>>()
        fun pair(a: String, b: String) { associated.getOrPut(a, ::ArrayList).add(b); associated.getOrPut(b, ::ArrayList).add(a) }
        for (md in state.mdElements) for (key in md.of) idOf(key)?.takeIf { it != md.id }?.let { pair(md.id, it) }
        for (p in state.associations) { val a = idOf(p.a) ?: continue; idOf(p.b)?.takeIf { it != a }?.let { pair(a, it) } }
        val nodeOf = HashMap<String, MutableList<Int>>()
        val nodesBelow = Array(nodes.size) { ArrayList<Int>() }
        for ((i, node) in nodes.withIndex()) {
            node.elements.forEach { key -> idOf(key)?.let { nodeOf.getOrPut(it, ::ArrayList).add(i) } }
            node.parents.forEach { nodesBelow[it].add(i) }
        }
        fun filesOf(of: List<Int>) = of.flatMap { nodes[it].elements }.mapNotNull(::idOf).inOrder()
        val byNode = nodes.withIndex().associate { (i, node) ->
            val beside = if (node.subList != null) listOf(i) else node.parents.flatMap { nodesBelow[it] }.filter { nodes[it].subList == null } + i
            i to Triple(filesOf(beside), filesOf(nodesBelow[i]), filesOf(node.parents))
        }

        return state.mdElements.associate { md ->
            val at = nodeOf[md.id].orEmpty()
            val around = at.map(byNode::getValue)
            md.id to Related(
                categories = at.flatMap { nodes[it].path }.distinct().map(titles::getValue),
                linkedFrom = linkedFrom[md.id].orEmpty(),
                associated = associated[md.id].orEmpty().inOrder(),
                siblings = parents[keyOf(md.id)].orEmpty().flatMap { below[it].orEmpty() }.mapNotNull(::idOf).filter { it != md.id }.inOrder(),
                children = children.getValue(md.id),
                parents = up[md.id].orEmpty().inOrder(),
                categorySiblings = around.flatMap { it.first }.filter { it != md.id }.inOrder(),
                categoryChildren = around.flatMap { it.second }.inOrder(),
                categoryParents = around.flatMap { it.third }.inOrder(),
            )
        }
    }

    private const val LISTS_START: String = "<!-- omniapp:lists: written by the app, an edit made here is ignored -->"
    private const val LISTS_END: String = "<!-- /omniapp:lists -->"

    /** The header builds before 2026-12-22 wrote at the top of each file, in place of the lists at its end. */
    private val FORMER_HEADER =
        Regex("""^---\nparents:(?: \[]|(?:\n  - [^\n]+)+)\nchildren:(?: \[]|(?:\n  - [^\n]+)+)\n---(?:\n|$)""")

    /**
     * [text] with [related]'s lists at its end, an empty one left out (`docs/general/md files.md`): [names] is
     * [fileNames]. No list at all: the text alone. [bodyOf] takes them off what is read back.
     */
    fun withLists(text: String, related: Related, names: Map<String, String>): String {
        fun files(ids: List<String>) = ids.map(names::getValue)
        val lists = listOf(
            "Categories, from the root" to related.categories,
            "Files with a link to this one" to files(related.linkedFrom),
            "Files associated with this one" to files(related.associated),
            "Siblings in the app" to files(related.siblings),
            "Children in the app" to files(related.children),
            "Parents in the app" to files(related.parents),
            "Siblings by category" to files(related.categorySiblings),
            "Children by category" to files(related.categoryChildren),
            "Parents by category" to files(related.categoryParents),
        ).filter { it.second.isNotEmpty() }
        // (a text that holds the marker itself is given its own after it, so what is read back is the text)
        if (lists.isEmpty() && LISTS_START !in text) return text
        return buildString {
            append(text).append("\n\n").append(LISTS_START).append('\n')
            for ((name, rows) in lists) {
                append("\n## ").append(name).append("\n\n")
                rows.forEach { append("- ").append(it).append('\n') }
            }
            append('\n').append(LISTS_END).append('\n')
        }
    }

    /**
     * What a file of the folder says as an md element's text: without the lists at its end ([withLists]), nor the header a
     * build before them wrote. What was written after the lists is kept, at the end of the text.
     */
    fun bodyOf(content: String): String {
        val text = content.removePrefix("\uFEFF").replace("\r\n", "\n").replaceFirst(FORMER_HEADER, "")
        val start = text.lastIndexOf(LISTS_START)
        if (start < 0) return text
        var end = start
        repeat(2) { if (end > 0 && text[end - 1] == '\n') end-- }
        val body = text.substring(0, end)
        val close = text.indexOf(LISTS_END, start)
        val after = if (close < 0) "" else text.substring(close + LISTS_END.length).trim('\n')
        return if (after.isBlank()) body else if (body.isBlank()) after else body.trimEnd('\n') + "\n\n" + after
    }

    /**
     * User rule 2026-12-09: *"All md texts of an account must be stored in one single folder on the device"*, and
     * `docs/general/md files.md` — **the account's folder, as files: `name → content`.** Every md element one file
     * ([fileNames]): its text, its links written as file links ([withFileLinks]), then its lists ([relations],
     * [withLists]); and [CLAUDE_GUIDE_FILE], which Claude Code reads first. Pure: the platform keeps the folder in step
     * with it ([org.example.project.scheduler.platform.openMdFolder]).
     */
    fun folderFiles(state: SchedulerState): Map<String, String> {
        val elements = state.mdElements
        val resolver = Resolver(elements)
        val names = resolver.names
        val related = relations(state, resolver)
        val files = LinkedHashMap<String, String>()
        for (md in elements) files[names.getValue(md.id)] = withLists(withFileLinks(md.text, resolver), related.getValue(md.id), names)
        files[CLAUDE_GUIDE_FILE] = guide(state, names)
        return files
    }

    private fun guide(state: SchedulerState, names: Map<String, String>): String {
        val guide = StringBuilder()
        guide.appendLine("# The md elements of an OmniApp account")
        guide.appendLine()
        guide.appendLine("Every other `.md` file here is one md element (a note) of this OmniApp account, and the folder is kept in")
        guide.appendLine("step with the app both ways: an edit made in the app is written here, and an edit made here (a file's")
        guide.appendLine("text changed, a new `.md` file, a file deleted) reaches the app at once.")
        guide.appendLine()
        guide.appendLine("## Links")
        guide.appendLine()
        guide.appendLine("- `[Shown](name.md)` links to the file `name.md` beside it. `[${CHILD_MARK}Shown](name.md)` is a **child link**:")
        guide.appendLine("  `name.md` is a child of the file holding the link. A plain link makes neither a parent nor a child.")
        guide.appendLine("- A file is named after its note's title (its first line): lower case, a `-` between words, `-2` after")
        guide.appendLine("  a name already taken. To rename a note, change its first line: the app renames the file and every link")
        guide.appendLine("  to it. A file renamed here is renamed back.")
        guide.appendLine("- To make a note, write a new `.md` file here, its title (`# Title`) on its first line.")
        guide.appendLine()
        guide.appendLine("## The lists at the end of each file")
        guide.appendLine()
        guide.appendLine("Between two `omniapp:lists` comments. The app writes them and keeps them up to date; an edit made to them is")
        guide.appendLine("ignored. An empty list is left out. Write a note's text above them.")
        guide.appendLine()
        guide.appendLine("- Categories: every category the note is in, from the root of the category graph down.")
        guide.appendLine("- Files with a link to this one: plain links and child links.")
        guide.appendLine("- Children and parents in the app: the nearest notes down and up a child link, or a path through other elements")
        guide.appendLine("  of the app (tasks…) that are no notes. Siblings have a direct parent in common.")
        guide.appendLine("- Children, parents and siblings by category: the app puts each note once in a graph of categories, a note's")
        guide.appendLine("  categories being those of its node and of all above it, with as few nodes as possible. Children and parents are")
        guide.appendLine("  the notes one node down and up; siblings are in the same node or in one with a parent in common.")
        guide.appendLine()
        val associated = state.mdElements.filter { it.of.isNotEmpty() }
        if (associated.isNotEmpty()) {
            val rows = SearchDomain.resolve(state, associated.flatMap { it.of }.distinct()).associateBy(SearchDomain::keyOf)
            guide.appendLine("## What each file is about in the app")
            guide.appendLine()
            guide.appendLine("A note is associated with elements of the app (tasks, alarms…): neither a parent nor a child.")
            guide.appendLine()
            for (md in associated) {
                val about = md.of.joinToString { key -> rows[key]?.let { it.kind.label + " \"" + it.name + "\"" } ?: key }
                guide.appendLine("- `${names.getValue(md.id)}`: $about")
            }
            guide.appendLine()
        }
        return guide.toString()
    }

    /** A file of the folder changed outside the app: its [name], and its [content] now, null when it was deleted. */
    data class FolderChange(val name: String, val content: String?)

    /**
     * User 2026-12-09 (*"why not using the same system that makes the Claude Code logs to update when the local logs
     * update?"*): **[elements] with what was changed in the folder outside the app.** A file of an md element edited is
     * its new text (the lists taken off, [bodyOf]); deleted, the md element is deleted; a new `.md` file is a new md
     * element, its file name as its title when its text names it otherwise. A file renamed — one deleted and one new of
     * the same text — is the same md element, whose file the app names again. [CLAUDE_GUIDE_FILE] is the app's.
     */
    fun fromFolder(elements: List<MdElement>, changes: List<FolderChange>): List<MdElement> {
        val resolver = Resolver(elements)
        val byId = elements.associateBy { it.id }
        val relevant = changes.filter { !it.name.equals(CLAUDE_GUIDE_FILE, ignoreCase = true) && it.name.endsWith(".md", ignoreCase = true) }
        val deleted = relevant.filter { it.content == null }.mapNotNull { resolver.idOfFile(it.name) }.toMutableSet()
        val texts = HashMap<String, String>()
        val made = ArrayList<MdElement>()
        val used = elements.mapTo(HashSet()) { it.id }
        for (change in relevant) {
            val content = change.content ?: continue
            val body = withFileLinks(bodyOf(content), resolver)
            val id = resolver.idOfFile(change.name)
            if (id != null) {
                texts[id] = body
                continue
            }
            // A rename: the text of a file deleted at the same time.
            val renamed = deleted.firstOrNull { byId[it]?.let { md -> withFileLinks(md.text, resolver) == body } == true }
            if (renamed != null) {
                deleted -= renamed
                continue
            }
            val base = change.name.substring(0, change.name.length - 3).trim()
            val text = when {
                body.isBlank() -> "# $base"
                slug(title(MdElement("", body))) == slug(base) -> body
                else -> "# $base\n\n$body"
            }
            val newId = mintId(used).also { used += it }
            made += MdElement(id = newId, text = text)
        }
        return elements.filter { it.id !in deleted }.map { md -> texts[md.id]?.takeIf { it != md.text }?.let { md.copy(text = it) } ?: md } + made
    }
}
