package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.renderMarkdown

/**
 * User rule 2026-11-21: *"Just like in Obsidian, in an md document, the user can add [[link to another md document]]. The
 * user can define if this link makes the pointed md file a child of this md file (choose how it is indicated). In the
 * actions of an md document, there must be one to open Claude Code to directly ask it questions that Claude Code will easily
 * access the graph of md files, starting in the directory path of the folder containing all the md files the action is
 * associated with."* — and 2026-12-09: `[Name](name.md)` links, `[>Name](name.md)` a child; `[[Name]]` still read;
 * [MdDomain.folderFiles] the account's folder.
 */
class MdLinkTest {
    private val home = MdElement("md-1", "# Home\nSee [[Projects]] and [[>Health|my health]] and [[>projects#Now]].")
    private val projects = MdElement("md-2", "# Projects\n[[>Kitchen]] back to [[Home]] and [[Nowhere]]")
    private val health = MdElement("md-3", "# Health")
    private val kitchen = MdElement("md-4", "Kitchen")
    private val state = SchedulerState.empty().copy(mdElements = listOf(home, projects, health, kitchen))
    private fun key(md: MdElement) = MdDomain.keyOf(md.id)

    @Test
    fun a_link_is_obsidians_and_a_child_link_has_its_mark_first() {
        val links = MdDomain.links(home.text)
        assertEquals(listOf("Projects", "Health", "projects"), links.map { it.target })
        assertEquals(listOf(false, true, true), links.map { it.child })
        assertEquals("my health", links[1].shown)
        assertTrue(MdDomain.links("[[]] [[>]] [[ ]] [not]").isEmpty(), "a link with no name is text")
        // Resolved by title, case aside; a name of no md element is no link to anything.
        assertEquals("md-2", MdDomain.resolve(state.mdElements, "projects")?.id)
        assertNull(MdDomain.resolve(state.mdElements, "Nowhere"))
        // Drawn as what it shows, a child with its mark.
        assertEquals("See Projects and ▸my health and ▸projects#Now.", renderMarkdown(home.text).text.lines()[1])
    }

    @Test
    fun a_child_link_makes_a_child_in_the_one_tree_and_a_plain_link_does_not() {
        assertEquals(listOf(key(health), key(projects)), ElementTree.childrenOf(state, key(home)))
        assertEquals(listOf(key(kitchen)), ElementTree.childrenOf(state, key(projects)))
        assertEquals(listOf(key(home)), ElementTree.parentsOf(state, key(projects)))
        assertTrue(ElementTree.parentsOf(state, key(home)).isEmpty(), "Projects' [[Home]] is a plain link")
        assertEquals(setOf(key(projects)), ElementTree.parentIndex(state)[key(kitchen)])
        assertEquals(2, ElementTree.highestParentDistance(state, listOf(key(kitchen))))
        // Said by the text: no ✕ of the tree takes it out.
        assertFalse(ElementTree.canUnlink(state, key(home), key(health)))
        // Derived: the text changed, the child is gone.
        val edited = state.copy(mdElements = state.mdElements.map { if (it.id == home.id) it.copy(text = "# Home") else it })
        assertTrue(ElementTree.childrenOf(edited, key(home)).isEmpty())
    }


    @Test
    fun starting_a_link_from_the_editor_keeps_the_caret_and_child_marker() {
        val (plain, plainCaret) = MdDomain.startLink("See projects", 4, child = false)
        assertEquals("See [[projects", plain)
        assertEquals(6, plainCaret)
        assertEquals(false, MdDomain.openLinkAt(plain, plainCaret)?.child)

        val (childDraft, childCaret) = MdDomain.startLink("# Home", 6, child = true)
        assertEquals("# Home[[>", childDraft)
        val named = childDraft.substring(0, childCaret) + "Health" + childDraft.substring(childCaret)
        val open = MdDomain.openLinkAt(named, childCaret + "Health".length)!!
        assertTrue(open.child)
        val (linked, _) = MdDomain.completeLink(named, open, "Health", "health.md")
        assertEquals("# Home[>Health](health.md)", linked)
        val parent = home.copy(text = linked)
        assertEquals(listOf(key(health)), ElementTree.childrenOf(state.copy(mdElements = listOf(parent, health)), key(parent)))
    }

