package org.example.project.scheduler.ruleline

/**
 * Timed rules — a port of `C:\code\line_manager\scripts\timed.py`: the element rules of the requirements that look
 * along the line, so that `docs/scheduler/default_scheduler_rules.md` is written in the engine's own language.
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

private val UNITS = mapOf("s" to 1L, "min" to 60L, "h" to 3600L, "d" to 86400L)
private const val NUM = """\d+(?:/\d+|\.\d+)?"""
private val TOKEN = Regex(
    """\s*("[^"]*"|\+∞|-∞|∞|\+inf\b|-inf\b|→|->|>=|<=|≥|≤|∩|""" + NUM + """\s*%|""" + NUM +
        """(?:s|min|h|d)?(?![A-Za-z0-9_])|[A-Za-z_][A-Za-z0-9_']*(?:-[A-Za-z][A-Za-z0-9_']*)*|[()\[\],;:&|+\-=<>!])""",
)
private val DURATION_TOKEN = Regex("($NUM)(s|min|h|d)?")
private val WORD = Regex("[A-Za-z_][A-Za-z0-9_]*")
private val NAME = Regex("[A-Za-z_][A-Za-z0-9_']*")
val TIMED_KEYWORDS = setOf(
    "no", "not", "and", "or", "in", "at", "on", "of", "if", "then", "else", "let", "first", "where", "for",
    "duration", "max", "excluding", "self-placed", "non-contradicting", "user", "edits", "mode", "nothing",
)
private val ANCHORS = listOf("p", "l", "r", "now")
private val OPS = mapOf(">=" to ">=", "<=" to "<=", ">" to ">", "<" to "<", "=" to "=", "≥" to ">=", "≤" to "<=")
private const val STEPS = 100000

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

fun showKind(k: String): String =
    if (WORD.matches(k) && k !in TIMED_KEYWORDS && k !in ANCHORS) k else "\"$k\""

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
) : Formula() {
    override fun kinds() = f.kinds()

    override fun region(vals: Map<String, Map<Rational, Region>>, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("a window is read for an interval")

    override fun region2(pos: View, neg: View, universe: Region, empty: Region): Region =
        throw UnsupportedOperationException("a window is read for an interval")

    override fun holds(valueOf: (String) -> Rational): Boolean = throw UnsupportedOperationException("a window is read for an interval")

    override fun toString() = show(this)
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
    is Window -> {
        val e = if (f.f is Dur) show(f.f) else "(${show(f.f)})"
        (if (f.present) "" else "no ") + "$e in ${showInterval(f.lo, f.hi, f.loClosed, f.hiClosed)}" +
            (if (f.excludeSelf) " [excluding self-placed]" else "")
    }
    is And, is Or -> {
        val parts = if (f is And) f.parts else (f as Or).parts
        if (parts.isEmpty()) {
            "true"
        } else {
            val s = parts.joinToString(if (f is And) " & " else " or ") { show(it, true) }
            if (inner && parts.size > 1) "($s)" else s
        }
    }
}

// ---------------------------------------------------------------- positions written

sealed class PosExpr

/** name + off: an anchor (p, l, r, now), a bound variable, or ±∞ (name "+inf" / "-inf"). */
data class Ref(val name: String, val off: Rational = Rational.ZERO) : PosExpr()

/** l(f, var) or r(f, var), + off. */
data class Edge(val side: String, val f: Formula, val v: String, val off: Rational = Rational.ZERO) : PosExpr()

data class Max(val parts: List<PosExpr>) : PosExpr()

fun showPos(a: PosExpr): String {
    if (a is Max) return "max(" + a.parts.joinToString(", ") { showPos(it) } + ")"
    if (a is Ref && (a.name == "+inf" || a.name == "-inf")) return if (a.name == "+inf") "+∞" else "-∞"
    val base = if (a is Ref) a.name else (a as Edge).let { "${it.side}(${show(it.f)}, ${it.v})" }
    val off = if (a is Ref) a.off else (a as Edge).off
    if (off.sign != 0) return "$base ${if (off.sign > 0) "+" else "-"} ${showDuration(if (off.sign < 0) -off else off)}"
    return base
}

fun showInterval(lo: PosExpr, hi: PosExpr, lc: Boolean, hc: Boolean): String =
    "${if (lc) "[" else "("}${showPos(lo)}, ${showPos(hi)}${if (hc) "]" else ")"}"

fun refs(a: PosExpr): Set<String> = when (a) {
    is Max -> a.parts.flatMapTo(LinkedHashSet()) { refs(it) }
    is Ref -> setOf(a.name)
    is Edge -> setOf(a.v)
}

// ---------------------------------------------------------------- right sides

