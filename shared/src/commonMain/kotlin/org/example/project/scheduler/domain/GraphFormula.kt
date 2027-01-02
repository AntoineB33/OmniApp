package org.example.project.scheduler.domain

/**
 * `docs/general/directed graph.md` § *Definition*: *"Any element can have formulas to define how to be placed in the graph"* — **what one
 * formula says**, of any element and of each place it has. Elements are named by their keys; [GraphFormulaText] reads and writes it
 * with their names.
 */
sealed interface GraphFormula {
    enum class Where(val word: String) { Ascendant("ascendants"), Descendant("descendants"), DirectParent("direct parent"), Child("children"), Sibling("siblings") }

    /** [key] is there. */
    data class Has(val where: Where, val key: String) : GraphFormula

    /** An element of which [that] is true is there. */
    data class HasAny(val where: Where, val that: GraphFormula) : GraphFormula

    /** At one point of every branch, the element stands with [keys] and nothing else: the sub-list it is in. */
    data class OnlySiblings(val keys: List<String>) : GraphFormula

    /** It takes in other descendants than those that must be there, those alone of which [that] is true (null: any). */
    data class Others(val that: GraphFormula?) : GraphFormula

    data class Not(val of: GraphFormula) : GraphFormula
    data class And(val of: List<GraphFormula>) : GraphFormula
    data class Or(val of: List<GraphFormula>) : GraphFormula

    /** What is around an element at one place, as a formula asks it. */
    interface Around {
        fun there(where: Where): Set<String>
        /** What is around another element, wherever it is. */
        fun of(key: String): Around
    }

    companion object {
        /** True everywhere: the formula of an element that says nothing. */
        val NOTHING: GraphFormula = And(emptyList())

        fun and(of: List<GraphFormula>): GraphFormula = of.flatMap { if (it is And) it.of else listOf(it) }.distinct().let { it.singleOrNull() ?: And(it) }

        fun or(of: List<GraphFormula>): GraphFormula = of.flatMap { if (it is Or) it.of else listOf(it) }.distinct().let { it.singleOrNull() ?: Or(it) }

        /** [formula] with every "no" on what it names, and no "and" right in an "and". */
        fun plain(formula: GraphFormula, no: Boolean = false): GraphFormula = when (formula) {
            is Not -> plain(formula.of, !no)
            is And -> formula.of.map { plain(it, no) }.let { if (no) or(it) else and(it) }
            is Or -> formula.of.map { plain(it, no) }.let { if (no) and(it) else or(it) }
            is HasAny -> formula.copy(that = plain(formula.that)).let { if (no) Not(it) else it }
            is Others -> formula.copy(that = formula.that?.let { plain(it) }).let { if (no) Not(it) else it }
            else -> if (no) Not(formula) else formula
        }

        /** What [formula], [plain], asks all at once. */
        fun partsOf(formula: GraphFormula): List<GraphFormula> = plain(formula).let { if (it is And) it.of else listOf(it) }

        /** Whether [formula] asks anything of one of the places [of]. */
        fun asks(formula: GraphFormula, of: Set<Where>): Boolean = when (formula) {
            is Has -> formula.where in of
            is HasAny -> formula.where in of || asks(formula.that, of)
            is Not -> asks(formula.of, of)
            is And -> formula.of.any { asks(it, of) }
            is Or -> formula.of.any { asks(it, of) }
            is OnlySiblings, is Others -> false
        }

        /** Every key [formula] names. */
        fun keysOf(formula: GraphFormula): Set<String> = when (formula) {
            is Has -> setOf(formula.key)
            is HasAny -> keysOf(formula.that)
            is OnlySiblings -> formula.keys.toSet()
            is Others -> formula.that?.let(::keysOf).orEmpty()
            is Not -> keysOf(formula.of)
            is And -> formula.of.flatMapTo(LinkedHashSet(), ::keysOf)
            is Or -> formula.of.flatMapTo(LinkedHashSet(), ::keysOf)
        }

        /** [formula] as it reads once the elements [gone] names are no more: nothing is said of them. Null: nothing is left of it. */
        fun without(formula: GraphFormula, gone: (String) -> Boolean): GraphFormula? = when (formula) {
            is Has -> formula.takeUnless { gone(it.key) }
            is HasAny -> without(formula.that, gone)?.let { formula.copy(that = it) }
            is OnlySiblings -> formula.keys.filterNot(gone).takeIf { it.isNotEmpty() }?.let(::OnlySiblings)
            is Others -> Others(formula.that?.let { without(it, gone) })
            is Not -> without(formula.of, gone)?.let(::Not)
            is And -> formula.of.mapNotNull { without(it, gone) }.takeIf { it.isNotEmpty() }?.let(::and)
            is Or -> formula.of.mapNotNull { without(it, gone) }.takeIf { it.isNotEmpty() }?.let(::or)
        }

        /** The elements that, above an element, can make [formula], [plain], true of it: what it is looked for under. */
        fun askedAbove(formula: GraphFormula): Set<String> = when (formula) {
            is Has -> if (formula.where == Where.Ascendant || formula.where == Where.DirectParent) setOf(formula.key) else emptySet()
            is And -> formula.of.flatMapTo(LinkedHashSet(), ::askedAbove)
            is Or -> formula.of.flatMapTo(LinkedHashSet(), ::askedAbove)
            else -> emptySet()
        }

        /** Whether [formula], [plain], is true of [around]; what it asks of the places [unknown], with a "no" or without, is taken as true. */
        fun holds(formula: GraphFormula, around: Around, unknown: Set<Where> = emptySet()): Boolean = when (formula) {
            is Has -> formula.where in unknown || formula.key in around.there(formula.where)
            is HasAny -> formula.where in unknown || around.there(formula.where).any { holds(formula.that, around.of(it), unknown) }
            is Not -> (unknown.isNotEmpty() && asks(formula.of, unknown)) || !holds(formula.of, around)
            is And -> formula.of.all { holds(it, around, unknown) }
            is Or -> formula.of.any { holds(it, around, unknown) }
            // (these two are no test of one place: [GraphFormulas.stated] gives them to what holds them)
            is OnlySiblings, is Others -> true
        }
    }
}

