package com.dshaness.coursetable.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PrimaryTabGeometryTest {
    @Test fun touchesOutsideBarStayOnFirstOrLastTab() {
        assertEquals(0f, PrimaryTabGeometry.positionAt(-80f, 400f, 4), 0.001f)
        assertEquals(3f, PrimaryTabGeometry.positionAt(700f, 400f, 4), 0.001f)
        assertEquals(3, PrimaryTabGeometry.nearest(25f, 4))
        assertEquals(0, PrimaryTabGeometry.nearest(-20f, 4))
    }
    @Test fun dragBetweenCentersDrivesContinuousPageAndSnapDestination() {
        assertEquals(1.25f, PrimaryTabGeometry.positionAt(175f, 400f, 4), 0.001f)
        assertEquals(1, PrimaryTabGeometry.nearest(1.49f, 4))
        assertEquals(2, PrimaryTabGeometry.nearest(1.51f, 4))
        assertEquals(175f, PrimaryTabGeometry.centerAt(1.25f, 400f, 4), 0.001f)
    }
    @Test fun rtlReversesPhysicalDirectionWithoutChangingLogicalTabOrder() {
        assertEquals(0f, PrimaryTabGeometry.positionAt(350f, 400f, 4, true), 0.001f)
        assertEquals(3f, PrimaryTabGeometry.positionAt(50f, 400f, 4, true), 0.001f)
        assertEquals(275f, PrimaryTabGeometry.centerAt(0.75f, 400f, 4, true), 0.001f)
    }
    @Test fun initialMeasurementAndSingleTabCannotGenerateInvalidScroll() {
        assertEquals(0f, PrimaryTabGeometry.positionAt(50f, 0f, 4), 0f)
        assertEquals(0f, PrimaryTabGeometry.positionAt(Float.NaN, 400f, 4), 0f)
        assertEquals(0, PrimaryTabGeometry.nearest(Float.NaN, 4))
        assertEquals(0f, PrimaryTabGeometry.positionAt(300f, 400f, 1), 0f)
    }

    @Test fun shortFlickAdvancesButSlowDragReturnsToNearestPage() {
        assertEquals(2, PrimaryTabGeometry.swipeTarget(1.08f, 1.2f, 4))
        assertEquals(0, PrimaryTabGeometry.swipeTarget(0.92f, -1.2f, 4))
        assertEquals(1, PrimaryTabGeometry.swipeTarget(1.08f, 0.2f, 4))
        assertEquals(3, PrimaryTabGeometry.swipeTarget(3f, 2f, 4))
        assertEquals(0, PrimaryTabGeometry.swipeTarget(0f, -2f, 4))
    }
}