data class Span(val lo: PosExpr, val hi: PosExpr, val lc: Boolean, val hc: Boolean) {
    override fun toString() = showInterval(lo, hi, lc, hc)
}

sealed class Rhs

/** K v% at a / on span, ∩ domains. */
data class TimedPlace(val kind: String, val value: Rational, val at: PosExpr?, val on: Span?, val domains: List<Span> = emptyList()) {
    override fun toString(): String {
        var s = "${showKind(kind)} $value%"
        s += if (at != null) " at ${showPos(at)}" + (if (domains.isNotEmpty()) " on " else "") else " on $on" + (if (domains.isNotEmpty()) " ∩ " else "")
        return s + domains.joinToString(" ∩ ")
    }
}

data class Places(val items: List<TimedPlace>, val clip: Boolean = false) : Rhs() {
    override fun toString() = items.joinToString(" & ") + (if (clip) " where non-contradicting user edits" else "")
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
    NoPlacement -> emptyList()
}

data class TimedRule(val label: String, val base: Formula, val windows: List<Window>, val rhs: Rhs, val text: String = "") {
    val scheduling: Boolean get() = windows.isNotEmpty() || rhs !is Places

    fun places(): List<Pair<String, Rational>> = placedKinds(rhs).distinct()

    override fun toString(): String {
        val left = And((if (base is And && base.parts.isEmpty()) emptyList() else listOf(base)) + windows)
        return (if (label.isNotEmpty()) "($label) " else "") + show(if (left.parts.size != 1) left else left.parts[0]) + " → $rhs"
    }
}

// ---------------------------------------------------------------- parsing

private class TimedParser(text: String) {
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

    fun unary(): Formula {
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

    fun kind(): String {
        val tok = next()
        if (tok.startsWith("\"")) {
            val k = tok.substring(1, tok.length - 1).trim()
            if (k.isEmpty()) throw TimedError("an empty kind")
            return k
        }
        if (!WORD.matches(tok) || tok in TIMED_KEYWORDS) throw TimedError("a kind is expected, not ${pyRepr(tok)}")
        return tok
    }

    fun pos(): PosExpr {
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
            return Edge(tok, f, v, offset())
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

    fun rhs(): Rhs {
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
    is Atom -> false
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
            checkNames(node.body, known + node.v)
        }
        NoPlacement -> {}
    }
}

class TimedRules(
    val rules: List<TimedRule>,
    /** kind -> ("exact" | "minimum", seconds) */
    val durations: Map<String, Pair<String, Rational>> = emptyMap(),
    /** kind -> the labels that may place it */
    val restricted: Map<String, List<String>> = emptyMap(),
) {
    val closure: List<TimedRule>
    val scheduling: List<TimedRule>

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
        closure = rules.filter { !it.scheduling }
        scheduling = rules.filter { it.scheduling }
    }
}

private val DURATION_LINE = Regex("""-?\s*"([^"]+)"\s*:\s*(exact|minimum)\s+duration\s*=\s*(\S+?)\.?\s*$""")
private val RESTRICTION_LINE = Regex("""-?\s*"([^"]+)"\s*:\s*generated script may (?:place only via rules? \(([^)]*)\)|never place).*$""")

