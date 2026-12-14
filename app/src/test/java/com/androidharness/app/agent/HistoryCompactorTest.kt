package com.androidharness.app.agent

import com.androidharness.app.core.*
import com.androidharness.app.llm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

class HistoryCompactorTest {
    private val config = ProviderConfig("test", "Fixture", ProviderType.OPENAI_COMPAT, "http://127.0.0.1/v1", "model")
    private val history = listOf(ChatMessage(role = Role.USER, text = "goal " + "x".repeat(70_000)),
        ChatMessage(role = Role.ASSISTANT, toolCalls = listOf(ToolCallData("a", "shell", "{\"command\":\"pwd\"}"))),
        ChatMessage(role = Role.TOOL, toolCallId = "a", toolName = "shell", text = "/workspace/keep-me"))
    private fun provider(reply: (List<ChatMessage>) -> Flow<StreamEvent>) = object : LlmProvider {
        override fun streamChat(config: ProviderConfig, apiKey: String, systemPrompt: String,
            messages: List<ChatMessage>, tools: List<ToolSchema>, options: RequestOptions): Flow<StreamEvent> {
            assertTrue(tools.isEmpty()); assertEquals(ThinkingLevel.OFF, options.thinking)
            assertEquals(Role.USER, messages.single().role); assertTrue(messages.single().toolCalls.isEmpty())
            assertTrue(messages.single().imageData.isEmpty()); return reply(messages)
        }
    }
    private suspend fun compact(p: LlmProvider, history: List<ChatMessage> = this.history, timeout: Long = 1000) =
        HistoryCompactor.summarize(p, config, "key", history, 32_000, "sid", stallTimeoutMs = timeout)

    @Test fun `large transcript splits then merges preserving tool outcomes`() = runBlocking {
        val inputs = mutableListOf<String>()
        val result = compact(provider { messages ->
            val text = messages.single().text; inputs += text
            flowOf(StreamEvent.TextDelta(if (text.contains("keep-me")) "Keep /workspace/keep-me" else "Keep goal"), StreamEvent.Done("stop"))
        })
        assertTrue(inputs.size >= 4); assertTrue(inputs.all { it.length <= HistoryCompactor.MAX_INPUT_CHARS })
        assertTrue(inputs.any { it.contains("Tool call shell") && it.contains("/workspace/keep-me") })
        assertTrue(result.contains("/workspace/keep-me"))
    }

    @Test fun `summary budget leaves room for models that reason anyway`() = runBlocking {
        val budgets = mutableListOf<Int>()
        val p = object : LlmProvider {
            override fun streamChat(config: ProviderConfig, apiKey: String, systemPrompt: String,
                messages: List<ChatMessage>, tools: List<ToolSchema>, options: RequestOptions): Flow<StreamEvent> {
                budgets += options.maxOutputTokens
                return flowOf(StreamEvent.TextDelta("Keep goal"), StreamEvent.Done("stop"))
            }
        }
        HistoryCompactor.summarize(p, config, "key", history.take(1).map { it.copy(text = "goal") }, 262_144, "sid")
        assertEquals(listOf(HistoryCompactor.MAX_SUMMARY_TOKENS), budgets)
        budgets.clear()
        HistoryCompactor.summarize(p, config, "key", history.take(1).map { it.copy(text = "goal") }, 16_384, "sid")
        assertEquals(listOf(2_048), budgets)
    }

    @Test fun `length failure retries once with larger budget and discards partial text`() = runBlocking {
        val budgets = mutableListOf<Int>()
        val prompts = mutableListOf<String>()
        val inputs = mutableListOf<String>()
        var usageEvents = 0
        val p = object : LlmProvider {
            override fun streamChat(config: ProviderConfig, apiKey: String, systemPrompt: String,
                messages: List<ChatMessage>, tools: List<ToolSchema>, options: RequestOptions): Flow<StreamEvent> {
                budgets += options.maxOutputTokens
                prompts += systemPrompt
                inputs += messages.single().text
                assertTrue(tools.isEmpty())
                return if (budgets.size == 1)
                    flowOf(StreamEvent.TextDelta("partial"), StreamEvent.Usage(12, 4), StreamEvent.Done("length"))
                else flowOf(StreamEvent.TextDelta("Keep goal"), StreamEvent.Usage(12, 3), StreamEvent.Done("stop"))
            }
        }
        val result = HistoryCompactor.summarize(p, config, "key",
            listOf(ChatMessage(role = Role.USER, text = "goal ".repeat(500))), 128_000, "sid",
            event = { e, _ -> if (e is StreamEvent.Usage) usageEvents++ })
        assertEquals("Keep goal", result)
        assertEquals(listOf(4_096, 8_192), budgets)
        assertEquals(inputs.first(), inputs.last())
        assertTrue(prompts.first() != prompts.last())
        assertEquals(2, usageEvents)
    }