    @Test
    fun a_closed_link_is_replaced_whole_by_the_file_link_its_heading_and_alias_kept() {
        val source = "See [[>Biological Foundation]] now"
        val open = MdDomain.openLinkAt(source, "See [[>Biolog".length)!!
        assertTrue(open.child)
        assertEquals("Biological Foundation", open.typed)
        val (linked, nextCaret) = MdDomain.completeLink(source, open, "Other", "other.md")
        assertEquals("See [>Other](other.md) now", linked)
        assertEquals("See [>Other](other.md)".length, nextCaret)
        val aliased = "See [[Bio#History|background]] now"
        val (withAlias, _) = MdDomain.completeLink(aliased, MdDomain.openLinkAt(aliased, "See [[Bi".length)!!, "Other", "other.md")
        assertEquals("See [background](other.md#History) now", withAlias)
    }

    @Test
    fun editing_the_link_picker_query_replaces_only_the_link_target() {
        val source = "See [[>Biological Foundation#History|background]] now"
        val open = MdDomain.openLinkAt(source, "See [[>Biolog".length)!!

        assertEquals(
            "See [[>Other#History|background]] now" to "See [[>Other".length,
            MdDomain.replaceLinkTarget(source, open, "Other"),
        )
    }

    /** User rule 2026-12-09: *"In an md text, replace [[A Text]] by [A Text](a-text.md)"*. */
    @Test
    fun a_link_is_a_markdown_link_to_the_file_and_a_child_link_has_its_mark_in_its_text() {
        val a = MdElement("md-1", "# A Text")
        val b = MdElement("md-2", "# B\nSee [A Text](a-text.md), [>A](A-TEXT.md#Part) and [x](https://e.org/a.md) [no](a-text.txt)")
        val links = MdDomain.links(b.text)
        assertEquals(listOf("a-text.md", "A-TEXT.md"), links.map { it.target })
        assertEquals(listOf(false, true), links.map { it.child })
        assertEquals(listOf("", "#Part"), links.map { it.heading })
        val s = SchedulerState.empty().copy(mdElements = listOf(a, b))
        assertEquals(listOf(key(a)), ElementTree.childrenOf(s, key(b)), "the file, case aside")
        assertEquals("See A Text, ▸A and [x](https://e.org/a.md) [no](a-text.txt)", renderMarkdown(b.text).text.lines()[1])
    }

    /** User 2026-12-09: *"the file name changes to be unique"*. */
    @Test
    fun a_file_is_named_after_its_title_and_a_name_taken_is_made_unique() {
        val names = MdDomain.fileNames(
            listOf(
                MdElement("md-1", "# A Text"),
                MdElement("md-2", "a text"),
                MdElement("md-3", "# A-Text?"),
                MdElement("md-4", ""),
                MdElement("md-5", "# CLAUDE"),
                MdElement("md-6", "# con"),
                MdElement("md-7", "# Été: 2"),
            ),
        )
        assertEquals(
            listOf("a-text.md", "a-text-2.md", "a-text-3.md", "md-4.md", "claude-2.md", "con-note.md", "été-2.md"),
            names.values.toList(),
        )
    }

