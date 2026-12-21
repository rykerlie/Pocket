package com.phoneuse.agent

import com.phoneuse.risk.RiskCategory

/** Deletes and money movement always require approval; the setting can add approval for other risk categories. */
object ConfirmPolicy {
    val ALWAYS_CONFIRM: Set<RiskCategory> = setOf(RiskCategory.MONEY, RiskCategory.DELETE)

    /** Whether [category] asks the user under the selected setting. */
    fun asks(category: RiskCategory, confirmSend: Boolean): Boolean =
        category in ALWAYS_CONFIRM || confirmSend
}

/** Applies the delete/payment-only default and optional extra confirmation setting before routing a prompt. */
class ConfirmPolicyGate(
    private val inner: UserGate,
    private val claimed: Boolean = false,
    private val confirmSend: () -> Boolean,
) : UserGate {
    /** This gate for one call: [userAuthorized] is whether that call claimed user_authorized. */
    fun forClaim(userAuthorized: Boolean): ConfirmPolicyGate =
        if (userAuthorized == claimed) this else ConfirmPolicyGate(inner, userAuthorized, confirmSend)

    override suspend fun confirm(category: RiskCategory, summary: String): Boolean =
        if (ConfirmPolicy.asks(category, confirmSend())) inner.confirm(category, summary) else true

    override suspend fun ask(question: String, options: List<String>): String = inner.ask(question, options)

    override suspend fun handToUser(reason: String) = inner.handToUser(reason)
}
