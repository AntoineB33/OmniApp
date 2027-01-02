package org.example.project.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import org.example.project.scheduler.domain.GraphFormulas
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.platform.claudeCodeOpensHere
import org.example.project.scheduler.platform.openClaudeCodeOn
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.contextMenuModifier

/**
 * User rule 2026-11-19, the action "Md elements" of any element ([SearchDomain.AddedAction.ElementMd]): the md elements
 * associated with the added elements, each drawn as markdown and edited in place ([MdBlock]), its ✕ dissociating it from
 * them (the md element stays, an element of its own); and the button adding a new one associated with them all.
 */
@Composable
internal fun MdElementsEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    run: (SearchDomain.AddedCommand) -> Unit,
) {
    val keys = remember(added) { added.map(SearchDomain::keyOf) }
    val shown = remember(state.mdElements, state.associations, keys) { MdDomain.associatedWithAny(state, keys) }
    // User 2026-12-16 (*"By default, a task element is associated with an md file"*): elements with no notes of their own
    // show their kind's default notes ([org.example.project.scheduler.domain.ElementDefaults.notesOf]) — a task, an md file of its
    // own, empty — made theirs the first time one is written; its ✕ leaves them none.
    val followed = remember(state.mdElements, state.associations, state.heldValues, keys) {
        if (shown.isNotEmpty()) emptyList()
        else keys.map { org.example.project.scheduler.domain.ElementDefaults.notesOf(state, it) }.distinct().singleOrNull()
            ?.takeIf { it.followed }?.mds.orEmpty()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (shown.isEmpty() && followed.isEmpty()) NoteText("No md element.")
        for ((index, md) in followed.withIndex()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MdBlock(md.copy(id = "default-$index"), Modifier.weight(1f), state.mdElements, null) { text ->
                    run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetMdElements(
                        org.example.project.scheduler.domain.ElementDefaults.ownNotes(state, keys, followed.mapIndexed { i, m -> if (i == index) text else m.text }),
                    )))
                }
                CrossButton {
                    keys.forEach { k ->
                        run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetHeld(
                            org.example.project.scheduler.domain.ElementDefaults.heldId(k, SearchDomain.AddedAction.ElementMd), true,
                        )))
                    }
                }
            }
        }
        for (md in shown) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MdBlock(md, Modifier.weight(1f), state.mdElements, mdLinkNew(state, md, run)) { text -> run(SearchDomain.AddedCommand.MdSetText(md.id, text, editKey = "md/" + md.id)) }
                CrossButton { run(SearchDomain.AddedCommand.MdDissociate(md.id)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FrameButton("Add an md element", enabled = keys.isNotEmpty()) { run(SearchDomain.AddedCommand.MdAdd()) }
        }
    }
}

/** User rule 2026-11-19: an added md element's text ([SearchDomain.AddedAction.MdText]), one block per md element. */
@Composable
internal fun MdTextEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    run: (SearchDomain.AddedCommand) -> Unit,
) {
    val ids = added.filter { it.kind == SearchDomain.Kind.Md }.mapNotNull { (it as? SearchDomain.ItemResult)?.id }.toSet()
    val shown = state.mdElements.filter { it.id in ids }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (md in shown) {
            MdBlock(md, Modifier.fillMaxWidth(), state.mdElements, mdLinkNew(state, md, run)) { text -> run(SearchDomain.AddedCommand.MdSetText(md.id, text, editKey = "md/" + md.id)) }
        }
    }
}


/**
 * User rule 2026-11-21: *"In the actions of an md document, there must be one to open Claude Code to directly ask it
 * questions that Claude Code will easily access the graph of md files, starting in the directory path of the folder
 * containing all the md files the action is associated with."* ([SearchDomain.AddedAction.MdAskClaude]). The press makes
 * sure the account's md folder says every md element ([MdDomain.folderFiles]) and opens Claude Code there, told that the
 * user asks from the added ones' files (user 2026-12-09); the folder, or what went wrong, is said under it.
 */
@Composable
internal fun MdAskClaudeButton(state: SchedulerState, added: List<SearchDomain.Result>) {
    val ids = added.filter { it.kind == SearchDomain.Kind.Md }.mapNotNull { (it as? SearchDomain.ItemResult)?.id }
    var opening by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val here = remember { claudeCodeOpensHere() }
    val latest by androidx.compose.runtime.rememberUpdatedState(state)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FrameButton(if (opening) "Opening…" else "Ask Claude Code", enabled = here && !opening && ids.isNotEmpty()) {
            opening = true
            said = null
            val names = MdDomain.fileNames(latest.mdElements)
            openClaudeCodeOn(MdDomain.folderFiles(latest), ids.mapNotNull { names[it] }) { folder, error ->
                opening = false
                said = if (error != null) error to true else ("Opened in " + folder) to false
            }
        }
        val note = said
        when {
            !here -> NoteText("This device does not open Claude Code: use the desktop app.")
            note != null -> if (note.second) NoteText(note.first, color = MaterialTheme.colorScheme.error) else NoteText(note.first)
            else -> NoteText("Opens Claude Code in the account's md folder, a file per md element. Edits made there reach the app.")
        }
    }
}

/**
 * One md element: its text drawn as markdown ([renderMarkdown]); a click turns it into its text field at the clicked
 * source position, which writes as it is typed ([onText], one History Unit per field through its edit key) and is drawn
 * again once it loses the focus — or (user rule 2026-11-25) at the first press anywhere outside it, which a bare stretch
 * of a window does without taking the focus ([leaveOnOutsidePress]). An empty one is drawn as a line saying so, which a
 * click edits.
 */
