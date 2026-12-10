package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import com.androidharness.app.llm.ProviderConfig
import com.androidharness.app.llm.ToolSchema
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Where the input of each model request goes, measured on the exact system
 * prompt, history and tool list handed to the provider.
 *
 * Privacy: an entry holds sizes, counts, provider and model names, never
 * message text, tool arguments, keys or URLs. Content fingerprints used to
 * compare consecutive requests live in memory only and are not written out.
 *
 * [Entry.stablePrefixChars] is how much of the request is byte-identical to
 * the previous request of the same chat: the most a prefix cache can reuse.
 * Provider-reported cache hits are recorded separately in usage events; this
 * is the app-side upper bound that shows when the app itself broke the cache.
 */
class RequestAudit(private val file: File? = null, private val capacity: Int = 400) {

    @Serializable
    data class Entry(
        val at: Long,
        val sessionId: String,
        val provider: String,
        val model: String,
        val systemChars: Int,
        val toolsChars: Int,
        val toolCount: Int,
        val messageCount: Int,
        val messageChars: Int,
        /** Characters of tool results in the history, the usual bulk of a long task. */
        val toolResultChars: Int,
        /** Characters identical to the start of the previous request of this chat. */
        val stablePrefixChars: Int,
        /** True when the system prompt and tools match the previous request. */
        val headerStable: Boolean,
        /** The first request of a chat in this process has nothing to compare against. */
        val first: Boolean,
    ) {
        val totalChars: Int get() = systemChars + toolsChars + messageChars
        /** Rough tokens (4 characters each), the same heuristic the context meter uses. */
        val estimatedTokens: Int get() = totalChars / 4
        val stableShare: Double get() = if (totalChars == 0) 0.0 else stablePrefixChars.toDouble() / totalChars
    }

    private class Fingerprint(val system: String, val tools: String, val messages: List<String>, val messageChars: List<Int>)

    private val last = HashMap<String, Fingerprint>()
    private val state = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = state.asStateFlow()
    private val json = Json { encodeDefaults = true }

    init {
        file?.takeIf { it.isFile }?.let { f ->
            runCatching {
                state.value = f.readLines().takeLast(capacity).mapNotNull { line ->
                    runCatching { json.decodeFromString(Entry.serializer(), line) }.getOrNull()
                }
            }
        }
    }

    @Synchronized
    fun record(sessionId: String, config: ProviderConfig, system: String, messages: List<ChatMessage>, tools: List<ToolSchema>,
               now: Long = System.currentTimeMillis()): Entry {
        val toolsText = tools.joinToString("\n") { it.name + "\u0000" + it.description + "\u0000" + it.parametersJson.toString() }
        val messageTexts = messages.map(::serialize)
        val fingerprint = Fingerprint(hash(system), hash(toolsText), messageTexts.map(::hash), messageTexts.map { it.length })
        val previous = last.put(sessionId, fingerprint)
        val headerStable = previous != null && previous.system == fingerprint.system && previous.tools == fingerprint.tools
        var stable = 0
        if (headerStable) {
            stable = system.length + toolsText.length
            for (i in fingerprint.messages.indices) {
                if (i >= previous!!.messages.size || previous.messages[i] != fingerprint.messages[i]) break
                stable += fingerprint.messageChars[i]
            }
        }
        val entry = Entry(
            at = now, sessionId = sessionId, provider = config.name, model = config.model,
            systemChars = system.length, toolsChars = toolsText.length, toolCount = tools.size,
            messageCount = messages.size, messageChars = messageTexts.sumOf { it.length },
            toolResultChars = messages.filter { it.role == Role.TOOL }.sumOf { it.text.length },
            stablePrefixChars = stable, headerStable = headerStable, first = previous == null,
        )
        state.value = (state.value + entry).takeLast(capacity)
        persist(entry)
        return entry
    }

    /** Totals over [entries], for the dashboard and benchmarks. */
    data class Summary(val requests: Int, val totalChars: Long, val stableChars: Long, val headerBreaks: Int) {
        val averageTokens: Long get() = if (requests == 0) 0 else totalChars / 4 / requests
        val stableShare: Double get() = if (totalChars == 0L) 0.0 else stableChars.toDouble() / totalChars
    }

    fun summary(filter: (Entry) -> Boolean = { true }): Summary {
        val picked = state.value.filter(filter)
        return Summary(picked.size, picked.sumOf { it.totalChars.toLong() }, picked.sumOf { it.stablePrefixChars.toLong() },
            picked.count { !it.first && !it.headerStable })
    }

    @Synchronized
    fun clear() {
        last.clear()
        state.value = emptyList()
        file?.delete()
    }

    private fun persist(entry: Entry) {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            if (f.length() > MAX_FILE_BYTES) {
                val keep = f.readLines().takeLast(capacity)
                f.writeText(keep.joinToString("\n", postfix = "\n"))
            }
            f.appendText(json.encodeToString(Entry.serializer(), entry) + "\n")
        }
    }

    companion object {
        const val FILE_NAME = "request-audit.jsonl"
        private const val MAX_FILE_BYTES = 512L * 1024

        /** What the provider sees of one message, in a stable order, for prefix comparison. */
        internal fun serialize(m: ChatMessage): String = buildString {
            append(m.role.name).append('\u0000')
            append(m.text).append('\u0000')
            m.toolCallId?.let { append(it) }
            m.toolCalls.forEach { append('\u0000').append(it.id).append(it.name).append(it.argumentsJson) }
            m.imageData.forEach { append('\u0000').append(it.base64.length) }
        }

        private fun hash(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.take(24)
        }
    }
}
