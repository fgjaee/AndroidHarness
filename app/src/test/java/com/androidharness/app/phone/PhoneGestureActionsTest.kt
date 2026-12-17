package com.androidharness.app.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneGestureActionsTest {
    @Test fun zoomIntentMapsToPhysicalPinch() {
        assertEquals("pinch_out", normalizePhoneAction("zoom_in"))
        assertEquals("pinch_in", normalizePhoneAction("zoom_out"))
        assertEquals("pinch_out", normalizePhoneAction("pinch_out"))
        assertEquals("pinch_in", normalizePhoneAction("pinch_in"))
        assertEquals("rotate", normalizePhoneAction("rotate"))
    }
}
