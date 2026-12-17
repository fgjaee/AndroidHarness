package com.androidharness.app.phone.upstream.service

import org.junit.Assert.*
import org.junit.Test

class EdgeGuardTest {
    @Test fun twoContactsMoveTogetherOnFoldable() {
        val plan = EdgeGuard.Edges(1840, 2200, 45, 35, 50).twoFingerSwipe(920, 1400, 920, 600)!!
        assertEquals(-800, plan.y2 - plan.y1)
        assertEquals(0, plan.x2 - plan.x1)
        assertEquals(2 * plan.halfSpacing, plan.starts[1].first - plan.starts[0].first)
    }

    @Test fun rotationFitsDisplayAndRejectsInvalid() {
        val edges = EdgeGuard.Edges(1080, 2400, 40, 50, 60)
        val plan = edges.rotate(10, 20, 90)!!
        assertTrue(plan.cx - plan.radius >= 40)
        assertTrue(plan.cy - plan.radius >= 50)
        assertTrue(plan.cx + plan.radius < 1080 - 40)
        assertNull(edges.rotate(200, 200, 181))
    }

    @Test fun pinchInContractsContacts() {
        val (a,b) = EdgeGuard.pinch(540, 1000, false, 1080, 2400, 40, 50, 60)
        assertTrue(b.x2-a.x2 < b.x1-a.x1)
        assertEquals(a.x2-a.x1, b.x1-b.x2)
        assertEquals(a.y1, a.y2)
        assertEquals(b.y1, b.y2)
    }

    @Test fun pinchOutSeparatesContacts() {
        val (a,b) = EdgeGuard.pinch(540, 1000, true, 1080, 2400, 40, 50, 60)
        assertTrue(b.x2-a.x2 > b.x1-a.x1)
    }
}
