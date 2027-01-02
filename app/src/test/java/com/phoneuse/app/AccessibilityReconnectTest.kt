package com.phoneuse.app

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityReconnectTest {
    @Test fun succeedsWhenServiceReturnsWithinRecoveryWindow() = runBlocking {
        val connected = MutableStateFlow(false)
        val reconnect = launch {
            delay(20)
            connected.value = true
        }
        assertTrue(awaitAccessibilityReconnect(connected, 1_000))
        reconnect.join()
    }

    @Test fun returnsFalseWhenServiceDoesNotReturnInTime() = runBlocking {
        assertFalse(awaitAccessibilityReconnect(MutableStateFlow(false), 20))
    }
}
