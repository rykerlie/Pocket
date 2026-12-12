package com.phoneuse.ui.chat

import com.phoneuse.chat.DeveloperDiagnostic

/** Full selected diagnostic text; deliberately does not clip or cap entries before display/copy. */
internal fun diagnosticLines(entries: List<DeveloperDiagnostic>, verbatim: Boolean): List<String> =
    entries.map { entry -> if (verbatim) entry.verbatim ?: entry.summary else entry.summary }

internal fun diagnosticCopyText(entries: List<DeveloperDiagnostic>, verbatim: Boolean): String =
    diagnosticLines(entries, verbatim).joinToString("\n\n")
