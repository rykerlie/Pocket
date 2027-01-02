package com.phoneuse.shizuku

import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibilityRuntimeHealthTest {
    @Test fun detectsTheComponentInTheFrameworkBoundServicesSectionOnly() {
        val component = "com.phoneuse/com.phoneuse.service.PhoneUseAccessibilityService"
        val bound = """
            User state[0]:
              mEnabledServices={com.phoneuse/com.phoneuse.service.PhoneUseAccessibilityService}
              Bound services:
                Service[label=OpenPhoneUse, id=com.phoneuse/.PhoneUseAccessibilityService]
              Other services:
                com.other/.OtherService
        """.trimIndent()
        val enabledButNotBound = """
            User state[0]:
              Bound services:
              Enabled services:
                Service[label=OpenPhoneUse, id=com.phoneuse/com.phoneuse.service.PhoneUseAccessibilityService]
        """.trimIndent()
        assertEquals(AccessibilityRuntimeHealth.HEALTHY, AccessibilityRuntimeHealth.fromAccessibilityDump(bound, component))
        assertEquals(AccessibilityRuntimeHealth.UNHEALTHY, AccessibilityRuntimeHealth.fromAccessibilityDump(enabledButNotBound, component))
        assertEquals(AccessibilityRuntimeHealth.UNKNOWN, AccessibilityRuntimeHealth.fromAccessibilityDump("not a dumpsys result", component))
    }

    @Test fun liveHealthProbeTakesPrecedenceOverPotentiallyStaleFrameworkListing() {
        assertEquals(
            AccessibilityRuntimeHealth.UNHEALTHY,
            AccessibilityRuntimeHealth.fromSources(AccessibilityRuntimeHealth.UNHEALTHY, AccessibilityRuntimeHealth.HEALTHY),
        )
        assertEquals(
            AccessibilityRuntimeHealth.HEALTHY,
            AccessibilityRuntimeHealth.fromSources(AccessibilityRuntimeHealth.HEALTHY, AccessibilityRuntimeHealth.UNHEALTHY),
        )
        assertEquals(
            AccessibilityRuntimeHealth.UNHEALTHY,
            AccessibilityRuntimeHealth.fromSources(AccessibilityRuntimeHealth.UNKNOWN, AccessibilityRuntimeHealth.UNHEALTHY),
        )
    }

    @Test fun acceptsOnlyAnExplicitHealthProbeResult() {
        assertEquals(AccessibilityRuntimeHealth.HEALTHY, AccessibilityRuntimeHealth.fromShell("Result: Bundle[{healthy=true}]", 0))
        assertEquals(AccessibilityRuntimeHealth.UNHEALTHY, AccessibilityRuntimeHealth.fromShell("Result: Bundle[{healthy=false}]", 0))
        assertEquals(AccessibilityRuntimeHealth.UNKNOWN, AccessibilityRuntimeHealth.fromShell("Permission denied", 1))
        assertEquals(AccessibilityRuntimeHealth.UNKNOWN, AccessibilityRuntimeHealth.fromShell("", 0))
        assertEquals(AccessibilityRuntimeHealth.UNKNOWN, AccessibilityRuntimeHealth.fromShell("not-healthy=true-ish", 0))
    }
}
