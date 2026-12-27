package org.example.project.scheduler.ruleline

/**
 * Timed rules — a port of `C:\code\line_manager\scripts\timed.py`: the element rules of the requirements that look
 * along the line. [parseFormal] reads `docs/scheduler/default constraints and optimization goals.md`, the formal syntax the
 * requirements define (names, `↔`, `end of E`, `E for ≥ d`, `-∞`, `first x ≥ a for R where C`, `(if C then a else b)`,
 * ε offsets, `E from x`, `or` on a right side, `where possible`, `reserved:`, `start:`, `given:`; since 2026-12-04
 * `chip` — a name of the anchor now —, `E just before x` in a condition — E at x − ε —, `end of "K" at x` placed — no
 * K at x + ε —, and `l(E, x)` of an E that ends at x), onto the constructs below; with the two words that document says of
 * itself (2026-12-25), `"K" allowed` ([Allowed]) and `E ignoring F` ([Ignoring]).
 *
 * Left side: rules.py's atoms, `not`, `&`, `or`, plus `(E, duration >= 15min)` (the maximal intervals of E as long
 * as that) and window predicates `no (E) in (r, r + 1h) [excluding self-placed]` / `(E) in [l - 5min, l)`, read for
 * each maximal interval i = [l, r) of the rest of the left side (its base). Right side: placements `"K" 100% at p`,
 * `on [a, b)`, clipped by `∩ [now, +∞)` domains and `where non-contradicting user edits`; `first t >= max(...) where
 * C and C: P` (the leftmost t, nothing if none); `let t = first x ...; if E at t then P else P` with `l(E, t)` /
 * `r(E, t)`; `if E at t then P else P` on a variable already bound, `let t' = <position>; P` and `nothing` (a branch
 * that cancels), so `(E, duration > 5min) at t` tests the length of E's interval containing t. Element types: exact or minimum durations, and placement restrictions checked against the rules.
 *
 * [evaluate] decides the scheduling rules (a window or a search) one instance at a time by increasing decision
 * time, each on the line as the ones before it left it; the other rules are a closure applied after each decision.
 * Only the last instance of a rule before the chip is still owed when its decision time is past. Everything is
 * held to `resources/ruleline/timed-rules-golden.json` (`TimedRulesGoldenTest`).
 */
class TimedError(message: String) : IllegalArgumentException(message)

/**
 * R96 (*"If a result cannot be computed in reasonable time, the edit is refused"*): the evaluation needs more work than
 * it was given ([RulesWork]). Not a [TimedError]: the rules are not wrong on their face, only too slow here.
 */
class TimedTooSlow(message: String, /** The rule that took the most of it, as the user wrote it ([RulesWork.slowest]). */ val rule: String? = null) : IllegalStateException(message)

/**
 * **What "reasonable time" is** (`docs/scheduler/scheduler requirements.md`: *"The project defines what "reasonable" is, to keep
 * determinism"*): a count of what the evaluation does — a step of a search, an interval of the line read —, never a clock. The
 * same rules on the same line cost the same on every device, however slow or busy: all of them refuse the same edits. Shared
 * by the evaluations that answer one question. An answer kept from before is charged what it cost ([spend]), or whether an
 * edit is refused would depend on what was asked earlier.
 */
class RulesWork(val limit: Long = Long.MAX_VALUE) {
    var spent: Long = 0L
        private set

    private val byRule = HashMap<String, Long>()
    private var reading: TimedRule? = null
    private var from = 0L

    /** What the user wrote of the rule that took the most so far; null where none of theirs took any. */
    val slowest: String? get() {
        reading?.let { r -> if (r.text.isNotEmpty() && spent - from >= (byRule.values.maxOrNull() ?: 0L)) return r.text }
        return byRule.maxByOrNull { it.value }?.key
    }

    /** Counts [steps] more; throws [TimedTooSlow] past [limit]. */
    fun spend(steps: Long) {
        spent += steps
        if (spent > limit) throw TimedTooSlow("the rules take more than $limit steps to compute", slowest)
    }

    /** What [what] spends is [rule]'s, and what it makes the others spend too. */
    fun <T> of(rule: TimedRule, what: () -> T): T {
        if (reading != null) return what()
        reading = rule
        from = spent
        return try {
            what()
        } finally {
            if (rule.text.isNotEmpty()) byRule[rule.text] = (byRule[rule.text] ?: 0L) + spent - from
            reading = null
        }
    }
}

private val UNITS = mapOf("s" to 1L, "min" to 60L, "h" to 3600L, "d" to 86400L)
private const val NUM = """\d+(?:/\d+|\.\d+)?"""
private val TOKEN = Regex(
    """\s*("[^"]*"|\+∞|-∞|∞|\+inf\b|-inf\b|→|->|↔|>=|<=|≥|≤|∩|ε|""" + NUM + """\s*%|""" + NUM +
        """(?:s|min|h|d)?(?![A-Za-z0-9_])|[A-Za-z_][A-Za-z0-9_']*(?:-[A-Za-z][A-Za-z0-9_']*)*|[()\[\],;:&|+\-*=<>!])""",
)
private val DURATION_TOKEN = Regex("($NUM)(s|min|h|d)?")
private val WORD = Regex("[A-Za-z_][A-Za-z0-9_]*")
private val NAME = Regex("[A-Za-z_][A-Za-z0-9_']*")
val TIMED_KEYWORDS = setOf(
    "no", "not", "and", "or", "in", "at", "on", "of", "if", "then", "else", "let", "first", "where", "for",
    "duration", "max", "excluding", "self-placed", "non-contradicting", "user", "edits", "mode", "nothing", "just",
    "before", "allowed", "ignoring",
)
private val ANCHORS = listOf("p", "l", "r", "now")

/** Among a rule's positions, l itself where the stretch does not hold it (no name of a rule's is written so). */
private const val OPEN_EDGE = "l itself"
private val OPS = mapOf(">=" to ">=", "<=" to "<=", ">" to ">", "<" to "<", "=" to "=", "≥" to ">=", "≤" to "<=")
private const val STEPS = 100000

/**
 * How many consecutive ε-steps at one real coordinate are worth a δ ("so large it actually becomes significant"): ε is
 * exact here ([Pos]), so a chain never grows significant by its length alone — an ε is read as this part of the δ there.
 */
const val MAX_EPS_STEPS = 16

private fun cmp(op: String, a: Rational, b: Rational): Boolean = when (op) {
    ">=" -> a >= b
    "<=" -> a <= b
    ">" -> a > b
    "<" -> a < b
    else -> a == b
}

internal fun timedTokens(text0: String): List<String> {
    val out = ArrayList<String>()
    val text = text0.trim()
    var i = 0
    while (i < text.length) {
        val m = TOKEN.matchAt(text, i) ?: throw TimedError("unexpected ${pyRepr(text.substring(i).trim().take(12))}")
        out.add(m.groupValues[1])
        i = m.range.last + 1
        while (i < text.length && text[i].isWhitespace()) i++
    }
    return out
}

fun duration(tok: String): Rational {
    val m = DURATION_TOKEN.matchEntire(tok) ?: throw TimedError("a duration is expected, not ${pyRepr(tok)}")
    return parseFraction(m.groupValues[1]) * UNITS.getValue(m.groupValues[2].ifEmpty { "s" })
}

fun showDuration(d: Rational): String {
    for (u in listOf("d", "h", "min")) {
        if (d.sign != 0 && (d / UNITS.getValue(u)).den == 1L) return "${d / UNITS.getValue(u)}$u"
    }
    return "${d}s"
}

fun showKind(k: String): String = "\"$k\""

// ---------------------------------------------------------------- left sides

/** (f, duration op d): the maximal intervals of f as long as that. */
data class Dur(val f: Formula, val op: String, val d: Rational) : Formula() {
    override fun kinds() = f.kinds()

    override fun region(vals: Map<String, Map<Rational, Region>>, universe: Region, empty: Region): Region {
        val got = f.region(vals, universe, empty).on(Pos.NEG_INF, Pos.INF)
        return Region.of(IntervalSet.of(got.intervals.filter { cmp(op, it.length, d) }))
    }