@Composable
internal fun MdBlock(
    md: MdElement,
    modifier: Modifier = Modifier,
    /** Every md element of the account: what a `[[` offers ([MdLinkPopup]). */
    all: List<MdElement> = emptyList(),
    /** A `[[`'s creation row: this block's text with the link written, and the new md element it names, in one change. */
    onLinkNew: ((String, MdElement) -> Unit)? = null,
    onText: (String) -> Unit,
) {
    var editing by remember(md.id) { mutableStateOf(md.text.isEmpty()) }
    var value by remember(md.id) { mutableStateOf(TextFieldValue(md.text)) }
    var displayedLayout by remember(md.id) { mutableStateOf<TextLayoutResult?>(null) }
    var lastPress by remember(md.id) { mutableStateOf<Offset?>(null) }
    val linkPopupOpener = remember(md.id) { PopupOpener() }
    val draft = value.text
    // Another device's (or an Undo's) text reaches a block not being typed into.
    if (!editing && draft != md.text) value = TextFieldValue(md.text)
    val link = if (editing && value.selection.collapsed) MdDomain.openLinkAt(draft, value.selection.start) else null
    var dismissed by remember(md.id) { mutableStateOf<Int?>(null) }
    if (link == null && dismissed != null) dismissed = null
    val linkPopupOpen = link != null && dismissed != link.start
    Box(
        modifier.popupOpener(linkPopupOpener, linkPopupOpen)
            .pointerInput(linkPopupOpener, linkPopupOpen) {
                if (linkPopupOpen) {
                    awaitPointerEventScope {
                        while (true) {
                            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) {
                                linkPopupOpener.click(isOpen = true, closes = false)
                            }
                        }
                    }
                }
            },
    ) {
    if (editing) {
        val focus = remember { FocusRequester() }
        var hadFocus by remember { mutableStateOf(false) }
        var linkMenuOpen by remember(md.id) { mutableStateOf(false) }
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        val insertOpenLink: (Boolean) -> Unit = { child ->
            val (text, caret) = MdDomain.startLink(draft, value.selection.start, child)
            value = TextFieldValue(text, TextRange(caret))
            onText(text)
            dismissed = null
            linkMenuOpen = false
        }
        Box {
        OutlinedTextField(
            value = value,
            onValueChange = {
                val changed = it.text != value.text
                value = it
                if (changed) onText(it.text)
            },
            placeholder = { Text("markdown — [[ links an md element as [Name](name.md), [[> makes it a child") },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
                .leaveOnOutsidePress(active = true) {
                    editing = false
                    focusManager.clearFocus()
                }
                .focusRequester(focus).onFocusChanged { f ->
                    if (f.isFocused) hadFocus = true
                    else if (hadFocus && link == null) editing = false
                }
                .then(contextMenuModifier(enabled = true, key = md.id to "md-edit", pass = PointerEventPass.Initial) { linkMenuOpen = true }),
        )
        // Anomaly 2026-12-10 (a menu that is no Search window, as the Elapsed field's was): user rule 2026-11-12, every menu
        // is a Search window of its entries.
        ActionMenu(
            "md edit menu",
            open = linkMenuOpen,
            onDismiss = { linkMenuOpen = false },
            actions = listOfNotNull(
                MenuAction("Link an existing note") { insertOpenLink(false) },
                onLinkNew?.let { MenuAction("Create a child note") { insertOpenLink(true) } },
            ),
            atPointer = true,
        )
        if (link != null && dismissed != link.start) {
            // Keyed by the link: once it is closed (or another is begun) this pop-up is gone with it.
            androidx.compose.runtime.key(link.start) {
                OpenedBy(linkPopupOpener) {
                    MdLinkPopup(
                        current = md,
                        all = all,
                        typed = link.typed,
                        onQueryChange = { query ->
                            if (query != link.typed) {
                                val (text, caret) = MdDomain.replaceLinkTarget(draft, link, query)
                                value = TextFieldValue(text, TextRange(caret))
                                onText(text)
                            }
                        },
                        onDismiss = { dismissed = link.start },
                        onPick = { picked ->
                            val (text, caret) = MdDomain.completeLink(draft, link, MdDomain.linkName(picked), MdDomain.fileNames(all).getValue(picked.id))
                            value = TextFieldValue(text, TextRange(caret))
                            onText(text)
                        },
                        onNew = onLinkNew?.let { made ->
                            {
                                val id = MdDomain.mintId(all.map { it.id })
                                val element = MdElement(id = id, text = link.typed.trim())
                                val (text, caret) = MdDomain.completeLink(draft, link, MdDomain.linkName(element), MdDomain.fileNames(all + element).getValue(element.id))
                                value = TextFieldValue(text, TextRange(caret))
                                made(text, element)
                            }
                        },
                    )
                }
            }
        }
        }
        LaunchedEffect(Unit) { if (md.text.isNotEmpty()) runCatching { focus.requestFocus() } }
    } else {
        val rendered = remember(md.text) { renderMarkdownWithOffsets(md.text) }
        val clickInset = with(LocalDensity.current) { 9.dp.toPx() }
        Text(
            if (md.text.isEmpty()) AnnotatedString("Empty — click to write.") else rendered.annotated,
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = if (md.text.isEmpty()) FontStyle.Italic else null,
            onTextLayout = { displayedLayout = it },
            modifier = Modifier
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                .pointerInput(md.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press || event.type == PointerEventType.Release) {
                                lastPress = event.changes.firstOrNull()?.position
                            }
                        }
                    }
                }
                .clickable {
                    val layout = displayedLayout
                    val position = lastPress
                    lastPress = null
                    val sourceOffsets = rendered.sourceOffsets
                    val caret =
                        if (layout != null && position != null && sourceOffsets.isNotEmpty()) {
                            val displayedOffset = layout.getOffsetForPosition(position - Offset(clickInset, clickInset))
                            sourceOffsets[displayedOffset.coerceIn(0, sourceOffsets.lastIndex)]
                        } else {
                            md.text.length
                        }
                    value = TextFieldValue(md.text, TextRange(caret))
                    editing = true
                }
                .padding(8.dp),
        )
    }
    }
}