    @Test fun `oversized summary retries and retains only complete replacement`() = runBlocking {
        var calls = 0
        val result = compact(provider {
            if (calls++ == 0) flowOf(StreamEvent.TextDelta("x".repeat(20_000)), StreamEvent.Done("stop"))
            else flowOf(StreamEvent.TextDelta("Keep goal"), StreamEvent.Done("stop"))
        }, listOf(ChatMessage(role = Role.USER, text = "goal")))
        assertEquals("Keep goal", result)
        assertEquals(2, calls)
    }

    @Test fun `capacity retry is bounded and content filtering is not retried`() = runBlocking {
        val h = listOf(ChatMessage(role = Role.USER, text = "goal"))
        for ((reason, expectedCalls) in listOf("length" to 2, "content_filter" to 1)) {
            var calls = 0
            val result = runCatching { compact(provider {
                calls++
                flowOf(StreamEvent.TextDelta("partial"), StreamEvent.Done(reason))
            }, h) }
            assertTrue(result.isFailure)
            assertEquals(expectedCalls, calls)
        }
    }

    @Test fun `Code fallback survives two oversized or length limited summaries`() = runBlocking {
        val h = listOf(ChatMessage(role = Role.USER, text = "Build locally; never publish"),
            ChatMessage(role = Role.ASSISTANT, toolCalls = listOf(ToolCallData("a", "shell", "{\"command\":\"ls\"}"))),
            ChatMessage(role = Role.TOOL, toolCallId = "a", toolName = "shell", text = "artifact /workspace/result.apk"))
        for (reason in listOf("length", "stop")) {
            var calls = 0
            val result = HistoryCompactor.summarize(provider {
                calls++
                flowOf(StreamEvent.TextDelta("x".repeat(20_000)), StreamEvent.Done(reason))
            }, config, "key", h, 32_000, "sid", allowExtractiveFallback = true)
            assertEquals(2, calls)
            assertTrue(result.contains("Build locally; never publish"))
            assertTrue(result.contains("/workspace/result.apk"))
            assertTrue(result.contains("id=a"))
            assertTrue(result.contains("Local recovery checkpoint"))
            assertFalse(result.contains("x".repeat(100)))
        }
    }

    @Test fun `Code fallback does not hide filtering or transport failures`() = runBlocking {
        for (events in listOf(listOf(StreamEvent.TextDelta("partial"), StreamEvent.Done("content_filter")),
            listOf(StreamEvent.Failure("denied", 422)))) {
            assertTrue(runCatching {
                HistoryCompactor.summarize(provider { events.asFlow() }, config, "key",
                    history.take(1).map { it.copy(text = "goal") }, 32_000, "sid", allowExtractiveFallback = true)
            }.isFailure)
        }
    }

    @Test fun `recovery checkpoint and original user request remain bounded`() {
        val prompt = "Build locally; " + "😀".repeat(10_000) + "; never publish"
        val instructions = TaskContextRecovery.instructions("Keep key", prompt, 8_000)
        assertTrue(instructions.contains("Keep key"))
        assertTrue(instructions.contains("Build locally;"))
        assertTrue(instructions.contains("; never publish"))
        assertTrue(instructions.contains("Later user instructions take precedence"))
        assertTrue(instructions.length < 4_500)
        val h = listOf(ChatMessage(role = Role.USER, text = prompt),
            ChatMessage(role = Role.TOOL, toolCallId = "a", toolName = "shell", text = "start " + "😀".repeat(20_000) + " end"))
        val snapshot = TaskContextRecovery.snapshot(h, 1024)
        assertTrue(snapshot.length <= 1024)
        assertTrue(snapshot.contains("id=a"))
        assertTrue(snapshot.contains("end"))
        assertFalse(snapshot.contains("\uFFFD"))
    }

    @Test fun `Code recovery checkpoint carries earlier summary evidence across another compaction`() {
        val h = listOf(
            ContextHygiene.summaryMessage("Previously verified artifact /workspace/preview.apk"),
            ChatMessage(role = Role.USER, text = "Continue the existing build"),
            ChatMessage(role = Role.ASSISTANT, toolCalls = listOf(ToolCallData("next", "shell", "{\"command\":\"ls\"}"))),
            ChatMessage(role = Role.TOOL, toolCallId = "next", toolName = "shell", text = "release input missing"))
        val first = TaskContextRecovery.snapshot(h, 4096)
        val second = TaskContextRecovery.snapshot(listOf(ContextHygiene.summaryMessage(first),
            ChatMessage(role = Role.TOOL, toolCallId = "check", toolName = "shell", text = "input now present")), 4096)
        assertTrue(first.contains("/workspace/preview.apk"))
        assertTrue(first.contains("release input missing"))
        assertTrue(second.contains("input now present"))
        assertTrue(second.contains("Earlier summary excerpt:"))
        assertTrue(second.length <= 4096)
        assertEquals("Keep existing pins", TaskContextRecovery.instructions("Keep existing pins", "", 8000))
    }

