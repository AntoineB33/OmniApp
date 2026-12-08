package org.example.project.scheduler.domain

object TaskInputDomain {
    const val MIN_VALUE = 0
    const val MAX_VALUE = 5

    fun normalizedName(name: String): String = name.trim().lowercase()

    fun nameProblem(name: String): String? = TimeFormula.inputNameProblem(name)

    fun normalizedValues(values: Map<String, Int>): Map<String, Int> =
        values.entries.sortedBy { it.key }.mapNotNull { (name, value) ->
            val normalized = normalizedName(name)
            if (nameProblem(normalized) == null && value in MIN_VALUE..MAX_VALUE) normalized to value else null
        }.toMap()
}
