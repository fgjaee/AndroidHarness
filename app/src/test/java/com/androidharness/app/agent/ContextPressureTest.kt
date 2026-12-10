package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import com.androidharness.app.core.ToolCallData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextPressureTest {
    private val base = ExecutionProfiles.policy(ExecutionProfile.BALANCED).hygiene

    private fun round(i: Int, name: String, output: String): List<ChatMessage> = listOf(
        ChatMessage(role = Role.ASSISTANT, text = "", toolCalls = listOf(ToolCallData("c$i", name, "{}"))),
        ChatMessage(role = Role.TOOL, text = output, toolCallId = "c$i", toolName = name),
    )

    @Test fun `policy tightens past the tier and never loosens the base`() {
        assertEquals(base, ContextPressure.policyFor(base, 50_000, 100_000))
        val tight = ContextPressure.policyFor(base, 70_000, 100_000)
        assertTrue(tight.recentFull < base.recentFull)
        assertTrue(tight.staleMaxChars < base.staleMaxChars)
        assertTrue(tight.freshMaxChars in 1..base.freshMaxChars)
        assertEquals(base, ContextPressure.policyFor(base, 70_000, 0))
        // Performance has no fresh digest limit; under pressure it gets one.
        assertTrue(ContextPressure.tighten(ExecutionProfiles.policy(ExecutionProfile.PERFORMANCE).hygiene).freshMaxChars > 0)
    }

    @Test fun `dedupe keeps the newest copy and points older ones at it`() {
        val same = "x".repeat(1_000)
        val history = listOf(ChatMessage(role = Role.USER, text = "go")) + round(1, "read_file", same) +
            round(2, "read_file", "other ".repeat(100)) + round(3, "read_file", same) + round(4, "shell", same)
        val out = ContextPressure.dedupe(history)
        val tools = out.filter { it.role == Role.TOOL }
        assertTrue(tools[0].text.startsWith("[Same output as the later read_file result tool_call_id=c3"))
        assertTrue(tools[0].text.contains("tool_call_id=c1 shows this copy"))
        assertEquals(same, tools[2].text)
        // Same text from a different tool is not a duplicate.
        assertEquals(same, tools[3].text)
        assertEquals(history.map { it.toolCallId }, out.map { it.toolCallId })
    }

    @Test fun `short results are never deduplicated`() {
        val history = round(1, "git_status", "clean") + round(2, "git_status", "clean")
        assertEquals(history, ContextPressure.dedupe(history))
    }

    @Test fun `relief shrinks a heavy history well below its size and keeps pairing`() {
        val history = listOf(ChatMessage(role = Role.USER, text = "debug")) +
            (1..12).flatMap { round(it, "shell", "line $it\n".repeat(2_000)) }
        val before = history.sumOf { it.text.length }
        val relieved = ContextPressure.relieve(history, base)
        val after = relieved.sumOf { it.text.length }
        assertTrue("relief should cut most of $before chars, left $after", after < before / 4)
        assertEquals(history.size, relieved.size)
        assertEquals(history.map { it.toolCallId }, relieved.map { it.toolCallId })
    }
}
