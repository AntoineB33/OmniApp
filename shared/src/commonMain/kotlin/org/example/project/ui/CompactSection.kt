package org.example.project.ui

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.ui.TASK_ROW_MIN_HEIGHT

/**
 * User rule 2026-10-06: **a section of settings is as compact as the task tree** — the Search configurations window,
 * its twin for the added elements, and the Search window's actions section. Inside one ([CompactFields]) every control
 * that stands in a row is one task cell tall ([TASK_ROW_MIN_HEIGHT]): the app's text field ([OutlinedTextField]) draws
 * as a cell-sized field rather than Material's 56 dp one, and the drop-down faces and buttons beside it follow
 * ([fieldFaceVerticalPadding], [buttonVerticalPadding]).
 *
 * Read by the controls themselves, so an editor embedded in such a section (a quota's fields, the reminder's, a
 * timer's) is compact there and unchanged in its own window — never a second drawing of it.
 */
internal val LocalCompactFields = staticCompositionLocalOf { false }

/** [content] drawn compact ([LocalCompactFields]); Material's 48 dp minimum touch target goes with it. */
@Composable
internal fun CompactFields(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalCompactFields provides true,
        LocalMinimumInteractiveComponentSize provides 0.dp,
        content = content,
    )
}

/** The gap between two rows of a compact section, and between a section's title and its rows. */
internal val COMPACT_ROW_GAP: Dp = 2.dp

/**
 * The width a compact section's content is laid out at when the section is narrower ([keepsWidthAbove]): what it does
 * not show is hidden, never wrapped onto more lines.
 */
internal val COMPACT_SECTION_MIN_WIDTH: Dp = 440.dp

/** Above and below a line of text, what makes it one task cell tall. */
private val COMPACT_FACE_PADDING: Dp = 4.dp

/** The vertical padding of a drop-down's face, or of a button standing beside a text field: the field's height. */
@Composable
internal fun fieldFaceVerticalPadding(): Dp = if (LocalCompactFields.current) COMPACT_FACE_PADDING else 14.dp

/** The vertical padding of a framed button or chip: [regular], or a task cell's in a compact section. */
@Composable
internal fun buttonVerticalPadding(regular: Dp): Dp = if (LocalCompactFields.current) COMPACT_FACE_PADDING else regular

/**
 * **Shrinking a section sideways hides its content, it never makes it taller** (user rule 2026-10-06): the content is
 * laid out at [min] at least and cut at the section's edge. Without it every row squeezed by a narrower section wraps
 * its texts, and the section grows downwards as it shrinks.
 *
 * Given a [cut], what is hidden can be scrolled into view sideways ([SideCut], user rule 2026-11-15: the Search window's
 * result list, by Shift+wheel). The offset is read only where the content is placed, so a scroll re-places, never
 * re-measures.
 */
internal fun Modifier.keepsWidthAbove(min: Dp, cut: SideCut? = null): Modifier =
    clipToBounds().layout { measurable, constraints ->
        val width = if (constraints.hasBoundedWidth) maxOf(constraints.maxWidth, min.roundToPx()) else constraints.maxWidth
        val placeable = measurable.measure(constraints.copy(maxWidth = width))
        val shown = minOf(placeable.width, constraints.maxWidth)
        cut?.measured(shown = shown, laidOut = placeable.width)
        layout(shown, placeable.height) { placeable.place(-(cut?.offset ?: 0), 0) }
    }

/**
 * Anomaly 2026-11-16 (*"When I click on 'add a parent' in a window with little width, I have to horizontally scroll to get
 * to the down arrow, even though there is enough space on the right"*): **a row whose last part is a control — a field
 * with its cross and ▾, a field and its button — ends at the edge of what is SHOWN**, not at the edge of what its section
 * laid out ([keepsWidthAbove]: a narrow section lays its content out at its least width and cuts it). Its field narrows,
 * which wraps no text, and the controls at its right stay in view. A row of text keeps the laid-out width: squeezed, it
 * would wrap, and the section grow downwards (user rule 2026-10-06).
 *
 * What is shown is read off the layout: the parent's bounds in the window, which every cut above clips, against this
 * row's own left — the row's width changes nothing of either, so it settles in one pass. Scrolled sideways
 * ([SideCut]), the row follows the shown edge. Never narrower than [least].
 */
