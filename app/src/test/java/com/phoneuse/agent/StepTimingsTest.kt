package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class StepTimingsTest {
    @Test fun formatsModelAndToolTimes() {
        val t = StepTimings(
            step = 3, modelMs = 2140, firstByteMs = 310, firstOutputMs = 1650, inputTokens = 8123, inputChars = 23000,
            tools = listOf("tap"), toolMs = 820, settleMs = 410, settle = "quiet", readMs = 95, screenChars = 3412,
        )
        assertEquals(
            "Step 3 · model 2140ms · first response event 310ms · first model output 1650ms · input 8123 tokens / 23000 chars · tools tap 820ms · UI settle 410ms (quiet) · screen read 95ms · screen text 3412 chars",
            t.format(),
        )
    }

    @Test fun formatsAnswerOnlyStepWithoutToolPart() {
        val t = StepTimings(step = 1, modelMs = 900, inputChars = 5000)
        assertEquals("Step 1 · model 900ms · input 5000 chars", t.format())
    }

    @Test fun formatsSeveralToolsAndUnknownSettle() {
        val t = StepTimings(step = 2, modelMs = 1, tools = listOf("get_screen", "finish"), toolMs = 40, readMs = 30, screenChars = 10)
        assertEquals("Step 2 · model 1ms · input 0 chars · tools get_screen + finish 40ms · UI settle 0ms · screen read 30ms · screen text 10 chars", t.format())
    }

    @Test fun toolClockAccumulatesAndResets() {
        val c = ToolClock()
        c.settled(200, "no_change")
        c.settled(100, null)
        c.read(30, 1200)
        c.read(20, 900)
        assertEquals(300, c.settleMs)
        assertEquals("no_change", c.settle)
        assertEquals(50, c.readMs)
        assertEquals(900, c.screenChars)
        c.reset()
        assertEquals(0, c.settleMs)
        assertEquals(null, c.settle)
        assertEquals(0, c.screenChars)
    }
}
