package com.phoneuse.agent

import com.phoneuse.risk.RiskCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmPolicyGateTest {
    @Test
    fun onlyDeleteAndMoneyAreMandatoryByDefault() {
        assertTrue(ConfirmPolicy.asks(RiskCategory.DELETE, confirmSend = false))
        assertTrue(ConfirmPolicy.asks(RiskCategory.MONEY, confirmSend = false))
        assertFalse(ConfirmPolicy.asks(RiskCategory.SEND, confirmSend = false))
        assertFalse(ConfirmPolicy.asks(RiskCategory.CHANGE, confirmSend = false))
        assertFalse(ConfirmPolicy.asks(RiskCategory.SECURITY, confirmSend = false))
    }

    @Test
    fun optionalSettingAddsApprovalForOtherRiskCategories() {
        RiskCategory.entries.filterNot { it in ConfirmPolicy.ALWAYS_CONFIRM }.forEach { category ->
            assertTrue("$category should be covered when the setting is enabled", ConfirmPolicy.asks(category, confirmSend = true))
        }
    }
}
