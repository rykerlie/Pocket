package com.phoneuse.ui.chat

import com.phoneuse.chat.DeveloperDiagnostic
import org.junit.Assert.assertEquals
import org.junit.Test

class DeveloperDiagnosticsTest {
    @Test fun summaryAndVerbatimModesShowDifferentContent() {
        val entries = listOf(
            DeveloperDiagnostic("Tool call · tap", "AI TOOL CALL · tap\nArguments:\n{\"index\":4}"),
            DeveloperDiagnostic("Tool response · tap · returned · 37 chars", "TOOL RESPONSE · tap\n" + "complete output"),
        )
        assertEquals(listOf("Tool call · tap", "Tool response · tap · returned · 37 chars"), diagnosticLines(entries, false))
        assertEquals(listOf("AI TOOL CALL · tap\nArguments:\n{\"index\":4}", "TOOL RESPONSE · tap\ncomplete output"), diagnosticLines(entries, true))
    }

    @Test fun copyPayloadKeepsTheCompleteVerbatimLogWithoutTruncation() {
        val fullOutput = "screen response\n" + "x".repeat(20_000)
        val entries = listOf(DeveloperDiagnostic("Tool response · get_screen", "TOOL RESPONSE · get_screen\n$fullOutput"))
        assertEquals("TOOL RESPONSE · get_screen\n$fullOutput", diagnosticCopyText(entries, true))
    }
}