internal fun Modifier.fitsShownWidth(least: Dp = FITS_SHOWN_LEAST_WIDTH): Modifier =
    composed {
        val room = remember { androidx.compose.runtime.mutableIntStateOf(Int.MAX_VALUE) }
        this
            .then(
                Modifier.onPlaced { coords ->
                    val parent = coords.parentLayoutCoordinates ?: return@onPlaced
                    val shown = parent.boundsInWindow()
                    val next = if (shown.isEmpty) Int.MAX_VALUE else (shown.right - coords.positionInWindow().x).toInt()
                    if (next != room.intValue) room.intValue = next
                },
            )
            .layout { measurable, constraints ->
                val at = room.intValue
                val width =
                    if (at == Int.MAX_VALUE || !constraints.hasBoundedWidth) constraints.maxWidth
                    else at.coerceAtLeast(least.roundToPx()).coerceAtMost(constraints.maxWidth)
                val placeable = measurable.measure(constraints.copy(minWidth = minOf(constraints.minWidth, width), maxWidth = width))
                // Its room keeps the width it was given (a narrower size than asked is centred by the parent, which moved
                // the row and so its own left); the row stands at its start.
                layout(maxOf(placeable.width, constraints.minWidth), placeable.height) { placeable.place(0, 0) }
            }
    }

/** The least a row fitted to what is shown ([fitsShownWidth]) narrows to: a field and its two controls still usable. */
private val FITS_SHOWN_LEAST_WIDTH: Dp = 160.dp

/** A line of explanation in a compact section: ONE line, cut where the section ends. */
@Composable
internal fun NoteText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    style: TextStyle = MaterialTheme.typography.bodySmall,
) {
    Text(searchHighlighted(text), style = style, color = color, modifier = modifier)
}

/** [OutlinedTextField] in a compact section: a task cell's height and text, the drop-down faces' outline. */
@Composable
internal fun CompactTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    textStyle: TextStyle,
    label: @Composable (() -> Unit)?,
    placeholder: @Composable (() -> Unit)?,
    leadingIcon: @Composable (() -> Unit)?,
    trailingIcon: @Composable (() -> Unit)?,
    prefix: @Composable (() -> Unit)?,
    suffix: @Composable (() -> Unit)?,
    supportingText: @Composable (() -> Unit)?,
    isError: Boolean,
    visualTransformation: VisualTransformation,
    keyboardOptions: KeyboardOptions,
    singleLine: Boolean,
    maxLines: Int,
    minLines: Int,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.defaultMinSize(minWidth = COMPACT_FIELD_MIN_WIDTH, minHeight = TASK_ROW_MIN_HEIGHT),
        enabled = enabled,
        readOnly = readOnly,
        textStyle = compactFieldTextStyle(textStyle, enabled),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        visualTransformation = visualTransformation,
        interactionSource = interaction,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { inner ->
            CompactFieldDecoration(
                empty = value.isEmpty(), enabled = enabled, isError = isError, focused = focused, singleLine = singleLine,
                hint = placeholder ?: label, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
                prefix = prefix, suffix = suffix, supportingText = supportingText, inner = inner,
            )
        },
    )
}

