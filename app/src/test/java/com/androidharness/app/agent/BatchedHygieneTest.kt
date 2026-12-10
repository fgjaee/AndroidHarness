package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Batched stale truncation: the cached prefix changes once per batch, not every round. */
class BatchedHygieneTest {

    private fun tool(i: Int) = ChatMessage(role = Role.TOOL, text = "result $i " + "y".repeat(10_000), toolCallId = "c$i", toolName = "shell")

    private fun session(rounds: Int): List<ChatMessage> = buildList {
        add(ChatMessage(role = Role.USER, text = "task"))
        repeat(rounds) { add(ChatMessage(role = Role.ASSISTANT, text = "")); add(tool(it)) }
    }

    @Test fun `legacy policy truncates the seventh newest result immediately`() {
        val out = ContextHygiene.shrinkToolResults(session(7), HygienePolicy.LEGACY)
        val tools = out.filter { it.role == Role.TOOL }
        assertTrue(tools.first().text.length <= ContextHygiene.STALE_TOOL_CHARS)
        assertTrue(tools.drop(1).all { it.text.length > 10_000 })
    }

    @Test fun `batched policy waits until a batch of results is stale`() {
        val policy = HygienePolicy(staleBatch = 4)
        // 6 recent + 3 stale: below the batch, nothing changes.
        val nine = ContextHygiene.shrinkToolResults(session(9), policy)
        assertEquals(session(9), nine)
        // 6 recent + 4 stale: all four are truncated together.
        val ten = ContextHygiene.shrinkToolResults(session(10), policy).filter { it.role == Role.TOOL }
        assertTrue(ten.take(4).all { it.text.length <= ContextHygiene.STALE_TOOL_CHARS })
        assertTrue(ten.drop(4).all { it.text.length > 10_000 })
    }

    /**
     * Simulates the agent loop, where the shrunk working copy is kept between
     * rounds, and counts how often an existing message is rewritten (each
     * rewrite is a prefix-cache break at that message).
     */
    @Test fun `batched policy rewrites earlier messages far less often`() {
        fun rewrites(policy: HygienePolicy): Int {
            val working = mutableListOf(ChatMessage(role = Role.USER, text = "task"))
            var count = 0
            repeat(40) { round ->
                working += ChatMessage(role = Role.ASSISTANT, text = "")
                working += tool(round)
                val before = working.toList()
                val after = ContextHygiene.shrinkToolResults(working, policy)
                if (before.dropLast(1) != after.dropLast(1)) count++
                working.clear(); working.addAll(after)
            }
            return count
        }
        val legacy = rewrites(HygienePolicy.LEGACY)
        val batched = rewrites(HygienePolicy(staleBatch = 4))
        assertEquals(34, legacy)
        assertTrue("batched=$batched", batched <= 9)
    }
}
