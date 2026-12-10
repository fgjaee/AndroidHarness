package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptLayoutTest {

    private val history = listOf(
        ChatMessage(role = Role.USER, text = "fix the build"),
        ChatMessage(role = Role.ASSISTANT, text = ""),
        ChatMessage(role = Role.TOOL, text = "BUILD FAILED", toolCallId = "c1", toolName = "shell"),
    )

    @Test fun `empty block leaves the request untouched`() {
        assertEquals("", PromptLayout.block(listOf("", "  ")))
        val (system, messages) = PromptLayout.compose("sys", history, "")
        assertEquals("sys", system)
        assertSame(history, messages)
    }

    @Test fun `volatile text rides on the last tool result, not the system prompt`() {
        val block = PromptLayout.block(listOf("Current task list:\n- [in_progress] build"))
        val (system, messages) = PromptLayout.compose("sys", history, block)
        assertEquals("sys", system)
        assertEquals(history.size, messages.size)
        assertEquals(history.dropLast(1), messages.dropLast(1))
        assertTrue(messages.last().text.startsWith("BUILD FAILED\n\n<harness_context>"))
        assertTrue(messages.last().text.contains("[in_progress] build"))
        assertEquals("c1", messages.last().toolCallId)
    }

    @Test fun `history itself is never modified`() {
        PromptLayout.compose("sys", history, PromptLayout.block(listOf("todo")))
        assertEquals("BUILD FAILED", history.last().text)
    }

    @Test fun `assistant last falls back to the system prompt`() {
        val endsWithAssistant = history.dropLast(1)
        assertNull(PromptLayout.attach(endsWithAssistant, "x"))
        val (system, messages) = PromptLayout.compose("sys", endsWithAssistant, "x")
        assertEquals("sys\n\nx", system)
        assertSame(endsWithAssistant, messages)
    }

    /**
     * The cache property itself: two consecutive rounds with different todo
     * text share a prefix that runs through the previous round's last message
     * content, and the system prompt is identical.
     */
    @Test fun `consecutive rounds keep a common prefix`() {
        val round1 = PromptLayout.compose("sys", history, PromptLayout.block(listOf("todo v1")))
        val next = history + ChatMessage(role = Role.ASSISTANT, text = "") +
            ChatMessage(role = Role.TOOL, text = "BUILD OK", toolCallId = "c2", toolName = "shell")
        val round2 = PromptLayout.compose("sys", next, PromptLayout.block(listOf("todo v2 with a counter 4")))
        assertEquals(round1.first, round2.first)
        assertEquals(round1.second.dropLast(1), round2.second.take(2))
        assertTrue(round1.second.last().text.startsWith(round2.second[2].text))
    }
}
