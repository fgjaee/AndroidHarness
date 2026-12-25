package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ExecutionProfileTest {
    @Test fun developerResumeHonorsBudgetsWithoutProfileStops() {
        for (profile in ExecutionProfile.values()) {
            assertEquals(0, ExecutionProfiles.taskRequests(0, profile, developer = true))
            assertEquals(450, ExecutionProfiles.taskRequests(450, profile, developer = true))
        }
        val cap = ExecutionProfiles.taskRequests(0, ExecutionProfile.BALANCED, developer = true)
        TaskBudget(TaskLimits(minutes = 90), 0L, 0.0, 360000L, requests = 501, requestLimit = cap).check()
        fun stopped(limits: TaskLimits, used: Int, ms: Long) =
            runCatching { TaskBudget(limits, 0L, 0.0, ms, requests = used).check() }.exceptionOrNull() is TaskPaused
        assertTrue(stopped(TaskLimits(minutes = 90), 125, 5400000L))
        assertTrue(stopped(TaskLimits(requests = 150), 150, 0L))
        assertFalse(stopped(TaskLimits(requests = 151), 150, 0L))
    }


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
        assertEquals(120, ExecutionProfiles.taskRequests(0, ExecutionProfile.BALANCED))
        assertEquals(250, ExecutionProfiles.taskRequests(0, ExecutionProfile.PERFORMANCE))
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

    @Test fun `every lite tool is a real registered tool`() {
        val sources = listOf("tools", "phone").joinToString("\n") { folder ->
            java.io.File("src/main/java/com/androidharness/app/$folder").walkTopDown()
                .filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        }
        val declared = Regex("""(?:override val name\s*=\s*|const val NAME\s*=\s*)"([a-z_]+)"""").findAll(sources).map { it.groupValues[1] }.toSet()
        val missing = ExecutionProfiles.LITE_TOOLS.filterNot { it in declared || sources.contains("\"$it\"") }
        assertTrue("Lite tools with no tool definition: $missing", missing.isEmpty())
    }

    @Test fun `lite mode exposes the complete phone control loop`() {
        listOf("phone_start", "phone_observe", "phone_action").forEach {
            assertTrue("Missing phone tool in Lite: $it", it in ExecutionProfiles.LITE_TOOLS)
        }
        // Economy must keep its other cost-control policies unchanged.
        assertEquals(32_768, ExecutionProfiles.policy(ExecutionProfile.ECONOMY).autoContextBudget)
        assertTrue(ExecutionProfiles.policy(ExecutionProfile.ECONOMY).liteTools)
    }

    @Test fun `lite mode keeps the tools that carry approval cards and undo`() {
        listOf("request_storage_access", "pkg_install", "android_sdk_install", "delete_file", "move_file", "file_restore", "ask_user")
            .forEach { assertTrue(it, it in ExecutionProfiles.LITE_TOOLS) }
        // Subagents and the browser stay out of Lite mode by design.
        listOf("task", "browser_navigate").forEach { assertFalse(it, it in ExecutionProfiles.LITE_TOOLS) }
    }
}