/**
 * **A formula as the user reads and types it**: `direct parent ("P" or "Q") and no ascendants "E"`. As in
 * `docs/scheduler/scheduler requirements.md`, *"Priority order: no > and/& > or"*. Every name after one of the words *ascendants*,
 * *descendants*, *direct parent*, *children*, *siblings* is of it, until the next of these words: `ascendants "A" and "B"`.
 */
object GraphFormulaText {
    class Read(val formula: GraphFormula?, val error: String?)

    /** [nameOf]: what an element is written as. */
    fun write(formula: GraphFormula, nameOf: (String) -> String): String = write(formula, nameOf, 0)

    private fun quoted(name: String): String = "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""

    /** [inside]: 0 nothing, 1 an "or", 2 an "and", 3 a "no" — what binds more than what is written is put in parentheses. */
    private fun write(formula: GraphFormula, nameOf: (String) -> String, inside: Int): String {
        fun names(keys: List<String>, word: String): String = keys.map { quoted(nameOf(it)) }.let { if (it.size == 1) it[0] else it.joinToString(" $word ", "(", ")") }
        return when (formula) {
            is GraphFormula.Has -> formula.where.word + " " + names(listOf(formula.key), "and")
            is GraphFormula.HasAny -> formula.where.word + " any (" + write(formula.that, nameOf, 0) + ")"
            is GraphFormula.OnlySiblings -> "siblings only " + names(formula.keys, "and")
            is GraphFormula.Others -> "other descendants" + formula.that?.let { " any (" + write(it, nameOf, 0) + ")" }.orEmpty()
            is GraphFormula.Not -> "no " + write(formula.of, nameOf, 3)
            is GraphFormula.And, is GraphFormula.Or -> {
                val all = formula is GraphFormula.And
                val of = if (formula is GraphFormula.And) formula.of else (formula as GraphFormula.Or).of
                val word = if (all) "and" else "or"
                // What is asked of the same place is said once: ascendants ("A" and "B"), no ascendants ("C" or "D").
                val out = LinkedHashMap<Any, MutableList<GraphFormula>>()
                for (part in of) {
                    val one = if (part is GraphFormula.Has) part.where to true else ((part as? GraphFormula.Not)?.of as? GraphFormula.Has)?.takeIf { all }?.let { it.where to false }
                    out.getOrPut(one ?: part, ::ArrayList) += part
                }
                val texts = out.values.map { same ->
                    when (val first = same.first()) {
                        is GraphFormula.Has -> first.where.word + " " + names(same.map { (it as GraphFormula.Has).key }, word)
                        is GraphFormula.Not -> if (same.size == 1) write(first, nameOf, 2) else
                            "no " + (first.of as GraphFormula.Has).where.word + " " + names(same.map { ((it as GraphFormula.Not).of as GraphFormula.Has).key }, "or")
                        else -> write(first, nameOf, if (all) 2 else 1)
                    }
                }
                texts.joinToString(" $word ").let { if (texts.size > 1 && inside > (if (all) 1 else 0)) "($it)" else it }
            }
        }
    }

    private class Wrong(message: String) : Exception(message)

    private class Token(val text: String, val name: Boolean)

    private val FILLERS = setOf("must", "have", "has", "be", "is", "are", "its", "the", "their")

    private val WORDS: Map<String, GraphFormula.Where> = mapOf(
        "ascendant" to GraphFormula.Where.Ascendant, "ascendants" to GraphFormula.Where.Ascendant, "ancestor" to GraphFormula.Where.Ascendant, "ancestors" to GraphFormula.Where.Ascendant,
        "descendant" to GraphFormula.Where.Descendant, "descendants" to GraphFormula.Where.Descendant,
        "parent" to GraphFormula.Where.DirectParent, "parents" to GraphFormula.Where.DirectParent,
        "child" to GraphFormula.Where.Child, "children" to GraphFormula.Where.Child,
        "sibling" to GraphFormula.Where.Sibling, "siblings" to GraphFormula.Where.Sibling,
    )

