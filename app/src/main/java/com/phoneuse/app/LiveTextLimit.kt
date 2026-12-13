package com.phoneuse.app

/** Bounded live preview of an assistant reply. The stored final reply is not subject to this limit. */
object LiveTextLimit {
    const val MAX_CHARS = 64_000

    data class AppendResult(val text: String, val truncated: Boolean)

    /** Appends as much as fits, never leaving a dangling high surrogate at the cut. */
    fun append(current: String, delta: String, maxChars: Int = MAX_CHARS): AppendResult {
        require(maxChars >= 0)
        val available = (maxChars - current.length).coerceAtLeast(0)
        var kept = delta.take(available)
        if (kept.lastOrNull()?.isHighSurrogate() == true) kept = kept.dropLast(1)
        return AppendResult(current + kept, kept.length < delta.length)
    }
}