/** [CompactTextField] over a [TextFieldValue] — a field that holds its own caret. */
@Composable
internal fun CompactTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    textStyle: TextStyle,
    label: @Composable (() -> Unit)?,
    placeholder: @Composable (() -> Unit)?,
    leadingIcon: @Composable (() -> Unit)?,
    trailingIcon: @Composable (() -> Unit)?,
    prefix: @Composable (() -> Unit)?,
    suffix: @Composable (() -> Unit)?,
    supportingText: @Composable (() -> Unit)?,
    isError: Boolean,
    visualTransformation: VisualTransformation,
    keyboardOptions: KeyboardOptions,
    singleLine: Boolean,
    maxLines: Int,
    minLines: Int,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.defaultMinSize(minWidth = COMPACT_FIELD_MIN_WIDTH, minHeight = TASK_ROW_MIN_HEIGHT),
        enabled = enabled,
        readOnly = readOnly,
        textStyle = compactFieldTextStyle(textStyle, enabled),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        visualTransformation = visualTransformation,
        interactionSource = interaction,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { inner ->
            CompactFieldDecoration(
                empty = value.text.isEmpty(), enabled = enabled, isError = isError, focused = focused, singleLine = singleLine,
                hint = placeholder ?: label, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
                prefix = prefix, suffix = suffix, supportingText = supportingText, inner = inner,
            )
        },
    )
}

/** The narrowest a compact field given no width of its own is drawn. */
private val COMPACT_FIELD_MIN_WIDTH: Dp = 64.dp

/** What the caller asked of the text (its alignment…), at the task cell's size. */
@Composable
private fun compactFieldTextStyle(textStyle: TextStyle, enabled: Boolean): TextStyle =
    textStyle.merge(MaterialTheme.typography.bodyMedium)
        .copy(color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else DISABLED_FIELD_ALPHA))

private const val DISABLED_FIELD_ALPHA: Float = 0.38f

/**
 * The compact field's frame: the drop-down faces' outline (the primary colour while it holds the focus, the error
 * colour for a text it refuses), and — while the field is empty — its placeholder, or its label in that place: a
 * compact field has no room for a label floating above it.
 */
@Composable
private fun CompactFieldDecoration(
    empty: Boolean,
    enabled: Boolean,
    isError: Boolean,
    focused: Boolean,
    singleLine: Boolean,
    hint: @Composable (() -> Unit)?,
    leadingIcon: @Composable (() -> Unit)?,
    trailingIcon: @Composable (() -> Unit)?,
    prefix: @Composable (() -> Unit)?,
    suffix: @Composable (() -> Unit)?,
    supportingText: @Composable (() -> Unit)?,
    inner: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    val line =
        when {
            isError -> MaterialTheme.colorScheme.error
            focused -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.outline
        }.let { if (enabled) it else it.copy(alpha = DISABLED_FIELD_ALPHA) }
    CompositionLocalProvider(
        LocalTextStyle provides MaterialTheme.typography.bodyMedium,
        LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        // The frame takes the field's own constraints (a field given a minimum height is framed at that height), so it
        // is the decoration's root wherever nothing is written under it.
        val frame: @Composable () -> Unit = {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = TASK_ROW_MIN_HEIGHT)
                    .border(1.dp, line, shape)
                    // User rule 2026-11-14 (*"every element has rows with the same height"*): a field of one line is
                    // EXACTLY one task cell tall, what it holds centred in it — with a padding instead, an empty field
                    // (its grey text) was 2 dp taller than a filled one, and one with a cross 4 dp taller.
                    .then(
                        if (singleLine) Modifier.height(TASK_ROW_MIN_HEIGHT).padding(horizontal = 6.dp)
                        else Modifier.padding(horizontal = 6.dp, vertical = COMPACT_FACE_PADDING),
                    ),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                leadingIcon?.invoke()
                prefix?.invoke()
                Box(Modifier.weight(1f)) {
                    if (empty) hint?.invoke()
                    inner()
                }
                suffix?.invoke()
                trailingIcon?.invoke()
            }
        }
        if (supportingText == null) {
            frame()
        } else {
            Column {
                frame()
                supportingText()
            }
        }
    }
}

/**
 * User rule 2026-10-14: *"When typing in a search bar, the list below must be scrolled to the top"* — [scroll] (the
 * list under a bar holding [text]) back to its top each time the text changes, the cross's emptying included. Every
 * search bar of the app ([SearchBarCross]'s) has its list call this, a `ScrollState`'s or a `LazyListState`'s.
 *
 * …and back where it was (user rule 2026-10-14, the same day: *"If the user types something on the search bar, then
 * delete, if the user didn't scroll by themselves then the scroll comes back to what it was before"*): the first change
 * of a typing session notes what the bar held and where the list stood; the text coming back to that puts the list
 * back there — unless the hand scrolled it meanwhile, in which case it goes to the top like any other change.
 */
