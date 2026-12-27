package org.example.project.scheduler.ruleline

/**
 * **An algebraic constraint on a right side** (`docs/scheduler/scheduler requirements.md`: *"The right side is an expression with …
 * algebraic constraints"*, `A → A or D and B and A and p_b + p_a = 1`): the sum of [terms], a factor of each element's
 * percentage, [op] [bound] (a percentage too: 1 is 100). [op] is `=`, `≤` or `≥`.
 */
data class Linear(val terms: Map<String, Rational>, val op: String, val bound: Rational) {
    override fun toString(): String {
        val sum = terms.entries.withIndex().joinToString("") { (i, term) ->
            val (kind, by) = term
            val sign = if (by.sign < 0) (if (i == 0) "-" else " - ") else if (i == 0) "" else " + "
            sign + (if (by.abs() == Rational.ONE) "" else "${by.abs()} ") + "p(${showKind(kind)})"
        }
        return "$sum ${if (op == "<=") "≤" else if (op == ">=") "≥" else op} $bound%"
    }
}

/** How many elements the constraints of one "and" may have together, for what they leave to choose to be computed at once. */
const val MAX_PERCENTAGES = 6

private const val MAX_INEQUALITIES = 4000

/** The sum of [a] · the unknowns, + [c], is ≥ 0 (> 0 where [strict]). */
private class Inequality(val a: List<Rational>, val c: Rational, val strict: Boolean)

/**
 * The percentages, in [0, 100], of the elements of [free] that meet [constraints], those of [known] being what they are; null:
 * there are none. Of all of them, the ones the closest to what is said without the constraints: 100 % for an element [written]
 * beside them (*"A → B (meaning B 100%)"*, and it is then there: more than 0), and not there for another. The largest of the
 * distances to that is the smallest it can be, then each one's in the order they are written: one answer, the same on every device.
 */
fun percentagesMeeting(constraints: List<Linear>, known: Map<String, Rational>, free: List<String>, written: Set<String>): Map<String, Rational>? {
    val n = free.size
    val hundred = Rational.of(100)
    fun row(vararg at: Pair<Int, Rational>) = MutableList(n + 1) { Rational.ZERO }.also { for ((i, v) in at) it[i] = v }
    // The unknowns: the percentage of each of [free], and last the largest distance.
    var system = ArrayList<Inequality>()
    for ((i, kind) in free.withIndex()) {
        val there = kind in written
        system += Inequality(row(i to Rational.ONE), Rational.ZERO, there)
        system += Inequality(row(i to -Rational.ONE), hundred, false)
        system += if (there) Inequality(row(i to Rational.ONE, n to Rational.ONE), -hundred, false) else Inequality(row(i to -Rational.ONE, n to Rational.ONE), Rational.ZERO, false)
    }
    system += Inequality(row(n to Rational.ONE), Rational.ZERO, false)
    system += Inequality(row(n to -Rational.ONE), hundred, false)
    for (k in constraints) {
        val a = row()
        var c = -k.bound
        for ((kind, by) in k.terms) {
            val i = free.indexOf(kind)
            if (i >= 0) a[i] = a[i] + by else c += by * (known[kind] ?: Rational.ZERO)
        }
        if (k.op != "<=") system += Inequality(a, c, false)
        if (k.op != ">=") system += Inequality(a.map { -it }, -c, false)
    }
    val out = arrayOfNulls<Rational>(n + 1)
    for (v in listOf(n) + free.indices) {
        val (least, most) = boundsOf(system, v) ?: return null
        val up = v < n && free[v] in written
        val (best, other) = if (up) most to least else least to most
        // (an end the unknown can only come close to: half way to the other)
        val value = if (!best.second) best.first else (best.first + other.first) / 2L
        out[v] = value
        system = system.mapTo(ArrayList()) { q -> Inequality(q.a.mapIndexed { i, x -> if (i == v) Rational.ZERO else x }, q.c + q.a[v] * value, q.strict) }
    }
    return free.withIndex().associate { (i, kind) -> kind to out[i]!! }
}

/** The least and the most unknown [v] can be in [system], each with whether it only comes close to it; null where nothing meets [system]. */
private fun boundsOf(system: List<Inequality>, v: Int): Pair<Pair<Rational, Boolean>, Pair<Rational, Boolean>>? {
    var rows = simplest(system) ?: return null
    for (u in system.first().a.indices) {
        if (u == v) continue
        val (with, without) = rows.partition { it.a[u].sign != 0 }
        val (above, below) = with.partition { it.a[u].sign > 0 }
        val next = ArrayList(without)
        for (p in above) for (q in below) {
            val byP = -q.a[u]
            val byQ = p.a[u]
            next += Inequality(p.a.indices.map { p.a[it] * byP + q.a[it] * byQ }, p.c * byP + q.c * byQ, p.strict || q.strict)
        }
        rows = simplest(next) ?: return null
        if (rows.size > MAX_INEQUALITIES) throw TimedError("these percentages depend too much on each other to be computed")
    }
    var least: Pair<Rational, Boolean>? = null
    var most: Pair<Rational, Boolean>? = null
    for (q in rows) {
        val end = -q.c / q.a[v]
        if (q.a[v].sign > 0) {
            if (least == null || end > least.first || end == least.first && q.strict) least = end to q.strict
        } else if (most == null || end < most.first || end == most.first && q.strict) most = end to q.strict
    }
    if (least!!.first > most!!.first || least.first == most.first && (least.second || most.second)) return null
    return least to most
}

/** [system] with, of those that bound the same sum, the one that bounds it the most; null where one cannot be met. */
private fun simplest(system: List<Inequality>): List<Inequality>? {
    val out = LinkedHashMap<List<Rational>, Inequality>()
    for (q in system) {
        val lead = q.a.firstOrNull { it.sign != 0 }
        if (lead == null) {
            if (q.c.sign < 0 || q.c.sign == 0 && q.strict) return null
            continue
        }
        val by = lead.abs()
        val one = Inequality(q.a.map { it / by }, q.c / by, q.strict)
        val was = out[one.a]
        if (was == null || one.c < was.c || one.c == was.c && one.strict) out[one.a] = one
    }
    return out.values.toList()
}
