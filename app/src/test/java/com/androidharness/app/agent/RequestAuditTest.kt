package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import com.androidharness.app.llm.ProviderConfig
import com.androidharness.app.llm.ProviderType
import com.androidharness.app.llm.ToolSchema
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RequestAuditTest {
    @get:Rule val tmp = TemporaryFolder()

    private val config = ProviderConfig(id = "ds", name = "DeepSeek", type = ProviderType.OPENAI_COMPAT,
        baseUrl = "https://api.deepseek.com/v1", model = "deepseek-chat")
    private val tools = listOf(ToolSchema("shell", "Run a command", JsonObject(emptyMap())))

    @Test fun `appending messages keeps the whole previous request as stable prefix`() {
        val audit = RequestAudit()
        val h1 = listOf(ChatMessage(role = Role.USER, text = "hi"))
        val first = audit.record("s", config, "system", h1, tools)
        assertTrue(first.first)
        val h2 = h1 + ChatMessage(role = Role.ASSISTANT, text = "ok") + ChatMessage(role = Role.USER, text = "more")
        val second = audit.record("s", config, "system", h2, tools)
        assertTrue(second.headerStable)
        assertTrue(second.stablePrefixChars > 0)
        assertTrue(second.stablePrefixChars < second.totalChars)
    }

    @Test fun `a changed system prompt is reported as a header break`() {
        val audit = RequestAudit()
        val h = listOf(ChatMessage(role = Role.USER, text = "hi"))
        audit.record("s", config, "system v1", h, tools)
        val e = audit.record("s", config, "system v2", h, tools)
        assertFalse(e.headerStable)
        assertEquals(0, e.stablePrefixChars)
        assertEquals(1, audit.summary().headerBreaks)
    }

    @Test fun `persisted entries hold no message text`() {
        val file = tmp.root.resolve(RequestAudit.FILE_NAME)
        val audit = RequestAudit(file)
        audit.record("s", config, "TOP-SECRET-SYSTEM", listOf(ChatMessage(role = Role.USER, text = "my password is hunter2")), tools)
        val saved = file.readText()
        assertFalse(saved.contains("hunter2"))
        assertFalse(saved.contains("TOP-SECRET"))
        assertEquals(1, RequestAudit(file).entries.value.size)
    }
}
