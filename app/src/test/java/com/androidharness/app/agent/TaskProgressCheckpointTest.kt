package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import com.androidharness.app.core.ToolCallData
import org.junit.Assert.*
import org.junit.Test

class TaskProgressCheckpointTest {
    @Test fun `resume rebuilds evidence from saved results rather than a summary`() {
        val messages = listOf(
            ChatMessage(role = Role.ASSISTANT, toolCalls = listOf(ToolCallData("a", "shell", "{\"command\":\"build\"}"))),
            ChatMessage(role = Role.TOOL, toolCallId = "a", toolName = "shell", text = "APK input missing", isError = true),
            ChatMessage(role = Role.USER, text = "Do not publish"))
        val checkpoint = TaskProgressCheckpoint(messages)
        assertTrue(checkpoint.render().contains("FAILED shell id=a"))
        assertTrue(checkpoint.render().contains("APK input missing"))
        assertTrue(checkpoint.render().contains("Do not publish"))
        assertEquals(checkpoint.render(), TaskProgressCheckpoint(messages).render())
    }

    @Test fun `old failure remains visible and journal is bounded`() {
        val checkpoint = TaskProgressCheckpoint()
        checkpoint.record(ChatMessage(role = Role.TOOL, toolCallId = "bad", toolName = "shell", text = "input missing", isError = true))
        repeat(30) {
            checkpoint.record(ChatMessage(role = Role.TOOL, toolCallId = "c$it", toolName = "read_file", text = "x".repeat(3000)))
        }
        val rendered = checkpoint.render()
        assertTrue(rendered.contains("bad"))
        assertTrue(rendered.contains("c29"))
        assertTrue(rendered.length <= 2400)
        assertFalse(rendered.contains("id=c0:"))
    }
}