    private fun tokens(text: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c.isWhitespace() || c == ',' -> i++
                c == '(' || c == ')' -> { out += Token(c.toString(), false); i++ }
                c == '&' -> { out += Token("and", false); i++ }
                c == '|' -> { out += Token("or", false); i++ }
                c == '"' || c == '“' || c == '”' -> {
                    val name = StringBuilder()
                    i++
                    while (true) {
                        if (i >= text.length) throw Wrong("A name is not closed: \"$name")
                        val d = text[i]
                        if (d == '\\' && i + 1 < text.length) { name.append(text[i + 1]); i += 2; continue }
                        i++
                        if (d == '"' || d == '“' || d == '”') break
                        name.append(d)
                    }
                    out += Token(name.toString(), true)
                }
                else -> {
                    val from = i
                    while (i < text.length && !text[i].isWhitespace() && text[i] !in "()&|,\"“”") i++
                    out += Token(text.substring(from, i), false)
                }
            }
        }
        return out
    }

    /** [keyOf]: the key of what the user names, or what is wrong with that name. */
    fun read(text: String, keyOf: (String) -> Result<String>): Read = try {
        Read(Reader(tokens(text), keyOf).whole(), null)
    } catch (e: Wrong) {
        Read(null, e.message)
    }

    private class Reader(private val of: List<Token>, private val keyOf: (String) -> Result<String>) {
        private var at = 0
        private var where: GraphFormula.Where? = null

        private fun word(): String? = of.getOrNull(at)?.takeIf { !it.name }?.text?.lowercase()
        private fun took(word: String): Boolean = (word() == word).also { if (it) at++ }

        fun whole(): GraphFormula {
            skip()
            if (at == of.size) return GraphFormula.NOTHING
            val out = any()
            if (at < of.size) throw Wrong("\"" + of[at].text + "\" is not expected here: put \"and\" or \"or\" before it")
            return GraphFormula.plain(out)
        }

        private fun skip() { while (word() in FILLERS) at++ }

        private fun any(): GraphFormula {
            val out = arrayListOf(all())
            while (took("or")) out += all()
            return GraphFormula.or(out)
        }

        private fun all(): GraphFormula {
            val out = arrayListOf(one())
            while (took("and")) out += one()
            return GraphFormula.and(out)
        }

        private fun closed(inside: () -> GraphFormula): GraphFormula {
            val out = inside()
            if (!took(")")) throw Wrong("A \")\" is missing" + (of.getOrNull(at)?.let { " before \"" + it.text + "\"" } ?: " at the end"))
            return out
        }

        private fun one(): GraphFormula {
            skip()
            if (took("no") || took("not")) return GraphFormula.Not(one())
            if (took("(")) return closed(::any)
            if (word() == "other" && of.getOrNull(at + 1)?.text?.lowercase().let { it == "descendants" || it == "descendant" }) {
                at += 2
                return GraphFormula.Others(if (took("any")) described() else null)
            }
            if (word() == "direct") {
                at++
                if (WORDS[word()] != GraphFormula.Where.DirectParent) throw Wrong("\"direct\" is followed by \"parent\"")
            }
            WORDS[word()]?.let { place ->
                at++
                where = place
                skip()
                if (place == GraphFormula.Where.Sibling && took("only")) return GraphFormula.OnlySiblings(listed())
                if (word() == "any" && of.getOrNull(at + 1).let { it != null && !it.name && it.text == "(" }) { at++; return GraphFormula.HasAny(place, described()).also { where = place } }
                return one()
            }
            val token = of.getOrNull(at) ?: throw Wrong("The formula stops too early")
            if (!token.name && (token.text == ")" || token.text.lowercase() in setOf("and", "or"))) throw Wrong("Something is missing before \"" + token.text + "\"")
            val place = where ?: throw Wrong("Say where \"" + token.text + "\" must be: ascendants, descendants, direct parent, children or siblings")
            return GraphFormula.Has(place, named())
        }

        private fun named(): String = keyOf(of[at++].text).getOrElse { throw Wrong(it.message.orEmpty()) }

        private fun described(): GraphFormula {
            if (!took("(")) throw Wrong("\"any\" is followed by what it must have around it, in parentheses")
            return closed(::any)
        }

        private fun listed(): List<String> {
            if (!took("(")) return listOf((of.getOrNull(at) ?: throw Wrong("\"siblings only\" is followed by names")).let { named() })
            val out = ArrayList<String>()
            while (!took(")")) {
                if (took("and")) continue
                if (at >= of.size) throw Wrong("A \")\" is missing at the end")
                if (word() == "or" || word() == "no" || word() == "not" || word() == "(") throw Wrong("\"siblings only\" is a list of names, with \"and\" between them")
                out += named()
            }
            if (out.isEmpty()) throw Wrong("\"siblings only\" is followed by names")
            return out.distinct()
        }
    }

    // ----- As it is stored ----------------------------------------------------------------------------

    /** [formula] with the keys for names: one line, the same whatever the elements are called. */
    fun encode(formula: GraphFormula): String = write(formula) { it }

    fun decode(text: String): GraphFormula? = read(text) { Result.success(it) }.formula
}
