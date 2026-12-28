package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.example.project.claudelogs.ClaudeLogArchive
import org.example.project.claudelogs.ClaudeLogFile
import org.example.project.claudelogs.ClaudeLogKind
import org.example.project.claudelogs.ClaudeLogParser
import org.example.project.claudelogs.foldedTurns

/** Anomaly 2026-12-28: what Claude Code or its desktop app wrote in the middle of a turn was listed as a prompt. */
class ClaudeLogFalsePromptsTest {
    private val summary = "This session is being continued from a previous conversation that ran out of context. The summary below"
    private val event = "<system-reminder>a</system-reminder>\\n<system-reminder>b</system-reminder>\\n\\n<side-sessions-event>None works now"
    private val goOn = "I hit my usage limit while you were working, but it has reset now. Please continue from where you left off."
    private val ended = """{"type":"system","subtype":"turn_duration","durationMs":1}"""

    private fun user(text: String, second: Int, extra: String = "") =
        """{"type":"user","message":{"role":"user","content":"$text"}$extra,"timestamp":"2026-12-28T00:00:%02d.000Z"}""".format(second)

    private fun said(text: String, second: Int) =
        """{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"$text"}]},"timestamp":"2026-12-28T00:00:%02d.000Z"}""".format(second)

    private fun session(vararg lines: String) =
        ClaudeLogParser(ClaudeLogFile("/p/s.jsonl", "p", 0, 0)).apply { lines.forEach(::accept) }.build()

    private val log =
        session(
            user("one", 1, ""","origin":{"kind":"human"}"""), said("a", 2),
            user(summary, 3, ""","isCompactSummary":true"""), said("b", 4),
            user(event, 5), said("c", 6),
            user(goOn, 7), said("done", 8), ended,
        )

    private val kindsRead = listOf(ClaudeLogKind.Prompt, ClaudeLogKind.Reasoning, ClaudeLogKind.Answer)

    @Test
    fun whatTheHostWroteInATurnIsAPartOfItsChain() {
        val read = foldedTurns(log.entries)
        assertEquals(kindsRead, read.map { it.kind })
        assertEquals("done", read.last().text)
        assertEquals("one", read.last().replyTo)
    }

    @Test
    fun whatAnOlderBuildArchivedAsPromptsReadsRightAndIsNotDoubled() {
        val hostWritten = setOf(2, 4, 6)
        val old = ClaudeLogArchive.records(listOf(log)).map { if (it.ordinal in hostWritten) it.copy(kind = ClaudeLogKind.Prompt) else it }
        // Read again after its first line was cut: every id moved, only the instants and the kinds tell the entries.
        val again = ClaudeLogArchive.records(listOf(log)).drop(1).map { it.copy(entryId = "${it.entryId}-moved", ordinal = it.ordinal - 1) }
        val kept = ClaudeLogArchive.merge(old, again)
        assertEquals(old.size, kept.size)
        assertEquals(kindsRead, foldedTurns(ClaudeLogArchive.sessions(kept).single().entries).map { it.kind })
    }

    @Test
    fun aPromptAfterRemindersAndOneAnotherSessionGaveStayPrompts() {
        val read =
            session(
                user("Background (from the session that started this one): fix it", 1, ""","hostSaysNotTyped":true"""), said("ok", 2),
                user("<system-reminder>a</system-reminder>\\n\\nYes, stop it", 3, ""","origin":{"kind":"human"}"""), said("stopped", 4),
            )
        assertEquals(2, read.entries.count { it.kind == ClaudeLogKind.Prompt })
    }

    @Test
    fun aSummaryMadeAfterTheTurnEndedLeavesItsAnswer() {
        val read = session(user("one", 1), said("done", 2), ended, user(summary, 3, ""","isCompactSummary":true"""))
        assertFalse(read.working)
        assertEquals("done", foldedTurns(read.entries, read.working).last().text)
    }
}
