package com.phoneuse.screen

/** Short-lived accessibility announcements, such as a Toast or validation error, kept long enough for the agent to read. */
internal class TransientUiMessages(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private data class Entry(val packageName: String, val text: String, val atMs: Long)
    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun add(packageName: String?, text: CharSequence?, nowMs: Long): Boolean {
        val pkg = packageName?.trim().orEmpty()
        val clean = text?.toString()?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (pkg.isBlank() || clean.length < 2) return false
        prune(nowMs)
        if (entries.lastOrNull()?.let { it.packageName == pkg && it.text == clean && nowMs - it.atMs < DEDUPE_MS } == true) return false
        entries.addLast(Entry(pkg, clean.take(MAX_CHARS), nowMs))
        while (entries.size > maxEntries) entries.removeFirst()
        return true
    }

    @Synchronized
    fun recent(packageName: String?, nowMs: Long): List<String> {
        prune(nowMs)
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isBlank()) return emptyList()
        return entries.filter { it.packageName == pkg }.map { it.text }
    }

    @Synchronized
    private fun prune(nowMs: Long) {
        while (entries.isNotEmpty() && nowMs - entries.first().atMs > ttlMs) entries.removeFirst()
    }

    companion object {
        const val DEFAULT_TTL_MS = 10_000L
        const val DEFAULT_MAX_ENTRIES = 12
        private const val DEDUPE_MS = 800L
        private const val MAX_CHARS = 240
    }
}