/** What a `[[`'s creation row does in [md]'s block: the block's text and the new md element, one History Unit. */
private fun mdLinkNew(state: SchedulerState, md: MdElement, run: (SearchDomain.AddedCommand) -> Unit): (String, MdElement) -> Unit =
    { text, made ->
        val next = state.mdElements.map { if (it.id == md.id) it.copy(text = text) else it } + made
        run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetMdElements(next)))
    }

/** The id of a `[[`'s creation row ([MdLinkPopup]). */
private const val NEW_MD_OPTION: String = "new md"

/**
 * User rule 2026-11-25: **the pop-up a `[[` or `[[>` shows in an md text** — every md element but [current], its creation
 * row at the top, narrowed to those whose name holds what is typed after the brackets ([typed]). A Search window of them
 * ([OptionSearchMenu]) hanging from the field, which keeps the caret: a click on one writes its name and closes the link
 * ([MdDomain.completeLink]); the creation row makes an md element of that name and links it.
 */
@Composable
private fun MdLinkPopup(
    current: MdElement,
    all: List<MdElement>,
    typed: String,
    onQueryChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onPick: (MdElement) -> Unit,
    onNew: (() -> Unit)?,
) {
    val wanted = typed.trim()
    val others = remember(all, current.id, wanted) {
        all.filter { it.id != current.id }
            .filter { wanted.isEmpty() || MdDomain.linkName(it).contains(wanted, ignoreCase = true) }
            .sortedBy { MdDomain.linkName(it).lowercase() }
    }
    val byId = others.associateBy { it.id }
    val creation =
        if (onNew == null) emptyList()
        else listOf(NEW_MD_OPTION to (if (wanted.isEmpty()) "New md element" else "New md element “$wanted”"))
    OptionSearchMenu(
        ContextDomain.MD_LINKS_MENU,
        open = true,
        onDismiss = onDismiss,
        focusable = true,
        syncedQuery = typed,
        onSyncedQueryChange = onQueryChange,
        options = SearchOptions(
            options = creation + others.map { it.id to MdDomain.linkName(it) },
            checked = null,
            onClick = { id -> if (id == NEW_MD_OPTION) onNew?.invoke() else byId[id]?.let(onPick) },
            rowKinds = buildMap {
                if (creation.isNotEmpty()) put(NEW_MD_OPTION, SearchDomain.Kind.Creation)
                others.forEach { put(it.id, SearchDomain.Kind.Md) }
            },
        ),
    )
}

/**
 * The markdown an md element's text says, drawn: `#` headings, `-` / `*` / `1.` list items, `>` quotes, `**bold**`,
 * `*italic*` / `_italic_`, `` `code` `` and the links to other md elements, `[[Name]]` / `[[>Name]]` (a child). Whatever
 * else is drawn as it is written.
 */
internal fun renderMarkdown(text: String): AnnotatedString = renderMarkdownWithOffsets(text).annotated

private data class MarkdownRender(
    val annotated: AnnotatedString,
    val sourceOffsets: List<Int>,
)

private fun renderMarkdownWithOffsets(text: String): MarkdownRender {
    val sourceOffsets = ArrayList<Int>()
    val annotated = buildAnnotatedString {
        val lines = text.lines()
        var lineStart = 0
        lines.forEachIndexed { index, raw ->
            val heading = raw.takeWhile { it == '#' }.length.takeIf { it in 1..6 && raw.getOrNull(it) == ' ' }
            val trimmed = raw.trimStart()
            when {
                heading != null ->
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = (22 - heading * 2).coerceAtLeast(14).sp)) {
                        inline(raw.drop(heading + 1), lineStart + heading + 1, sourceOffsets)
                    }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    val indent = raw.length - trimmed.length
                    appendMapped(
                        " ".repeat(indent) + "• ",
                        (0 until indent).map { lineStart + it } + listOf(lineStart + indent, lineStart + indent + 1),
                        sourceOffsets,
                    )
                    inline(trimmed.drop(2), lineStart + indent + 2, sourceOffsets)
                }
                trimmed.startsWith("> ") ->
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        val indent = raw.length - trimmed.length
                        appendMapped("│ ", listOf(lineStart + indent, lineStart + indent + 1), sourceOffsets)
                        inline(trimmed.drop(2), lineStart + indent + 2, sourceOffsets)
                    }
                else -> inline(raw, lineStart, sourceOffsets)
            }
            if (index < lines.lastIndex) {
                append('\n')
                sourceOffsets += lineStart + raw.length
            }
            lineStart += raw.length
            if (text.getOrNull(lineStart) == '\r') lineStart++
            if (text.getOrNull(lineStart) == '\n') lineStart++
        }
    }
    sourceOffsets += text.length
    return MarkdownRender(annotated, sourceOffsets)
}