@Composable
internal fun ScrollsToTopWhenTyped(text: String, scroll: androidx.compose.foundation.ScrollState) =
    ScrollsToTopWhenTyped(
        text,
        scrolling = { scroll.isScrollInProgress },
        // A plain list stays where it was put unless something scrolls it: one found elsewhere was moved by the hand,
        // however short the move (a lazy one is moved by its rows being changed under it too, so it is not asked).
        movesOnlyByHand = true,
        position = { scroll.value },
        toTop = { scroll.scrollTo(0) },
        restore = { target ->
            // The list the text gives back is laid out a frame later, and a scroll is clamped to the height laid out.
            var frames = 0
            while (scroll.maxValue < target && frames++ < 3) androidx.compose.runtime.withFrameNanos { }
            scroll.scrollTo(target)
        },
    )

@Composable
internal fun ScrollsToTopWhenTyped(text: String, list: androidx.compose.foundation.lazy.LazyListState) =
    ScrollsToTopWhenTyped(
        text,
        scrolling = { list.isScrollInProgress },
        movesOnlyByHand = false,
        position = { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset },
        toTop = { list.scrollToItem(0) },
        restore = { (index, offset) -> list.scrollToItem(index, offset) },
    )

/** A typing session of a search bar: what it held and where its list stood before it, and whether the hand scrolled since. */
private class TypingSession<P>(val text: String, val position: P) {
    var handScrolled = false
}

@Composable
private fun <P> ScrollsToTopWhenTyped(
    text: String,
    scrolling: () -> Boolean,
    movesOnlyByHand: Boolean,
    position: () -> P,
    toTop: suspend () -> Unit,
    restore: suspend (P) -> Unit,
) {
    // Where this last put the list, for [movesOnlyByHand]: found anywhere else, the hand moved it.
    val put = remember { androidx.compose.runtime.mutableStateOf<P?>(null) }
    // What the bar held when the list was last told: the first composition is no typing, so a list opened (or put
    // back) with text in its bar keeps its place.
    val told = remember { androidx.compose.runtime.mutableStateOf(text) }
    val session = remember { androidx.compose.runtime.mutableStateOf<TypingSession<P>?>(null) }
    // True while THIS moves the list: a scroll seen then is not the hand's. Read in the same snapshot as the scroll
    // itself, so a scroll of ours can never be seen without it (ours is over before it is set back).
    val moving = remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { scrolling() && !moving.value }.collect { hand ->
            if (hand) session.value?.handScrolled = true
        }
    }
    // Where the list stood as the text changed: read here, in composition, before the rows it finds are laid out - too few of
    // them, and the list stands nowhere it did (anomaly 2027-01-02) - and without following the scroll.
    val stood = remember(text) { androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { position() } }
    androidx.compose.runtime.LaunchedEffect(text) {
        if (text == told.value) return@LaunchedEffect
        val open = session.value ?: TypingSession(told.value, stood).also { session.value = it }
        if (movesOnlyByHand && put.value != null && stood != put.value) open.handScrolled = true
        told.value = text
        moving.value = true
        try {
            if (text == open.text) {
                // Back to what the bar held: the session is over, and the list goes back where it stood if no hand moved it.
                session.value = null
                if (open.handScrolled) toTop() else restore(open.position)
                put.value = null
            } else {
                toTop()
                put.value = position()
            }
        } finally {
            moving.value = false
        }
    }
}

/**
 * User rule 2026-11-14 (*"I want every element has rows with the same height"*): **a switch in a row one task cell
 * tall** — Material's is 32 dp tall and made every row holding one taller than its neighbours. Drawn a little smaller,
 * and laid out as tall as a task cell.
 */