/**
 * default_scheduler_rules.md: its duration constraints, its placement restrictions and its element rules, each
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

data class TimedResult(val line: TimedLine, val placed: List<Placed>, val contradictions: List<Contradiction>, val decisions: List<TimedDecision>)

private data class Instance(val rule: Int, val l: Pos, val r: Pos)

private class Placement(val label: String, val owner: Instance?, val kind: String, val value: Rational, val where: IntervalSet)

private class Out(val kind: String, val value: Rational, val where: IntervalSet, val clipped: Boolean)

private class TimedEvaluator(val rules: TimedRules, val baseLine: TimedLine, val claims: List<Claim>, val now: Pos, val horizon: Pos) {
    val placed = ArrayList<Placement>()
    val contradictions = ArrayList<Contradiction>()
    val decisions = ArrayList<TimedDecision>()
    private val memo = ArrayList<Triple<Formula, TimedLine, IntervalSet>>()

    fun regionOf(f: Formula, vals: TimedLine): IntervalSet {
        for ((g, v, s) in memo) if (v === vals && g == f) return s
        val out = f.region(timedRegions(vals), Region.UNIVERSE, Region.EMPTY).on(Pos.NEG_INF, Pos.INF)
        if (memo.size > 64) memo.clear()
        memo.add(Triple(f, vals, out))
        return out
    }

    fun forbidden(kind: String, value: Rational): IntervalSet {
        var out = NONE_SET
        for (c in claims) if (c.kind == kind && (c.value == null || c.value != value)) out = out or c.region
        return out
    }

    fun env(comp: Interval): Map<String, Pos> = mapOf("l" to comp.lo, "r" to right(comp), "now" to now)

    fun pos(a: PosExpr, env: Map<String, Pos>, vals: TimedLine): Pos {
        val x: Pos
        val off: Rational
        when (a) {
            is Max -> return a.parts.map { pos(it, env, vals) }.reduce { m, y -> if (y > m) y else m }
            is Ref -> {
                if (a.name == "+inf") return Pos.INF
                if (a.name == "-inf") return Pos.NEG_INF
                x = env[a.name] ?: throw TimedError("${a.name} has no value there")
                off = a.off
            }
            is Edge -> {
                val t = env.getValue(a.v)
                val iv = component(regionOf(a.f, vals), t) ?: throw TimedError("${show(a.f)} is not met at ${a.v}")
                x = if (a.side == "l") iv.lo else right(iv)
                off = a.off
            }
        }
        return if (x.isFinite) x + off else x
    }

    fun span(s: Span, env: Map<String, Pos>, vals: TimedLine): IntervalSet {
        val lo = pos(s.lo, env, vals)
        val hi = pos(s.hi, env, vals)
        val iv = Interval.make(lo, hi, s.lc && lo.isFinite, s.hc && hi.isFinite)
        return if (iv != null) IntervalSet.of(iv) else NONE_SET
    }

    fun line(without: Instance? = null, record: Boolean = false): TimedLine {
        var vals: TimedLine = LinkedHashMap(baseLine)
        for (p in placed) if (p.owner != without || p.owner == null) vals = addOn(vals, p.kind, p.value, p.where).first
        return close(vals, record)
    }

    fun close(start: TimedLine, record: Boolean = false): TimedLine {
        var vals = start
        repeat(64) {
            var changed = false
            for (rule in rules.closure) {
                for (comp in regionOf(rule.base, vals).intervals) {
                    for (o in execute(rule.rhs, env(comp), vals, comp, rule)) {
                        val new = o.where - (vals[o.kind]?.get(o.value) ?: NONE_SET)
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
            if (!changed) return vals
        }
        throw TimedError("the rules do not settle")
    }

    fun execute(node: Rhs?, env: Map<String, Pos>, vals: TimedLine, comp: Interval, rule: TimedRule): List<Out> = when (node) {
        null -> emptyList()
        is Places -> node.items.map { p ->
            var s = where(p, env, vals, comp)
            if (node.clip) s = s - forbidden(p.kind, p.value)
            Out(p.kind, p.value, s, node.clip)
        }
        is First -> {
            val t = earliest(node, env, vals, rule)
            if (t == null) emptyList() else execute(node.body, env + (node.v to t), vals, comp, rule)
        }
        is Let -> {
            val t = earliest(node.first, env, vals, rule)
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

    fun where(p: TimedPlace, env: Map<String, Pos>, vals: TimedLine, comp: Interval): IntervalSet {
        var s: IntervalSet = if (p.at != null) {
            if ("p" in refs(p.at)) {
                IntervalSet.of(comp).shift(pos(p.at, env + ("p" to Pos.ZERO), vals))
            } else {
                val x = pos(p.at, env, vals)
                if (x.isFinite) IntervalSet.of(Interval.point(x)) else NONE_SET
            }
        } else if ("p" in refs(p.on!!.lo) + refs(p.on.hi)) {
            IntervalSet.of(comp) + span(p.on, env + ("p" to Pos.ZERO), vals)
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

    /** t if these kinds can be put on the span at t (no user edit contradicted, durations kept); else a later t. */
    fun freeFrom(span: Span, env: Map<String, Pos>, vals: TimedLine, kinds: List<Pair<String, Rational>>, t: Pos): Pos {
        val s = span(span, env, vals)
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
            val before = vals
            val after = close(addOn(before, kind, value, s).first)
            for ((k2, by) in after) for ((v2, g) in by) {
                val new = g - (before[k2]?.get(v2) ?: NONE_SET)
                val bad = if (new.isNotEmpty()) new and forbidden(k2, v2) else NONE_SET
                if (bad.isNotEmpty()) {
                    val jump = (bad.sup() + Pos.EPS) - start
                    return t + (if (jump > Pos.EPS) jump else Pos.EPS)
                }
            }
        }
        return t
    }

    fun windowsHold(rule: TimedRule, env: Map<String, Pos>, vals: TimedLine, key: Instance): Boolean {
        val own = placed.any { it.owner == key }
        var excluded: TimedLine? = null
        for (w in rule.windows) {
            if (w.excludeSelf && own && excluded == null) excluded = line(without = key)
            val seen = if (w.excludeSelf && own) excluded!! else vals
            val lo = pos(w.lo, env, vals)
            val hi = pos(w.hi, env, vals)
            val iv = Interval.make(lo, hi, w.loClosed && lo.isFinite, w.hiClosed && hi.isFinite)
            val present = iv != null && (regionOf(w.f, seen) and IntervalSet.of(iv)).isNotEmpty()
            if (present != w.present) return false
        }
        return true
    }

    fun run(): TimedResult {
        val done = HashSet<Instance>()
        var ended = false
        for (step in 0 until STEPS) {
            val vals = line()
            var best: Triple<Triple<Pos, Int, Pos>, Pair<Int, Interval>, Pair<Instance, Pos>>? = null
            for ((n, rule) in rules.scheduling.withIndex()) {
                val comps = regionOf(rule.base, vals).intervals
                val lastPast = comps.indices.lastOrNull { comps[it].lo < now }
                for ((i, iv) in comps.withIndex()) {
                    val key = Instance(n, iv.lo, right(iv))
                    if (key in done) continue
                    val env = env(iv)
                    var due = right(iv)
                    for (w in rule.windows) {
                        val h = pos(w.hi, env, vals)
                        if (h > due) due = h
                    }
                    if (due.isInfinite || due > horizon) continue
                    if (due < now && i != lastPast) continue
                    if (!windowsHold(rule, env, vals, key)) continue
                    val cand = Triple(due, n, iv.lo)
                    if (best == null || before(cand, best.first)) best = Triple(cand, n to iv, key to due)
                }
            }
            if (best == null) {
                ended = true
                break
            }
            val (n, iv) = best.second
            val (key, due) = best.third
            val rule = rules.scheduling[n]
            done.add(key)
            decisions.add(TimedDecision(rule.label, iv.lo, right(iv), due))
            for (o in execute(rule.rhs, env(iv), vals, iv, rule)) {
                if (o.where.isEmpty) continue
                if (!o.clipped) {
                    val bad = o.where and forbidden(o.kind, o.value)
                    if (bad.isNotEmpty()) contradictions.add(Contradiction(rule.label, o.kind, bad))
                }
                placed.add(Placement(rule.label, key, o.kind, o.value, o.where))
            }
        }
        if (!ended) throw TimedError("the sweep does not end")
        val line = line(record = true)
        val out = placed.map { Placed(it.label, it.kind, it.value, it.where) }.toMutableList()
        var base: TimedLine = LinkedHashMap(baseLine)
        for (p in placed) base = addOn(base, p.kind, p.value, p.where).first
        for (rule in rules.closure) {
            val got = LinkedHashMap<Pair<String, Rational>, IntervalSet>()
            for (comp in regionOf(rule.base, line).intervals) {
                for (o in execute(rule.rhs, env(comp), line, comp, rule)) {
                    got[o.kind to o.value] = (got[o.kind to o.value] ?: NONE_SET) or o.where
                }
            }
            for ((kv, s0) in got) {
                val s = s0 - (base[kv.first]?.get(kv.second) ?: NONE_SET)
                if (s.isNotEmpty()) out.add(Placed(rule.label, kv.first, kv.second, s))
            }
        }
        return TimedResult(line, out, contradictions, decisions)
    }

    private fun before(a: Triple<Pos, Int, Pos>, b: Triple<Pos, Int, Pos>): Boolean {
        val c = a.first.compareTo(b.first)
        if (c != 0) return c < 0
        if (a.second != b.second) return a.second < b.second
        return a.third < b.third
    }
}

/** The line after the timed rules, from the chip at [now] to [horizon] (null: no end). */
fun evaluateTimed(rules: TimedRules, line: TimedLine, claims: List<Claim> = emptyList(), now: Pos = Pos.ZERO, horizon: Pos? = null): TimedResult =
    TimedEvaluator(rules, line, claims, now, horizon ?: Pos.INF).run()

fun showLine(vals: TimedLine): List<String> =
    vals.keys.sorted().flatMap { k -> vals.getValue(k).entries.sortedBy { it.key }.filter { it.value.isNotEmpty() }.map { (v, s) -> "${showKind(k)} $v%: $s" } }

/** What `timed.show_result` prints. */
fun showResult(res: TimedResult): Map<String, List<String>> = linkedMapOf(
    "placed" to res.placed.map { "(${it.label}) ${showKind(it.kind)} ${it.value}%: ${it.where}" },
    "contradictions" to res.contradictions.map { "(${it.label}) ${showKind(it.kind)}: ${it.where}" },
    "decisions" to res.decisions.map { "(${it.label}) [${it.l}, ${it.r}) due ${it.due}" },
    "line" to showLine(res.line),
)