/** The inline marks of one line: `**bold**`, `*italic*` / `_italic_`, `` `code` ``; an unclosed mark is text. */
private fun AnnotatedString.Builder.inline(line: String, sourceStart: Int, sourceOffsets: MutableList<Int>) {
    var i = 0
    while (i < line.length) {
        // User rule 2026-11-21: `[[Name]]` is a link to another md element, drawn underlined; `[[>Name]]` makes it a child,
        // drawn with "▸" in front ([MdDomain.links]).
        if (line.startsWith("[[", i)) {
            val close = line.indexOf("]]", i + 2)
            val link = if (close > i) MdDomain.links(line.substring(i, close + 2)).singleOrNull() else null
            if (link != null) {
                if (link.child) appendMapped("▸", listOf(sourceStart + i), sourceOffsets)
                val bodyStart = i + 2 + if (link.child) 1 else 0
                val body = line.substring(bodyStart, close)
                val pipe = body.indexOf('|')
                val alias = if (pipe >= 0) body.substring(pipe + 1) else ""
                val candidateStart = if (alias.isNotEmpty() && alias.trim().isNotEmpty()) bodyStart + pipe + 1 else bodyStart
                val candidateEnd = if (candidateStart == bodyStart) {
                    if (pipe >= 0) bodyStart + pipe else close
                } else {
                    close
                }
                val candidate = line.substring(candidateStart, candidateEnd)
                val shownStart = candidateStart + candidate.takeWhile { it.isWhitespace() }.length
                withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) {
                    appendMapped(link.shown, (0 until link.shown.length).map { sourceStart + shownStart + it }, sourceOffsets)
                }
                i = close + 2
                continue
            }
        }
        // User rule 2026-12-09: `[Name](name.md)` is a link to another md element's file, drawn underlined as its text (its
        // file's name when it has none); `[>Name](name.md)` makes it a child, drawn with "▸" in front.
        if (line[i] == '[' && !line.startsWith("[[", i)) {
            val close = line.indexOf(')', i)
            val link = if (close > i) MdDomain.links(line.substring(i, close + 1)).singleOrNull()?.takeIf { it.file && it.range.first == 0 } else null
            if (link != null) {
                if (link.child) appendMapped("▸", listOf(sourceStart + i), sourceOffsets)
                val textStart = i + 1 + if (link.child) 1 else 0
                val raw = line.substring(textStart, line.indexOf(']', textStart))
                val shownStart = textStart + raw.takeWhile { it.isWhitespace() }.length
                val shown = link.shown.ifEmpty { link.target.removeSuffix(".md") }
                withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) {
                    if (link.shown.isEmpty()) appendMapped(shown, shown.indices.map { sourceStart + textStart }, sourceOffsets)
                    else appendMapped(shown, shown.indices.map { sourceStart + shownStart + it }, sourceOffsets)
                }
                i = i + link.range.last + 1
                continue
            }
        }
        val (mark, style) =
            when {
                line.startsWith("**", i) -> "**" to SpanStyle(fontWeight = FontWeight.Bold)
                line[i] == '`' -> "`" to SpanStyle(fontFamily = FontFamily.Monospace)
                line[i] == '*' || line[i] == '_' -> line[i].toString() to SpanStyle(fontStyle = FontStyle.Italic)
                else -> null to null
            }
        val end = if (mark != null) line.indexOf(mark, i + mark.length) else -1
        if (mark != null && style != null && end > i + mark.length) {
            val contentStart = i + mark.length
            withStyle(style) {
                appendMapped(line.substring(contentStart, end), (contentStart until end).map { sourceStart + it }, sourceOffsets)
            }
            i = end + mark.length
        } else {
            appendMapped(line[i].toString(), listOf(sourceStart + i), sourceOffsets)
            i++
        }
    }
}

private fun AnnotatedString.Builder.appendMapped(value: String, offsets: List<Int>, sourceOffsets: MutableList<Int>) {
    append(value)
    sourceOffsets.addAll(offsets)
}

/**
 * User 2026-12-16 (*"Every element defines display modes in the action section, like a 'check box' mode"*): the "Display mode"
 * action's control — one button per mode, the one every added element holds marked; pressed, it is theirs.
 */
@androidx.compose.runtime.Composable
internal fun DisplayModeChips(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    run: (SearchDomain.AddedCommand) -> Unit,
) {
    val keys = added.map(SearchDomain::keyOf)
    val held = keys.map { org.example.project.scheduler.domain.ElementDisplayModes.modeOf(state, it) }.distinct().singleOrNull()
    androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
        for (mode in org.example.project.scheduler.domain.DisplayMode.entries) {
            FrameButton(if (mode == held) "✓ " + mode.label else mode.label, enabled = keys.isNotEmpty()) {
                run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetDisplayModes(keys, mode)))
            }
        }
    }
}

/**
 * `docs/general/window_row.md` § *Elements*: the added elements' "associations" list — the elements selector (any type),
 * holding what every one of them has in it where they all share it; what is chosen there becomes theirs
 * ([org.example.project.scheduler.domain.Associations]).
 */