@Composable
internal fun CompactSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    androidx.compose.material3.Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = with(androidx.compose.ui.Modifier) {
            compactSwitchSize()
        },
    )
}

private const val COMPACT_SWITCH_SCALE: Float = 0.8f

/** Laid out one task cell tall — the switch's own 32 dp centred on it — and drawn at [COMPACT_SWITCH_SCALE]. */
private fun androidx.compose.ui.Modifier.compactSwitchSize(): androidx.compose.ui.Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minHeight = 0))
        val height = org.example.project.scheduler.ui.TASK_ROW_MIN_HEIGHT.roundToPx()
        layout(placeable.width, height) { placeable.placeWithLayer(0, (height - placeable.height) / 2) { scaleX = COMPACT_SWITCH_SCALE; scaleY = COMPACT_SWITCH_SCALE } }
    }

/**
 * User rule 2026-11-14 (*"maybe put some text in info bubble when hovered over it"*): **an ⓘ whose hover says [text]**
 * ([InfoHint], the app's one bubble) — what a line of explanation under a control becomes where every row is one
 * task cell tall: the explanation costs no row, and is a hover away.
 */
@Composable
internal fun InfoMark(text: String) {
    InfoHint(text) {
        androidx.compose.material3.Text(
            text = "ⓘ",
            style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = androidx.compose.ui.Modifier.padding(horizontal = 4.dp),
        )
    }
}

/**
 * User rule 2026-11-14: *"There must be only one code for the search bar."* **THE search bar of the app** — every field
 * the user types in to find something in a list under it is drawn by this, so no two can differ (anomaly 2026-11-14:
 * the bar of the ▾ pop-up was Material's own field, taller, with no cross): one task cell tall wherever it stands
 * ([CompactFields]), named by its [label] in grey while it is empty, its cross at its right end ([SearchBarCross],
 * which empties it), and Escape handing back what it held when it took the keyboard ([revertsOnEscape]).
 *
 * [cross] false: a bar that shows its cross only once it is opened (a field that opens a Search window).
 * [escapeReverts] false: a bar whose Escape already closes what it stands in (a task picker, such a field).
 * What differs from one bar to the next is in [modifier] alone: its width, its focus, the keys it gives a meaning.
 */
@Composable
internal fun SearchBar(
    text: String,
    onTextChange: (String) -> Unit,
    label: String,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    placeholder: String? = null,
    cross: Boolean = true,
    escapeReverts: Boolean = true,
) {
    // Anomaly 2026-11-15 (*"when typing “paren” in the search bar it writes “preat” or “prenta”"*, the actions section
    // of a "List of parents"): the text a bar is given comes back from its owner a frame or more after the keystroke
    // there, and a field shown the stale text puts the caret back before the next key lands. The bar keeps its own
    // text and caret, and only an owner's text that is none of what it just typed replaces them ([EchoedText]).
    val field = androidx.compose.runtime.remember { EchoedText(text) }
    field.ownerHolds(text)
    // The cross and Escape's revert set the bar's own text too: an owner that answers late shows them at once.
    val put = { next: String ->
        field.typed(androidx.compose.ui.text.input.TextFieldValue(next, androidx.compose.ui.text.TextRange(next.length)))
        onTextChange(next)
    }
    CompactFields {
        OutlinedTextField(
            value = field.value,
            onValueChange = { if (field.typed(it)) onTextChange(it.text) },
            singleLine = true,
            label = { androidx.compose.material3.Text(label) },
            placeholder = placeholder?.let { hint -> { androidx.compose.material3.Text(hint) } },
            trailingIcon = if (cross) ({ SearchBarCross(field.value.text) { put("") } }) else null,
            modifier = if (escapeReverts) modifier.revertsOnEscape(field.value.text, put) else modifier,
        )
    }
}

