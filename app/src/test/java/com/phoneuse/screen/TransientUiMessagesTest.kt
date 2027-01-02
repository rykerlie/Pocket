package com.phoneuse.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransientUiMessagesTest {
    @Test fun capturesOnlyRecentMessagesForTheObservedAppAndDeduplicatesToastRepeats() {
        val messages = TransientUiMessages(ttlMs = 2_000, maxEntries = 3)
        assertFalse(messages.add(null, "ignored", 10_000))
        assertTrue(messages.add("com.android.settings", "Connect to a Wi-Fi network", 10_000))
        assertFalse(messages.add("com.android.settings", "Connect to a Wi-Fi network", 10_500))
        assertTrue(messages.add("com.other", "Different app", 10_600))
        assertEquals(listOf("Connect to a Wi-Fi network"), messages.recent("com.android.settings", 11_000))
        assertEquals(emptyList<String>(), messages.recent("com.android.settings", 13_001))
    }

    @Test fun compressorIncludesTransientMessagesAlongsideTheScreen() {
        val snap = ScreenSnapshot(
            packageName = "com.android.settings",
            displayWidth = 1080,
            displayHeight = 2400,
            roots = emptyList(),
            transientMessages = listOf("Connect to a Wi-Fi network"),
        )
        val screen = TreeCompressor.compress(snap)
        assertTrue(screen.text, screen.text.contains("Recent transient app messages (may disappear quickly)"))
        assertTrue(screen.text, screen.text.contains("Connect to a Wi-Fi network"))
        assertEquals(listOf("Connect to a Wi-Fi network"), screen.transientMessages)
    }
}