    @Test fun `rapid repeat pressure rolls over locally but normal long tasks summarize`() {
        val summary = ContextHygiene.summaryMessage("old state")
        val tool = ChatMessage(role = Role.TOOL, toolCallId = "a", toolName = "shell", text = "output")
        assertTrue(TaskContextRecovery.shouldRollover(listOf(summary, tool)))
        assertFalse(TaskContextRecovery.shouldRollover(List(5) { tool } + summary + List(5) { tool }))
        assertFalse(TaskContextRecovery.shouldRollover(listOf(tool)))
    }

    @Test fun `chunking never drops oversized text or arguments`() {
        val transcript = HistoryCompactor.transcriptChunks(history, 99).toList()
        assertTrue(transcript.all { it.length <= 99 })
        assertEquals(70_000, transcript.joinToString("").count { it == 'x' })
        assertTrue(transcript.joinToString("").contains("{\"command\":\"pwd\"}"))
    }

    @Test fun `chunk boundaries preserve emoji surrogate pairs`() {
        val message = ChatMessage(role = Role.USER, text = "😀".repeat(100))
        val chunks = HistoryCompactor.transcriptChunks(listOf(message), 99).toList()
        assertTrue(chunks.all { it.length <= 99 && !it.last().isHighSurrogate() && !it.first().isLowSurrogate() })
        assertTrue(chunks.joinToString("").contains(message.text))
    }

    @Test fun `partial stream failure never returns a summary`() = runBlocking {
        val e = runCatching { compact(provider { flowOf(StreamEvent.TextDelta("partial"), StreamEvent.Failure("invalid request", 422)) }) }.exceptionOrNull()
        assertTrue(e?.message.orEmpty().contains("422")); assertTrue(e?.message.orEmpty().contains("invalid request"))
    }

    @Test fun `nested batch failure discards text`() = runBlocking {
        val e = runCatching { compact(provider { flowOf(StreamEvent.Batch(listOf(StreamEvent.TextDelta("partial"), StreamEvent.Failure("denied", 402)))) }) }.exceptionOrNull()
        assertTrue(e?.message.orEmpty().contains("402"))
    }

    @Test fun `empty truncated and abruptly closed summaries fail`() = runBlocking {
        for (events in listOf(listOf(StreamEvent.Done("stop")),
            listOf(StreamEvent.TextDelta("partial"), StreamEvent.Done("MAX_TOKENS")),
            listOf(StreamEvent.TextDelta("partial")))) {
            assertTrue(runCatching { compact(provider { events.asFlow() }) }.isFailure)
        }
    }

    @Test fun `stalled stream with partial output exits and cancellation propagates`() = runBlocking {
        val p = provider { flow { emit(StreamEvent.TextDelta("partial")); awaitCancellation() } }
        assertTrue(runCatching { compact(p, timeout = 20) }.exceptionOrNull()?.message.orEmpty().contains("stalled", true))
        val started = CompletableDeferred<Unit>()
        val job = async { compact(provider { flow { started.complete(Unit); awaitCancellation() } }) }
        started.await(); job.cancelAndJoin(); assertTrue(job.isCancelled)
    }

    @Test fun `model changes and usage apply to subsequent chunks`() = runBlocking {
        var calls = 0
        val switched = config.copy(id = "other", model = "other-model")
        val configs = mutableListOf<ProviderConfig>()
        val p = object : LlmProvider {
            override fun streamChat(config: ProviderConfig, apiKey: String, systemPrompt: String, messages: List<ChatMessage>, tools: List<ToolSchema>, options: RequestOptions): Flow<StreamEvent> {
                configs += config
                return flow { if (calls++ == 0) emit(StreamEvent.ProviderChanged(switched, "Switched"))
                    emit(StreamEvent.TextDelta("summary")); emit(StreamEvent.Usage(12, 3)); emit(StreamEvent.Done("stop")) }
            }
        }
        val usageModels = mutableListOf<String>()
        HistoryCompactor.summarize(p, config, "key", history, 32000, "sid", event = { e, cfg -> if (e is StreamEvent.Usage) usageModels += cfg.model })
        assertTrue(configs.drop(1).all { it == switched }); assertTrue(usageModels.all { it == switched.model })
    }
}