/**
 * **A search bar's own text and caret**, against an owner that answers late ([SearchBar]). Anomaly 2026-11-15: in a
 * Search window drawn inside another (the "List of parents" of the actions section), what the bar typed reaches its
 * owner and comes back a frame or more later. A field shown that stale text took it as a new value and set the caret
 * back, and each next key landed in the wrong place — "paren" came out "preat", and Ctrl+A then typing again
 * "prentarenta". So what the bar typed is kept as sent ([typed]) and the owner's text read back ([ownerHolds]) is
 * one of three things:
 *  - the field's own text: the owner has caught up;
 *  - a text the field typed and sent, or held as the typing began: a late echo, ignored (the ones before it will not
 *    come back any more);
 *  - anything else — the cross, Escape's revert, a configuration put back: it replaces the field, the caret at its end.
 */
internal class EchoedText(initial: String) {
    var value: androidx.compose.ui.text.input.TextFieldValue by androidx.compose.runtime.mutableStateOf(
        androidx.compose.ui.text.input.TextFieldValue(initial, androidx.compose.ui.text.TextRange(initial.length)),
    )
        private set

    /** What was typed and sent, oldest first, not yet seen back from the owner. */
    private val sent = ArrayDeque<String>()

    /** The field changed [next]; true when its TEXT did (a caret moved alone is the field's own business). */
    fun typed(next: androidx.compose.ui.text.input.TextFieldValue): Boolean {
        val changed = next.text != value.text
        // The owner, not caught up yet, still holds what the field held before this typing began: no news either.
        if (changed && sent.isEmpty()) sent.addLast(value.text)
        value = next
        if (changed) {
            sent.addLast(next.text)
            while (sent.size > MAX_UNECHOED) sent.removeFirst()
        }
        return changed
    }

    /** The owner's text, read at each composition. */
    fun ownerHolds(text: String) {
        if (text == value.text) {
            sent.clear()
            return
        }
        val echo = sent.indexOf(text)
        if (echo >= 0) {
            repeat(echo) { sent.removeFirst() }
            return
        }
        sent.clear()
        value = androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))
    }

    private companion object {
        /** More keys than anyone types ahead of a frame: past this, the oldest are forgotten. */
        const val MAX_UNECHOED = 256
    }
}

/**
 * User rule 2026-10-11: *"To every search bar, add a cross at the right side."* — the ✕ at the right end of a search
 * bar: a press empties the bar ([onClear]). Always drawn, so the bar keeps its shape as it is typed in; set back and
 * deaf while the bar is empty and there is nothing to take away. Given as the field's `trailingIcon`.
 *
 * One drawing for every search bar of the app: [SearchBar] gives it, and a task cell that is its rectangle's bar.
 */
@Composable
internal fun SearchBarCross(text: String, onClear: () -> Unit) = CrossButton(enabled = text.isNotEmpty(), onClick = onClear)

/**
 * User rule 2026-11-14 (*"unify them"*): **THE ✕ of the app** — the one drawing of every cross that takes something
 * away: a search bar's text ([SearchBarCross]), a filter back to "any", a row off its list, a date, a sorting method,
 * a parent. Set back and deaf while not [enabled], so what it stands in keeps its shape. Nine places drew a framed
 * one and seven a round one by hand; `OneTextFieldTest` keeps them from coming back.
 *
 * NOT the ✕ that closes a window (the head's, a tab's): another control, with the window's colours.
 */
