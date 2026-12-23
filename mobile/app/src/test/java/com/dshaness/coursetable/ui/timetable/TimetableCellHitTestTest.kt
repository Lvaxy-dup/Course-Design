package com.dshaness.coursetable.ui.timetable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimetableCellHitTestTest {
    @Test fun cellBoundariesBelongToTheNextDayAndPeriod() {
        assertEquals(TimetableCellHitTest.Cell(1, 1), hit(0f, 0f))
        assertEquals(TimetableCellHitTest.Cell(2, 2), hit(100f, 80f))
        assertEquals(TimetableCellHitTest.Cell(7, 12), hit(699.9f, 959.9f))
        assertNull(hit(700f, 10f))
        assertNull(hit(10f, 960f))
    }

    @Test fun manualWidthsAndSparsePeriodsUseActualGridCoordinates() {
        assertEquals(TimetableCellHitTest.Cell(4, 5), TimetableCellHitTest.cellAt(450f, 160f, 840f, 320f, 7, listOf(1, 3, 5, 7), false))
    }

    @Test fun rtlMirrorsWeekdaysWithoutReversingPeriods() {
        assertEquals(TimetableCellHitTest.Cell(7, 2), hit(20f, 90f, rtl = true))
        assertEquals(TimetableCellHitTest.Cell(1, 2), hit(680f, 90f, rtl = true))
    }

    @Test fun invalidAndOutsideCoordinatesDoNotCreateCourses() {
        assertNull(hit(-0.1f, 0f))
        assertNull(hit(0f, -0.1f))
        assertNull(hit(Float.NaN, 10f))
        assertNull(TimetableCellHitTest.cellAt(0f, 0f, 0f, 960f, 7, (1..12).toList(), false))
        assertNull(TimetableCellHitTest.cellAt(0f, 0f, 700f, 960f, 7, emptyList(), false))
    }

    private fun hit(x: Float, y: Float, rtl: Boolean = false) =
        TimetableCellHitTest.cellAt(x, y, 700f, 960f, 7, (1..12).toList(), rtl)
}