@androidx.compose.runtime.Composable
internal fun AssociationsField(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    run: (SearchDomain.AddedCommand) -> Unit,
    rowId: String,
) {
    val keys = added.map(SearchDomain::keyOf)
    // A "New …" row's as it follows its default ([org.example.project.scheduler.domain.ElementDefaults.associationsOf]).
    val shared = keys.map { org.example.project.scheduler.domain.ElementDefaults.associationsOf(state, it) }.distinct().singleOrNull()
    ElementSelectorField(state, null, shared?.toList().orEmpty(), { chosen ->
        for (key in keys) {
            run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetAssociated(key, chosen - key)))
        }
    }, "$rowId/associated")
}

/** `docs/general/window_row.md` § *Elements*: *"a list shows which have this element in associations"* — of any element, and edited there. */
@androidx.compose.runtime.Composable
internal fun AssociatedInField(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val keys = added.map(SearchDomain::keyOf)
    val shared = keys.map { org.example.project.scheduler.domain.Associations.having(state, it) }.distinct().singleOrNull()
    ElementSelectorField(state, null, shared?.toList().orEmpty(), { chosen ->
        for (key in keys) run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetAssociatedIn(key, chosen - key)))
    }, "$rowId/associated-in")
}

/**
 * `docs/general/window_row.md` § *Elements*: *"any element can get … any lists of elements with any title"* — the lists of
 * each added element ([org.example.project.scheduler.domain.ElementLists]), each its title and the elements selector (any
 * type), its ✕ deleting it, and the button making one more.
 */
@androidx.compose.runtime.Composable
internal fun ElementListsEditor(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val lists = org.example.project.scheduler.domain.ElementLists
    val elements = added.filterNot { org.example.project.scheduler.domain.ElementDefaults.isCreationKey(SearchDomain.keyOf(it)) }.distinctBy(SearchDomain::keyOf)
    fun set(key: String, next: List<org.example.project.scheduler.domain.ElementList>) =
        run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetElementLists(key, next)))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (element in elements) {
            val key = SearchDomain.keyOf(element)
            val own = lists.of(state, key)
            if (elements.size > 1 && own.isNotEmpty()) NoteText(element.name)
            for (list in own) androidx.compose.runtime.key(list.id) {
                fun write(next: org.example.project.scheduler.domain.ElementList) = set(key, own.map { if (it.id == list.id) next else it })
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.weight(1f)) { CommitTextField(list.title, "title of the list", enabled = true) { write(list.copy(title = it.trim())) } }
                        CrossButton { set(key, own - list) }
                    }
                    ElementSelectorField(state, null, list.members, { write(list.copy(members = it)) }, "$rowId/list/${list.id}")
                }
            }
        }
        FrameButton("Add a list", enabled = elements.isNotEmpty()) {
            val now = org.example.project.time.SystemAppClock.nowMillis()
            for (element in elements) {
                val key = SearchDomain.keyOf(element)
                set(key, lists.of(state, key) + org.example.project.scheduler.domain.ElementList(lists.idOf(key, now, state.elementLists.map { it.id }), key))
            }
        }
    }
}

/** `docs/general/window_row.md` § *Elements*: the added elements' list of categories, any elements ([org.example.project.scheduler.domain.ElementCategories]). */
@androidx.compose.runtime.Composable
internal fun CategoriesField(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val keys = added.map(SearchDomain::keyOf)
    val shared = keys.map { org.example.project.scheduler.domain.ElementCategories.of(state, it).toSet() }.distinct().singleOrNull()
    ElementSelectorField(state, null, shared?.toList().orEmpty(), { chosen ->
        for (key in keys) run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetElementCategories(key, chosen - key)))
    }, "$rowId/categories")
}

/** `docs/general/directed graph.md`: the priority of each added task relative to the tasks it is under by its categories, and to the trees' roots. */
@androidx.compose.runtime.Composable
internal fun CategoryPriorityRows(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit) {
    val lanes = org.example.project.scheduler.domain.TaskLanes
    val domain = org.example.project.scheduler.domain.SchedulerDomain
    val rows = androidx.compose.runtime.remember(added, state.tasks, state.cells, state.lists, state.elementCategories, state.categoryPriorities) {
        added.filterIsInstance<SearchDomain.TaskResult>().map { it.taskId }.distinct().flatMap { t -> lanes.relativeToOf(state, t).map { t to it } }
    }
    if (rows.isEmpty()) return
    val priorities = domain.absoluteTaskPriorities(state)
    val shares = androidx.compose.runtime.remember(
        rows, priorities, state.tasks, state.cells, state.lists, state.elementCategories, state.categoryPriorities, state.categorySubLists,
    ) { rows.associateWith { (task, to) -> lanes.relativePriority(state, priorities, task, to) } }
    androidx.compose.foundation.layout.Column {
        for ((task, to) in rows) androidx.compose.runtime.key(task, to) {
            val stated = state.categoryPriorities.firstOrNull { it.task == task && it.relativeTo == to }
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                org.example.project.scheduler.ui.PercentInputField(stated?.share ?: shares.getValue(task to to)) {
                    run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetRelativePriority(task, to, it)))
                }
                androidx.compose.material3.Text(" " + domain.taskTitleLabel(state, task) + ", relative to " + domain.taskTitleLabel(state, to) + if (stated == null) " (by default)" else " ")
                if (stated != null) FrameButton("back to the default") {
                    run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.ClearCategoryPriority(task, to)))
                }
            }
        }
    }
}

