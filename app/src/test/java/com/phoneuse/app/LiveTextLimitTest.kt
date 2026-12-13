package com.phoneuse.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTextLimitTest {
    @Test fun appendKeepsFullTextUnderCap() {
        val result = LiveTextLimit.append("hello", " world", maxChars = 20)
        assertEquals("hello world", result.text)
        assertFalse(result.truncated)
    }

    @Test fun appendStopsAtCapAndFlagsTruncation() {
        val result = LiveTextLimit.append("abc", "defgh", maxChars = 6)
        assertEquals("abcdef", result.text)
        assertTrue(result.truncated)
    }

    @Test fun appendDoesNotSplitSurrogatePair() {
        val result = LiveTextLimit.append("a", "😀b", maxChars = 2)
        assertEquals("a", result.text)
        assertTrue(result.truncated)
    }
}
