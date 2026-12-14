package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import kotlin.math.ceil

/** Geometry for the screenshot grid. Cells are based on the actual captured display, not a guessed phone model. */
data class ScreenGrid(val region: Bounds, val columns: Int, val rows: Int) {
    init {
        require(region.right > region.left && region.bottom > region.top)
        require(columns in 1..8 && rows in 1..20)
    }

    fun cellBounds(label: String): Bounds {
        val (column, row) = parseCell(label, columns, rows)
        val width = region.right - region.left
        val height = region.bottom - region.top
        return Bounds(
            region.left + width * column / columns,
            region.top + height * row / rows,
            region.left + width * (column + 1) / columns,
            region.top + height * (row + 1) / rows,
        )
    }

    fun center(label: String): Pair<Int, Int> = cellBounds(label).let { bounds ->
        (bounds.left + bounds.right) / 2 to (bounds.top + bounds.bottom) / 2
    }

    fun labels(): List<String> = buildList(columns * rows) {
        for (row in 1..rows) for (column in 0 until columns) add("${('A'.code + column).toChar()}$row")
    }

    fun refine(label: String): ScreenGrid = ScreenGrid(cellBounds(label), REFINEMENT_COLUMNS, REFINEMENT_ROWS)

    companion object {
        private const val TARGET_CELL_DP = 90.0
        const val REFINEMENT_COLUMNS = 3
        const val REFINEMENT_ROWS = 3

        /** Starts with cells near 90 dp, then clamps the count to keep labels readable on unusual displays. */
        fun full(width: Int, height: Int, density: Float): ScreenGrid {
            require(width > 0 && height > 0 && density > 0f)
            val widthDp = width / density
            val heightDp = height / density
            val columns = ceil(widthDp / TARGET_CELL_DP).toInt().coerceIn(3, 8)
            val rows = ceil(heightDp / TARGET_CELL_DP).toInt().coerceIn(6, 20)
            return ScreenGrid(Bounds(0, 0, width, height), columns, rows)
        }

        private fun parseCell(label: String, columns: Int, rows: Int): Pair<Int, Int> {
            val cell = label.trim().uppercase()
            require(cell.length in 2..3 && cell[0] in 'A'..('A' + columns - 1)) { "cell must be a column letter and row number" }
            val row = cell.drop(1).toIntOrNull()?.minus(1)
                ?: throw IllegalArgumentException("cell row must be a number")
            require(row in 0 until rows) { "cell row is outside the current grid" }
            return (cell[0] - 'A') to row
        }
    }
}
