package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ScreenGridTest {
    @Test fun choosesReadableDensityAwareBaseGrid() {
        val grid = ScreenGrid.full(width = 1080, height = 2400, density = 3f)
        assertEquals(4, grid.columns)
        assertEquals(9, grid.rows)
        assertEquals(Bounds(270, 266, 540, 533), grid.cellBounds("B2"))
        assertEquals(36, grid.labels().size)
        assertEquals("D9", grid.labels().last())
    }

    @Test fun cellCenterUsesCapturedDisplayPixels() {
        val grid = ScreenGrid(Bounds(100, 200, 500, 800), columns = 4, rows = 6)
        assertEquals(150 to 250, grid.center("A1"))
        assertEquals(450 to 750, grid.center("D6"))
    }

    @Test fun refinementSubdividesOnlySelectedCell() {
        val grid = ScreenGrid(Bounds(0, 0, 800, 1200), columns = 4, rows = 6).refine("C4")
        assertEquals(Bounds(400, 600, 600, 800), grid.region)
        assertEquals(3, grid.columns)
        assertEquals(3, grid.rows)
        assertEquals(433 to 633, grid.center("A1"))
    }

    @Test fun invalidCellLabelsAreRejected() {
        val grid = ScreenGrid(Bounds(0, 0, 100, 100), columns = 3, rows = 3)
        assertThrows(IllegalArgumentException::class.java) { grid.cellBounds("D1") }
        assertThrows(IllegalArgumentException::class.java) { grid.cellBounds("A4") }
        assertThrows(IllegalArgumentException::class.java) { grid.cellBounds("A") }
    }
}
