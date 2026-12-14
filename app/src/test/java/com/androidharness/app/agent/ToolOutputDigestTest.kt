package com.androidharness.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolOutputDigestTest {

    @Test fun `small output is returned unchanged`() {
        val text = "line one\nline two"
        assertSame(text, ToolOutputDigest.digest(text, 1_000, "call-1"))
    }

    @Test fun `zero budget never digests`() {
        val text = "x".repeat(50_000)
        assertSame(text, ToolOutputDigest.digest(text, 0, "call-1"))
    }

    @Test fun `repeated lines collapse before anything is cut`() {
        val text = (listOf("start") + List(2_000) { "W/ noisy repeated warning line" } + listOf("end")).joinToString("\n")
        val out = ToolOutputDigest.digest(text, 2_000, "call-7")
        assertTrue(out.contains("start"))
        assertTrue(out.contains("end"))
        assertTrue(out.contains("repeated 1999 more times"))
        assertTrue(out.contains("read_tool_output"))
        assertTrue(out.contains("\"call-7\""))
        assertTrue(out.length <= 2_000 + 300)
    }

    @Test fun `error lines in the cut middle are kept with line numbers`() {
        val lines = ArrayList<String>()
        repeat(800) { lines += "> Task :module$it:compile UP-TO-DATE" }
        lines += "e: file:///app/src/Main.kt:42:5 Unresolved reference: foo"
        repeat(800) { lines += "> Task :other$it:assemble UP-TO-DATE" }
        lines += "BUILD FAILED in 12s"
        val text = lines.joinToString("\n")
        val out = ToolOutputDigest.digest(text, 6_000, "c")
        assertTrue(out, out.contains("Unresolved reference: foo"))
        assertTrue(out.contains("L801:"))
        assertTrue(out.endsWith("BUILD FAILED in 12s"))
        assertTrue(out.length < 6_500)
    }

    @Test fun `digest is deterministic and idempotent`() {
        val text = (1..5_000).joinToString("\n") { "row $it value ${it * 7}" }
        val a = ToolOutputDigest.digest(text, 4_000, "id")
        val b = ToolOutputDigest.digest(text, 4_000, "id")
        assertEquals(a, b)
        assertTrue(ToolOutputDigest.isDigested(a))
        assertSame(a, ToolOutputDigest.digest(a, 100, "id"))
    }

    @Test fun `pressure can tighten a previous digest without losing the output pointer`() {
        val raw = (1..3000).joinToString("\n") { "compiler output line $it" } + "\nBUILD FAILED"
        val first = ToolOutputDigest.digest(raw, 6000, "call-7")
        val tight = ToolOutputDigest.fit(first, 800, "call-7")
        assertTrue(tight.length <= 800)
        assertTrue(tight.contains("read_tool_output"))
        assertTrue(tight.contains("call-7"))
        assertTrue(tight.contains("BUILD FAILED"))
    }

    @Test fun `collapse keeps pairs verbatim`() {
        assertEquals(listOf("a", "a", "b"), ToolOutputDigest.collapseRepeats(listOf("a", "a", "b")))
        assertFalse(ToolOutputDigest.collapseRepeats(listOf("a", "a", "a", "b")).contains("a\na"))
    }
}
