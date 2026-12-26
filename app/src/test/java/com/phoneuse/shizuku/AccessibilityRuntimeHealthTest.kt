package com.phoneuse.shizuku

import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibilityRuntimeHealthTest {
    @Test fun acceptsOnlyAnExplicitHealthProbeResult() {
        assertEquals(AccessibilityRuntimeHealth.HEALTHY, AccessibilityRuntimeHealth.fromShell("Result: Bundle[{healthy=true}]", 0))
        assertEquals(AccessibilityRuntimeHealth.UNHEALTHY, AccessibilityRuntimeHealth.fromShell("Result: Bundle[{healthy=false}]", 0))
        assertEquals(AccessibilityRuntimeHealth.UNKNOWN, AccessibilityRuntimeHealth.fromShell("Permission denied", 1))
        assertEquals(AccessibilityRuntimeHealth.UNKNOWN, AccessibilityRuntimeHealth.fromShell("", 0))
        assertEquals(AccessibilityRuntimeHealth.UNKNOWN, AccessibilityRuntimeHealth.fromShell("not-healthy=true-ish", 0))
    }
}
