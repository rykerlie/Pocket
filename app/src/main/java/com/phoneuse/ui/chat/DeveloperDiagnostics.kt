package com.phoneuse.ui.chat

import com.phoneuse.chat.DeveloperDiagnostic
import com.phoneuse.chat.DiagnosticKind

/** Full selected diagnostic text; deliberately does not clip or cap entries before display/copy. */
internal fun diagnosticLines(entries: List<DeveloperDiagnostic>, verbatim: Boolean): List<String> =
    entries.map { entry -> if (verbatim) entry.verbatim ?: entry.summary else entry.summary }

internal fun diagnosticCopyText(entries: List<DeveloperDiagnostic>, verbatim: Boolean): String {
    val lines = diagnosticLines(entries, verbatim)
    return entries.mapIndexed { index, entry ->
        "[${diagnosticKindLabel(entry.kind)}]\n${lines[index]}"
    }.joinToString("\n\n")
}

internal fun followsLatest(scrollValue: Int, maxScroll: Int, thresholdPx: Int = 36): Boolean =
    maxScroll - scrollValue <= thresholdPx

internal fun diagnosticKindLabel(kind: DiagnosticKind): String = when (kind) {
    DiagnosticKind.AI_OUTPUT -> "AI OUTPUT"
    DiagnosticKind.TOOL_INPUT -> "TOOL INPUT"
    DiagnosticKind.TOOL_OUTPUT -> "TOOL OUTPUT"
    DiagnosticKind.METRICS -> "TIMING / METRICS"
}
