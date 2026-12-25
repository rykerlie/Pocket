package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.UiElement
import com.phoneuse.screen.UiElementSource
import com.phoneuse.screen.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextOnlyElementAssemblerTest {
    private val screen = CompressedScreen("", emptyMap(), emptyMap(), "com.example", emptyMap(), 1080, 2400, 3f)

    private fun a11y(text: String, bounds: Bounds, clickable: Boolean = true) : UiElement {
        val node = UiNode(0, listOf(0), "android.widget.Button", text, null, null, null, bounds, clickable = clickable)
        return UiElement(-1, UiElementSource.A11Y, text, null, null, "Button", bounds, bounds,
            clickable, false, true, false, false, false, false, null, text.isBlank(), node)
    }

    @Test fun ocrIsMergedAsClickableIndexedTextAndDuplicateA11yWins() {
        val button = a11y("Settings", Bounds(100, 100, 400, 180))
        val result = TextOnlyElementAssembler.merge(
            listOf(button),
            listOf(
                OcrItem("Settings", Bounds(110, 105, 390, 175)),
                OcrItem("Custom canvas word", Bounds(500, 500, 800, 560)),
            ),
            screen,
        )
        assertEquals(2, result.size)
        assertEquals(UiElementSource.A11Y, result[0].source)
        val ocr = result[1]
        assertEquals(UiElementSource.OCR, ocr.source)
        assertEquals("Custom canvas word", ocr.text)
        assertEquals("Text", ocr.className)
        assertTrue(ocr.clickable)
        assertTrue(ocr.node.clickable)
        assertEquals(500, ocr.bounds.left)
    }

    @Test fun clickableEmptyAccessibilityNodeSurvivesAsIconWithParentContext() {
        val icon = a11y("", Bounds(800, 600, 900, 670))
            .copy(text = "[Icon button in row John Doe]", parentText = "John Doe", isIconOnly = true)
        val result = TextOnlyElementAssembler.merge(listOf(icon), emptyList(), screen)
        assertEquals(1, result.size)
        assertTrue(result.single().isIconOnly)
        assertEquals("John Doe", result.single().parentText)
    }

    @Test fun prioritizesActionableNodesBeforeCappingAtSixty() {
        val static = (0 until 70).map { i -> a11y("label$i", Bounds(0, i * 10, 10, i * 10 + 5), clickable = false) }
        val actionable = (0 until 5).map { i -> a11y("button$i", Bounds(0, 1000 + i * 10, 10, 1005 + i * 10)) }
        val result = TextOnlyElementAssembler.merge(static + actionable, emptyList(), screen)
        assertEquals(60, result.size)
        assertTrue(result.any { it.text == "button4" })
    }
}
