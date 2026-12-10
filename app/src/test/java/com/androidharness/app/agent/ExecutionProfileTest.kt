package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionProfileTest {

    @Test fun `balanced is the default and unknown values fall back to it`() {
        assertEquals(ExecutionProfile.BALANCED, ExecutionProfile.DEFAULT)
        assertEquals(ExecutionProfile.BALANCED, ExecutionProfile.parse(null))
        assertEquals(ExecutionProfile.BALANCED, ExecutionProfile.parse("TURBO"))
        assertEquals(ExecutionProfile.ECONOMY, ExecutionProfile.parse("ECONOMY"))
    }

    @Test fun `automatic budget follows the profile and never raises the model window`() {
        assertEquals(32_768, ExecutionProfiles.contextLimit(1_000_000, ExecutionProfile.ECONOMY, 0))
        assertEquals(131_072, ExecutionProfiles.contextLimit(1_000_000, ExecutionProfile.BALANCED, 0))
        assertEquals(1_000_000, ExecutionProfiles.contextLimit(1_000_000, ExecutionProfile.PERFORMANCE, 0))
        // A 64K model stays at 64K even when the budget is larger.
        assertEquals(64_000, ExecutionProfiles.contextLimit(64_000, ExecutionProfile.BALANCED, 0))
        assertEquals(64_000, ExecutionProfiles.contextLimit(64_000, ExecutionProfile.PERFORMANCE, 131_072))
    }

    @Test fun `explicit budget wins over the profile and is floored`() {
        assertEquals(16_384, ExecutionProfiles.contextLimit(1_000_000, ExecutionProfile.PERFORMANCE, 16_384))
        assertEquals(ExecutionProfiles.MIN_CONTEXT_BUDGET, ExecutionProfiles.contextLimit(1_000_000, ExecutionProfile.BALANCED, 100))
        for (choice in ExecutionProfiles.CONTEXT_BUDGET_CHOICES.filter { it > 0 }) {
            assertEquals(choice, ExecutionProfiles.contextLimit(2_000_000, ExecutionProfile.ECONOMY, choice))
        }
    }

    @Test fun `economy caps reasoning and the others leave it alone`() {
        assertEquals(ThinkingLevel.LOW, ExecutionProfiles.thinking(ThinkingLevel.HIGH, ExecutionProfile.ECONOMY))
        assertEquals(ThinkingLevel.OFF, ExecutionProfiles.thinking(ThinkingLevel.OFF, ExecutionProfile.ECONOMY))
        assertEquals(ThinkingLevel.MAX, ExecutionProfiles.thinking(ThinkingLevel.MAX, ExecutionProfile.BALANCED))
        assertEquals(ThinkingLevel.MAX, ExecutionProfiles.thinking(ThinkingLevel.MAX, ExecutionProfile.PERFORMANCE))
    }

    @Test fun `task request limit prefers the task's own`() {
        assertEquals(60, ExecutionProfiles.taskRequests(0, ExecutionProfile.ECONOMY))
        assertEquals(0, ExecutionProfiles.taskRequests(0, ExecutionProfile.BALANCED))
        assertEquals(10, ExecutionProfiles.taskRequests(10, ExecutionProfile.BALANCED))
    }

    @Test fun `lite tools keep the investigate edit verify loop`() {
        for (name in listOf("read_file", "grep", "edit_file", "shell", "todo_write", "read_tool_output", "read_logcat", "git_diff")) {
            assertTrue(name, name in ExecutionProfiles.LITE_TOOLS)
        }
        assertTrue(ExecutionProfiles.policy(ExecutionProfile.ECONOMY).liteTools)
        assertTrue(!ExecutionProfiles.policy(ExecutionProfile.BALANCED).liteTools)
    }

    @Test fun `every profile keeps the stored transcript and only trims the model copy`() {
        val big = "x".repeat(60_000)
        val history = listOf(ChatMessage(role = Role.USER, text = "go"),
            ChatMessage(role = Role.TOOL, text = big, toolCallId = "t1", toolName = "shell"))
        for (profile in ExecutionProfile.entries) {
            val out = ContextHygiene.shrinkToolResults(history, ExecutionProfiles.policy(profile).hygiene)
            assertEquals(big, history[1].text)
            val cap = ExecutionProfiles.policy(profile).hygiene.freshMaxChars
            if (cap > 0) assertTrue(profile.name, out[1].text.length < cap + 500) else assertEquals(big, out[1].text)
        }
    }
}
