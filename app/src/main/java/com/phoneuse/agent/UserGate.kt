package com.phoneuse.agent

import com.phoneuse.risk.RiskCategory

interface UserGate {
    companion object {
        /** A pending confirmation expires safely: the action is denied and the rest of the task may continue. */
        const val CONFIRM_TIMEOUT_MS = 2 * 60_000L
    }

    suspend fun confirm(category: RiskCategory, summary: String): Boolean
    suspend fun ask(question: String, options: List<String>): String

    /** Returns once the user presses the done button. */
    suspend fun handToUser(reason: String)
}