/**
 * `docs/general/directed graph.md`: the category sub-list of the added elements: the elements selector holds all of it, the added ones
 * included, so taking one out of it is taking its chip out. One already in another sub-list is refused, and named.
 */
@androidx.compose.runtime.Composable
internal fun SubListField(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val categories = org.example.project.scheduler.domain.ElementCategories
    val keys = added.map(SearchDomain::keyOf)
    val index = categories.subListIndex(state)
    val list = keys.firstNotNullOfOrNull { index[it] }
    val members = state.categorySubLists.filter { list != null && it.list == list }.map { it.element }
    var refused by androidx.compose.runtime.remember(keys, state.categorySubLists) { androidx.compose.runtime.mutableStateOf(emptyList<String>()) }
    fun set(wanted: List<String>) {
        refused = categories.refused(state, keys, wanted)
        if (refused.isEmpty()) run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetCategorySubList(keys, wanted)))
    }
    androidx.compose.foundation.layout.Column {
        ElementSelectorField(state, null, members, { chosen -> set(if (members.isEmpty()) (keys + chosen).distinct() else chosen) }, "$rowId/sub-list")
        if (keys.size > 1 && keys.any { it !in members }) {
            FrameButton("put the " + keys.size + " added elements in one sub-list") { set((members + keys).distinct()) }
        }
        if (refused.isNotEmpty()) {
            val names = SearchDomain.resolve(state, refused, { emptyMap() }).joinToString(", ") { it.name }
            androidx.compose.material3.Text("Already in another category sub-list: " + names, color = androidx.compose.material3.MaterialTheme.colorScheme.error)
        }
        // (the one the siblings of the task tree make of themselves stands where the tree has it)
        if (list != null && !list.startsWith(org.example.project.scheduler.domain.SiblingsAsSubLists.PREFIX)) {
            val rules = org.example.project.scheduler.domain.GraphRule.Kind.MidNode
            NoteText("On every branch from:")
            ElementSelectorField(state, null, categories.associatedTo(state, list), { chosen ->
                run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetSubListNodes(list, chosen)))
            }, "$rowId/sub-list-nodes")
            if (categories.associatedTo(state, list).size > 1) {
                val each = org.example.project.scheduler.domain.GraphRules.of(state, list, org.example.project.scheduler.domain.GraphRule.Kind.EachNode).size > 1
                NoteText(if (each) "It stands under each of them." else "They are categories of all of these elements: it stands only where they all are.")
                if (!each) FrameButton("put it under each of them") {
                    run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetSubListNodes(list, categories.associatedTo(state, list))))
                }
            }
            NoteText("With none of these in between:")
            ElementSelectorField(state, null, org.example.project.scheduler.domain.GraphRules.of(state, list, rules), { chosen ->
                run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetGraphRules(list, rules, chosen)))
            }, "$rowId/sub-list-between")
            DescribedFields(state, listOf(list), rules, run, rowId)
        }
    }
}

/**
 * User 2027-01-02: **the direct children of the added elements**, a child added being given the formula "my direct parent is" each of them ([GraphFormulas.withParent]), and
 * one taken out no longer having it. Where the children are in a sub-list, it joins it unless the box is unticked.
 */
@androidx.compose.runtime.Composable
internal fun QuickAddField(state: SchedulerState, parents: List<String>, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val children = androidx.compose.runtime.remember(parents, state.cells, state.lists, state.tasks, state.elementLinks, state.graphRules, state.mdElements, state.categories) {
        parents.map { GraphFormulas.directChildren(state, it) }.reduceOrNull { a, b -> a.filter(b::contains) }.orEmpty()
    }
    var together by androidx.compose.runtime.remember(parents) { androidx.compose.runtime.mutableStateOf(true) }
    var wrong by androidx.compose.runtime.remember(parents, state.cells, state.elementLinks, state.graphRules) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth()) {
        ElementSelectorField(state, null, children, { chosen ->
            // (each tried first: what is refused says why here)
            var tried = state
            wrong = null
            fun give(made: (SchedulerState) -> org.example.project.scheduler.state.SchedulerIntent) {
                val intent = made(tried)
                val next = org.example.project.scheduler.state.SchedulerReducer.reduce(tried, intent)
                val refusal = next.editRefusal?.takeIf { it !== tried.editRefusal }
                if (refusal != null) wrong = refusal.why.replaceFirstChar { it.uppercase() } else { tried = next; run(SearchDomain.AddedCommand.Raw(intent)) }
            }
            for (parent in parents) {
                for (child in chosen - children.toSet()) give { org.example.project.scheduler.state.SchedulerIntent.QuickAddChild(child, parent, together) }
                for (child in children - chosen.toSet()) give { s ->
                    org.example.project.scheduler.state.SchedulerIntent.SetElementFormula(child, org.example.project.scheduler.domain.GraphFormulaText.encode(GraphFormulas.withParent(s, child, parent, on = false)))
                }
            }
        }, "$rowId/quick-add")
        wrong?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (parents.any { GraphFormulas.siblingsList(state, it) != null }) Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(together, { together = it })
            Text("With its siblings: never at the same time as them, as they are among themselves", Modifier.weight(1f))
        }
        NoteText("One added here has the formula \"my direct parent is\" this element: it stands under it wherever it is. With another direct parent, it is under both.")
    }
}

