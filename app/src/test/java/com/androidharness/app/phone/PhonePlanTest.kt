package com.androidharness.app.phone

import org.junit.Assert.*
import org.junit.Test

class PhonePlanTest {
    @Test fun transitionChain() {
        val plan = PhonePlan.parse("app.demo", "start>detail>done")!!
        assertEquals(listOf("start" to "detail", "detail" to "done"), plan.steps)
    }
    @Test fun rejectUnsafePlans() {
        for (route in listOf("a", "a>a", "a>b>a", "a>1,2", "a>b\nc", "a>", (1..14).joinToString(">") { "a$it" }))
            assertNull(PhonePlan.parse("app.demo", route))
        assertNull(PhonePlan.parse("app.demo,app.other", "a>b"))
        assertNull(PhonePlan.parse("", ""))
        assertNull(PhonePlan.parse("app.*", ""))
    }
    @Test fun interruptionRequiresFreshTarget() {
        val scope = PhonePlan.parse("app.demo, app.other", "")!!
        assertTrue(scope.permits("app.demo", "app.demo", false))
        assertFalse(scope.permits("app.demo", "app.demo", true))
        assertFalse(scope.permits("app.other", "app.demo", false))
        assertFalse(scope.permits("app.call", "app.call", false))
        assertFalse(scope.permits(null, null, false))
    }
}
