package com.androidharness.app.phone

import com.androidharness.app.agent.TaskPaused
import com.androidharness.app.tools.ToolFailure
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAgentDashboardTest {
    @Test fun formatsTokensCompactly() {
        assertEquals("0", PhoneAgentFormat.formatTokens(0))
        assertEquals("999", PhoneAgentFormat.formatTokens(999))
        assertEquals("1k", PhoneAgentFormat.formatTokens(1_000))
        assertEquals("1.5k", PhoneAgentFormat.formatTokens(1_500))
        assertEquals("2.35M", PhoneAgentFormat.formatTokens(2_345_678))
    }

    @Test fun formatsCostAndDuration() {
        assertEquals("$0.0000", PhoneAgentFormat.formatCost(0.0))
        assertEquals("<$0.0001", PhoneAgentFormat.formatCost(0.00001))
        assertEquals("$0.0123", PhoneAgentFormat.formatCost(0.01234))
        assertEquals("$1.23", PhoneAgentFormat.formatCost(1.234))
        assertEquals("0s", PhoneAgentFormat.formatDuration(500))
        assertEquals("1m 5s", PhoneAgentFormat.formatDuration(65_000))
    }

    @Test fun summarizesPhoneAction() {
        val args = buildJsonObject {
            put("action", "tap")
            put("element", 3)
            put("text", "hello")
        }
        val summary = PhoneAgentFormat.summarizeAction(args)
        assertTrue(summary.startsWith("tap · "))
        assertTrue(summary.contains("element=3"))
        assertTrue(summary.contains("text=hello"))
        assertEquals("replay", PhoneAgentFormat.summarizeAction(buildJsonObject { put("action", "replay") }))
    }

    @Test fun monitorRecordsSuccessAndFailureHistoryNewestFirst() {
        val before = PhoneAgentMonitor.state.value.actions.size
        PhoneAgentMonitor.recordAction("phone_action", "tap ok", true, "s1", null)
        PhoneAgentMonitor.recordAction("phone_action", "tap failed", false, "s1", "boom")
        val actions = PhoneAgentMonitor.state.value.actions
        assertTrue(actions.size >= before + 2)
        assertEquals("tap failed", actions[0].summary)
        assertEquals(PhoneActionOutcome.FAILURE, actions[0].outcome)
        assertEquals(PhoneActionOutcome.SUCCESS, actions[1].outcome)
        assertEquals("s1", PhoneAgentMonitor.state.value.sessionId)
    }

    @Test fun pauseAndEmergencyStopBlockPhoneTools() {
        try {
            PhoneAgentMonitor.clearEmergencyStop()
            PhoneAgentMonitor.clearPause()
            PhoneAgentMonitor.beforeTool("s1")
            PhoneAgentMonitor.requestPause()
            val paused = runCatching { PhoneAgentMonitor.beforeTool("s1") }.exceptionOrNull()
            assertTrue(paused is TaskPaused)
            PhoneAgentMonitor.requestEmergencyStop()
            val stopped = runCatching { PhoneAgentMonitor.beforeTool("s1") }.exceptionOrNull()
            assertTrue(stopped is ToolFailure)
        } finally {
            PhoneAgentMonitor.clearEmergencyStop()
            PhoneAgentMonitor.clearPause()
        }
    }
}