/**
 * `docs/general/directed graph.md`: **the formula of the added elements** ([org.example.project.scheduler.domain.GraphFormulas]), as text: written once the
 * typing ends, what is wrong with it under it, the text left as typed until it is mended.
 */
@androidx.compose.runtime.Composable
internal fun FormulaField(state: SchedulerState, keys: List<String>, run: (SearchDomain.AddedCommand) -> Unit) {
    val names = androidx.compose.runtime.remember(
        state.tasks, state.categories, state.mdElements, state.alarms, state.timers, state.chronos, state.quotas, state.chores, state.workplaceSetups,
    ) { GraphFormulas.Names(state) }
    val shared = keys.map { GraphFormulas.of(state, it) }.distinct().singleOrNull()
    val written = shared?.let(names::write).orEmpty()
    var draft by androidx.compose.runtime.remember(keys, written) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var wrong by androidx.compose.runtime.remember(keys, written) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun commit() {
        val typed = draft ?: return
        if (typed == written) { draft = null; wrong = null; return }
        val read = names.read(typed)
        val intents = read.formula?.let { f -> keys.map { org.example.project.scheduler.state.SchedulerIntent.SetElementFormula(it, org.example.project.scheduler.domain.GraphFormulaText.encode(f)) } }.orEmpty()
        // (tried first: what is refused stays as typed, with the reason)
        var tried = state
        wrong = read.error ?: intents.firstNotNullOfOrNull { intent ->
            val next = org.example.project.scheduler.state.SchedulerReducer.reduce(tried, intent)
            next.editRefusal?.takeIf { it !== tried.editRefusal }?.why.also { tried = next }
        }?.replaceFirstChar { it.uppercase() }
        if (wrong == null) {
            draft = null
            for (intent in intents) run(SearchDomain.AddedCommand.Raw(intent))
        }
    }
    OutlinedTextField(
        value = draft ?: written, onValueChange = { draft = it }, enabled = keys.isNotEmpty(), isError = wrong != null,
        placeholder = { androidx.compose.material3.Text(if (shared == null && keys.size > 1) "They have different formulas" else "ascendants (\"A\" or \"B\") and no ascendants \"C\"") },
        modifier = Modifier.fillMaxWidth().leaveFocusOnOutsidePress().onFocusChanged { if (!it.isFocused) commit() }.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Enter, Key.NumPadEnter -> { focus.clearFocus(); true }
                Key.Escape -> if (draft != null) { draft = null; wrong = null; true } else false
                else -> false
            }
        },
    )
    wrong?.let { androidx.compose.material3.Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
    NoteText("Words: ascendants, descendants, direct parent, children, siblings; no, and, or. What the lists of this element hold is part of it.")
    val placed = keys.flatMap { GraphFormulas.graphOf(state)?.placesOf(it).orEmpty() }.distinct()
    if (placed.isNotEmpty()) NoteText("It stands under: " + placed.joinToString(", ", transform = names::of))
}

/** `docs/general/directed graph.md`: the "anti-category" and "anti-sub" lists of the added elements ([org.example.project.scheduler.domain.GraphRules]). */
@androidx.compose.runtime.Composable
internal fun GraphRulesFields(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val keys = added.map(SearchDomain::keyOf)
    Column(Modifier.fillMaxWidth()) {
        FormulaField(state, keys, run)
        NoteText("Never above, among the categories:")
        GraphRulesField(state, keys, org.example.project.scheduler.domain.GraphRule.Kind.AntiCategory, run, rowId)
        DescribedFields(state, keys, org.example.project.scheduler.domain.GraphRule.Kind.AntiCategory, run, rowId)
        NoteText("Never below, among what is in this category:")
        GraphRulesField(state, keys, org.example.project.scheduler.domain.GraphRule.Kind.AntiSub, run, rowId)
        DescribedFields(state, keys, org.example.project.scheduler.domain.GraphRule.Kind.AntiSub, run, rowId)
        // (the graph takes tasks alone in)
        if (keys.isNotEmpty() && added.all { it is SearchDomain.TaskResult }) {
            val rules = org.example.project.scheduler.domain.GraphRules
            PinSwitchRow("Allows no other below than those that must be there", keys.none { rules.allowsOthers(state, it) }) { closed ->
                for (key in keys) run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetGraphRules(key, org.example.project.scheduler.domain.GraphRule.Kind.AllowsOthers, if (closed) emptyList() else listOf(org.example.project.scheduler.domain.GraphRule.ANY))))
            }
            if (keys.any { rules.allowsOthers(state, it) }) for (kind in rules.CHARACTERISTICS) {
                NoteText(rules.characteristicLabel(kind))
                GraphRulesField(state, keys, kind, run, rowId)
            }
            for (key in keys) if (rules.allowsOthers(state, key)) {
                val taken = SearchDomain.resolve(state, org.example.project.scheduler.domain.TaskDag.takenIn(state, key), { emptyMap() }).joinToString(", ") { it.name }
                NoteText(if (taken.isEmpty()) "No other task can stand there now: those of a sub-list keep to it" + (if (rules.CHARACTERISTICS.any { rules.of(state, key, it).isNotEmpty() }) ", or none is as asked above." else ".") else "Also below it: $taken")
            }
        }
    }
}