    override fun region2(pos: View, neg: View, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("a duration is read on the line")

    override fun holds(valueOf: (String) -> Rational): Boolean = throw UnsupportedOperationException("a duration is read on the line")

    override fun toString() = show(this)
}

/** (f) in [lo, hi) (present) or no (f) in [lo, hi) (absent): a conjunct of a timed rule's whole left side. */
data class Window(
    val f: Formula, val lo: PosExpr, val hi: PosExpr, val loClosed: Boolean, val hiClosed: Boolean,
    val present: Boolean, val excludeSelf: Boolean = false,
    /** "E on I" (formal): E at every position of I. */
    val every: Boolean = false,
) : Formula() {
    override fun kinds() = f.kinds()

    override fun region(vals: Map<String, Map<Rational, Region>>, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("a window is read for an interval")

    override fun region2(pos: View, neg: View, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("a window is read for an interval")

    override fun holds(valueOf: (String) -> Rational): Boolean = throw UnsupportedOperationException("a window is read for an interval")

    override fun toString() = show(this)
}

/** end of E (formal): the right bound of each maximal interval of E. */
data class EndOf(val f: Formula) : Formula() {
    override fun kinds() = f.kinds()

    override fun region(vals: Map<String, Map<Rational, Region>>, universe: Region, empty: Region): Region {
        val got = f.region(vals, universe, empty).on(Pos.NEG_INF, Pos.INF)
        return Region.of(IntervalSet.of(got.intervals.filter { it.hi.isFinite }.map { Interval.point(it.hi) }))
    }

    override fun region2(pos: View, neg: View, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("an end is read on the line")

    override fun holds(valueOf: (String) -> Rational): Boolean = throw UnsupportedOperationException("an end is read on the line")

    override fun toString() = show(this)
}

/** -∞ (formal): met only at p = -∞, the left end of the line (no position of it). */
data object MinusInf : Formula() {
    override fun kinds() = emptyList<String>()

    override fun region(vals: Map<String, Map<Rational, Region>>, universe: Region, empty: Region): Region = empty

    override fun region2(pos: View, neg: View, universe: Region, empty: Region): Region = empty

    override fun holds(valueOf: (String) -> Rational): Boolean = false

    override fun toString() = "-∞"
}

/** "K" allowed (formal, `default constraints and optimization goals.md`): where K could be, as it is said of "R can be chosen". */
data class Allowed(val kind: String) : Formula() {
    override fun kinds() = listOf(kind)

    override fun region(vals: Map<String, Map<Rational, Region>>, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("what is allowed is read by the evaluation")

    override fun region2(pos: View, neg: View, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("what is allowed is read by the evaluation")

    override fun holds(valueOf: (String) -> Rational): Boolean = throw UnsupportedOperationException("what is allowed is read by the evaluation")

    override fun toString() = show(this)
}

/** f ignoring [left] (formal, `default constraints and optimization goals.md`): f on the line as it would be if no rule placed these elements. */
data class Ignoring(val f: Formula, val left: Set<String>) : Formula() {
    override fun kinds() = f.kinds()

    override fun region(vals: Map<String, Map<Rational, Region>>, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("what would be there is read by the evaluation")

    override fun region2(pos: View, neg: View, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("what would be there is read by the evaluation")

    override fun holds(valueOf: (String) -> Rational): Boolean = throw UnsupportedOperationException("what would be there is read by the evaluation")

    override fun toString() = show(this)
}

/** Whether f says more than what is on the line: what could be there ([Allowed]), or what would be ([Ignoring]). */
fun readsBeyond(f: Formula): Boolean = when (f) {
    is Allowed, is Ignoring -> true
    is Not -> readsBeyond(f.f)
    is Dur -> readsBeyond(f.f)
    is EndOf -> readsBeyond(f.f)
    is Window -> readsBeyond(f.f)
    is And -> f.parts.any { readsBeyond(it) }
    is Or -> f.parts.any { readsBeyond(it) }
    is Atom, MinusInf -> false
}

fun show(f: Formula, inner: Boolean = false): String = when (f) {
    is Atom -> {
        val k = showKind(f.kind)
        when (f.op) {
            "present" -> k
            "=" -> "$k ${f.value}%"
            else -> "$k ${f.op} ${f.value}%"
        }
    }
    is Not -> "not " + show(f.f, true)
    is Dur -> "(${show(f.f)}, duration ${f.op} ${showDuration(f.d)})"
    is EndOf -> "end of " + (if (f.f is Dur) show(f.f) else "(${show(f.f)})")
    is Allowed -> "${showKind(f.kind)} allowed"
    is Ignoring -> "${show(f.f, true)} ignoring (${f.left.joinToString(" or ") { showKind(it) }})"
    MinusInf -> "-∞"
    is Window -> {
        val e = if (f.f is Dur) show(f.f) else "(${show(f.f)})"
        (if (f.present) "" else "no ") + "$e ${if (f.every) "on" else "in"} ${showInterval(f.lo, f.hi, f.loClosed, f.hiClosed)}" +
            (if (f.excludeSelf) " [excluding self-placed]" else "")
    }
    is And, is Or -> {
        val parts = if (f is And) f.parts else (f as Or).parts
        if (parts.isEmpty()) {
            if (f is And) "true" else "false"
        } else {
            val s = parts.joinToString(if (f is And) " & " else " or ") { show(it, true) }
            if (inner && parts.size > 1) "($s)" else s
        }
    }
}

// ---------------------------------------------------------------- positions written

sealed class PosExpr

/** name + off + eps ε: an anchor (p, l, r, now), a bound variable, or ±∞ (name "+inf" / "-inf"). */
data class Ref(val name: String, val off: Rational = Rational.ZERO, val eps: Long = 0L) : PosExpr()

/** l(f, at) or r(f, at), + off + eps ε (at: a position written). */
data class Edge(val side: String, val f: Formula, val at: PosExpr, val off: Rational = Rational.ZERO, val eps: Long = 0L) : PosExpr()

data class Max(val parts: List<PosExpr>) : PosExpr()

/** (if C then a else b) (formal): a position chosen by a condition. */
data class IfPos(val cond: FCond, val a: PosExpr, val b: PosExpr) : PosExpr()

/**
 * first x >= bound for R where C (formal): the smallest position x >= bound (and right of the chip) where C is met and
 * R can be chosen; +∞ if there is none.
 */
data class FirstPos(val v: String, val bound: PosExpr, val rhs: Rhs, val cond: FCond? = null) : PosExpr()

private fun showOff(off: Rational, eps: Long): String {
    var s = if (off.sign != 0) " ${if (off.sign > 0) "+" else "-"} ${showDuration(if (off.sign < 0) -off else off)}" else ""
    if (eps != 0L) s += " ${if (eps > 0) "+" else "-"} " + (if (eps == 1L || eps == -1L) "ε" else "${kotlin.math.abs(eps)}ε")
    return s
}

fun showPos(a: PosExpr): String = when (a) {
    is Max -> "max(" + a.parts.joinToString(", ") { showPos(it) } + ")"
    is IfPos -> "(if ${showCond(a.cond)} then ${showPos(a.a)} else ${showPos(a.b)})"
    is FirstPos -> "first ${a.v} >= ${showPos(a.bound)} for ${a.rhs}" + (if (a.cond != null) " where ${showCond(a.cond)}" else "")
    is Ref -> if (a.name == "+inf" || a.name == "-inf") (if (a.name == "+inf") "+∞" else "-∞") else a.name + showOff(a.off, a.eps)
    is Edge -> "${a.side}(${show(a.f)}, ${showPos(a.at)})" + showOff(a.off, a.eps)
}

// ---------------------------------------------------------------- conditions (formal): E at x, E on I, not, and, or

sealed class FCond

data class CAt(val f: Formula, val at: PosExpr) : FCond()

/** "E on I": E at every position of I; "no E on I": at none. */
data class COn(val on: Window) : FCond()

data class CNot(val c: FCond) : FCond()

data class CAnd(val parts: List<FCond>) : FCond()

data class COr(val parts: List<FCond>) : FCond()

fun showCond(c: FCond, inner: Boolean = false): String = when (c) {
    is CAt -> "${show(c.f, true)} at ${showPos(c.at)}"
    is COn -> show(c.on, true)
    is CNot -> "not " + showCond(c.c, true)
    is CAnd, is COr -> {
        val parts = if (c is CAnd) c.parts else (c as COr).parts
        val s = parts.joinToString(if (c is CAnd) " and " else " or ") { showCond(it, true) }
        if (inner) "($s)" else s
    }
}

fun condRefs(c: FCond): Set<String> = when (c) {
    is CAt -> refs(c.at)
    is COn -> refs(c.on.lo) + refs(c.on.hi)
    is CNot -> condRefs(c.c)
    is CAnd -> c.parts.flatMapTo(LinkedHashSet()) { condRefs(it) }
    is COr -> c.parts.flatMapTo(LinkedHashSet()) { condRefs(it) }
}

fun showInterval(lo: PosExpr, hi: PosExpr, lc: Boolean, hc: Boolean): String =
    "${if (lc) "[" else "("}${showPos(lo)}, ${showPos(hi)}${if (hc) "]" else ")"}"

fun refs(a: PosExpr): Set<String> = when (a) {
    is Max -> a.parts.flatMapTo(LinkedHashSet()) { refs(it) }
    is IfPos -> condRefs(a.cond) + refs(a.a) + refs(a.b)
    is FirstPos -> refs(a.bound) // (its own variable is bound inside it)
    is Ref -> setOf(a.name)
    is Edge -> refs(a.at)
}

// ---------------------------------------------------------------- right sides

data class Span(val lo: PosExpr, val hi: PosExpr, val lc: Boolean, val hc: Boolean) {
    override fun toString() = showInterval(lo, hi, lc, hc)
}

sealed class Rhs

/** K v% at a / on span, ∩ domains; [start]: "K from x" (formal), K at x and no K at x - ε. */
data class TimedPlace(
    val kind: String, val value: Rational, val at: PosExpr?, val on: Span?, val domains: List<Span> = emptyList(), val start: Boolean = false,
) {
    override fun toString(): String {
        var s = "${showKind(kind)} $value%"
        s += if (at != null) " ${if (start) "from" else "at"} ${showPos(at)}" + (if (domains.isNotEmpty()) " on " else "") else " on $on" + (if (domains.isNotEmpty()) " ∩ " else "")
        return s + domains.joinToString(" ∩ ")
    }
}

/** [possible]: written "where possible" (formal), also nothing at or left of the chip. */
data class Places(val items: List<TimedPlace>, val clip: Boolean = false, val possible: Boolean = false) : Rhs() {
    override fun toString() =
        if (possible) items.joinToString(" & ") + " where possible" else items.joinToString(" & ") + (if (clip) " where non-contradicting user edits" else "")
}

/** A and B on a right side (formal), when one of them is not a plain placement. */
data class RAnd(val parts: List<Rhs>) : Rhs() {
    override fun toString() = parts.joinToString(" and ") { rParen(it) }
}

/** A or B on a right side (formal): where none holds, the leftmost operand that can be chosen. */
data class ROr(val parts: List<Rhs>) : Rhs() {
    override fun toString() = parts.joinToString(" or ") { rParen(it) }
}

/**
 * `p("A") + p("B") = 1` on a right side (formal; requirements § *element rules*: "A → A or D and B and A and
 * p_b + p_a = 1"): the percentages meet all the [constraints] at [at] or on [on]. One already on the line keeps the
 * percentage it has there; the others get theirs of [percentagesMeeting]. [written]: the elements beside it with no percentage of
 * their own. [fixed]: those with one.
 */
data class RSum(
    val constraints: List<Linear>, val at: PosExpr? = Ref("p"), val on: Span? = null,
    val written: Set<String> = emptySet(), val fixed: Map<String, Rational> = emptyMap(),
) : Rhs() {
    val kinds: List<String> = (written + constraints.flatMap { it.terms.keys }).distinct()

    override fun toString() =
        (written.map(::showKind) + constraints).joinToString(" and ").let { said ->
            if (on != null) "($said) on $on" else if (at != Ref("p")) "($said) at ${showPos(at!!)}" else said
        }
}

private fun hasSum(node: Rhs): Boolean = when (node) {
    is RSum -> true
    is RAnd -> node.parts.any { hasSum(it) }
    is ROr -> node.parts.any { hasSum(it) }
    else -> false
}

private fun rParen(p: Rhs): String = if (p is RAnd || p is ROr || (p is Places && p.items.size > 1)) "($p)" else p.toString()

/** if C then A else B (formal), C a condition. */
data class IfC(val cond: FCond, val then: Rhs, val other: Rhs) : Rhs() {
    override fun toString() = "if ${showCond(cond)} then $then else $other"
}

sealed class Cond

data class At(val f: Formula, val v: String) : Cond() {
    override fun toString() = "${show(f)} at $v"
}

data class Free(val span: Span) : Cond() {
    override fun toString() = "non-contradicting user edits for $span"
}

data class First(val v: String, val bound: PosExpr, val conds: List<Cond>, val body: Rhs? = null) : Rhs() {
    override fun toString(): String =
        "first $v >= ${showPos(bound)} where " + conds.joinToString(" and ") + (if (body != null) ": $body" else "")
}

data class Let(val v: String, val first: First, val test: Formula, val then: Rhs, val other: Rhs) : Rhs() {
    override fun toString() = "let $v = $first; if ${show(test)} at $v then $then else $other"
}

/** if test at v then P else P, v bound before. */
data class If(val v: String, val test: Formula, val then: Rhs, val other: Rhs) : Rhs() {
    override fun toString() = "if ${show(test)} at $v then $then else $other"
}

/** let v = a position written; body. */
data class Bind(val v: String, val at: PosExpr, val body: Rhs) : Rhs() {
    override fun toString() = "let $v = ${showPos(at)}; $body"
}

/** Places nothing. */
data object NoPlacement : Rhs() {
    override fun toString() = "nothing"
}

fun placedKinds(node: Rhs?): List<Pair<String, Rational>> = when (node) {
    null -> emptyList()
    is Places -> node.items.map { it.kind to it.value }
    is First -> placedKinds(node.body)
    is Let -> (placedKinds(node.then) + placedKinds(node.other)).distinct()
    is If -> (placedKinds(node.then) + placedKinds(node.other)).distinct()
    is Bind -> placedKinds(node.body)
    is IfC -> (placedKinds(node.then) + placedKinds(node.other)).distinct()
    is RAnd -> node.parts.flatMap { placedKinds(it) }.distinct()
    is ROr -> node.parts.flatMap { placedKinds(it) }.distinct()
    // What each is given is read off the line: any percentage but 0 and the whole stands for it here.
    is RSum -> node.kinds.filter { it !in node.fixed }.map { it to Rational.of(50) }
    NoPlacement -> emptyList()
}

/** A right side the closure applies: placements, "and" and "or" of them. */
private fun closureRhs(node: Rhs): Boolean = when (node) {
    is Places, is RSum, NoPlacement -> true
    is RAnd -> node.parts.all { closureRhs(it) }
    is ROr -> node.parts.all { closureRhs(it) }
    else -> false
}

data class TimedRule(
    val label: String, val base: Formula, val windows: List<Window>, val rhs: Rhs, val text: String = "",
    /** A mode rule (R66): read only at the chip, while the mode given from outside is this one. */
    val mode: String? = null,
    /** A rule under "in turn:" (formal, `default constraints and optimization goals.md`): what its left side says of p ([base] is empty). */
    val turn: FCond? = null,
) {
    val scheduling: Boolean get() = mode == null && turn == null && (windows.isNotEmpty() || !closureRhs(rhs))

    fun places(): List<Pair<String, Rational>> = placedKinds(rhs).distinct().filter { it.second.sign > 0 }

    override fun toString(): String {
        val left = And((if (base is And && base.parts.isEmpty()) emptyList() else listOf(base)) + windows)
        val shown = if (turn != null) showCond(turn) else if (left.parts.isEmpty()) "" else show(if (left.parts.size != 1) left else left.parts[0])
        val written = if (mode == null) shown else "mode $mode" + (if (shown.isEmpty()) "" else " and $shown")
        return (if (label.isNotEmpty()) "($label) " else "") + written + " → $rhs"
    }
}

// ---------------------------------------------------------------- parsing

private open class TimedParser(text: String) {
    val t = timedTokens(text)
    var i = 0

    fun peek(n: Int = 0): String? = t.getOrNull(i + n)

    fun next(): String {
        val tok = peek() ?: throw TimedError("the rule ends too early")
        i++
        return tok
    }

    fun expect(vararg toks: String): String {
        val tok = next()
        if (tok !in toks) throw TimedError("${toks.joinToString(" or ") { pyRepr(it) }} expected, not ${pyRepr(tok)}")
        return tok
    }

    fun words(vararg ws: String) {
        for (w in ws) expect(w)
    }

    fun expr(): Formula {
        val parts = arrayListOf(conj())
        while (peek() == "or" || peek() == "|") {
            next()
            parts.add(conj())
        }
        return if (parts.size == 1) parts[0] else Or(parts)
    }

    fun conj(): Formula {
        val parts = arrayListOf(unary())
        while ((peek() == "&" || peek() == "and") && peek(1) != "non-contradicting") {
            next()
            parts.add(unary())
        }
        return if (parts.size == 1) parts[0] else And(parts)
    }

    open fun unary(): Formula {
        val tok = peek()
        if (tok == "not" || tok == "no" || tok == "!") {
            next()
            val f = unary()
            if (f is Window) return f.copy(present = !f.present)
            return Not(f)
        }
        if (tok == "(") {
            next()
            var f = expr()
            if (peek() == ",") {
                next()
                expect("duration")
                val op = OPS[next()] ?: throw TimedError("a comparison is expected after 'duration'")
                f = Dur(f, op, duration(next()))
            }
            expect(")")
            if (peek() == "in") {
                next()
                val s = spanParts()
                var excl = false
                if (peek() == "[" && peek(1) == "excluding") {
                    words("[", "excluding", "self-placed", "]")
                    excl = true
                }
                if ("p" in refs(s.lo) + refs(s.hi)) throw TimedError("a window is relative to l, r or now, not p")
                return Window(f, s.lo, s.hi, s.lc, s.hc, true, excl)
            }
            return f
        }
        val kind = kind()
        var op = "present"
        if (peek() in OPS) op = OPS.getValue(next())
        val p = peek()
        if (p != null && p.endsWith("%")) {
            val v = timedPercent(next())
            return Atom(kind, if (op == "present") "=" else op, v)
        }
        if (op != "present") throw TimedError("$kind $op needs a percentage")
        return Atom(kind)
    }

    open fun kind(): String {
        val tok = next()
        if (tok.startsWith("\"")) {
            val k = tok.substring(1, tok.length - 1).trim()
            if (k.isEmpty()) throw TimedError("an empty kind")
            return k
        }
        if (!WORD.matches(tok) || tok in TIMED_KEYWORDS) throw TimedError("a kind is expected, not ${pyRepr(tok)}")
        return tok
    }

    open fun pos(): PosExpr {
        val tok = next()
        if (tok == "+∞" || tok == "∞" || tok == "+inf") return Ref("+inf")
        if (tok == "-∞" || tok == "-inf") return Ref("-inf")
        if (tok == "max") {
            expect("(")
            val parts = arrayListOf(pos())
            while (peek() == ",") {
                next()
                parts.add(pos())
            }
            expect(")")
            return if (parts.size > 1) Max(parts) else parts[0]
        }
        if ((tok == "l" || tok == "r") && peek() == "(") {
            next()
            val f = expr()
            expect(",")
            val v = name()
            expect(")")
            return Edge(tok, f, Ref(v), offset())
        }
        if (!NAME.matches(tok) || tok in TIMED_KEYWORDS) throw TimedError("a position is expected, not ${pyRepr(tok)}")
        return Ref(tok, offset())
    }

    fun offset(): Rational {
        var off = Rational.ZERO
        while ((peek() == "+" || peek() == "-") && peek(1) != null && DURATION_TOKEN.matches(peek(1)!!)) {
            val sign = if (next() == "+") 1 else -1
            off += duration(next()) * sign
        }
        return off
    }

    fun name(): String {
        val tok = next()
        if (!NAME.matches(tok) || tok in TIMED_KEYWORDS || tok in ANCHORS) throw TimedError("a variable is expected, not ${pyRepr(tok)}")
        return tok
    }

    fun spanParts(): Span {
        val lc = expect("[", "(") == "["
        val lo = pos()
        expect(",")
        val hi = pos()
        val hc = expect("]", ")") == "]"
        return Span(lo, hi, lc, hc)
    }

    open fun rhs(): Rhs {
        if (peek() == "nothing") {
            next()
            return NoPlacement
        }
        if (peek() == "if") {
            next()
            val test = expr()
            expect("at")
            val v = name()
            expect("then")
            val then = rhs()
            expect("else")
            return If(v, test, then, rhs())
        }
        if (peek() == "let") {
            next()
            val v = name()
            expect("=")
            if (peek() != "first") {
                val at = pos()
                expect(";")
                return Bind(v, at, rhs())
            }
            val first = first(false)
            expect(";")
            expect("if")
            val test = expr()
            expect("at")
            if (name() != v) throw TimedError("the test is read at $v")
            expect("then")
            val then = rhs()
            expect("else")
            return Let(v, first, test, then, rhs())
        }
        if (peek() == "first") return first(true)
        val items = arrayListOf(place())
        while (peek() == "&" || peek() == "and") {
            next()
            items.add(place())
        }
        var clip = false
        if (peek() == "where") {
            words("where", "non-contradicting", "user", "edits")
            clip = true
        }
        return Places(items, clip)
    }

    fun first(body: Boolean): First {
        expect("first")
        val v = name()
        expect(">=", "≥")
        val bound = pos()
        expect("where")
        val conds = arrayListOf(cond(v))
        while (peek() == "and") {
            next()
            conds.add(cond(v))
        }
        var rest: Rhs? = null
        if (body) {
            expect(":")
            rest = rhs()
        }
        return First(v, bound, conds, rest)
    }

    fun cond(v: String): Cond {
        if (peek() == "non-contradicting") {
            words("non-contradicting", "user", "edits", "for")
            val s = spanParts()
            if (v !in refs(s.lo) + refs(s.hi)) throw TimedError("the interval of the edits is relative to $v")
            return Free(s)
        }
        val f = expr()
        expect("at")
        if (name() != v) throw TimedError("a condition is read at $v")
        return At(f, v)
    }

    fun place(): TimedPlace {
        val kind = kind()
        var value = Rational.of(100)
        val p = peek()
        if (p != null && p.endsWith("%")) value = timedPercent(next())
        if (value.sign == 0) throw TimedError("a timed rule places elements, it does not remove them")
        var at: PosExpr? = null
        var on: Span? = null
        val domains = ArrayList<Span>()
        when (peek()) {
            "at" -> {
                next()
                at = pos()
            }
            "on" -> {
                next()
                on = spanParts()
            }
            else -> at = Ref("p")
        }
        while (peek() == "on" || peek() == "∩") {
            next()
            val d = spanParts()
            if ("p" in refs(d.lo) + refs(d.hi)) throw TimedError("a domain is not relative to p")
            domains.add(d)
        }
        return TimedPlace(kind, value, at, on, domains)
    }
}

private fun timedPercent(tok: String): Rational {
    val v = parseFraction(tok.dropLast(1).trim())
    if (v.sign < 0 || v > Rational.of(100)) throw TimedError("percentage $v not in [0, 100]")
    return v
}

private val LABEL = Regex("""\s*\(([A-Za-z]+\d+[A-Za-z0-9]*)\)\s*""")

/** One rule, "(R4) left → right" (the label is optional). */
fun parseTimedRule(text: String): TimedRule {
    var t = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    var label = ""
    val m = LABEL.matchAt(t, 0)
    if (m != null) {
        label = m.groupValues[1]
        t = t.substring(m.range.last + 1)
    }
    val parts = t.split(Regex("→|->"), limit = 2)
    if (parts.size != 2) throw TimedError("a rule has an arrow: ${pyRepr(text.trim())}")
    val p = TimedParser(parts[0])
    val lhs = p.expr()
    if (p.peek() != null) throw TimedError("unexpected ${pyRepr(p.peek()!!)} in the left side")
    val conj = if (lhs is And) lhs.parts else listOf(lhs)
    val windows = conj.filterIsInstance<Window>()
    val base = conj.filter { it !is Window }
    if (hasWindow(And(base))) throw TimedError("a window predicate is a conjunct of the whole left side")
    if (base.isEmpty()) throw TimedError("a rule needs a left side besides its windows")
    val q = TimedParser(parts[1])
    val rhs = q.rhs()
    if (q.peek() != null) throw TimedError("unexpected ${pyRepr(q.peek()!!)} in the right side")
    checkNames(rhs, ANCHORS.toSet())
    return TimedRule(label, if (base.size == 1) base[0] else And(base), windows, rhs, text.trim())
}

private fun hasWindow(f: Formula): Boolean = when (f) {
    is Window -> true
    is Not -> hasWindow(f.f)
    is Dur -> hasWindow(f.f)
    is And -> f.parts.any { hasWindow(it) }
    is Or -> f.parts.any { hasWindow(it) }
    is Atom, is EndOf, is Allowed, is Ignoring, MinusInf -> false
}

private fun checkNames(node: Rhs?, known: Set<String>) {
    fun pos(a: PosExpr, known: Set<String>) {
        for (n in refs(a)) if (n !in known && n != "+inf" && n != "-inf") throw TimedError("$n is not defined there")
    }
    when (node) {
        null -> {}
        is Places -> for (p in node.items) {
            for (a in (if (p.at != null) listOf(p.at) else listOf(p.on!!.lo, p.on.hi)) + p.domains.flatMap { listOf(it.lo, it.hi) }) pos(a, known)
        }
        is First -> {
            pos(node.bound, known)
            val inner = known + node.v
            for (c in node.conds) if (c is Free) {
                pos(c.span.lo, inner)
                pos(c.span.hi, inner)
            }
            if (node.body != null) checkNames(node.body, inner)
        }
        is Let -> {
            checkNames(node.first, known)
            val inner = known + node.v
            checkNames(node.then, inner)
            checkNames(node.other, inner)
        }
        is If -> {
            pos(Ref(node.v), known)
            checkNames(node.then, known)
            checkNames(node.other, known)
        }
        is Bind -> {
            pos(node.at, known)
            if (node.at is FirstPos) checkFirst(node.at, known)
            checkNames(node.body, known + node.v)
        }
        is IfC -> {
            checkCond(node.cond, known)
            checkNames(node.then, known)
            checkNames(node.other, known)
        }
        is RAnd -> for (p in node.parts) checkNames(p, known)
        is ROr -> for (p in node.parts) checkNames(p, known)
        is RSum -> for (a in listOfNotNull(node.at, node.on?.lo, node.on?.hi)) pos(a, known)
        NoPlacement -> {}
    }
}

private fun checkCond(c: FCond, known: Set<String>) {
    for (n in condRefs(c)) if (n !in known && n != "+inf" && n != "-inf") throw TimedError("$n is not defined there")
    for (a in condPositions(c)) checkPos(a, known)
}

private fun condPositions(c: FCond): List<PosExpr> = when (c) {
    is CAt -> listOf(c.at)
    is COn -> listOf(c.on.lo, c.on.hi)
    is CNot -> condPositions(c.c)
    is CAnd -> c.parts.flatMap { condPositions(it) }
    is COr -> c.parts.flatMap { condPositions(it) }
}

private fun checkPos(a: PosExpr, known: Set<String>) {
    when (a) {
        is FirstPos -> checkFirst(a, known)
        is IfPos -> {
            checkCond(a.cond, known)
            checkPos(a.a, known)
            checkPos(a.b, known)
        }
        is Max -> for (x in a.parts) checkPos(x, known)
        is Edge -> checkPos(a.at, known)
        is Ref -> {}
    }
}

private fun checkFirst(f: FirstPos, known: Set<String>) {
    for (n in refs(f.bound)) if (n !in known && n != "+inf" && n != "-inf") throw TimedError("$n is not defined there")
    checkPos(f.bound, known)
    val inner = known + f.v
    if (f.cond != null) checkCond(f.cond, inner)
    checkNames(f.rhs, inner)
}

class TimedRules(
    val rules: List<TimedRule>,
    /** kind -> ("exact" | "minimum", seconds) */
    val durations: Map<String, Pair<String, Rational>> = emptyMap(),
    /** kind -> the labels that may place it */
    val restricted: Map<String, List<String>> = emptyMap(),
    /** (formal) the goals line, as written */
    val goals: String = "",
    /** (formal) (kind, where, user edit) of the start state */
    val start: List<Triple<String, String, Boolean>> = emptyList(),
    /** (formal) (name, kind of thing) the user gives */
    val given: List<Pair<String, String>> = emptyList(),
    /** (formal) the percentage rules (R14): kind -> the percentages it can have, each with its condition. */
    val percent: Map<String, PercentRule> = emptyMap(),
    /** (formal) the element types a generated script never removes (`kept:`). */
    val kept: Set<String> = emptySet(),
) {
    val closure: List<TimedRule>
    val scheduling: List<TimedRule>

    /** The mode rules (R66): acting only at the chip. */
    val modeRules: List<TimedRule>

    /** The rules applied one position after the other ([TimedRule.turn]), in the order they are written. */
    val turns: List<TimedRule>

    init {
        val labels = rules.map { it.label }.filter { it.isNotEmpty() }
        if (labels.toSet().size != labels.size) throw TimedError("two rules have the same label")
        for ((k, allowed) in restricted) for (a in allowed) {
            if (a !in labels) throw TimedError("${showKind(k)} is placed via $a, which is not a rule")
        }
        for (r in rules) for ((k, _) in r.places()) {
            val allowed = restricted[k] ?: continue
            if (r.label !in allowed) {
                throw TimedError(
                    "(${r.label}) places ${showKind(k)}, which " +
                        if (allowed.isEmpty()) "the generated script may never place" else "only " + allowed.joinToString(", ") { "($it)" } + " may place",
                )
            }
        }
        closure = rules.filter { !it.scheduling && it.mode == null && it.turn == null }
        turns = rules.filter { it.turn != null }
        scheduling = rules.filter { it.scheduling }
        modeRules = rules.filter { it.mode != null }
    }
}

private val DURATION_LINE = Regex("""-?\s*"([^"]+)"\s*:\s*(exact|minimum)\s+duration\s*=\s*(\S+?)\.?\s*$""")
private val RESTRICTION_LINE = Regex("""-?\s*"([^"]+)"\s*:\s*generated script may (?:place only via rules? \(([^)]*)\)|never place).*$""")

/**
 * default constraints and optimization goals.md: its duration constraints, its placement restrictions and its element rules, each
 * "(Rn) ..." until the next one, a blank line or a heading. A section whose heading says "(examples)" is not read.
 */
fun parseDocument(text: String): TimedRules {
    val (texts, durations, restricted) = document(text)
    return TimedRules(texts.map { parseTimedRule(it.second) }, durations, restricted)
}

/** The element rules of the document, (label, text): each "(Rn) ..." until the next one, a blank line or a heading. */
fun ruleTexts(text: String): List<Pair<String, String>> = document(text).first

/** (a label then a comma is prose naming rules) */
private val RULE_START = Regex("""\(([A-Za-z]+\d+[A-Za-z0-9]*)\)\s""")

private fun document(text: String): Triple<List<Pair<String, String>>, Map<String, Pair<String, Rational>>, Map<String, List<String>>> {
    val rules = ArrayList<Pair<String, String>>()
    val durations = LinkedHashMap<String, Pair<String, Rational>>()
    val restricted = LinkedHashMap<String, List<String>>()
    var section = ""
    var current: String? = null
    fun flush() {
        current?.let { rules.add(RULE_START.matchAt(it, 0)!!.groupValues[1] to it) }
        current = null
    }
    for (line in text.lines()) {
        val s = line.trim()
        if (s.startsWith("#")) {
            flush()
            section = s.trimStart('#').trim().lowercase()
            continue
        }
        if ("(examples)" in section) continue
        if (s.isEmpty()) {
            flush()
            continue
        }
        if (section.startsWith("duration constraints")) {
            val m = DURATION_LINE.matchAt(s, 0)
                ?: throw TimedError("a duration constraint like '\"K\": exact duration = 20s' is expected, not ${pyRepr(s)}")
            durations[m.groupValues[1]] = m.groupValues[2] to duration(m.groupValues[3])
        } else if (section.startsWith("placement restrictions")) {
            val m = RESTRICTION_LINE.matchAt(s, 0) ?: throw TimedError("a placement restriction is expected, not ${pyRepr(s)}")
            restricted[m.groupValues[1]] = if (m.groups[2] != null) m.groupValues[2].split(",").map { it.trim() } else emptyList()
        } else if (RULE_START.matchAt(s, 0) != null) {
            flush()
            current = s
        } else if (current != null) {
            current += " $s"
        }
    }
    flush()
    return Triple(rules, durations, restricted)
}

// ---------------------------------------------------------------- the formal syntax (requirements § Formal syntax)

private fun normalizeFormal(text: String): String = straightQuotes(text).replace("−", "-")

private val QUOTED_NAME = Regex("\"[^\"\\n]*\"|[“„]([^”“\"\\n]*)[”“]")

/** [text] with every name between typographic quotation marks (“A”) between straight ones: the same marks to who writes them. */
fun straightQuotes(text: String): String =
    if ('“' !in text && '„' !in text) text else QUOTED_NAME.replace(text) { m -> m.groups[1]?.let { "\"${it.value}\"" } ?: m.value }

/**
 * The formal syntax of a set of rules (`docs/scheduler/scheduler requirements.md` § *Formal syntax*): element types
 * between quotation marks, names without them ([names]: name -> formula).
 */
private class FormalParser(
    text: String,
    val names: Map<String, Formula>,
    /** Names declared for the chip's position ("chip"): the anchor now. */
    val chips: Collection<String> = emptyList(),
) : TimedParser(normalizeFormal(text)) {
    /** Reading an element expression a right side places: "on I" is its placement. */
    var placing = false

    override fun unary(): Formula {
        val tok = peek()
        if (tok == "not" || tok == "no") {
            next()
            val f = unary()
            if (f is Window) {
                if (!(f.every && f.present)) throw TimedError("'no' before a window is read only as 'no E on I'")
                return Window(f.f, f.lo, f.hi, f.loClosed, f.hiClosed, false, true)
            }
            return Not(f)
        }
        if (tok == "end" && peek(1) == "of") {
            words("end", "of")
            return postfix(EndOf(unary()))
        }
        if (tok == "-∞" || tok == "-inf") {
            next()
            return MinusInf
        }
        if (tok == "(") {
            next()
            val f = expr()
            expect(")")
            return postfix(f)
        }
        if (tok != null && tok.startsWith("\"")) {
            val kind = kind()
            var op = "present"
            val p1 = peek(1)
            if (peek() in FORMAL_OPS && p1 != null && p1.endsWith("%")) op = FORMAL_OPS.getValue(next())
            val p = peek()
            if (p != null && p.endsWith("%")) return postfix(Atom(kind, if (op == "present") "=" else op, formalPercent(next())))
            return postfix(Atom(kind))
        }
        val name = next()
        val f = names[name] ?: throw TimedError("${pyRepr(name)} is not a name: an element type is written between quotation marks")
        return postfix(f)
    }

    fun postfix(f0: Formula): Formula {
        var f = f0
        while (true) {
            if (peek() == "for" && peek(1) in FORMAL_OPS) {
                next()
                val op = FORMAL_OPS.getValue(next())
                f = Dur(f, op, duration(next()))
            } else if (peek() == "allowed" && !placing) {
                next()
                if (f !is Atom || f.op != "present") throw TimedError("an element type is allowed, not ${show(f)}")
                f = Allowed(f.kind)
            } else if (peek() == "ignoring" && !placing) {
                next()
                f = Ignoring(f, unary().kinds().toSet())
            } else if (peek() == "on" && (peek(1) == "[" || peek(1) == "(") && !placing) {
                next()
                val s = spanParts()
                return Window(f, s.lo, s.hi, s.lc, s.hc, true, true, every = true)
            } else {
                return f
            }
        }
    }

    override fun kind(): String {
        val tok = next()
        if (!tok.startsWith("\"") || tok.substring(1, tok.length - 1).trim().isEmpty()) {
            throw TimedError("an element type is expected, not ${pyRepr(tok)}")
        }
        return tok.substring(1, tok.length - 1).trim()
    }

    // conditions
    fun cond(): FCond {
        val parts = arrayListOf(cand())
        while (peek() == "or") {
            next()
            parts.add(cand())
        }
        return if (parts.size == 1) parts[0] else COr(parts)
    }

    fun cand(): FCond {
        val parts = arrayListOf(cnot())
        while (peek() == "and") {
            next()
            parts.add(cnot())
        }
        return if (parts.size == 1) parts[0] else CAnd(parts)
    }

    fun cnot(): FCond {
        if (peek() == "not") {
            next()
            return CNot(cnot())
        }
        val f = conjNoAnd()
        if (peek() == "just" && peek(1) == "before") {
            // "E just before x": E at every position of some (y, x), y < x — E at x - ε
            words("just", "before")
            return CAt(f, minusEps(pos()))
        }
        if (f is Window && peek() != "at") return COn(f)
        expect("at")
        return CAt(f, pos())
    }

    /** E in "E at x": an element expression (its "and" written "&" or inside parentheses). */
    fun conjNoAnd(): Formula {
        val parts = arrayListOf(unary())
        while (peek() == "&") {
            next()
            parts.add(unary())
        }
        return if (parts.size == 1) parts[0] else And(parts)
    }

    // positions
    override fun pos(): PosExpr {
        if (peek() == "(" && peek(1) == "if") {
            next()
            next()
            val c = cond()
            expect("then")
            val a = pos()
            expect("else")
            val b = pos()
            expect(")")
            return IfPos(c, a, b)
        }
        if (peek() == "first") {
            next()
            val v = name()
            expect(">=", "≥")
            val bound = pos()
            expect("for")
            val rhs = rhsAnd()
            var c: FCond? = null
            if (peek() == "where") {
                next()
                c = cond()
            }
            return FirstPos(v, bound, rhs, c)
        }
        val tok = next()
        if (tok == "+∞" || tok == "∞" || tok == "+inf") return Ref("+inf")
        if (tok == "-∞" || tok == "-inf") return Ref("-inf")
        if ((tok == "l" || tok == "r") && peek() == "(") {
            next()
            val f = expr()
            expect(",")
            val at = pos()
            expect(")")
            val (off, eps) = offsets()
            return Edge(tok, f, at, off, eps)
        }
        if (!FORMAL_NAME.matches(tok) || tok in TIMED_KEYWORDS) throw TimedError("a position is expected, not ${pyRepr(tok)}")
        val (off, eps) = offsets()
        return Ref(if (tok in chips) "now" else tok, off, eps)
    }

    /** `[a, b] at x`, a and b durations with their signs or ±∞ (at p where it does not say): [x + a, x + b], as the requirements' example writes it. */
    private fun around(): Span {
        fun distance(): Ref {
            val tok = peek()
            if (tok == "+∞" || tok == "∞" || tok == "+inf") return Ref("+inf").also { next() }
            if (tok == "-∞" || tok == "-inf") return Ref("-inf").also { next() }
            val first = if (tok != null && FORMAL_DURATION.matches(tok)) duration(next()) else Rational.ZERO
            if (first.sign == 0 && tok != "0" && tok != "+" && tok != "-" && (tok == null || !FORMAL_DURATION.matches(tok))) throw TimedError("a distance is expected, not ${pyRepr(tok ?: "")}")
            val (more, eps) = offsets()
            return Ref("", first + more, eps)
        }
        val lc = expect("[", "(") == "["
        val a = distance()
        expect(",")
        val b = distance()
        val hc = expect("]", ")") == "]"
        val x = if (peek() == "at") { next(); pos() } else Ref("p")
        fun end(d: Ref): PosExpr = when {
            d.name.isNotEmpty() -> d
            x is Ref -> x.copy(off = x.off + d.off, eps = x.eps + d.eps)
            x is Edge -> x.copy(off = x.off + d.off, eps = x.eps + d.eps)
            else -> throw TimedError("an interval is at p, l or a name plus a distance, not ${showPos(x)}")
        }
        return Span(end(a), end(b), lc, hc)
    }

    fun offsets(): Pair<Rational, Long> {
        var off = Rational.ZERO
        var eps = 0L
        while ((peek() == "+" || peek() == "-") && peek(1) != null && (peek(1) == "ε" || FORMAL_DURATION.matches(peek(1)!!))) {
            val sign = if (next() == "+") 1 else -1
            val tok = next()
            if (tok == "ε") eps += sign else off += duration(tok) * sign
        }
        return off to eps
    }

    // right sides
    override fun rhs(): Rhs {
        if (peek() == "nothing") {
            next()
            return NoPlacement
        }
        if (peek() == "if") {
            next()
            val c = cond()
            expect("then")
            val a = rhs()
            expect("else")
            return IfC(c, a, rhs())
        }
        if (peek() == "let") {
            next()
            val v = name()
            expect("=")
            val at = pos()
            expect(";")
            return Bind(v, at, rhs())
        }
        return wherePossible(rhsOr())
    }

    /** [out], or [out] "where it is possible". */
    private fun wherePossible(out: Rhs): Rhs {
        if (peek() != "where") return out
        next()
        if (peek() == "it") words("it", "is")
        words("possible")
        if (out !is Places || out.possible) {
            throw TimedError("'where it is possible' is said of elements to place, not of ${pyRepr(out.toString())}: say it of each, as in \"B\" and (\"C\" where it is possible)")
        }
        return Places(out.items, true, true)
    }

    private fun saysPossible(node: Rhs): Boolean = node is Places && node.possible || node is RAnd && node.parts.any(::saysPossible)

    fun rhsOr(): Rhs {
        val parts = arrayListOf(rhsAnd())
        while (peek() == "or") {
            next()
            parts.add(rhsAnd())
        }
        if (parts.size > 1) parts.firstOrNull(::saysPossible)?.let {
            throw TimedError("'where it is possible' is not read in an 'or', whose operand that cannot be is left for another: ${pyRepr(it.toString())}")
        }
        return if (parts.size == 1) parts[0] else ROr(parts)
    }

    fun rhsAnd(): Rhs {
        val parts = arrayListOf(rhsAtom())
        while (peek() == "and" || peek() == "&") {
            next()
            parts.add(rhsAtom())
        }
        return withSums(parts.flatMap { if (it is RAnd) it.parts else listOf(it) })
    }

    /**
     * [parts] together, the algebraic constraints read at one place being one ([RSum]). "B and A and p("A") + p("B") = 1": the sum
     * says at which percentage they are, where they are written without one.
     */
    private fun withSums(parts: List<Rhs>): Rhs {
        val sums = parts.filterIsInstance<RSum>().groupBy { it.at to it.on }
        if (sums.isEmpty()) return conjoin(parts)
        val others = parts.filter { it !is RSum }.toMutableList()
        val made = sums.map { (place, of) ->
            val constraints = of.flatMap { it.constraints }
            val said = constraints.flatMapTo(LinkedHashSet()) { it.terms.keys }
            fun beside(p: TimedPlace) = p.kind in said && p.at == place.first && p.on == place.second && p.domains.isEmpty() && !p.start
            val written = of.flatMapTo(LinkedHashSet()) { it.written }
            val fixed = LinkedHashMap<String, Rational>()
            for (part in others) if (part is Places && !part.possible) for (p in part.items) if (beside(p)) if (p.value == Rational.of(100)) written += p.kind else fixed[p.kind] = p.value
            for ((i, part) in others.withIndex()) if (part is Places && !part.possible) {
                part.items.filterNot { beside(it) && it.value == Rational.of(100) }.let { others[i] = if (it.isEmpty()) NoPlacement else part.copy(items = it) }
            }
            val free = said.filter { it !in fixed }
            if (said.size > MAX_PERCENTAGES) throw TimedError("the percentages of ${said.size} elements depend on each other: $MAX_PERCENTAGES at most")
            val possible = try {
                percentagesMeeting(constraints, fixed, free, written)
            } catch (e: ArithmeticException) {
                throw TimedError("the numbers beside the percentages are too long to compute with")
            }
            if (possible == null) {
                val beside = written.filter { it in said }.map { "${showKind(it)} there" } + fixed.map { (k, v) -> "${showKind(k)} at $v%" }
                throw TimedError("no percentages between 0% and 100% meet ${constraints.joinToString(" and ")}" + (if (beside.isEmpty()) "" else " with " + beside.joinToString(" and ")))
            }
            RSum(constraints, place.first, place.second, written, fixed)
        }
        return conjoin(others + made)
    }

    /** Whether an algebraic constraint begins here: `p("A")`, a number or a sign. */
    private fun constraintHere(): Boolean = peek().let { it == "p" && peek(1) == "(" || it == "+" || it == "-" || it != null && NUMBER.matches(it) }

    /** A side of an algebraic constraint: a sum of percentages, each with a factor, and of numbers (`1` and `100%` are the same). */
    private fun percentages(): Pair<Map<String, Rational>, Rational> {
        val terms = LinkedHashMap<String, Rational>()
        var number = Rational.ZERO
        var sign = when (peek()) {
            "-" -> next().let { -Rational.ONE }
            "+" -> next().let { Rational.ONE }
            else -> Rational.ONE
        }
        while (true) {
            val tok = next()
            val by = if (NUMBER.matches(tok)) (if (tok.endsWith("%")) parseFraction(tok.dropLast(1).trim()) / 100L else parseFraction(tok)) else null
            if (by != null && !(peek() == "p" && peek(1) == "(")) {
                if (peek() == "*") throw TimedError("a factor is written before a percentage, as in 2 p(\"A\")")
                number += sign * by * 100L
            } else {
                if (by == null && tok != "p") {
                    throw TimedError(
                        if (tok.startsWith("p_")) "the percentage of an element is written p(\"A\"), not ${pyRepr(tok)}"
                        else "an algebraic constraint has percentages, as p(\"A\"), and numbers, not ${pyRepr(tok)}",
                    )
                }
                if (by != null) next()
                expect("(")
                val kind = kind()
                expect(")")
                terms[kind] = (terms[kind] ?: Rational.ZERO) + sign * (by ?: Rational.ONE)
            }
            sign = when (peek()) {
                "+" -> next().let { Rational.ONE }
                "-" -> next().let { -Rational.ONE }
                else -> return terms to number
            }
        }
    }

    /** `p("A") + p("B") = 1`, `20% ≤ p("A") ≤ 50%`, `p("A") ≥ 2 p("B")`. */
    private fun algebraic(): Rhs {
        val out = ArrayList<Linear>()
        var left = percentages()
        do {
            val said = peek()
            val op = FORMAL_OPS[said ?: ""] ?: throw TimedError("=, ≤ or ≥ is expected after a sum of percentages" + (if (said == null) "" else ", not ${pyRepr(said)}"))
            if (op == "<" || op == ">") throw TimedError("percentages are compared with =, ≤ or ≥, not ${pyRepr(said!!)}: none is the closest to a bound that is left out")
            next()
            val right = percentages()
            val terms = LinkedHashMap(left.first)
            for ((kind, by) in right.first) terms[kind] = (terms[kind] ?: Rational.ZERO) - by
            val kept = terms.filterValues { it.sign != 0 }
            if (kept.isEmpty()) throw TimedError("an algebraic constraint is about the percentage of an element, as in p(\"A\") + p(\"B\") = 1")
            out += Linear(kept, op, right.second - left.second)
            left = right
        } while (peek() in FORMAL_OPS)
        val (at, on, start) = position() ?: Triple(Ref("p"), null, false)
        if (start) throw TimedError("percentages are compared at a position or on an interval, not from one")
        return withSums(listOf(RSum(out, at, on)))
    }

    fun rhsAtom(): Rhs {
        if (constraintHere()) return algebraic()
        if (peek()?.startsWith("p_") == true) throw TimedError("the percentage of an element is written p(\"A\"), not ${pyRepr(peek()!!)}")
        if ((peek() == "no" || peek() == "not") && peek(1) == "p" && peek(2) == "(") {
            throw TimedError("'no' is said of elements, not of an algebraic constraint: write what the percentages are to be")
        }
        if (peek() == "(") {
            next()
            val r = wherePossible(rhsOr())
            expect(")")
            return position()?.let { (at, on, start) -> placedAt(r, at, on, start) } ?: r
        }
        placing = true
        val f = try {
            unary()
        } finally {
            placing = false
        }
        if (f is EndOf) {
            // "end of K at x" placed: x is the right bound of K's interval — no K at x + ε
            val g = f.f
            if (!(g is Atom && g.op == "present") || peek() != "at") {
                throw TimedError("a right side places 'end of \"K\" at x', not ${show(f)}")
            }
            next()
            val x = when (val a = pos()) {
                is Ref -> a.copy(eps = a.eps + 1)
                is Edge -> a.copy(eps = a.eps + 1)
                else -> throw TimedError("'end of' is placed at p, l or a name plus a distance, not ${showPos(a)}")
            }
            return Places(listOf(TimedPlace(g.kind, Rational.ZERO, x, null, emptyList(), false)))
        }
        val (at, on, start) = position() ?: Triple(Ref("p"), null, false)
        return toRhs(f, at, on, start)
    }

    /** Where what comes before it is placed: `at x`, `from x`, `on I`, `I at x`; null where nothing says it. */
    private fun position(): Triple<PosExpr?, Span?, Boolean>? = when (peek()) {
        "at", "from" -> (next() == "from").let { start -> Triple(pos(), null, start) }
        "on" -> next().let { Triple(null, spanParts(), false) }
        "[", "(" -> Triple(null, around(), false)
        else -> null
    }

    /** `(E) on I`, E an expression of elements: what it places at p, placed there. */
    private fun placedAt(r: Rhs, at: PosExpr?, on: Span?, start: Boolean): Rhs = when {
        r is Places && r.items.all { it.at == Ref("p") && it.on == null && it.domains.isEmpty() && !it.start } ->
            r.copy(items = r.items.map { it.copy(at = at, on = on, start = start) })
        r is RSum && r.at == Ref("p") && !start -> r.copy(at = at, on = on)
        r is RAnd -> RAnd(r.parts.map { placedAt(it, at, on, start) })
        r is ROr -> ROr(r.parts.map { placedAt(it, at, on, start) })
        r == NoPlacement -> r
        else -> throw TimedError("a position follows elements, not ${pyRepr(r.toString())}")
    }
}

private val FORMAL_OPS = mapOf(">=" to ">=", "<=" to "<=", ">" to ">", "<" to "<", "=" to "=", "≥" to ">=", "≤" to "<=")
private val NUMBER = Regex("""\d+(?:/\d+|\.\d+)?\s*%?""")
private val FORMAL_NAME = Regex("[A-Za-z_][A-Za-z0-9_']*")
private val FORMAL_DURATION = Regex("""\d+(?:/\d+|\.\d+)?(?:s|min|h|d)?""")

private fun formalPercent(tok: String): Rational {
    val v = parseFraction(tok.dropLast(1).trim())
    if (v.sign < 0 || v > Rational.of(100)) throw TimedError("percentage $v not in [0, 100]")
    return v
}

private fun conjoin(parts0: List<Rhs>): Rhs {
    val parts = parts0.filter { it != NoPlacement }
    if (parts.isEmpty()) return NoPlacement
    if (parts.all { it is Places && !it.clip }) return Places(parts.flatMap { (it as Places).items })
    return if (parts.size == 1) parts[0] else RAnd(parts)
}

/**
 * An element expression on a right side: an element without a percentage is 100%, "no E" is E 0% (and not E for an
 * expression of elements).
 */
private fun toRhs(f: Formula, at: PosExpr?, on: Span?, start: Boolean): Rhs {
    fun place(kind: String, value: Rational) = Places(listOf(TimedPlace(kind, value, at, on, emptyList(), start)))
    return when (f) {
        is Atom -> {
            if (f.op != "present" && f.op != "=") throw TimedError("a right side places a percentage, not ${show(f)}")
            place(f.kind, if (f.op == "present") Rational.of(100) else f.value!!)
        }
        is Not -> when (val g = f.f) {
            is Atom -> if (g.op == "present") place(g.kind, Rational.ZERO) else throw TimedError("a right side cannot place ${show(f)}")
            is Or -> conjoin(g.parts.map { toRhs(Not(it), at, on, start) })
            is And -> if (g.parts.isNotEmpty()) ROr(g.parts.map { toRhs(Not(it), at, on, start) }) else NoPlacement
            is Not -> toRhs(g.f, at, on, start)
            else -> throw TimedError("a right side cannot place ${show(f)}")
        }
        is And -> conjoin(f.parts.map { toRhs(it, at, on, start) })
        is Or -> {
            if (f.parts.isEmpty()) throw TimedError("a right side cannot place 'false'")
            ROr(f.parts.map { toRhs(it, at, on, start) })
        }
        else -> throw TimedError("a right side cannot place ${show(f)}")
    }
}

/** A left side met at points only (end of E, -∞): p is then the point itself. */
private fun pointwise(f: Formula): Boolean = when (f) {
    is EndOf, MinusInf -> true
    is Or -> f.parts.isNotEmpty() && f.parts.all { pointwise(it) }
    is And -> f.parts.any { pointwise(it) }
    else -> false
}

private fun deepMinusInf(f: Formula): Boolean = when (f) {
    MinusInf -> true
    is Not -> deepMinusInf(f.f)
    is Dur -> deepMinusInf(f.f)
    is EndOf -> deepMinusInf(f.f)
    is Window -> deepMinusInf(f.f)
    is Ignoring -> deepMinusInf(f.f)
    is And -> f.parts.any { deepMinusInf(it) }
    is Or -> f.parts.any { deepMinusInf(it) }
    is Atom, is Allowed -> false
}

private fun minusInfOperand(f: Formula): Boolean = f is MinusInf || (f is Or && f.parts.any { it is MinusInf })

/** One rule "left → right" of the formal syntax. */
/** "x - ε", for "E just before x". */
private fun minusEps(a: PosExpr): PosExpr = when {
    a is Ref && a.name != "+inf" && a.name != "-inf" -> a.copy(eps = a.eps - 1)
    a is Edge -> a.copy(eps = a.eps - 1)
    else -> throw TimedError("'just before' is read at p, l or a name plus a distance, not ${showPos(a)}")
}

/** One rule "left → right" of the formal syntax. [chips]: the names declared for the chip's position. */
fun parseFormalRule(label: String, left: String, right: String, names: Map<String, Formula>, chips: Collection<String> = emptyList()): TimedRule {
    val mm = MODE_LEFT.matchEntire(left.trim())
    if (mm != null) return parseModeRule(label, mm.groupValues[1], mm.groupValues[2], right, names, chips)
    val p = FormalParser(left, names, chips)
    val lhs = p.expr()
    if (p.peek() != null) throw TimedError("unexpected ${pyRepr(p.peek()!!)} in the left side")
    val conj = if (lhs is And) lhs.parts else listOf(lhs)
    val windows0 = conj.filterIsInstance<Window>()
    val base = conj.filter { it !is Window }
    if (hasWindow(And(base))) throw TimedError("a window predicate is a conjunct of the whole left side")
    if (base.isEmpty()) throw TimedError("a rule needs a left side besides its windows")
    val baseF = if (base.size == 1) base[0] else And(base)
    if (deepMinusInf(baseF) && !minusInfOperand(baseF)) throw TimedError("-∞ is read as an operand of the left side's 'or'")
    if (windows0.any { "p" in refs(it.lo) + refs(it.hi) } && !pointwise(baseF)) {
        throw TimedError("a window relative to p needs a left side met at points")
    }
    val q = FormalParser(right, names, chips)
    val rhs = q.rhs()
    if (q.peek() != null) throw TimedError("unexpected ${pyRepr(q.peek()!!)} in the right side")
    checkNames(rhs, setOf("p", "l", "r", "now"))
    val text = "$left → $right".split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    // the rule reads the line without what is there only because of its own right side
    val windows = windows0.map { Window(it.f, it.lo, it.hi, it.loClosed, it.hiClosed, it.present, true, it.every) }
    return TimedRule(label, baseF, windows, rhs, text)
}

/** '"K" is always v%' or '"K" can be: …' (the options on the line, split by "|", or below it, one "- " each). */
private val PERCENT_LINE = Regex("""\"([^\"]+)\"\s+(is\s+always|can\s+be)\s*:?\s*(.*)""")

private val PERCENT_OPTION = Regex("""(\d+(?:/\d+|\.\d+)?)\s*%(?:\s+with\s+(.+))?""")

private val PERCENT_OTHERS = Regex("""(?:others|other elements(?: that have a total sum of)?)\s+(\d+(?:/\d+|\.\d+)?)\s*%""")

private val PERCENT_ONLY_ITEM = Regex("""\"([^\"]+)\"(?:\s+(\d+(?:/\d+|\.\d+)?)\s*%)?""")

/** R14–R23: the percentages [kind] can have, each with its condition on what else is at the same position. */
private fun percentRule(kind: String, options: List<String>, text: String): PercentRule {
    if (options.isEmpty()) throw TimedError("${showKind(kind)} can be: no percentage is given")
    val out = ArrayList<PercentOption>()
    for (o in options) {
        val m = PERCENT_OPTION.matchEntire(o) ?: throw TimedError("a percentage is expected, not ${pyRepr(o)}")
        val v = parseFraction(m.groupValues[1])
        if (v.sign <= 0 || v > Rational.of(100)) throw TimedError("percentage $v not in (0, 100]")
        val c = m.groupValues[2].trim()
        val cond: PercentCond? = when {
            c.isEmpty() -> null
            PERCENT_OTHERS.matchEntire(c) != null -> PercentCond.Others(parseFraction(PERCENT_OTHERS.matchEntire(c)!!.groupValues[1]))
            c.startsWith("only ") -> PercentCond.Only(
                c.removePrefix("only ").split(Regex("""\s*(?:,|\band\b)\s*""")).filter { it.isNotBlank() }.map { item ->
                    val mk = PERCENT_ONLY_ITEM.matchEntire(item.trim()) ?: throw TimedError("an element type is expected, not ${pyRepr(item)}")
                    if (mk.groupValues[1] == kind) throw TimedError("${showKind(kind)} is listed with itself")
                    mk.groupValues[1] to (if (mk.groupValues[2].isEmpty()) null else parseFraction(mk.groupValues[2]))
                },
            )
            else -> throw TimedError("a condition 'with other elements that have a total sum of v%' or 'with only …' is expected, not ${pyRepr(c)}")
        }
        out.add(PercentOption(v, cond))
    }
    return PercentRule(kind, out, text)
}

/** "mode m" or "mode m and E" (also "&"): a mode rule's left side. */
private val MODE_LEFT = Regex("""mode\s+("[^"]+"|[A-Za-z0-9_]+)\s*(?:(?:and|&)\s+(.+))?""")

/**
 * A mode rule (R66, R69: "mode 1 → D 100% & E 100%"): it adds or removes elements only at the position of the chip,
 * so every placement of its right side is at p, and p is the chip.
 */
private fun parseModeRule(label: String, written: String, left: String, right: String, names: Map<String, Formula>, chips: Collection<String>): TimedRule {
    val mode = written.trim('"')
    val base = if (left.isBlank()) TRUE else FormalParser(left, names, chips).let { p ->
        val f = p.conj()
        if (p.peek() == "or") throw TimedError("mode $mode: what is beside a mode with an 'or' is written between parentheses")
        if (p.peek() != null) throw TimedError("unexpected ${pyRepr(p.peek()!!)} in the left side")
        if (hasWindow(f)) throw TimedError("mode $mode: the left side of a mode rule reads no 'on'")
        f
    }
    val q = FormalParser(right, names, chips)
    val rhs = q.rhs()
    if (q.peek() != null) throw TimedError("unexpected ${pyRepr(q.peek()!!)} in the right side")
    checkNames(rhs, setOf("p", "l", "r", "now"))
    if (!atChipOnly(rhs)) throw TimedError("mode $mode: a mode rule can only add or remove elements at the position of the chip")
    val text = "mode $written" + (if (left.isBlank()) "" else " and $left") + " → $right"
    return TimedRule(label, base, emptyList(), rhs, text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" "), mode)
}

/** A rule under "in turn:" ([TimedRule.turn]): its left side is what a condition says, of p. */
private fun parseTurnRule(label: String, left: String, right: String, names: Map<String, Formula>, chips: Collection<String>): TimedRule {
    val p = FormalParser(left, names, chips)
    val turn = p.cond()
    if (p.peek() != null) throw TimedError("unexpected ${pyRepr(p.peek()!!)} in the left side")
    checkCond(turn, setOf("p", "now"))
    val q = FormalParser(right, names, chips)
    val rhs = q.rhs()
    if (q.peek() != null) throw TimedError("unexpected ${pyRepr(q.peek()!!)} in the right side")
    checkNames(rhs, setOf("p", "now"))
    val text = "$left → $right".split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    return TimedRule(label, TRUE, emptyList(), rhs, text, turn = turn)
}

/** An operand of an "or" as placements at p plus a distance: (kind, value, distance) each, or null if it is not one. */
private fun pointItems(op: Rhs): List<Triple<String, Rational, Pos>>? {
    val places = when (op) {
        is Places -> listOf(op)
        is RAnd -> op.parts.map { it as? Places ?: return null }
        else -> return null
    }
    val out = ArrayList<Triple<String, Rational, Pos>>()
    for (pl in places) {
        if (pl.clip || pl.possible) return null
        for (it in pl.items) {
            val a = it.at as? Ref ?: return null
            if (a.name != "p" || it.on != null || it.domains.isNotEmpty() || it.start || it.value.sign == 0) return null
            out.add(Triple(it.kind, it.value, Pos(a.off, a.eps)))
        }
    }
    return out
}

/** The distances written in a rule (offsets of positions, windows, durations). */
private fun collectOffsets(x: Any?, out: MutableSet<Rational>) {
    when (x) {
        null -> {}
        is Ref -> out.add(x.off)
        is Edge -> {
            out.add(x.off)
            collectOffsets(x.f, out)
            collectOffsets(x.at, out)
        }
        is Max -> x.parts.forEach { collectOffsets(it, out) }
        is IfPos -> {
            collectOffsets(x.cond, out)
            collectOffsets(x.a, out)
            collectOffsets(x.b, out)
        }
        is FirstPos -> {
            collectOffsets(x.bound, out)
            collectOffsets(x.rhs, out)
            collectOffsets(x.cond, out)
        }
        is Span -> {
            collectOffsets(x.lo, out)
            collectOffsets(x.hi, out)
        }
        is CAt -> {
            collectOffsets(x.f, out)
            collectOffsets(x.at, out)
        }
        is COn -> collectOffsets(x.on, out)
        is CNot -> collectOffsets(x.c, out)
        is CAnd -> x.parts.forEach { collectOffsets(it, out) }
        is COr -> x.parts.forEach { collectOffsets(it, out) }
        is Places -> x.items.forEach { p ->
            collectOffsets(p.at, out)
            collectOffsets(p.on, out)
            p.domains.forEach { collectOffsets(it, out) }
        }
        is RSum -> {
            collectOffsets(x.at, out)
            collectOffsets(x.on, out)
        }
        is RAnd -> x.parts.forEach { collectOffsets(it, out) }
        is ROr -> x.parts.forEach { collectOffsets(it, out) }
        is IfC -> {
            collectOffsets(x.cond, out)
            collectOffsets(x.then, out)
            collectOffsets(x.other, out)
        }
        is First -> {
            collectOffsets(x.bound, out)
            x.conds.forEach { c -> if (c is Free) collectOffsets(c.span, out) else if (c is At) collectOffsets(c.f, out) }
            collectOffsets(x.body, out)
        }
        is Let -> {
            collectOffsets(x.first, out)
            collectOffsets(x.test, out)
            collectOffsets(x.then, out)
            collectOffsets(x.other, out)
        }
        is If -> {
            collectOffsets(x.test, out)
            collectOffsets(x.then, out)
            collectOffsets(x.other, out)
        }
        is Bind -> {
            collectOffsets(x.at, out)
            collectOffsets(x.body, out)
        }
        is Dur -> {
            out.add(x.d)
            collectOffsets(x.f, out)
        }
        is Window -> {
            collectOffsets(x.f, out)
            collectOffsets(x.lo, out)
            collectOffsets(x.hi, out)
        }
        is EndOf -> collectOffsets(x.f, out)
        is Ignoring -> collectOffsets(x.f, out)
        is Not -> collectOffsets(x.f, out)
        is And -> x.parts.forEach { collectOffsets(it, out) }
        is Or -> x.parts.forEach { collectOffsets(it, out) }
        else -> {}
    }
}

/** Every placement at p, nothing else. */
private fun atChipOnly(node: Rhs): Boolean = when (node) {
    is Places -> node.items.all { it.on == null && it.domains.isEmpty() && it.at == Ref("p") } && !node.possible
    is RAnd -> node.parts.all { atChipOnly(it) }
    is ROr -> node.parts.all { atChipOnly(it) }
    is IfC -> atChipOnly(node.then) && atChipOnly(node.other)
    is RSum -> node.at == Ref("p")
    NoPlacement -> true
    else -> false
}

/** (arrow, left, right) of a rule text. */
fun splitFormalRule(text: String): Triple<String, String, String> {
    val t = normalizeFormal(text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" "))
    for (arrow in listOf("↔", "→", "->")) {
        val i = t.indexOf(arrow)
        if (i >= 0) return Triple(arrow, t.substring(0, i).trim(), t.substring(i + arrow.length).trim())
    }
    throw TimedError("a rule has an arrow: ${pyRepr(text.trim())}")
}

private fun topSplit(text: String): List<String> {
    val out = ArrayList<String>()
    var depth = 0
    val cur = StringBuilder()
    for (ch in text) {
        if (ch == '(' || ch == '[') depth++ else if (ch == ')' || ch == ']') depth--
        if (ch == ',' && depth == 0) {
            out.add(cur.toString().trim())
            cur.clear()
        } else {
            cur.append(ch)
        }
    }
    if (cur.isNotBlank()) out.add(cur.toString().trim())
    return out
}

private val GIVEN_KINDS = listOf("element types", "rules", "periodic intervals", "goals")

/** '"K" → "K" on [l, l + d] and no "K" at l + d + ε': K lasts exactly d. */
private fun exactDuration(rule: TimedRule): Pair<String, Rational>? {
    val r = rule.rhs
    val b0 = rule.base
    if (rule.windows.isNotEmpty() || b0 !is Atom || b0.op != "present" || r !is Places) return null
    if (r.items.size != 2 || r.clip) return null
    val (a, b) = r.items
    val k = b0.kind
    if (!(a.kind == k && b.kind == k && a.value == Rational.of(100) && b.value.sign == 0 && a.on != null && b.at != null)) return null
    val lo = a.on.lo
    val hi = a.on.hi
    if (!(lo == Ref("l") && hi is Ref && hi.name == "l" && hi.eps == 0L && hi.off.sign > 0 && a.on.lc && a.on.hc && b.at == Ref("l", hi.off, 1L))) return null
    return k to hi.off
}

private val NAME_LINE = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.+)""")
private val START_ITEM = Regex("""-\s*(not user edit|user edit):\s*(.+)""")
private val START_PART = Regex(""""([^"]+)"\s+on\s+(.+)""")

/** [read], a refusal of it saying of which line of the user's it is ("with an error message explaining the user where it goes wrong"). */
private fun <T> readOf(line: String, read: () -> T): T =
    try {
        read()
    } catch (e: IllegalArgumentException) {
        throw TimedError("${e.message}, in this line:\n$line")
    } catch (e: ArithmeticException) {
        throw TimedError("a number is too long to compute with, in this line:\n$line")
    }

/**
 * A set of rules in the formal syntax (`docs/scheduler/default constraints and optimization goals.md`). [tasks]: the element types
 * the user gives as "element types"; [treeRules]: the rules the user gives as "rules", in the same syntax. The rules
 * are labelled R1, R2, ... in their order ("A ↔ B" gives two).
 */
fun parseFormal(text: String, tasks: List<String> = emptyList(), treeRules: List<String> = emptyList()): TimedRules {
    val names = LinkedHashMap<String, Formula>()
    val given = ArrayList<Pair<String, String>>()
    var goals = ""
    val reserved = ArrayList<String>()
    val kept = LinkedHashSet<String>()
    val start = ArrayList<Triple<String, String, Boolean>>()
    val items = ArrayList<String>()
    /** Those of [items] under "in turn:". */
    val turns = HashSet<Int>()
    val chips = ArrayList<String>()
    var inStart = false
    var inTurn = false
    val percents = LinkedHashMap<String, Pair<String, MutableList<String>>>()
    var inPercent: String? = null
    for (raw in normalizeFormal(text).lines()) {
        val line = raw.substringBefore("//").trimEnd()
        if (line.isBlank()) continue
        val s = line.trim()
        val indented = line[0].isWhitespace()
        if (!indented) {
            inStart = false
            inTurn = false
            inPercent = null
        }
        if (s.startsWith("given:")) {
            val parts = s.substring("given:".length).split(",", limit = 2).map { it.trim() }
            if (parts.size != 2 || parts[1] !in GIVEN_KINDS) {
                throw TimedError("'given: N, K' with K one of ${GIVEN_KINDS.joinToString(", ")} is expected, not ${pyRepr(s)}")
            }
            given.add(parts[0] to parts[1])
            if (parts[1] == "element types") names[parts[0]] = Or(tasks.map { Atom(it) })
            continue
        }
        if (s.startsWith("goals:")) {
            goals = s.substring("goals:".length).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            continue
        }
        if (!indented && s == "chip") {
            // a name of the chip's position when the rule is read: the anchor now
            chips.add(s)
            continue
        }
        val m = NAME_LINE.matchEntire(s)
        if (m != null && !indented) {
            readOf(s) {
                val f = FormalParser(m.groupValues[2], names)
                names[m.groupValues[1]] = f.expr()
                if (f.peek() != null) throw TimedError("unexpected ${pyRepr(f.peek()!!)} in the name ${m.groupValues[1]}")
            }
            continue
        }
        if (indented && s.startsWith("- ") && inPercent != null) {
            percents.getValue(inPercent!!).second.add(s.substring(2).trim())
            continue
        }
        if (indented && s.startsWith("- ") && inStart) {
            val m2 = START_ITEM.matchEntire(s) ?: throw TimedError("'not user edit:' or 'user edit:' is expected under 'start:', not ${pyRepr(s)}")
            for (part in topSplit(m2.groupValues[2])) {
                val m3 = START_PART.matchEntire(part) ?: throw TimedError("'\"E\" on I' is expected in the start state, not ${pyRepr(part)}")
                start.add(Triple(m3.groupValues[1], m3.groupValues[2].split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" "), m2.groupValues[1] == "user edit"))
            }
            continue
        }
        if (indented && s.startsWith("- ") && inTurn) {
            turns.add(items.size)
            items.add(s.substring(2).trim())
            continue
        }
        if (s.startsWith("- ")) {
            val body = s.substring(2).trim()
            if (body == "start:") {
                inStart = true
                continue
            }
            if (body == "in turn:") {
                inTurn = true
                continue
            }
            val pm = PERCENT_LINE.matchEntire(body)
            if (pm != null) {
                val kind = pm.groupValues[1]
                if (kind in percents) throw TimedError("two percentage rules for ${showKind(kind)}")
                val opts = pm.groupValues[3].trim()
                percents[kind] = body to (if (opts.isEmpty()) ArrayList() else opts.split("|").map { it.trim() }.toMutableList())
                if (opts.isEmpty()) inPercent = kind
                if (pm.groupValues[2].startsWith("is always") && opts.isEmpty()) throw TimedError("'is always' is followed by a percentage")
                continue
            }
            if (body.startsWith("kept:")) {
                for (part in topSplit(body.substring("kept:".length))) {
                    if (!(part.startsWith("\"") && part.endsWith("\""))) throw TimedError("an element type is expected after 'kept:', not ${pyRepr(part)}")
                    kept.add(part.substring(1, part.length - 1))
                }
                continue
            }
            if (body.startsWith("reserved:")) {
                for (part in topSplit(body.substring("reserved:".length))) {
                    if (!(part.startsWith("\"") && part.endsWith("\""))) throw TimedError("an element type is expected after 'reserved:', not ${pyRepr(part)}")
                    reserved.add(part.substring(1, part.length - 1))
                }
                continue
            }
            items.add(body)
            continue
        }
        if (indented && items.isNotEmpty()) {
            items[items.size - 1] = items.last() + " " + s
            continue
        }
        throw TimedError("unexpected line ${pyRepr(s)}")
    }
    if (given.any { it.second == "rules" }) {
        items.addAll(treeRules)
    } else if (treeRules.isNotEmpty()) {
        throw TimedError("the document takes no rules of the user")
    }
    val rules = ArrayList<TimedRule>()
    for ((n, body) in items.withIndex()) readOf("- $body") {
        val (arrow, a, b) = splitFormalRule(body)
        val pairs = if (arrow != "↔") listOf(a to b) else listOf(a to b, b to a)
        for ((left, right) in pairs) {
            val label = "R${rules.size + 1}"
            rules.add(if (n in turns) parseTurnRule(label, left, right, names, chips) else parseFormalRule(label, left, right, names, chips))
        }
    }
    val durations = LinkedHashMap<String, Pair<String, Rational>>()
    for (r in rules) exactDuration(r)?.let { durations[it.first] = "exact" to it.second }
    val restricted = LinkedHashMap<String, List<String>>()
    for (k in reserved) restricted[k] = rules.filter { r -> r.places().any { it.first == k } }.map { it.label }
    val percent = LinkedHashMap<String, PercentRule>()
    for ((kind, written) in percents) percent[kind] = readOf("- ${written.first}") { percentRule(kind, written.second, written.first) }
    return TimedRules(rules, durations, restricted, goals, start, given, percent, kept)
}

// ---------------------------------------------------------------- the line

/** kind -> value -> where. */
typealias TimedLine = Map<String, Map<Rational, IntervalSet>>

private val NONE_SET = IntervalSet.EMPTY

/** (kind, lo, hi, value) half-open intervals [lo, hi). */
fun lineOf(items: List<TimedItem>): TimedLine {
    val out = LinkedHashMap<String, LinkedHashMap<Rational, IntervalSet>>()
    for ((kind, lo, hi, v) in items) {
        val iv = Interval.make(lo, hi, lo.isFinite, false) ?: continue
        val by = out.getOrPut(kind) { LinkedHashMap() }
        by[v] = (by[v] ?: NONE_SET) or IntervalSet.of(iv)
    }
    return out
}

data class TimedItem(val kind: String, val lo: Pos, val hi: Pos, val value: Rational)

private fun timedRegions(vals: TimedLine): Map<String, Map<Rational, Region>> =
    vals.mapValues { (_, by) -> by.mapValues { (_, s) -> Region.of(s) } }

private fun addOn(vals: TimedLine, kind: String, value: Rational, s: IntervalSet): Pair<TimedLine, IntervalSet> {
    if (s.isEmpty) return vals to NONE_SET
    val by = LinkedHashMap(vals[kind].orEmpty())
    var other = NONE_SET
    for ((v, g) in by) if (v != value) other = other or g
    val refused = s and other
    by[value] = (by[value] ?: NONE_SET) or (s - other)
    val out = LinkedHashMap(vals)
    out[kind] = by
    return out to refused
}

private fun component(s: IntervalSet, x: Pos): Interval? = s.intervals.firstOrNull { it.lo <= x && x <= it.hi }

/** r, the right edge of a maximal interval: the first position after it. */
private fun right(iv: Interval): Pos = if (iv.hi.isFinite) iv.hi + Pos.EPS else Pos.INF

/** A user edit: kind is value on region (null: kind absent). */
data class Claim(val kind: String, val region: IntervalSet, val value: Rational? = null)

data class Placed(val label: String, val kind: String, val value: Rational, val where: IntervalSet)

data class Contradiction(val label: String, val kind: String, val where: IntervalSet)

data class TimedDecision(val label: String, val l: Pos, val r: Pos, val due: Pos)

data class TimedResult(
    val line: TimedLine,
    val placed: List<Placed>,
    val contradictions: List<Contradiction>,
    val decisions: List<TimedDecision>,
    /**
     * Where a rule requires an element ABSENT (`no "B"`, B 0%): what a planner reading the result must keep out. [placed]
     * holds only what is present; an absence on a line that holds nothing there changes no position of [line].
     */
    val absent: List<Placed> = emptyList(),
    /**
     * Everything the rules ask of the line, each rule's whole right side, what the line already held of it included
     * ([placed] leaves that out for a closure rule): what a planner reading the result must keep.
     */
    val asked: List<Asked> = emptyList(),
)

/**
 * One thing a rule asks of the line: [kind] at [value] (0: absent) on [where], its left side met on [by]. Where the choice
 * is the plan's ([Planned]), the kind names every operand ([operandsOf]). [lost]: what the user's edits keep out of it.
 * [place]: the placement it is asked by, null where it is none of the rule's own words.
 */
class Asked(
    val label: String, val kind: String, val value: Rational, val where: IntervalSet, val lost: IntervalSet, val by: Interval, val place: TimedPlace? = null,
)

/**
 * **A plan reads the rules** (requirements: *"The or tie-breaker is overridden by optimization goals"*). [elements]: what
 * it lays itself, so that an "or" of them is its goals' to settle. [made]: whether the line holds the runs it made — an
 * "or" of whole stretches is settled by what it put in them, and by nothing before.
 */
class Planned(val elements: Set<String>, val made: Boolean)

private const val EITHER = '\u0000'

/** The elements [Asked.kind] names: one, or every operand of an "or" left to the plan ([Planned]). */
fun operandsOf(kind: String): List<String> = kind.split(EITHER)

private data class Instance(val rule: Int, val l: Pos, val r: Pos)

private class Placement(val label: String, val owner: Instance?, val kind: String, val value: Rational, val where: IntervalSet)

private class Out(
    val kind: String, val value: Rational, val where: IntervalSet, val clipped: Boolean,
    /** Nothing meets it on [where]: percentages already on the line that do not add up ([RSum]). */
    val impossible: Boolean = false,
    /** An operand of an "or" the line holds there already: asked for, and nothing to place ([TimedResult.asked]). */
    val held: Boolean = false,
    /** [Asked.place]. */
    val place: TimedPlace? = null,
)

private val HUNDRED = Rational.of(100)

/** The instance of a left side at p = -∞ (compared by identity). */
private val MINUS_INF_COMP = Interval(Pos.NEG_INF, Pos.NEG_INF)

private fun minusInf(f: Formula): Boolean = f is MinusInf || (f is Or && f.parts.any { it is MinusInf })

private fun present(vals: TimedLine, kind: String): IntervalSet {
    var out = NONE_SET
    for (g in vals[kind].orEmpty().values) out = out or g
    return out
}

/** A line as a key: what it holds, not which map holds it. */
private fun content(vals: TimedLine): List<Triple<String, Rational, String>> =
    vals.flatMap { (k, by) -> by.filter { it.value.isNotEmpty() }.map { (v, g) -> Triple(k, v, g.toString()) } }
        .sortedWith(compareBy<Triple<String, Rational, String>>({ it.first }, { it.second }, { it.third }))

private class TimedEvaluator(
    val rules: TimedRules, val baseLine: TimedLine, val claims: List<Claim>, val now: Pos, val horizon: Pos, val mode: String? = null,
    val work: RulesWork = RulesWork(), val planned: Planned? = null,
) {
    /** The rules closed over the line: the closure rules, and the mode rules of the mode at the chip. */
    val closureRules: List<TimedRule> = rules.closure + rules.modeRules.filter { it.mode == mode }

    var placed = ArrayList<Placement>()
    var contradictions = ArrayList<Contradiction>()

    /** What the scheduling rules ask ([TimedResult.asked]). */
    private var asked = ArrayList<Asked>()
    var decisions = ArrayList<TimedDecision>()

    /** Instances whose reason the whole line does not keep ([run]). */
    private var vetoed = HashSet<Instance>()

    /** Inside the test of "where possible": its placements wait. */
    private var choosing = false

    /** (kind, value, s, the line) -> what "where possible" can choose there. */
    private val chosen = HashMap<List<Any>, IntervalSet>()

    /** The line -> where it breaks something ([breaks]). */
    private val broken = HashMap<List<Any>, IntervalSet>()
    private val memo = ArrayList<Triple<Formula, TimedLine, IntervalSet>>()

    fun regionOf(f: Formula, vals: TimedLine): IntervalSet {
        for ((g, v, s) in memo) if (v === vals && g == f) return s
        work.spend(1L + vals.values.sumOf { by -> by.values.sumOf { it.intervals.size } })
        val out = if (readsBeyond(f)) beyond(f, vals) else f.region(timedRegions(vals), Region.UNIVERSE, Region.EMPTY).on(Pos.NEG_INF, Pos.INF)
        if (memo.size > 64) memo.clear()
        memo.add(Triple(f, vals, out))
        return out
    }

    /** [regionOf] of what says more than what is on the line ([readsBeyond]). */
    private fun beyond(f: Formula, vals: TimedLine): IntervalSet = when (f) {
        is Allowed -> choosable(f.kind, HUNDRED, IntervalSet.UNIVERSE, vals)
        is Ignoring -> regionOf(f.f, ignoring(f.left))
        is Not -> regionOf(f.f, vals).complement()
        is And -> f.parts.fold(IntervalSet.UNIVERSE) { on, it -> on and regionOf(it, vals) }
        is Or -> f.parts.fold(NONE_SET) { on, it -> on or regionOf(it, vals) }
        is Dur -> IntervalSet.of(regionOf(f.f, vals).intervals.filter { cmp(f.op, it.length, f.d) })
        is EndOf -> IntervalSet.of(regionOf(f.f, vals).intervals.filter { it.hi.isFinite }.map { Interval.point(it.hi) })
        is Window -> throw UnsupportedOperationException("a window is read for an interval")
        is Atom, MinusInf -> regionOf(f, vals)
    }

    private val ignored = HashMap<List<Any>, TimedLine>()

    /** The line as it would be if no rule placed [kinds]: what the user's edits state of them is there. */
    private fun ignoring(kinds: Set<String>): TimedLine {
        var vals: TimedLine = baseLine.mapValues { (k, by) -> if (k !in kinds) by else by.mapValues { (v, on) -> on and stated(k, v) } }
        for (p in placed) if (p.kind !in kinds) vals = addOn(vals, p.kind, p.value, p.where).first
        return ignored.getOrPut(listOf(choosing, content(vals))) { close(vals) }
    }

    /** Where a user edit puts [kind] at [value]. */
    private fun stated(kind: String, value: Rational): IntervalSet = claims.filter { it.kind == kind && it.value == value }.fold(NONE_SET) { a, c -> a or c.region }

    fun forbidden(kind: String, value: Rational): IntervalSet {
        var out = NONE_SET
        for (c in claims) {
            if (c.kind != kind) continue
            if ((value.sign == 0 && c.value != null) || (value.sign != 0 && (c.value == null || c.value != value))) out = out or c.region
        }
        return out
    }

    /**
     * Where [o] is placed. A plan's line gives way to the user's edits (requirements: *"edits from the user win over what
     * is on the line"*), so nothing follows from what they keep out; read alone, a rule's placement stands and is told
     * as a contradiction.
     */
    private fun there(o: Out): IntervalSet = if (planned == null) o.where else o.where - forbidden(o.kind, o.value)

    fun env(comp: Interval): Map<String, Pos> {
        if (comp === MINUS_INF_COMP) return mapOf("l" to Pos.NEG_INF, "r" to Pos.NEG_INF, "p" to Pos.NEG_INF, "now" to now)
        val out = linkedMapOf("l" to comp.lo, "r" to right(comp), "now" to now)
        if (comp.lo == comp.hi) out["p"] = comp.lo // a left side met at points: p is the point
        openEdge(comp)?.let { out[OPEN_EDGE] = it }
        return out
    }

    /**
     * The left edge of [iv] where it does not hold it: 0 of (0, 1], whose first position is 0 + ε. *"The left bound of
     * intervals applied from intervals relative to l in the "right side" of the element rule are open if the "right side" says
     * it is open or if the intervals that match the "left side" exclude l"* (requirements): one written closed is counted from
     * that first position, which opens it; one written open, and the right bound, from the edge itself. Null where l is a
     * position a rule chose ("from t", t = 0 + ε; the requirements' B at 1 + ε): that one is held.
     */
    private fun openEdge(iv: Interval): Pos? =
        if (!iv.lo.isFinite || iv.lo.k <= 0 || iv.lo.x >= iv.hi.x) null
        else (iv.lo - Pos.EPS).takeIf { placed.none { p -> p.where.intervals.any { it.lo == iv.lo && it.hi == iv.lo } } }

    // conditions (formal)
    fun holds(c: FCond, env: Map<String, Pos>, vals: TimedLine): Boolean = when (c) {
        is CAt -> {
            // (l(E, x) "is the left edge": that position itself, where E leaves it out too)
            val x = pos(c.at, env, vals, fromEdge = c.at is Edge)
            x.isFinite && regionOf(c.f, vals).contains(x)
        }
        is COn -> (from(firstOf(c.on, env, vals)) and upTo(lastOf(c.on, env, vals)) and against(c.on, vals)).isEmpty
        is CNot -> !holds(c.c, env, vals)
        is CAnd -> c.parts.all { holds(it, env, vals) }
        is COr -> c.parts.any { holds(it, env, vals) }
    }

    /** The first and the last position of a condition's interval: ε inside a bound it does not hold. */
    private fun firstOf(w: Window, env: Map<String, Pos>, vals: TimedLine): Pos = pos(w.lo, env, vals).let { if (it.isFinite && !w.loClosed) it + Pos.EPS else it }
    private fun lastOf(w: Window, env: Map<String, Pos>, vals: TimedLine): Pos = pos(w.hi, env, vals).let { if (it.isFinite && !w.hiClosed) it - Pos.EPS else it }

    private fun from(x: Pos): IntervalSet = if (x.isFinite) IntervalSet.of(Interval.of(x, Pos.INF, true, false)) else if (x == Pos.INF) NONE_SET else IntervalSet.UNIVERSE
    private fun upTo(x: Pos): IntervalSet = if (x.isFinite) IntervalSet.upTo(x) else if (x == Pos.NEG_INF) NONE_SET else IntervalSet.UNIVERSE

    /** The positions that, in its interval, make a condition false. */
    private fun against(w: Window, vals: TimedLine): IntervalSet = regionOf(w.f, vals).let { if (w.present) it.complement() else it }

    /** The positions x of [v] where the condition holds. */
    fun condSet(c: FCond, v: String, env: Map<String, Pos>, vals: TimedLine): IntervalSet = when (c) {
        is CAt -> {
            if (v !in refs(c.at)) {
                if (holds(c, env, vals)) IntervalSet.UNIVERSE else NONE_SET
            } else {
                if (c.at !is Ref || c.at.name != v) throw TimedError("a condition on $v reads $v plus a distance, not ${showPos(c.at)}")
                regionOf(c.f, vals).shift(-Pos(c.at.off, c.at.eps))
            }
        }
        is COn -> {
            val at = env + (v to Pos.ZERO)
            val lo = firstOf(c.on, at, vals)
            val hi = lastOf(c.on, at, vals)
            val bad = against(c.on, vals)
            for (e in listOf(c.on.lo, c.on.hi)) if (v in refs(e) && (e !is Ref || e.name != v)) throw TimedError("a condition on $v reads $v plus a distance, not ${showPos(e)}")
            // (the x it fails at: those whose interval meets [bad])
            when {
                v !in condRefs(c) -> if (holds(c, env, vals)) NONE_SET else IntervalSet.UNIVERSE
                v !in refs(c.on.hi) -> upTo((bad and upTo(hi)).sup() + -lo)
                v !in refs(c.on.lo) -> from((bad and from(lo)).inf() + -hi)
                hi < lo -> NONE_SET
                else -> bad + IntervalSet.of(Interval.of(-hi, -lo, true, true))
            }.complement()
        }
        is CNot -> condSet(c.c, v, env, vals).complement()
        is CAnd -> c.parts.fold(IntervalSet.UNIVERSE) { out, p -> out and condSet(p, v, env, vals) }
        is COr -> c.parts.fold(NONE_SET) { out, p -> out or condSet(p, v, env, vals) }
    }

    /** [fromEdge]: l is the left edge itself, held or not ([openEdge]). */
    fun pos(a: PosExpr, env: Map<String, Pos>, vals: TimedLine, fromEdge: Boolean = false): Pos {
        val x: Pos
        val off: Rational
        val eps: Long
        when (a) {
            is Max -> return a.parts.map { pos(it, env, vals, fromEdge) }.reduce { m, y -> if (y > m) y else m }
            is IfPos -> return pos(if (holds(a.cond, env, vals)) a.a else a.b, env, vals, fromEdge)
            is FirstPos -> return earliestFor(a, env, vals) ?: Pos.INF
            is Ref -> {
                if (a.name == "+inf") return Pos.INF
                if (a.name == "-inf") return Pos.NEG_INF
                x = (if (fromEdge && a.name == "l") env[OPEN_EDGE] else null) ?: env[a.name] ?: throw TimedError("${a.name} has no value there")
                off = a.off
                eps = a.eps
            }
            is Edge -> {
                val t = pos(a.at, env, vals)
                val reg = regionOf(a.f, vals)
                // the interval containing t or, E not at t but just before it, the one ending at t
                val before = t + Pos(Rational.ZERO, -1L)
                val iv = (if (t.isFinite) component(reg, t) ?: (if (reg.contains(before)) component(reg, before) else null) else null)
                    ?: throw TimedError("${show(a.f)} is not met at ${showPos(a.at)}")
                x = if (a.side == "l") (if (fromEdge) openEdge(iv) else null) ?: iv.lo else right(iv)
                off = a.off
                eps = a.eps
            }
        }
        return if (x.isFinite) x + off + Pos(Rational.ZERO, eps) else x
    }

    fun span(s: Span, env: Map<String, Pos>, vals: TimedLine): IntervalSet {
        val lo = pos(s.lo, env, vals, fromEdge = !s.lc)
        val hi = pos(s.hi, env, vals, fromEdge = true)
        val iv = Interval.make(lo, hi, s.lc && lo.isFinite, s.hc && hi.isFinite)
        return if (iv != null) IntervalSet.of(iv) else NONE_SET
    }

    fun line(without: Instance? = null, record: Boolean = false): TimedLine {
        var vals: TimedLine = LinkedHashMap(baseLine)
        for (p in placed) if (p.owner != without || p.owner == null) vals = addOn(vals, p.kind, p.value, p.where).first
        return close(vals, record)
    }

    /**
     * Where the line breaks a percentage rule (R14–R23), per kind: a position where the kind has a percentage none
     * of its options allows with what else is there. The line is constant between its boundaries, so each piece is
     * read at one of its positions.
     */
    fun percentBroken(vals: TimedLine): List<Pair<String, IntervalSet>> {
        if (rules.percent.isEmpty()) return emptyList()
        val bounds = HashSet<Pos>()
        for ((_, by) in vals) for ((_, s) in by) for (iv in s.intervals) {
            bounds.add(iv.lo)
            bounds.add(right(iv))
        }
        val bs = bounds.sorted()
        val out = LinkedHashMap<String, IntervalSet>()
        for (n in 0 until bs.size - 1) {
            val piece = Interval.make(bs[n], bs[n + 1] - Pos.EPS, true, true) ?: continue
            val x = if (piece.lo.isFinite) piece.lo else piece.hi
            val at = LinkedHashMap<String, Rational>()
            for ((k, by) in vals) for ((v, s) in by) if (v.sign > 0 && s.contains(x)) at[k] = v
            for ((k, pr) in rules.percent) {
                val v = at[k] ?: continue
                val others = at.filterKeys { it != k }
                val ok = pr.options.any { o ->
                    o.value == v && when (val c = o.cond) {
                        null -> true
                        is PercentCond.Others -> others.values.fold(Rational.ZERO) { a, b -> a + b } == c.sum
                        is PercentCond.Only -> others.keys == c.listed.map { it.first }.toSet() &&
                            c.listed.all { (lk, lv) -> lv == null || others[lk] == lv }
                    }
                }
                if (!ok) out[k] = (out[k] ?: NONE_SET) or IntervalSet.of(piece)
            }
        }
        return out.toList()
    }

    /**
     * The instances of a closure rule: each maximal interval of its left side, and p = −∞ when the left side reads
     * "−∞" — what it places there, an interval reaching +∞ from −∞, is the whole line (R64).
     */
    private fun closureComps(rule: TimedRule, vals: TimedLine): List<Interval> {
        if (rule.mode != null) {
            // R66: at the chip only, and only where its left side is met there
            return if (now.isFinite && regionOf(rule.base, vals).contains(now)) listOf(Interval.point(now)) else emptyList()
        }
        val comps = regionOf(rule.base, vals).intervals
        return if (minusInf(rule.base)) listOf(MINUS_INF_COMP) + comps else comps
    }

    fun close(start: TimedLine, record: Boolean = false): TimedLine {
        var vals = start
        val told = HashSet<Triple<String, String, String>>()
        repeat(64) {
            var changed = false
            for (rule in closureRules) work.of(rule) {
                for (comp in closureComps(rule, vals)) {
                    for (o in execute(rule.rhs, env(comp), vals, comp, rule)) {
                        if (o.held) continue
                        if (o.impossible) {
                            if (o.where.isNotEmpty() && record) contradictions.add(Contradiction(rule.label, o.kind, o.where))
                            continue
                        }
                        if (o.value.sign == 0) {
                            val bad = o.where and present(vals, o.kind)
                            if (bad.isNotEmpty() && record) contradictions.add(Contradiction(rule.label, o.kind, bad))
                            continue
                        }
                        if (planned != null && record && !o.clipped) {
                            val lost = o.where and forbidden(o.kind, o.value)
                            if (lost.isNotEmpty() && told.add(Triple(rule.label, o.kind, lost.toString()))) contradictions.add(Contradiction(rule.label, o.kind, lost))
                        }
                        val new = there(o) - (vals[o.kind]?.get(o.value) ?: NONE_SET)
                        if (new.isNotEmpty()) {
                            val (next, refused) = addOn(vals, o.kind, o.value, new)
                            vals = next
                            val bad = refused or (if (o.clipped) NONE_SET else new and forbidden(o.kind, o.value))
                            if (bad.isNotEmpty() && record) contradictions.add(Contradiction(rule.label, o.kind, bad))
                            changed = changed || (new - refused).isNotEmpty()
                        }
                    }
                }
            }
            if (!changed) {
                if (record) for ((kind, where) in percentBroken(vals)) contradictions.add(Contradiction("percentage rule", kind, where))
                return vals
            }
        }
        throw TimedError("the rules do not settle")
    }

    fun execute(node: Rhs?, env: Map<String, Pos>, vals: TimedLine, comp: Interval?, rule: TimedRule?): List<Out> = when (node) {
        null -> emptyList()
        is Places -> node.items.mapNotNull { p ->
            var s = where(p, env, vals, comp)
            if (node.clip) s = s - forbidden(p.kind, p.value)
            if (node.possible && choosing) return@mapNotNull null
            if (node.possible) s = choosable(p.kind, p.value, s - IntervalSet.upTo(now), unproposed(vals))
            Out(p.kind, p.value, s, node.clip, place = p)
        }
        is RAnd -> node.parts.flatMap { execute(it, env, vals, comp, rule) }
        is RSum -> shares(node, where(TimedPlace(node.kinds[0], HUNDRED, node.at, node.on), env, vals, comp), vals)
        is ROr -> choose(node, env, vals, comp, rule)
        is IfC ->
            if (comp != null && spread(comp) && "p" in condRefs(node.cond)) {
                // (read at each p of the stretch: one side where the condition is met, the other elsewhere)
                val met = condSet(node.cond, "p", env, vals) and IntervalSet.of(comp)
                fun at(where: IntervalSet, side: Rhs) =
                    where.intervals.flatMap { iv -> execute(side, if (spread(iv)) env else env + ("p" to iv.lo), vals, iv, rule) }
                at(met, node.then) + at(IntervalSet.of(comp) - met, node.other)
            } else {
                execute(if (holds(node.cond, env, vals)) node.then else node.other, env, vals, comp, rule)
            }
        is First -> {
            val t = earliest(node, env, vals, rule!!)
            if (t == null) emptyList() else execute(node.body, env + (node.v to t), vals, comp, rule)
        }
        is Let -> {
            val t = earliest(node.first, env, vals, rule!!)
            if (t == null) {
                emptyList()
            } else {
                val branch = if (regionOf(node.test, vals).contains(t)) node.then else node.other
                execute(branch, env + (node.v to t), vals, comp, rule)
            }
        }
        is If -> execute(if (regionOf(node.test, vals).contains(env.getValue(node.v))) node.then else node.other, env, vals, comp, rule)
        is Bind -> {
            val t = pos(node.at, env, vals)
            if (t.isInfinite) emptyList() else execute(node.body, env + (node.v to t), vals, comp, rule)
        }
        NoPlacement -> emptyList()
    }

    /** What the percentages of a sum are, those the line has of its elements being known ([shares]). */
    private val shared = HashMap<Pair<RSum, Map<String, Rational>>, Map<String, Rational>?>()

    /** What [sum] places on [where]: read piece by piece, as the percentages of its elements change on the line. */
    private fun shares(sum: RSum, where: IntervalSet, vals: TimedLine): List<Out> {
        var pieces = listOf(where to emptyMap<String, Rational>())
        for (kind in sum.kinds) {
            pieces = pieces.flatMap { (s, known) ->
                var rest = s
                val out = ArrayList<Pair<IntervalSet, Map<String, Rational>>>()
                fun known(v: Rational, on: IntervalSet) {
                    val here = rest and on
                    if (here.isEmpty) return
                    out += here to known + (kind to v)
                    rest = rest - here
                }
                for ((v, on) in vals[kind].orEmpty()) if (v.sign != 0) known(v, on)
                sum.fixed[kind]?.let { known(it, rest) }
                // (where the user's edits keep it out, it is not there)
                known(Rational.ZERO, claims.filter { it.kind == kind && it.value == null }.fold(NONE_SET) { a, c -> a or c.region })
                if (rest.isNotEmpty()) out += rest to known
                out
            }
        }
        return pieces.flatMap { (s, known) ->
            val met =
                if (sum.written.any { known[it]?.sign == 0 }) null
                else shared.getOrPut(sum to known) {
                    try {
                        percentagesMeeting(sum.constraints, known, sum.kinds.filter { it !in known }, sum.written)
                    } catch (e: ArithmeticException) {
                        null
                    }
                }
            // (what is not there is asked for by nothing: another rule may put it there, and the constraint is read again)
            if (met == null) listOf(Out(sum.kinds[0], HUNDRED, s, false, impossible = true))
            else (known + met).filter { (k, v) -> v.sign > 0 && k !in sum.fixed }.map { (k, v) -> Out(k, v, s, false) }
        }
    }

    /** Where vals, closed by the rules, breaks a rule or contradicts a user edit. */
    fun breaks(vals: TimedLine): IntervalSet = broken.getOrPut(listOf(choosing, content(vals))) { breaksUncached(vals) }

    private fun breaksUncached(vals: TimedLine): IntervalSet {
        val kept = contradictions
        contradictions = ArrayList()
        try {
            close(vals, record = true)
            var out = NONE_SET
            for (c in contradictions) out = out or c.where
            return out
        } finally {
            contradictions = kept
        }
    }

    /**
     * The positions of s where kind at value can be chosen (requirements: "R where possible" places R only at its
     * positions where it can be chosen: R, with everything the rules then require because of it, on the line without
     * breaking a rule). Each piece of s is put on the line alone, the other "where possible" placements left out while
     * it is tried; where that breaks something it did not break before, the piece is cut there, or dropped when what
     * breaks lies outside it.
     */
    fun choosable(kind: String, value: Rational, s: IntervalSet, vals: TimedLine): IntervalSet {
        if (s.isEmpty) return s
        val key = listOf(kind, value, s.toString(), content(vals))
        return chosen.getOrPut(key) { choosableUncached(kind, value, s, vals) }
    }

    private fun choosableUncached(kind: String, value: Rational, s: IntervalSet, vals: TimedLine): IntervalSet {
        choosing = true
        try {
            val before = breaks(vals)
            var out = NONE_SET
            val todo = ArrayDeque(s.intervals)
            repeat(STEPS) {
                if (todo.isEmpty()) return out
                val piece = IntervalSet.of(todo.removeFirst())
                val (after, refused) = addOn(vals, kind, value, piece)
                val bad = (breaks(after) - before) or refused or (piece and forbidden(kind, value))
                if (bad.isEmpty) {
                    out = out or piece
                } else {
                    val rest = piece - bad
                    if (rest != piece) todo.addAll(rest.intervals)
                }
            }
            throw TimedError("'where possible' finds no choice in $STEPS steps")
        } finally {
            choosing = false
        }
    }

    /**
     * An "or" on a right side: where no operand holds yet, the leftmost one that can be chosen there (no user edit
     * contradicted by what it places).
     */
    fun choose(node: ROr, env: Map<String, Pos>, vals: TimedLine, comp: Interval?, rule: TimedRule?): List<Out> {
        if (rule != null && comp != null) fixedChoice[orKey(rule, comp, node)]?.let { return it }
        planChoice(node, env, vals, comp)?.let { return it }
        if (rule != null && !inSweep && spread(comp)) {
            val items = node.parts.map { pointItems(it) }
            if (items.all { it != null }) {
                @Suppress("UNCHECKED_CAST")
                val its = items as List<List<Triple<String, Rational, Pos>>>
                val key = listOf(orKey(rule, comp!!, node), content(vals))
                return swept.getOrPut(key) { sweepOr(node, its, vals, comp, rule) }
            }
        }
        val ops = node.parts.map { execute(it, env, vals, comp, rule) }
        var where = NONE_SET
        for (op in ops) for (o in op) where = where or o.where
        var held = NONE_SET
        val out = ArrayList<Out>()
        // With a sum of percentages, an operand is not one to choose where the line has its element at another percentage.
        val summed = hasSum(node)
        for (op in ops) {
            var ok = where
            for (o in op) {
                val have = if (o.impossible) NONE_SET else if (o.value.sign != 0) vals[o.kind]?.get(o.value) ?: NONE_SET else present(vals, o.kind).complement()
                ok = ok and (have or o.where.complement())
            }
            if (planned != null) for (o in op) if (o.value.sign != 0) out.add(Out(o.kind, o.value, o.where and (ok - held), true, held = true, place = o.place))
            held = held or ok
        }
        var left = where - held
        for (op in ops) {
            if (left.isEmpty) break
            var ok = left
            for (o in op) {
                ok = ok - (if (o.impossible) o.where else o.where and forbidden(o.kind, o.value))
                if (summed && o.value.sign != 0) {
                    for ((v, on) in vals[o.kind].orEmpty()) if (v.sign != 0 && v != o.value) ok = ok - (o.where and on)
                }
            }
            if (ok.isNotEmpty()) {
                for (o in op) out.add(Out(o.kind, o.value, o.where and ok, true, place = o.place))
                left = left - ok
            }
        }
        return out
    }

    /** What an operand places, each alone: null for one that is not placements, or not for all of its positions. */
    private fun itemsOf(op: Rhs): List<TimedPlace>? = when (op) {
        is Places -> if (op.clip || op.possible || op.items.any { it.start }) null else op.items
        is RAnd -> op.parts.flatMap { itemsOf(it) ?: return null }
        else -> null
    }

    /**
     * An "or" a plan has a say in ([Planned]), the tie-breaker overridden by its goals:
     * - every operand an element the plan lays, at 100 % at the same place: one of them is required there, and which —
     *   at each position — is the plan's to choose ([either]);
     * - operands on a stretch: each is met by its element at every position of it (*"E on I" is E at every position of the
     *   interval I*), so one of them is chosen whole. The one the plan already holds the most of, among those that can be
     *   chosen, the leftmost on a tie; before there is a plan, one that is held whole or none — unless they share the
     *   stretch, where one of them is already known to be required.
     *
     * Null: the tie-breaker's own ([sweepOr]), as with no plan.
     */
    private fun planChoice(node: ROr, env: Map<String, Pos>, vals: TimedLine, comp: Interval?): List<Out>? {
        val plan = planned ?: return null
        val ops = node.parts.map { itemsOf(it) ?: return null }
        if (ops.none { op -> op.any { it.kind in plan.elements } }) return null
        val single = ops.map { op -> op.singleOrNull()?.takeIf { it.kind in plan.elements && it.value == HUNDRED } }
        val first = single[0]
        val together = first != null && single.all { it != null && it.at == first.at && it.on == first.on && it.domains == first.domains }
        if (together && first!!.at != null) return either(single.map { it!!.kind }, where(first, env, vals, comp), vals)
        if (spread(comp) && ops.any { op -> op.any { it.at != null && "p" in refs(it.at) } }) return null
        val outs = node.parts.map { execute(it, env, vals, comp, null) }
        val share = outs.map { heldShare(it, vals) }
        outs.indices.firstOrNull { share[it] >= 1.0 }?.let { return outs[it] }
        if (!plan.made) return if (together) either(single.map { it!!.kind }, where(first!!, env, vals, comp), vals) else emptyList()
        return outs.indices.filter { canStand(outs[it], vals) }.maxByOrNull { share[it] }?.let { outs[it] }
    }

    /** How much of what [op] places the line already holds, in [0, 1]. */
    private fun heldShare(op: List<Out>, vals: TimedLine): Double {
        var all = Rational.ZERO
        var held = Rational.ZERO
        var whole = op.any { it.where.isNotEmpty() }
        for (o in op) {
            val have = if (o.value.sign != 0) vals[o.kind]?.get(o.value) ?: NONE_SET else present(vals, o.kind).complement()
            if (!o.where.isSubsetOf(have)) whole = false
            if (!o.where.isBounded()) return if (whole) 1.0 else 0.0
            all += o.where.measure()
            held += (o.where and have).measure()
        }
        if (whole) return 1.0
        return if (all.sign == 0) 0.0 else (held.num.toDouble() / held.den) / (all.num.toDouble() / all.den) * (1 - 1e-9)
    }

    /** [vals] without the runs the plan made on [s]: they are its to move, so they keep nothing out there. */
    private fun cleared(vals: TimedLine, s: IntervalSet): TimedLine {
        val plan = planned ?: return vals
        if (!plan.made) return vals
        return vals.mapValues { (k, by) -> if (k !in plan.elements) by else by.mapValues { (v, on) -> on - (s - stated(k, v)) } }
    }

    /** [unproposed]'s line, by what the scheduling rules had placed. */
    private val unproposed = HashMap<Any, TimedLine>()
    private var asideOfThePlan = false

    /**
     * The line on which a "where it is possible" is read (requirements: *"with a bigger priority than optimization goals. That means
     * what in the elements proposed to satisfy the optimization goals are ignored when checking"*): [vals], and with the runs a plan made
     * on it, the line without them — what the rules bring is on it, less what they brought because of a run. Where what is then
     * placed breaks a rule with a run, the plan does not hold.
     */
    private fun unproposed(vals: TimedLine): TimedLine {
        val plan = planned ?: return vals
        if (!plan.made || asideOfThePlan) return vals
        return unproposed.getOrPut(placed.map { listOf(it.label, it.kind, it.value, it.where.toString()) }) {
            asideOfThePlan = true
            try {
                var aside: TimedLine = baseLine.mapValues { (k, by) -> if (k !in plan.elements) by else by.mapValues { (v, on) -> on and stated(k, v) } }
                for (p in placed) aside = addOn(aside, p.kind, p.value, p.where).first
                close(aside)
            } finally {
                asideOfThePlan = false
            }
        }
    }

    /** Whether all of [op] can be on the line at once: no user edit contradicted, no rule broken that is not already. */
    private fun canStand(op: List<Out>, vals: TimedLine): Boolean {
        if (op.any { it.impossible || (it.where and forbidden(it.kind, it.value)).isNotEmpty() }) return false
        if (choosing || inSweep) return true
        work.spend(1)
        inSweep = true
        try {
            var after = cleared(vals, op.fold(NONE_SET) { a, o -> a or o.where })
            for (o in op) {
                if (o.value.sign == 0) {
                    if ((o.where and present(after, o.kind)).isNotEmpty()) return false
                    continue
                }
                val (next, refused) = addOn(after, o.kind, o.value, o.where)
                if (refused.isNotEmpty()) return false
                after = next
            }
            return (breaks(after) - breaks(vals)).isEmpty
        } finally {
            inSweep = false
        }
    }

    /**
     * One of [kinds] on [s], the plan's to choose: at each position among those that can be chosen there — one alone is
     * that one; none is the leftmost no user edit keeps out, as for the tie-breaker.
     */
    private fun either(kinds: List<String>, s: IntervalSet, vals: TimedLine): List<Out> {
        val names = kinds.distinct()
        var pieces = listOf(s to emptyList<String>())
        val free = cleared(vals, s)
        for (k in names) {
            val ok = if (choosing || inSweep) s - forbidden(k, HUNDRED) else choosable(k, HUNDRED, s, free)
            pieces = pieces.flatMap { (at, who) -> listOf((at and ok) to who + k, (at - ok) to who) }.filter { it.first.isNotEmpty() }
        }
        val out = ArrayList<Out>()
        for ((at, who) in pieces) {
            if (who.isNotEmpty()) {
                out.add(Out(who.joinToString(EITHER.toString()), HUNDRED, at, false))
                continue
            }
            var left = at
            for (k in names) {
                val ok = left - forbidden(k, HUNDRED)
                if (ok.isNotEmpty()) out.add(Out(k, HUNDRED, ok, false))
                left = left - ok
            }
        }
        return out
    }

    // ------------------------------------------------ the "or" tie-breaker, position by position (R53–R59)

    /** While an "or" is swept: what it has chosen so far for one instance, read back by the rules it closes. */
    private val fixedChoice = HashMap<String, List<Out>>()

    /** (instance, the line) -> what the sweep chose. */
    private val swept = HashMap<List<Any>, List<Out>>()

    /** Inside a sweep's test: another "or" decides as before (leftmost operand not contradicting a user edit). */
    private var inSweep = false

    private fun orKey(rule: TimedRule, comp: Interval, node: ROr) = "${rule.label}@${comp.lo},${comp.hi}:$node"

    /** The distances the rules are written with: where a choice can change, read from the line's boundaries. */
    private val offsets: List<Pos> by lazy {
        val out = LinkedHashSet<Rational>()
        out.add(Rational.ZERO)
        for (r in rules.rules) {
            collectOffsets(r.base, out)
            for (w in r.windows) collectOffsets(w, out)
            collectOffsets(r.rhs, out)
        }
        out.filter { it.isFinite }.flatMap { listOf(Pos(it), Pos(-it)) }.distinct()
    }

    /** The longest a δ is: a hundredth of the shortest distance the rules are written with (one second when they write none). */
    private val longestDelta: Rational by lazy {
        val d = offsets.map { it.x.abs() }.filter { it.sign > 0 }.minOrNull() ?: Rational.of(100)
        d / 100
    }

    /**
     * δ_n from [x] on, towards +∞ ([dir] 1) or −∞ (-1): small in the context around but significant — a tenth of the
     * distance between the two positions of [context] (sorted) it is taken between, so it never jumps over one, and at
     * most [longestDelta]. [context] must not hold what the chain itself placed: δ would shrink at every step.
     */
    private fun deltaAt(x: Rational, dir: Int, context: List<Rational>): Rational {
        val before = context.lastOrNull { if (dir == 1) it <= x else it < x }
        val after = context.firstOrNull { if (dir == 1) it > x else it >= x }
        val ahead = (if (dir == 1) after else before) ?: return longestDelta
        // (nothing behind: up to the position ahead)
        val most = if (before != null && after != null) (after - before) / 10 else (ahead - x).abs()
        return if (most < longestDelta) most else longestDelta
    }

    /**
     * An "or" whose operands are placements at p plus a distance, over a left side met on an interval: each position
     * of it, the one closest to 0 first (the one to the right on a tie), takes the leftmost operand that can be chosen
     * there — placed with what the rules then require, it breaks no rule and contradicts no user edit (R53–R57). Where
     * [MAX_EPS_STEPS] ε-steps follow each other at one coordinate, the next choice is δ further ([deltaAt]).
     */
    private fun sweepOr(node: ROr, items: List<List<Triple<String, Rational, Pos>>>, vals: TimedLine, comp: Interval, rule: TimedRule): List<Out> {
        val key = orKey(rule, comp, node)
        val whole = IntervalSet.of(comp)
        fun outs(i: Int, s: IntervalSet): List<Out> = items[i].map { (k, v, d) -> Out(k, v, s.shift(d), false, place = TimedPlace(k, v, Ref("p", d.x, d.k), null)) }
        // the positions p where an operand already holds need no choice
        var held = NONE_SET
        val keeps = ArrayList<Out>()
        for ((i, op) in items.withIndex()) {
            var ok = whole
            for ((k, v, d) in op) ok = ok and (vals[k]?.get(v) ?: NONE_SET).shift(-d)
            if (planned != null) for (o in outs(i, ok - held)) keeps.add(Out(o.kind, o.value, o.where, false, held = true, place = o.place))
            held = held or ok
        }
        val rest = whole - held
        if (rest.isEmpty) return keeps
        val assigned = ArrayList<Out>()
        fun lineWith(extra: List<Out>): TimedLine {
            var cur = vals
            for (o in assigned + extra) cur = addOn(cur, o.kind, o.value, o.where).first
            return cur
        }
        fun can(i: Int, s: IntervalSet): Boolean {
            work.spend(1)
            val add = outs(i, s)
            if (add.any { (it.where and forbidden(it.kind, it.value)).isNotEmpty() }) return false
            val saved = inSweep
            inSweep = true
            try {
                fixedChoice[key] = ArrayList(assigned)
                val before = breaks(lineWith(emptyList()))
                fixedChoice[key] = assigned + add
                var after = lineWith(emptyList())
                for (o in add) {
                    val (next, refused) = addOn(after, o.kind, o.value, o.where)
                    if (refused.isNotEmpty()) return false
                    after = next
                }
                return (breaks(after) - before).isEmpty
            } finally {
                fixedChoice.remove(key)
                inSweep = saved
            }
        }
        fun firstCan(s: IntervalSet): Int? = items.indices.firstOrNull { can(it, s) }
        fun fallback(s: IntervalSet): Int = items.indices.firstOrNull { i -> outs(i, s).none { (it.where and forbidden(it.kind, it.value)).isNotEmpty() } } ?: 0
        fun assign(i: Int, s: IntervalSet) {
            if (s.isNotEmpty()) assigned.addAll(outs(i, s))
        }
        // one block of the first operand: the answer where nothing interferes
        if (can(0, rest)) return outs(0, rest) + keeps
        // the boundaries of the line, moved by the rules' distances: where a choice can change
        fun candidates(): List<Pos> {
            val line = lineWith(emptyList())
            val bounds = LinkedHashSet<Pos>()
            for ((_, by) in line) for ((_, s) in by) for (iv in s.intervals) {
                if (iv.lo.isFinite) bounds.add(iv.lo)
                if (iv.hi.isFinite) bounds.add(iv.hi + Pos.EPS)
            }
            for (iv in rest.intervals) {
                if (iv.lo.isFinite) bounds.add(iv.lo)
                if (iv.hi.isFinite) bounds.add(iv.hi + Pos.EPS)
            }
            // The user's edits are boundaries too (R96): where an operand is forbidden starts and ends, at p.
            for (op in items) for ((k, v, d) in op) for (iv in forbidden(k, v).shift(-d).intervals) {
                if (iv.lo.isFinite) bounds.add(iv.lo)
                if (iv.hi.isFinite) bounds.add(iv.hi + Pos.EPS)
            }
            // Each boundary itself (distance 0) and moved by every distance the rules write: a rule with no distance
            // (`"A" → "B" or "C"`) left none, and the sweep stepped ε at a time across a whole stretch (2026-12-10).
            return bounds.flatMap { b -> (offsets + Pos.ZERO).map { b + it } }.distinct().sorted()
        }
        val context by lazy { // the positions around, before this "or" chose any
            val saved = assigned.toList()
            assigned.clear()
            try {
                candidates().map { it.x }.distinct()
            } finally {
                assigned.addAll(saved)
            }
        }
        // rightward from 0 over [0, +∞), then leftward from 0 over (-∞, 0)
        val right = rest and IntervalSet.of(Interval.of(Pos.ZERO, Pos.INF, true, false))
        val left = rest - right
        for (dir in listOf(1, -1)) {
            var todo = if (dir == 1) right else left
            var lastX: Rational? = null
            var epsSteps = 0
            repeat(STEPS) {
                if (todo.isEmpty) return@repeat
                work.spend(1)
                val x = if (dir == 1) todo.inf() else todo.sup()
                if (x.isInfinite) {
                    assign(fallback(todo), todo)
                    todo = NONE_SET
                    return@repeat
                }
                // the point x
                val px = IntervalSet.of(Interval.point(x))
                assign(firstCan(px) ?: fallback(px), px)
                todo = todo - px
                if (lastX == x.x) epsSteps++ else epsSteps = 0
                lastX = x.x
                val iv = component(todo, if (dir == 1) x + Pos.EPS else x - Pos.EPS) ?: return@repeat
                if (epsSteps >= MAX_EPS_STEPS) {
                    // δ further, on the real position (the ε of the chain, kept, would pass a position of the context);
                    // what lies between takes the operands that can be chosen as a block
                    val delta = deltaAt(x.x, dir, context)
                    val gap = todo and IntervalSet.of(if (dir == 1) Interval.of(x, Pos(x.x + delta), false, false) else Interval.of(Pos(x.x - delta), x, false, false))
                    assign(firstCan(gap) ?: fallback(gap), gap)
                    todo = todo - gap
                    epsSteps = 0
                    return@repeat
                }
                // the stretch after x, up to the next place a choice can change
                val cs = candidates()
                // (a candidate ε away is inside the block tested below: only a real distance ends the stretch)
                val c = if (dir == 1) cs.firstOrNull { it.x > x.x && it <= iv.hi } else cs.lastOrNull { it.x < x.x && it >= iv.lo }
                val between = if (dir == 1) Interval.make(x, c ?: iv.hi, false, c == null) else Interval.make(c ?: iv.lo, x, c == null, false)
                val stretch = if (between == null) NONE_SET else IntervalSet.of(between) and todo
                if (stretch.isEmpty) return@repeat
                val a = stretch.inf()
                val b = stretch.sup()
                if (a.x == b.x) return@repeat // ε apart: the next point is x ± ε
                val m = when {
                    a.isInfinite && b.isInfinite -> Pos.ZERO
                    a.isInfinite -> Pos(b.x - Rational.ONE)
                    b.isInfinite -> Pos(a.x + Rational.ONE)
                    else -> Pos((a.x + b.x) / 2)
                }
                val i = firstCan(IntervalSet.of(Interval.point(m)))
                if (i == null) {
                    assign(fallback(stretch), stretch)
                    todo = todo - stretch
                } else if (can(i, stretch)) {
                    assign(i, stretch)
                    todo = todo - stretch
                }
                // else: the next point, ε further, decides again
            }
            if (todo.isNotEmpty()) throw TimedError("(${rule.label}) the 'or' finds no choice in $STEPS steps")
        }
        return assigned + keeps
    }

    private fun spread(comp: Interval?): Boolean = comp != null && comp !== MINUS_INF_COMP && comp.lo != comp.hi

    fun where(p: TimedPlace, env: Map<String, Pos>, vals: TimedLine, comp: Interval?): IntervalSet {
        var s: IntervalSet = if (p.at != null) {
            if ("p" in refs(p.at) && spread(comp)) {
                IntervalSet.of(comp!!).shift(pos(p.at, env + ("p" to Pos.ZERO), vals))
            } else {
                val x = pos(p.at, env, vals)
                if (x.isFinite) IntervalSet.of(Interval.point(x)) else NONE_SET
            }
        } else if ("p" in refs(p.on!!.lo) + refs(p.on.hi) && spread(comp)) {
            IntervalSet.of(comp!!) + span(p.on, env + ("p" to Pos.ZERO), vals)
        } else {
            span(p.on, env, vals)
        }
        for (d in p.domains) s = s and span(d, env, vals)
        return s
    }

    /** The leftmost t at or after the bound where every condition holds; null if none. */
    fun earliest(first: First, env: Map<String, Pos>, vals: TimedLine, rule: TimedRule): Pos? {
        var t = pos(first.bound, env, vals)
        val kinds = rule.places()
        repeat(STEPS) {
            if (t.isInfinite) return null
            var moved = false
            for (c in first.conds) {
                val inner = env + (first.v to t)
                val nxt = when (c) {
                    is At -> (regionOf(c.f, vals) and IntervalSet.of(Interval.of(t, Pos.INF, true, false))).inf()
                    is Free -> freeFrom(c.span, inner, vals, kinds, t)
                }
                if (nxt != t) {
                    t = nxt
                    moved = true
                    break
                }
            }
            if (!moved) return t
        }
        throw TimedError("(${rule.label}) finds no position in $STEPS steps")
    }

    /**
     * first x >= bound for R where C: the leftmost x where C holds and R can be chosen ([freeFromSet]), all of it right of
     * the chip; null if there is none.
     */
    fun earliestFor(first: FirstPos, env: Map<String, Pos>, vals: TimedLine): Pos? {
        var t = pos(first.bound, env, vals, fromEdge = first.bound is Edge)
        if (t == Pos.NEG_INF || (t.isFinite && t <= now)) {
            // nothing placed at or left of the chip: at the chip itself only what begins right after it
            t = now
            if (now.isInfinite || execute(first.rhs, env + (first.v to t), vals, null, null).any { it.where.isNotEmpty() && it.where.inf() <= now }) t = now + Pos.EPS
        }
        val kinds = placedKinds(first.rhs).distinct().filter { it.second.sign > 0 }
        var close = 0
        repeat(STEPS) {
            if (t.isInfinite) return null
            work.spend(1)
            val inner = env + (first.v to t)
            if (first.cond != null) {
                val nxt = real((condSet(first.cond, first.v, env, vals) and IntervalSet.of(Interval.of(t, Pos.INF, true, false))).inf(), t)
                if (nxt != t) {
                    t = nxt
                    return@repeat
                }
            }
            var s = NONE_SET
            for (o in execute(first.rhs, inner, vals, null, null)) {
                if (o.value.sign == 0 || o.held) continue
                val spec = rules.durations[o.kind]
                for (iv in o.where.intervals) {
                    s = s or (if (spec != null && iv.lo.isFinite) IntervalSet.of(Interval.of(iv.lo, iv.lo + spec.second, true, true)) else IntervalSet.of(iv))
                }
            }
            val nxt = real(freeFromSet(s, vals, kinds, t), t)
            if (nxt == t) return t
            close = if (nxt.x == t.x) close + 1 else 0
            // What keeps it out goes on: up to where these kinds can be at all, or δ further where that tells nothing.
            if (close > 2) {
                val can = kinds.fold(IntervalSet.of(Interval.of(nxt, Pos.INF, true, false))) { on, (k, v) -> choosable(k, v, on, vals) }.inf()
                t = if (can == nxt && close >= MAX_EPS_STEPS) Pos(nxt.x + deltaAt(nxt.x, 1, positionsOf(vals))) else can
            } else {
                t = nxt
            }
        }
        throw TimedError("first ${first.v} finds no position in $STEPS steps")
    }

    /** The bounds of what is on [vals] and of the user's edits, and those moved by the distances the rules write, sorted. */
    private fun positionsOf(vals: TimedLine): List<Rational> =
        (vals.values.flatMap { it.values } + claims.map { it.region }).flatMap { s -> s.intervals.flatMap { listOf(it.lo, it.hi) } }
            .filter { it.isFinite }.flatMap { b -> (offsets + Pos.ZERO).map { b.x + it.x } }.distinct().sorted()

    /** [x], found after [from]: b for b − ε — "K on (x, …]" cannot be there: between that x and b are positions still refused. */
    private fun real(x: Pos, from: Pos): Pos = if (x.isFinite && x.k < 0 && x > from) Pos(x.x) else x

    fun freeFrom(span: Span, env: Map<String, Pos>, vals: TimedLine, kinds: List<Pair<String, Rational>>, t: Pos): Pos =
        freeFromSet(span(span, env, vals), vals, kinds, t)

    /** t if these kinds can be put on s at t (no user edit contradicted, durations kept); else a later t. */
    fun freeFromSet(s: IntervalSet, vals: TimedLine, kinds: List<Pair<String, Rational>>, t: Pos): Pos {
        if (s.isEmpty) return t
        val start = s.intervals[0].lo
        for ((kind, value) in kinds) {
            val spec = rules.durations[kind]
            if (spec != null) {
                var have = NONE_SET
                for (g in vals[kind].orEmpty().values) have = have or g
                val merged = component(have or s, start)!!
                val n = merged.length
                if ((spec.first == "exact" && n != spec.second) || (spec.first == "minimum" && n < spec.second)) {
                    val last = s.intervals.last().hi
                    val touching = have.intervals.filter { it.lo <= last + Pos.EPS && it.hi + Pos.EPS >= start }
                    if (touching.isEmpty()) return Pos.INF
                    return t + ((touching.last().hi + Pos.EPS + Pos.EPS) - start)
                }
            }
            // R can be chosen when, with everything the rules then require because of it, it breaks no rule and no user
            // edit (requirements: "first x ≥ a for R where C")
            val (after, refused) = addOn(vals, kind, value, s)
            val no = forbidden(kind, value)
            val bad = (breaks(after) - breaks(vals)) or refused or (s and no)
            if (bad.isNotEmpty()) {
                // (one stretch, moved by less than to the end of the edit that refuses it, still meets it)
                val end = if (s.intervals.size == 1) component(no, bad.sup())?.hi ?: bad.sup() else bad.sup()
                if (end.isInfinite) return Pos.INF
                val jump = (end + Pos.EPS) - start
                return t + (if (jump > Pos.EPS) jump else Pos.EPS)
            }
        }
        return t
    }

    /** [ownPlaced]: whether vals holds what this instance placed (by default, whether it placed anything). */
    fun windowsHold(rule: TimedRule, env: Map<String, Pos>, vals: TimedLine, key: Instance, ownPlaced: Boolean? = null): Boolean {
        val own = ownPlaced ?: placed.any { it.owner == key }
        var excluded: TimedLine? = null
        for (w in rule.windows) {
            if (w.excludeSelf && own && excluded == null) excluded = line(without = key)
            val seen = if (w.excludeSelf && own) excluded!! else vals
            val lo = pos(w.lo, env, vals)
            val hi = pos(w.hi, env, vals)
            val iv = Interval.make(lo, hi, w.loClosed && lo.isFinite, w.hiClosed && hi.isFinite)
            if (w.every && w.present) {
                if (iv != null && !IntervalSet.of(iv).isSubsetOf(regionOf(w.f, seen))) return false
                continue
            }
            val present = iv != null && (regionOf(w.f, seen) and IntervalSet.of(iv)).isNotEmpty()
            if (present != w.present) return false
        }
        return true
    }

    /**
     * The sweep, then the whole line read again: an instance whose reason the line it ends in does not keep — its left
     * side gone, or its windows not met by what the other rules placed — is vetoed and the sweep runs again without it
     * (requirements: "the rules hold all at once": a rule reads the line that meets all of them, what the other rules
     * place included, except what is there only because of its own right side).
     */
    fun run(): TimedResult {
        repeat(64) {
            work.spend(1)
            placed = ArrayList()
            contradictions = ArrayList()
            decisions = ArrayList()
            asked = ArrayList()
            val instances = decided()
            val vals = line()
            val lost = HashSet<Instance>()
            for ((key, ri) in instances) {
                val (rule, iv) = ri
                // (one applied in turn read the line as it was then)
                if (rule.turn != null || placed.none { it.owner == key }) continue
                val comps = regionOf(rule.base, vals).intervals
                if (iv === MINUS_INF_COMP) {
                    if (comps.any { it.lo < now }) lost.add(key)
                    continue
                }
                if (iv !in comps || !windowsHold(rule, env(iv), vals, key)) {
                    // what is there only because of this instance's right side, through other rules too, is not read:
                    // the line the rules give without it is (requirements: "directly or through other rules")
                    val without = lineVetoing(vetoed + key)
                    if (iv !in regionOf(rule.base, without).intervals || !windowsHold(rule, env(iv), without, key, ownPlaced = false)) lost.add(key)
                }
            }
            if (lost.isEmpty()) return result()
            vetoed.addAll(lost)
        }
        throw TimedError("the rules do not settle on one line")
    }

    /**
     * The sweep, less what "if C then … else nothing" placed before another rule put on the line what makes C false: C too is
     * read on the line that meets all the rules, and that one stays where it found what is no longer there (it reads the line
     * without what is there only because of itself). What was taken off may have kept another out: the sweep goes on without it.
     */
    private fun decided(): Map<Instance, Pair<TimedRule, Interval>> {
        val done = HashSet<Instance>()
        val turned = HashMap<Int, Pos>()
        val instances = LinkedHashMap<Instance, Pair<TimedRule, Interval>>()
        while (true) {
            sweep(done, turned, instances)
            var gone = false
            for ((key, ri) in instances.entries.reversed()) {
                val (rule, iv) = ri
                if (rule.turn != null || !underCondition(rule.rhs) || placed.none { it.owner == key }) continue
                if (execute(rule.rhs, env(iv), line(without = key), iv, rule).any { it.where.isNotEmpty() }) continue
                placed.removeAll { it.owner == key }
                asked.removeAll { it.label == rule.label && it.by == iv }
                gone = true
            }
            if (!gone) return instances
        }
    }

    private fun underCondition(node: Rhs): Boolean = node is IfC || node is Bind && underCondition(node.body)

    /** The line the sweep gives with these instances vetoed (the evaluator's own state kept). */
    private fun lineVetoing(veto: Set<Instance>): TimedLine {
        val was = listOf(placed, contradictions, decisions, vetoed, asked)
        placed = ArrayList()
        asked = ArrayList()
        contradictions = ArrayList()
        decisions = ArrayList()
        vetoed = HashSet(veto)
        try {
            decided()
            return line()
        } finally {
            @Suppress("UNCHECKED_CAST")
            run {
                placed = was[0] as ArrayList<Placement>
                contradictions = was[1] as ArrayList<Contradiction>
                decisions = was[2] as ArrayList<TimedDecision>
                vetoed = was[3] as HashSet<Instance>
                asked = was[4] as ArrayList<Asked>
            }
        }
    }

    /**
     * What a rule due behind the chip waits for ("no E on I" of its left side) is there by now, after I: it is owed no more
     * ("t = max(i + d, now)" goes on to the chip only as long as it is not met) — E still going on at the chip included, whose
     * end, the next position the rule reads, is yet to come.
     */
    private fun cameSince(rule: TimedRule, env: Map<String, Pos>, vals: TimedLine): Boolean = rule.windows.any { w ->
        !w.present && (regionOf(w.f, vals) and from(firstOf(w, env, vals)) and upTo(now)).isNotEmpty()
    }

    /**
     * The instances not [done] yet, decided one at a time by increasing decision time, into [instances]: key -> (rule, interval).
     * Of the rules applied in turn ([TimedRule.turn]), each read at the next position right of where it last was ([turned]), the one that
     * would place something the furthest to the left is, then the one written first.
     */
    private fun sweep(done: HashSet<Instance>, turned: HashMap<Int, Pos>, instances: LinkedHashMap<Instance, Pair<TimedRule, Interval>>) {
        var ended = false
        for (step in 0 until STEPS) {
            work.spend(1)
            val vals = line()
            var best: Triple<Triple<Pos, Int, Pos>, Pair<Int, Interval>, Pair<Instance, Pos>>? = null
            for ((n, rule) in rules.scheduling.withIndex()) {
                val comps = work.of(rule) { regionOf(rule.base, vals) }.intervals.toMutableList()
                var lastPast = comps.indices.lastOrNull { comps[it].lo < now }
                if (minusInf(rule.base)) {
                    // -∞ is the first instance, owed only while no later one is in the past
                    comps.add(0, MINUS_INF_COMP)
                    lastPast = if (lastPast == null) 0 else lastPast + 1
                }
                for ((i, iv) in comps.withIndex()) {
                    val minus = iv === MINUS_INF_COMP
                    val key = if (minus) Instance(n, Pos.NEG_INF, Pos.NEG_INF) else Instance(n, iv.lo, right(iv))
                    if (key in done || key in vetoed) continue
                    val env = env(iv)
                    var due: Pos
                    if (minus) {
                        if (i != lastPast) continue
                        due = Pos.NEG_INF
                    } else {
                        due = right(iv)
                        for (w in rule.windows) {
                            val h = pos(w.hi, env, vals)
                            if (h > due) due = h
                        }
                        if (due.isInfinite || due > horizon) continue
                        if (due < now && i != lastPast) continue
                    }
                    if (!windowsHold(rule, env, vals, key) || due < now && cameSince(rule, env, vals)) continue
                    val cand = Triple(due, n, iv.lo)
                    if (best == null || before(cand, best.first)) best = Triple(cand, n to iv, key to due)
                }
            }
            for ((k, rule) in rules.turns.withIndex()) {
                val n = rules.scheduling.size + k
                val met = condSet(rule.turn!!, "p", mapOf("now" to now), vals)
                val last = turned[n]
                if (last != null && met.contains(last)) throw TimedError("(${rule.label}) is still to be applied where it was, at $last")
                val p = real((met and from(last ?: now)).inf(), last ?: now)
                if (p.isInfinite || p > horizon) continue
                val at = Interval.point(p)
                val start = execute(rule.rhs, env(at), vals, at, rule).filter { !it.held && it.value.sign > 0 && it.where.isNotEmpty() }.minOfOrNull { it.where.inf() } ?: p
                val cand = Triple(start, n, p)
                if (best == null || before(cand, best.first)) best = Triple(cand, n to at, Instance(n, p, p) to p)
            }
            if (best == null) {
                ended = true
                break
            }
            val (n, iv) = best.second
            val (key, due) = best.third
            val rule = if (n < rules.scheduling.size) rules.scheduling[n] else rules.turns[n - rules.scheduling.size].also { turned[n] = iv.lo }
            done.add(key)
            instances[key] = rule to iv
            val minus = iv === MINUS_INF_COMP
            decisions.add(TimedDecision(rule.label, if (minus) Pos.NEG_INF else iv.lo, if (minus) Pos.NEG_INF else right(iv), due))
            for (o in work.of(rule) { execute(rule.rhs, env(iv), vals, iv, rule) }) {
                if (o.where.isEmpty) continue
                asked.add(asking(rule, o, iv))
                if (o.held) continue
                if (o.value.sign == 0) {
                    val bad = o.where and present(vals, o.kind)
                    if (bad.isNotEmpty()) contradictions.add(Contradiction(rule.label, o.kind, bad))
                    continue
                }
                if (!o.clipped) {
                    val bad = o.where and forbidden(o.kind, o.value)
                    if (bad.isNotEmpty()) contradictions.add(Contradiction(rule.label, o.kind, bad))
                }
                there(o).let { if (it.isNotEmpty()) placed.add(Placement(rule.label, key, o.kind, o.value, it)) }
            }
        }
        if (!ended) throw TimedError("the sweep does not end")
    }

    private fun result(): TimedResult {
        val line = line(record = true)
        val out = placed.map { Placed(it.label, it.kind, it.value, it.where) }.toMutableList()
        var base: TimedLine = LinkedHashMap(baseLine)
        for (p in placed) base = addOn(base, p.kind, p.value, p.where).first
        val asked = ArrayList(asked)
        for (rule in closureRules) {
            val got = LinkedHashMap<Pair<String, Rational>, IntervalSet>()
            for (comp in closureComps(rule, line)) {
                for (o in execute(rule.rhs, env(comp), line, comp, rule)) {
                    if (o.where.isEmpty) continue
                    asked.add(asking(rule, o, comp))
                    if (o.impossible || o.held || o.value.sign == 0) continue
                    val kv = o.kind to o.value
                    got[kv] = (got[kv] ?: NONE_SET) or there(o)
                }
            }
            for ((kv, s0) in got) {
                val s = s0 - (base[kv.first]?.get(kv.second) ?: NONE_SET)
                if (s.isNotEmpty()) out.add(Placed(rule.label, kv.first, kv.second, s))
            }
        }
        val absent = asked.filter { it.value.sign == 0 && it.where.isNotEmpty() }.map { Placed(it.label, it.kind, it.value, it.where) }
        return TimedResult(line, out, contradictions, decisions, absent, asked)
    }

    /** What [o] asks, of a rule whose left side is met on [by] ([TimedResult.asked]). */
    private fun asking(rule: TimedRule, o: Out, by: Interval): Asked =
        if (o.impossible) Asked(rule.label, o.kind, o.value, NONE_SET, o.where, by, o.place)
        else Asked(rule.label, o.kind, o.value, there(o), if (o.clipped) NONE_SET else o.where and forbidden(o.kind, o.value), by, o.place)

    /**
     * Where all of [set] can be on [on] together, one position at a time ([standing]): each stretch is put on the line with
     * what the rules then require, and cut where that breaks what [before] did not. With what they bring there.
     */
    fun standingOf(set: Set<String>, on: IntervalSet, before: IntervalSet): Standing {
        fun with(s: IntervalSet): Pair<TimedLine, IntervalSet> {
            var vals = baseLine
            var refused = NONE_SET
            for (k in set) {
                val (next, no) = addOn(vals, k, HUNDRED, s)
                vals = next
                refused = refused or no or (s and forbidden(k, HUNDRED))
            }
            return vals to refused
        }
        var out = NONE_SET
        val todo = ArrayDeque(on.intervals)
        var steps = 0
        while (todo.isNotEmpty()) {
            work.spend(1)
            if (++steps > STEPS) throw TimedError("no choice in $STEPS steps for ${set.joinToString(" and ") { showKind(it) }}")
            val piece = IntervalSet.of(todo.removeFirst())
            val (vals, refused) = with(piece)
            val bad = (breaks(vals) - before) or refused
            if (bad.isEmpty) out = out or piece else (piece - bad).let { if (it != piece) todo.addAll(it.intervals) }
        }
        val without = close(baseLine)
        val brings =
            if (out.isEmpty) emptyMap()
            else close(with(out).first).filterKeys { it !in set }.mapValues { (k, by) -> by.filterKeys { it.sign > 0 }.values.fold(NONE_SET) { a, s -> a or s } - present(without, k) }
                .filterValues { it.isNotEmpty() }
        return Standing(out, brings)
    }

    private fun before(a: Triple<Pos, Int, Pos>, b: Triple<Pos, Int, Pos>): Boolean {
        val c = a.first.compareTo(b.first)
        if (c != 0) return c < 0
        if (a.second != b.second) return a.second < b.second
        return a.third < b.third
    }
}

/** The line after the timed rules, from the chip at [now] to [horizon] (null: no end). */
fun evaluateTimed(
    rules: TimedRules, line: TimedLine, claims: List<Claim> = emptyList(), now: Pos = Pos.ZERO, horizon: Pos? = null,
    /** The mode at the chip, given from outside (R12): its mode rules act there. */
    mode: String? = null,
    /** What the evaluation may cost, and what it did; past it, [TimedTooSlow]. */
    work: RulesWork = RulesWork(),
    /** The plan the rules are read for; null: the line alone, every "or" the tie-breaker's. */
    planned: Planned? = null,
): TimedResult = TimedEvaluator(rules, line, claims, now, horizon ?: Pos.INF, mode, work, planned).run()

/** Where elements can be together ([where]), and what the rules put on the line with them there ([brings], by kind). */
class Standing(val where: IntervalSet, val brings: Map<String, IntervalSet>)

/** A rule read at one position: its two sides are about p and nothing else on the line. */
fun atOnePosition(rule: TimedRule): Boolean {
    fun left(f: Formula): Boolean = when (f) {
        is Atom -> true
        is Not -> left(f.f)
        is And -> f.parts.all { left(it) }
        is Or -> f.parts.all { left(it) }
        else -> false
    }
    fun right(node: Rhs): Boolean = when (node) {
        is Places -> node.items.all { it.at == Ref("p") && it.on == null && it.domains.isEmpty() && !it.start }
        is RAnd -> node.parts.all { right(it) }
        is ROr -> node.parts.all { right(it) }
        is RSum -> node.at == Ref("p")
        NoPlacement -> true
        else -> false
    }
    return rule.mode == null && rule.turn == null && rule.windows.isEmpty() && left(rule.base) && right(rule.rhs)
}

/** The rules of [rules] read at one position ([atOnePosition]). */
fun onePositionRules(rules: TimedRules): TimedRules = TimedRules(rules.rules.filter { atOnePosition(it) }, percent = rules.percent)

/** The elements a left side asks for (never what it asks to be absent). */
fun askedKinds(rule: TimedRule): Set<String> {
    fun of(f: Formula): List<String> = when (f) {
        is Not -> emptyList()
        is And -> f.parts.flatMap { of(it) }
        is Or -> f.parts.flatMap { of(it) }
        is Atom -> if (f.test(Rational.ZERO)) emptyList() else listOf(f.kind)
        is Window -> if (f.present) of(f.f) else emptyList()
        else -> f.kinds()
    }
    return (listOf(rule.base) + rule.windows).flatMapTo(LinkedHashSet()) { of(it) }
}

private val QUOTED = Regex("\"[^\"]*\"")

/** Which ends of the stretch its left side is met on a rule's requirements move with: "l", "r", both, or neither (read at each p). */
fun endsRead(rule: TimedRule): Set<String> =
    WORD.findAll("${rule.windows} ${rule.rhs}".replace(QUOTED, "")).map { it.value }.filterTo(LinkedHashSet()) { it == "l" || it == "r" }

/**
 * **Where the rules let elements be** (requirements: *"R can be chosen when R, together with everything the rules then
 * require because of it, can be on the line without breaking a rule and without removing what a generated script must not
 * remove"*), as far as the rules read at one position say: for each of [sets] — the elements a run of one task puts on the
 * line, every other of [among] absent with it — the part of [on] where it breaks nothing the line did not break already
 * (with those absent: what the rules ask of one of them somewhere else is broken wherever the set is).
 */
fun standing(
    rules: TimedRules, line: TimedLine, claims: List<Claim>, among: Set<String>, sets: List<Set<String>>, on: IntervalSet,
    now: Pos = Pos.ZERO, work: RulesWork = RulesWork(),
): List<Standing> {
    val here = onePositionRules(rules)
    if (here.rules.isEmpty()) return sets.map { Standing(on, emptyMap()) }
    return sets.map { set ->
        val absent = (among - set).map { Claim(it, on, null) }
        TimedEvaluator(here, line, claims + absent, now, Pos.INF, null, work).let { it.standingOf(set, on, before = it.breaks(line)) }
    }
}

/** How far ahead of the chip [refusal] looks for a line that breaks no rule. */
const val REFUSAL_HORIZON_SECONDS = 86_400L

/**
 * R71: why this set is refused, or null if it is accepted. It is accepted only once a line satisfying it is found:
 * the `start:` state, then the empty line, each closed by the rules over a day ahead of the chip, in every mode its
 * mode rules name (and in none). Some possible sets are refused too (R71 allows it): one whose only satisfying lines
 * are neither of those, and one that breaks a rule only beyond the day looked at is accepted by this check alone.
 * [always]: what is on each of these lines.
 */
fun refusal(rules: TimedRules, always: List<TimedItem> = emptyList()): String? {
    val starts = listOf(startLine(rules), lineOf(emptyList())).distinct()
        .map { line -> always.fold(line) { on, it -> addOn(on, it.kind, it.value, IntervalSet.of(Interval.of(it.lo, it.hi, true, false))).first } }
    val modes = listOf<String?>(null) + rules.modeRules.mapNotNull { it.mode }.distinct()
    for (mode in modes) {
        var why: String? = null
        val found = starts.any { line ->
            try {
                val res = evaluateTimed(rules, line, emptyList(), Pos.ZERO, Pos.of(REFUSAL_HORIZON_SECONDS), mode)
                if (res.contradictions.isNotEmpty()) why = res.contradictions.first().let { "(${it.label}) ${showKind(it.kind)} on ${it.where}" }
                res.contradictions.isEmpty()
            } catch (e: TimedError) {
                why = e.message
                false
            }
        }
        if (!found) return "No line satisfies these rules" + (if (mode != null) " in mode $mode" else "") + (if (why != null) ": $why" else "")
    }
    return null
}

/** How many rules [conflicting] looks among: each costs a [refusal]. */
private const val CONFLICT_RULES = 60

/**
 * **Where a set no line satisfies goes wrong** (requirements: *"with an error message explaining the user where it goes wrong"*): rules
 * of [rules] that are refused by themselves ([refused], a [refusal]), and are not without any one of them. All of them where they
 * are too many to look among.
 */
fun conflicting(rules: TimedRules, refused: (TimedRules) -> Boolean): List<TimedRule> {
    if (rules.rules.size > CONFLICT_RULES) return emptyList()
    var kept = rules.rules
    fun of(some: List<TimedRule>) = TimedRules(some, rules.durations, rules.restricted, rules.goals, rules.start, rules.given, rules.percent, rules.kept)
    for (r in rules.rules) (kept - r).let { if (refused(of(it))) kept = it }
    return kept
}

/**
 * The line `start:` gives (R45), user edits or not. [intervals]: the "periodic intervals" the user gives, by name (none
 * given: none on the line). What is placed "where possible" comes last, only where nothing the others bring with them
 * refuses it (`"sleep" → no "exhausting the eyes"`, and the hour before bed the night brings).
 */
fun startLine(rules: TimedRules, intervals: Map<String, IntervalSet> = emptyMap()): TimedLine {
    val hundred = Rational.of(100)
    val named = rules.given.filter { it.second == "periodic intervals" }.map { it.first }
    fun where(text: String): IntervalSet {
        if (text in named) return intervals[text] ?: IntervalSet.EMPTY
        val iv = Interval.parse(text.replace("+∞", "inf").replace("-∞", "-inf").replace("∞", "inf"))
        return IntervalSet.of(iv)
    }
    fun items(kind: String, on: IntervalSet) = on.intervals.map { TimedItem(kind, it.lo, if (it.hi.isFinite && it.hiClosed) it.hi + Pos.EPS else it.hi, hundred) }
    val (possible, plain) = rules.start.partition { it.second.endsWith(WHERE_POSSIBLE) }
    val placed = plain.flatMap { (kind, text, _) -> items(kind, where(text)) }
    if (possible.isEmpty()) return lineOf(placed)
    val still = TimedRules(rules.rules.filter { !it.scheduling && it.turn == null }, rules.durations)
    val line = evaluateTimed(still, lineOf(placed)).line
    return lineOf(placed + possible.flatMap { (kind, text, _) ->
        val refused = rules.rules.filter { r -> r.mode == null && r.windows.isEmpty() && placedKinds(r.rhs).any { it.first == kind && it.second.sign == 0 } }
            .mapNotNull { (it.base as? Atom)?.kind }
            .fold(IntervalSet.EMPTY) { acc, k -> line[k].orEmpty().filter { it.key.sign > 0 }.values.fold(acc) { a, b -> a or b } }
        items(kind, where(text.removeSuffix(WHERE_POSSIBLE).trim()) - refused)
    })
}

private const val WHERE_POSSIBLE = "where possible"

fun showLine(vals: TimedLine): List<String> =
    vals.keys.sorted().flatMap { k -> vals.getValue(k).entries.sortedBy { it.key }.filter { it.value.isNotEmpty() }.map { (v, s) -> "${showKind(k)} $v%: $s" } }

/** What `timed.show_result` prints. */
fun showResult(res: TimedResult): Map<String, List<String>> = linkedMapOf(
    "placed" to res.placed.map { "(${it.label}) ${showKind(it.kind)} ${it.value}%: ${it.where}" },
    "contradictions" to res.contradictions.map { "(${it.label}) ${showKind(it.kind)}: ${it.where}" },
    "decisions" to res.decisions.map { "(${it.label}) [${it.l}, ${it.r}) due ${it.due}" },
    "line" to showLine(res.line),
)
