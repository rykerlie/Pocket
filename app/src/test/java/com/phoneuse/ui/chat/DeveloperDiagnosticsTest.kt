package com.phoneuse.ui.chat

import com.phoneuse.chat.DeveloperDiagnostic
import com.phoneuse.chat.DiagnosticKind
import org.junit.Assert.assertEquals
import org.junit.Test

class DeveloperDiagnosticsTest {
    @Test fun followLatestOnlyWhenReaderIsAtTheTail() {
        assertEquals(true, followsLatest(scrollValue = 970, maxScroll = 1_000))
        assertEquals(false, followsLatest(scrollValue = 600, maxScroll = 1_000))
    }

    @Test fun summaryAndVerbatimModesShowDifferentContent() {
        val entries = listOf(
            DeveloperDiagnostic("Tool call · tap", "AI TOOL CALL · tap\nArguments:\n{\"index\":4}", DiagnosticKind.TOOL_INPUT),
            DeveloperDiagnostic("Tool response · tap · returned · 37 chars", "TOOL RESPONSE · tap\n" + "complete output", DiagnosticKind.TOOL_OUTPUT),
        )
        assertEquals(listOf("Tool call · tap", "Tool response · tap · returned · 37 chars"), diagnosticLines(entries, false))
        assertEquals(listOf("AI TOOL CALL · tap\nArguments:\n{\"index\":4}", "TOOL RESPONSE · tap\ncomplete output"), diagnosticLines(entries, true))
    }

    @Test fun copyPayloadKeepsTheCompleteVerbatimLogWithoutTruncation() {
        val fullOutput = "screen response\n" + "x".repeat(20_000)
        val entries = listOf(DeveloperDiagnostic("Tool response · get_screen", "TOOL RESPONSE · get_screen\n$fullOutput", DiagnosticKind.TOOL_OUTPUT))
        assertEquals("[TOOL OUTPUT]\nTOOL RESPONSE · get_screen\n$fullOutput", diagnosticCopyText(entries, true))
    }
}