/** What the list [kind] of [keys] refuses without naming it, by what is above and below it ([org.example.project.scheduler.domain.GraphRules.described]). */
@androidx.compose.runtime.Composable
private fun DescribedFields(state: SchedulerState, keys: List<String>, kind: org.example.project.scheduler.domain.GraphRule.Kind, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val rules = org.example.project.scheduler.domain.GraphRules
    val described = keys.map { rules.described(kind, it) }
    var opened by androidx.compose.runtime.remember(described) { androidx.compose.runtime.mutableStateOf(false) }
    if (!opened && state.graphRules.none { it.element in described }) {
        FrameButton("or say what they have above and below them", enabled = keys.isNotEmpty()) { opened = true }
        return
    }
    NoteText("Nor any that is all of this:")
    for (of in rules.CHARACTERISTICS) {
        NoteText(rules.characteristicLabel(of, "Those"))
        GraphRulesField(state, described, of, run, "$rowId/" + kind.name)
    }
    if (kind != org.example.project.scheduler.domain.GraphRule.Kind.MidNode) {
        val there = androidx.compose.runtime.remember(keys, state.graphRules, state.tasks, state.cells, state.lists, state.panels, state.categories, state.elementLinks, state.elementCategories, state.mdElements) {
            SearchDomain.resolve(state, keys.flatMap { rules.brokenOf(state, kind, it) }.distinct(), { emptyMap() }).joinToString(", ") { it.name }
        }
        if (there.isNotEmpty()) NoteText("There already, and left there: $there")
    }
}

@androidx.compose.runtime.Composable
private fun GraphRulesField(state: SchedulerState, keys: List<String>, kind: org.example.project.scheduler.domain.GraphRule.Kind, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val shared = keys.map { org.example.project.scheduler.domain.GraphRules.of(state, it, kind).toSet() }.distinct().singleOrNull()
    ElementSelectorField(state, null, shared?.toList().orEmpty(), { chosen ->
        for (key in keys) run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetGraphRules(key, kind, chosen - key)))
    }, "$rowId/graph-" + kind.name)
}

/** `docs/general/window_row.md` § *Elements*: *"A list shows all the elements that have this element as a category."* — of any element, and edited there. */
@androidx.compose.runtime.Composable
internal fun CategoryMembersField(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val categories = org.example.project.scheduler.domain.ElementCategories
    val keys = added.map(SearchDomain::keyOf)
    val shared = androidx.compose.runtime.remember(keys, state.tasks, state.cells, state.lists, state.panels, state.categories, state.elementLinks, state.elementCategories, state.mdElements) {
        keys.map { categories.membersOf(state, it).toSet() }.distinct().singleOrNull()
    }
    ElementSelectorField(state, null, shared?.toList().orEmpty(), { chosen ->
        for (key in keys) run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetCategoryMembers(key, chosen - key)))
    }, "$rowId/in-category")
}

/** `docs/general/window_row.md` § *Elements*: *"any element can get a priority value"* ([org.example.project.scheduler.domain.ElementPriorities]): one value for the added elements that are no tasks. */
@androidx.compose.runtime.Composable
internal fun ElementPriorityEditor(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit) {
    val priorities = org.example.project.scheduler.domain.ElementPriorities
    val keys = added.map(SearchDomain::keyOf).filter(priorities::canState)
    if (keys.isEmpty()) return
    val shared = keys.map { priorities.of(state, it) }.distinct().singleOrNull()
    val stated = keys.any { priorities.stated(state, it) != null }
    fun set(share: Double?) = run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetElementPriority(keys, share)))
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        org.example.project.scheduler.ui.PercentInputField(shared ?: 0.0) { set(it) }
        NoteText(if (shared == null) " (they differ)" else if (!stated) " (by default)" else " ")
        if (stated) FrameButton("back to the default") { set(null) }
    }
}

/** `docs/general/window_row.md` § *Elements*: *"a row for timers"* — the timers associated with the added elements, each run from there, and the button making a new one theirs. */
@androidx.compose.runtime.Composable
internal fun ElementTimersEditor(state: SchedulerState, added: List<SearchDomain.Result>, handlers: AddedActionHandlers, run: (SearchDomain.AddedCommand) -> Unit, rowId: String) {
    val keys = added.map(SearchDomain::keyOf)
    val byId = state.timers.associateBy { SearchDomain.Kind.Timer.name + "/" + it.id }
    val sets = keys.map { SearchDomain.timersOf(state, it).filterTo(LinkedHashSet()) { t -> t in byId } }
    val shared = sets.distinct().singleOrNull()
    fun write(key: String, timers: Collection<String>) = run(SearchDomain.AddedCommand.OnState { SearchDomain.timersIntents(it, key, timers) })
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (timer in sets.flatten().distinct()) androidx.compose.runtime.key(timer) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NoteText(byId.getValue(timer).label.ifBlank { "Timer" })
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                    handlers.timerRun(setOf(AlarmWindowSubject(timer.substringAfter('/'), AlarmWindowSubject.Kind.Timer)), true)
                }
                CrossButton { keys.forEachIndexed { i, key -> if (timer in sets[i]) write(key, sets[i] - timer) } }
            }
        }
        ElementSelectorField(state, SearchDomain.Kind.Timer, shared?.toList().orEmpty(), { chosen -> keys.forEach { write(it, chosen) } }, "$rowId/timers")
        FrameButton("Add a new timer", enabled = keys.isNotEmpty()) {
            run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.AddTimerTo(keys)))
        }
    }
}