@Composable
internal fun CrossButton(enabled: Boolean = true, onClick: () -> Unit) {
    androidx.compose.material3.Text(
        text = "✕",
        style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.35f),
        modifier = androidx.compose.ui.Modifier
            .clip(androidx.compose.foundation.shape.CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * User rule 2026-10-13: *"In a search bar, when pressing escape, it should revert the search bar content to when the
 * user entered edit mode."* — put on a search bar's field: what the bar held when it took the keyboard is remembered,
 * and Escape hands it back ([onRevert]) while the bar still has the keyboard. Escape with nothing changed is left to
 * whoever is under the bar; the focus leaving ends the session, so the next one starts from what the bar holds then.
 *
 * One answer for every search bar that keeps its text ([SearchBar]). NOT those whose Escape closes them — the task
 * picker's, a field that opens a Search window: there the key already has its meaning.
 */
@Composable
internal fun androidx.compose.ui.Modifier.revertsOnEscape(text: String, onRevert: (String) -> Unit): androidx.compose.ui.Modifier {
    var entered by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val current by androidx.compose.runtime.rememberUpdatedState(text)
    val revert by androidx.compose.runtime.rememberUpdatedState(onRevert)
    return this
        .onFocusChanged { entered = if (it.isFocused) entered ?: current else null }
        .onPreviewKeyEvent { event ->
            val was = entered
            if (event.type != KeyEventType.KeyDown || event.key != Key.Escape || was == null || was == current) {
                false
            } else {
                revert(was)
                true
            }
        }
}

/**
 * The account's state, for the configurations that say their **exceptions** ([PatternExceptionsNote]): the Sleep
 * schedule's fields and an alarm's row are drawn in several windows from the configuration alone, and an exception is
 * read off more than it (the block the hand made of the occurrence). `App` provides it; null outside the app (tests).
 */
internal val LocalPatternExceptionState =
    androidx.compose.runtime.compositionLocalOf<org.example.project.scheduler.state.SchedulerState?> { null }

/** How the exceptions' fields write: the app's dispatch. `App` provides it; null outside the app (the fields then only read). */
internal val LocalPatternExceptionDispatch =
    androidx.compose.runtime.compositionLocalOf<((org.example.project.scheduler.state.SchedulerIntent) -> Unit)?> { null }

/** How many exceptions a configuration lists before it only counts the earlier ones. */
private const val EXCEPTIONS_SHOWN: Int = 6

/**
 * `docs/scheduler_input_requirements.md`, its last paragraph: *"the configuration that created this orange outlined
 * block/chip gets an 'exception' info"*. **The exceptions of a configuration, under its fields** — one per occurrence
 * a hand edited out of the pattern: where the pattern would have laid it, then THE BLOCK IT IS NOW, drawn as "Blocks
 * on the calendar" draws a block ([CalendarBlockFields], user rule 2026-10-11) — its fields edit it on the calendar.
 * An occurrence no block is left of reads "removed". The latest [EXCEPTIONS_SHOWN], the earlier ones counted.
 * Nothing where the pattern has none.
 */
@Composable
internal fun PatternExceptionsNote(
    entries: List<org.example.project.scheduler.domain.PatternExceptions.Entry>,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    val state = LocalPatternExceptionState.current
    val dispatch = LocalPatternExceptionDispatch.current
    val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
    val now = org.example.project.scheduler.state.SchedulerReducer.clock.nowMillis()
    val today = localOf(now, tz).date
    val blocks =
        remember(state?.panels, state?.alarms, state?.timers) {
            state?.let { org.example.project.scheduler.domain.SearchDomain.calendarBlocks(it, tz) }.orEmpty().associateBy { it.id }
        }
    val labelled = org.example.project.scheduler.domain.PatternExceptions.labelled(entries)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (entries.size == 1) "Exception" else "Exceptions (${entries.size})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val earlier = entries.size - EXCEPTIONS_SHOWN
        if (earlier > 0) {
            Text("… and $earlier earlier", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        for (entry in entries.takeLast(EXCEPTIONS_SHOWN)) {
            val block = entry.blockId?.let(blocks::get)
            if (block == null || state == null) {
                Text(
                    org.example.project.scheduler.domain.PatternExceptions.text(entry, tz, labelled),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                continue
            }
            androidx.compose.runtime.key(block.id) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "instead of " + org.example.project.scheduler.domain.PatternExceptions.occurrenceText(entry, tz, labelled),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    CalendarBlockFields(block, block.startMillis, block.endMillis, block.startMillis, block.endMillis, today, tz) { start, end ->
                        org.example.project.scheduler.domain.SearchDomain.blockEditIntent(state, block, start, end, now, tz)?.let { dispatch?.invoke(it) }
                    }
                }
            }
        }
    }
}
