package org.example.project

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class FieldDropdownCallersTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }

    private fun functionBody(path: String, signature: String): List<String> {
        val lines = File(root, path).readLines()
        val start = lines.indexOfFirst { it.trimStart().startsWith(signature) }
        assertTrue(start >= 0, "$signature exists in $path")
        val end = (start + 1 until lines.size).firstOrNull { lines[it] == "}" }
        assertTrue(end != null, "$signature has a top-level body end in $path")
        return lines.subList(start, end + 1)
    }

    private fun assertMenuInsideContext(path: String, signature: String, context: String) {
        val body = functionBody(path, signature)
        val contextLine = body.indexOfFirst { context in it }
        val menuLine = body.indexOfFirst { "AppDropdownMenu(" in it }
        assertTrue(contextLine >= 0, "$signature applies $context")
        assertTrue(menuLine > contextLine, "$signature opens its menu after applying $context")
        val bracesUntilMenu = body.subList(contextLine, menuLine + 1).sumOf { line ->
            val code = line.substringBefore("//")
            code.count { it == '{' } - code.count { it == '}' }
        }
        assertTrue(bracesUntilMenu > 0, "$signature keeps AppDropdownMenu inside $context")
    }

    @Test
    fun every_field_option_menu_uses_its_field_as_the_caller() {
        assertMenuInsideContext(
            path = "shared/src/commonMain/kotlin/org/example/project/ui/SearchWindow.kt",
            signature = "internal fun OptionSearchMenu(",
            context = "FieldDropdownMenuContext(rightClick = rightClick)",
        )
        // Anomaly 2026-12-10: a day field's and the resilience values' drop-downs are Search windows — an OptionSearchMenu,
        // whose field is its caller (above).
        for (signature in listOf("internal fun DayField(", "internal fun QuotaResilienceEditor(")) {
            val body = functionBody("shared/src/commonMain/kotlin/org/example/project/ui/QuotaEditors.kt", signature)
            assertTrue(body.any { "OptionSearchMenu(" in it } && body.none { "AppDropdownMenu(" in it }, "$signature opens an OptionSearchMenu")
        }
    }
}