    /** User 2026-12-09: a name changed — a title edited, a name freed — is followed by every link to it, in ONE History Unit. */
    @Test
    fun a_file_name_changed_is_followed_by_every_link_to_it() {
        val health = MdElement("md-1", "# Health")
        val clash = MdElement("md-2", "# health")
        val home = MdElement("md-3", "# Home\n[>Health](health.md) and [the other](health-2.md#Top)")
        var s = SchedulerState.empty().copy(mdElements = listOf(health, clash, home))
        // The title edited: the file is renamed, the links follow and show the new title where they showed the old one.
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetMdElements(s.mdElements.map { if (it.id == "md-1") it.copy(text = "# Fitness") else it }))
        assertEquals("# Home\n[>Fitness](fitness.md) and [the other](health.md#Top)", s.mdElements.last().text, "health-2.md was freed: md-2 is health.md")
        assertEquals(listOf("md-1"), ElementTree.childrenOf(s, key(home)).map { it.substringAfter('/') })
        // One Ctrl+Z takes the rename and the links back together.
        val undone = SchedulerReducer.reduce(s, SchedulerIntent.Undo)
        assertEquals(home.text, undone.mdElements.last().text)
        assertEquals("# Health", undone.mdElements.first().text)
    }

    /** User rule 2026-12-09: what an older build wrote (`[[Name]]`) loads as the file links it means. */
    @Test
    fun an_old_link_is_read_as_the_link_to_its_file_on_load() {
        val written = SchedulerStateCodec.encode(state)
        val loaded = assertNotNull(SchedulerStateCodec.decode(written))
        val healed = loaded.mdElements.associate { it.id to it.text }
        assertEquals("# Home\nSee [Projects](projects.md) and [>my health](health.md) and [>projects#Now](projects.md#Now).", healed["md-1"])
        assertEquals("# Projects\n[>Kitchen](kitchen.md) back to [Home](home.md) and [Nowhere](nowhere.md)", healed["md-2"])
        // The tree it draws is the same.
        assertEquals(ElementTree.childrenOf(state, key(home)), ElementTree.childrenOf(loaded, key(home)))
        assertEquals(ElementTree.childrenOf(state, key(projects)), ElementTree.childrenOf(loaded, key(projects)))
    }

    /** `docs/general/md files.md`: the lists at the end of each file, an empty one left out: its place in the category DAG. */
    @Test
    fun each_file_ends_with_the_lists_of_what_it_is_related_to() {
        val a = MdElement("md-1", "# A\n[>B](b.md) and [C](c.md)")
        val b = MdElement("md-2", "# B")
        val c = MdElement("md-3", "# C")
        val d = MdElement("md-4", "# D\n[>A](a.md) and [>G](g.md)")
        val e = MdElement("md-5", "# E")
        val f = MdElement("md-6", "# F")
        val g = MdElement("md-7", "# G\n[>B](b.md)")
        // Sport is under Health, so C and E have both. B is under A and G, each under D: D > A > G > B or D > G > A > B, the fewest nodes.
        fun category(id: String) = ElementTree.categoryKey(org.example.project.scheduler.model.CategoryId(id))
        val links = listOf(
            ElementLink("l3", category("health"), category("sport")), ElementLink("l4", category("sport"), key(c)),
            ElementLink("l5", category("sport"), key(e)), ElementLink("l6", category("health"), key(e)), ElementLink("l8", category("gone"), key(f)),
        )
        val categories = listOf("sport" to "Sport", "health" to "Health").map { (id, title) ->
            org.example.project.scheduler.model.Category(org.example.project.scheduler.model.CategoryId(id), title)
        }
        val s = SchedulerState.empty().copy(mdElements = listOf(a, b, c.copy(of = listOf(key(e), key(f))), d, e, f, g), elementLinks = links, categories = categories)
        val related = MdDomain.relations(s)
        assertEquals(
            MdDomain.Related(linkedFrom = listOf("md-1"), associations = listOf("md-5", "md-6"), siblings = listOf("md-5")), related["md-3"],
            "its parent, a category, is no file",
        )
        assertEquals(MdDomain.Related(associatedIn = listOf("md-3")), related["md-6"], "a category the account no longer holds is none")
        // As the Life context window lays them out.
        val tree = SearchDomain.categoryTreeOf(s, SearchDomain.resolve(s, s.mdElements.map(::key)))
        fun line(row: SearchDomain.Result, depth: Int): List<String> =
            listOf("  ".repeat(depth) + row.name) + tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().flatMap { line(it, depth + 1) }
        assertEquals("D|  A|    G|      B|F|Health|  Sport|    C|    E".split('|').toSet(), tree.roots.flatMap { line(it, 0) }.toSet())
        assertEquals(MdDomain.Related(linkedFrom = listOf("md-4"), children = listOf("md-7"), parents = listOf("md-4")), related["md-1"])
        assertEquals(MdDomain.Related(linkedFrom = listOf("md-1", "md-7"), parents = listOf("md-7")), related["md-2"])
        assertEquals(listOf("md-1"), related.getValue("md-4").children)
        val files = MdDomain.folderFiles(s)
        val alone = MdElement("md-8", "# Alone")
        assertEquals(alone.text, MdDomain.folderFiles(s.copy(mdElements = s.mdElements + alone))["alone.md"], "no list: the text alone")
        val content = files.getValue("c.md")
        assertTrue(content.startsWith(c.text + "\n\n<!-- omniapp:lists"), content)
        assertEquals(
            listOf(
                "## Files with a link to this one", "- a.md", "## Files in its associations", "- e.md", "- f.md", "## Siblings", "- e.md",
            ),
            content.lines().filter { it.startsWith("## ") || it.startsWith("- ") },
        )
        for (md in s.mdElements) assertEquals(md.text, MdDomain.bodyOf(files.getValue(MdDomain.fileNames(s.mdElements).getValue(md.id))))
        assertTrue("[>Shown](name.md)" in files.getValue(MdDomain.CLAUDE_GUIDE_FILE))
        assertEquals(s.mdElements.size + 1, files.size)
    }

    /** `docs/general/directed graph.md`: the md element whose text makes another its child is one of its categories, read off the text. */
    @Test
    fun a_child_link_is_a_category_and_taken_off_leaves_a_plain_link() {
        val a = MdElement("md-1", "# A\n[>B](b.md) then [again](B.md#Part), [[>B]] and [>C](c.md)")
        val s = SchedulerState.empty().copy(mdElements = listOf(a, MdElement("md-2", "# B"), MdElement("md-3", "# C")))
        val (b, c) = "Md/md-2" to "Md/md-3"
        val categories = org.example.project.scheduler.domain.ElementCategories
        assertEquals(listOf(key(a)), categories.of(s, b))
        assertEquals(setOf(b, c), categories.membersOf(s, key(a)).toSet())
        assertEquals(setOf(key(a)), ElementTree.categoriesAbove(s)(c))
        assertEquals(listOf("md-3"), MdDomain.relations(s).getValue("md-2").siblings)
        assertEquals(0.5, org.example.project.scheduler.domain.ElementPriorities.of(SchedulerReducer.reduce(s, SchedulerIntent.SetElementPriority(listOf(key(a)), 1.0)), b), 1e-9)
        // From the note's own list, and from its category's.
        val off = SchedulerReducer.reduce(s, SchedulerIntent.SetElementCategories(b, emptyList()))
        assertEquals("# A\n[B](b.md) then [again](B.md#Part), [[B]] and [>C](c.md)", off.mdElements.first().text)
        assertEquals(emptyList(), categories.of(off, b))
        assertEquals(off.mdElements, SchedulerReducer.reduce(s, SchedulerIntent.SetCategoryMembers(key(a), listOf(c))).mdElements)
        assertEquals(s.mdElements, SchedulerReducer.reduce(off, SchedulerIntent.Undo).mdElements, "one step back")
        // Said by hand too: taken off, both go in one step.
        val both = SchedulerReducer.reduce(off, SchedulerIntent.SetElementCategories(b, listOf(key(a)))).let { it.copy(mdElements = s.mdElements) }
        val none = SchedulerReducer.reduce(both, SchedulerIntent.SetElementCategories(b, emptyList()))
        assertEquals(emptyList(), categories.of(none, b))
        assertEquals(listOf(key(a)), categories.of(SchedulerReducer.reduce(none, SchedulerIntent.Undo), b))
    }

    /** Categories in a circle end; the notes of one are siblings. */
    @Test
    fun a_circle_of_categories_ends() {
        val a = MdElement("md-1", "# A")
        val b = MdElement("md-2", "# B")
        val x = ElementTree.categoryKey(org.example.project.scheduler.model.CategoryId("x"))
        val y = ElementTree.categoryKey(org.example.project.scheduler.model.CategoryId("y"))
        val links = listOf(ElementLink("3", x, y), ElementLink("4", y, x), ElementLink("5", x, key(a)), ElementLink("6", x, key(b)))
        val categories = listOf("x", "y").map { org.example.project.scheduler.model.Category(org.example.project.scheduler.model.CategoryId(it), it.uppercase()) }
        val related = MdDomain.relations(SchedulerState.empty().copy(mdElements = listOf(a, b), elementLinks = links, categories = categories))
        assertEquals(MdDomain.Related(siblings = listOf("md-2")), related["md-1"])
        assertEquals(MdDomain.Related(siblings = listOf("md-1")), related["md-2"])
        // Two notes each the other's child.
        val two = listOf(MdElement("md-1", "# A\n[>B](b.md)"), MdElement("md-2", "# B\n[>A](a.md)"))
        MdDomain.folderFiles(SchedulerState.empty().copy(mdElements = two)).let { assertEquals(setOf("a.md", "b.md", MdDomain.CLAUDE_GUIDE_FILE), it.keys) }
    }

    /** What is read back is the text: its own blank lines and front matter kept, what was added after the lists too. */
    @Test
    fun the_lists_are_taken_off_what_is_read_back_and_nothing_else() {
        val names = mapOf("md-1" to "a.md")
        val related = MdDomain.Related(parents = listOf("md-1"))
        for (text in listOf("", "# A", "# A\n", "# A\n\n\n", "---\ntags: x\n---\n# A", "\n")) {
            assertEquals(text, MdDomain.bodyOf(MdDomain.withLists(text, related, names)))
            assertEquals(text, MdDomain.bodyOf(MdDomain.withLists(text, MdDomain.Related(), names)))
        }
        val file = MdDomain.withLists("# A", related, names)
        assertEquals("# A\n\nadded", MdDomain.bodyOf(file + "\nadded\n"))
        assertEquals("# A", MdDomain.bodyOf(file.replace("\n", "\r\n")))
        assertEquals(file, MdDomain.bodyOf(MdDomain.withLists(file, MdDomain.Related(), names)), "a text that holds the lists of a file pasted in it")
        // The header a build before 2026-12-22 wrote.
        assertEquals("# A", MdDomain.bodyOf("---\nparents:\n  - d.md\nchildren: []\n---\n# A"))
    }

    /** User 2026-12-09: what is changed in the folder outside the app reaches it. */
    @Test
    fun a_change_made_in_the_folder_is_an_edit_a_new_note_or_a_deletion() {
        val a = MdElement("md-1", "# A", of = listOf("Task/t1"))
        val b = MdElement("md-2", "# B")
        val s = SchedulerState.empty().copy(mdElements = listOf(a, b))
        val files = MdDomain.folderFiles(s)
        val changes = listOf(
            MdDomain.FolderChange("a.md", files.getValue("a.md").replace("# A", "# A\nmore") ),
            MdDomain.FolderChange("b.md", null),
            MdDomain.FolderChange("Sleep.md", "# Sleep\n[[A]]"),
            MdDomain.FolderChange("notes.md", "no title"),
            MdDomain.FolderChange(MdDomain.CLAUDE_GUIDE_FILE, "mine"),
        )
        val next = SchedulerReducer.reduce(s, SchedulerIntent.ApplyMdFolderChanges(changes))
        assertEquals(listOf("# A\nmore", "# Sleep\n[A](a.md)", "# notes\n\nno title"), next.mdElements.map { it.text })
        assertEquals(listOf("Task/t1"), next.mdElements.first().of, "an edit keeps what it is associated with")
        // A file renamed: one deleted and one new of the same text is the same md element.
        val renamed = listOf(MdDomain.FolderChange("b.md", null), MdDomain.FolderChange("other.md", files.getValue("b.md")))
        assertEquals(s.mdElements, MdDomain.fromFolder(s.mdElements, renamed))
    }
}
