package com.phoneuse.app

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Waits briefly for a temporarily unbound accessibility service to reconnect. */
internal suspend fun awaitAccessibilityReconnect(connected: StateFlow<Boolean>, timeoutMs: Long): Boolean =
    withTimeoutOrNull(timeoutMs) {
        connected.first { it }
        true
    } ?: false
