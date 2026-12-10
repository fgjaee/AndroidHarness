package com.androidharness.app.agent

import com.androidharness.app.tools.ToolResult
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopGuardTest {
    private val sig = "read_file:{\"path\":\"a.kt\"}"

    @Test fun `identical call with identical result is blocked after three runs`() {
        val state = HashMap<String, String>()
        repeat(3) { i ->
            assertNull(LoopGuard.check(state, "read_file", sig))
            LoopGuard.record(state, "read_file", sig, "c$i", ToolResult(true, "same"))
        }
        val note = LoopGuard.check(state, "read_file", sig)
        assertNotNull(note)
        assertTrue(note!!.contains("tool_call_id=c2"))
    }

    @Test fun `a changed result restarts the streak`() {
        val state = HashMap<String, String>()
        LoopGuard.record(state, "shell", sig, "c1", ToolResult(false, "BUILD FAILED: 3 errors"))
        LoopGuard.record(state, "shell", sig, "c2", ToolResult(false, "BUILD FAILED: 3 errors"))
        LoopGuard.record(state, "shell", sig, "c3", ToolResult(false, "BUILD FAILED: 1 error"))
        assertNull(LoopGuard.check(state, "shell", sig))
    }

    @Test fun `polling tools are exempt`() {
        val state = HashMap<String, String>()
        repeat(10) { LoopGuard.record(state, "subagent_wait", sig, "c$it", ToolResult(true, "still running")) }
        assertNull(LoopGuard.check(state, "subagent_wait", sig))
    }

    @Test fun `repeated blocking tells the model to stop and report`() {
        val state = HashMap<String, String>()
        repeat(3) { LoopGuard.record(state, "grep", sig, "c$it", ToolResult(true, "no matches")) }
        LoopGuard.check(state, "grep", sig)
        LoopGuard.check(state, "grep", sig)
        assertTrue(LoopGuard.check(state, "grep", sig)!!.contains("stop, and tell the user"))
        assertTrue(state.keys.all(LoopGuard::isState))
    }
}
