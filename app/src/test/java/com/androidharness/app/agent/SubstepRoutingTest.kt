package com.androidharness.app.agent

import com.androidharness.app.llm.ProviderConfig
import com.androidharness.app.llm.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubstepRoutingTest {
    private val main = ProviderConfig("p1", "Main", ProviderType.OPENAI_COMPAT, "https://api.example.com", "big-model")
    private val cheap = main.copy(id = "p2", name = "Cheap", model = "small-model")

    @Test fun `off by default keeps the main model silently`() {
        assertEquals(SubstepRouting.Decision.Main(null), SubstepRouting.decide(false, "small-model", main, cheap, 2.0, 0.1))
        assertEquals(SubstepRouting.Decision.Main(null), SubstepRouting.decide(true, "", main, cheap, 2.0, 0.1))
    }

    @Test fun `a cheaper chosen model is used and named`() {
        val d = SubstepRouting.decide(true, "small-model", main, cheap, 2.0, 0.1)
        assertTrue(d is SubstepRouting.Decision.Use)
        assertTrue((d as SubstepRouting.Decision.Use).note.contains("small-model"))
    }

    @Test fun `a more expensive choice is refused with a visible note`() {
        val d = SubstepRouting.decide(true, "small-model", main, cheap, 0.1, 2.0) as SubstepRouting.Decision.Main
        assertTrue(d.note!!.contains("costs more"))
    }

    @Test fun `an unavailable choice falls back to the main model with a note`() {
        val d = SubstepRouting.decide(true, "gone-model", main, null, 2.0, null) as SubstepRouting.Decision.Main
        assertTrue(d.note!!.contains("unavailable"))
    }

    @Test fun `choosing the main model itself is a no-op`() {
        assertEquals(SubstepRouting.Decision.Main(null), SubstepRouting.decide(true, "big-model", main, main, 2.0, 2.0))
    }

    @Test fun `blended price needs both sides`() {
        assertNull(SubstepRouting.blendedPrice(null, 1.0))
        assertEquals(0.9 * 1.0 + 0.1 * 4.0, SubstepRouting.blendedPrice(1.0, 4.0)!!, 1e-9)
    }
}
