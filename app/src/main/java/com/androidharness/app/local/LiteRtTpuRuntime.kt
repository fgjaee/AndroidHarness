package com.androidharness.app.local

import android.content.Context
import android.os.Build
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.ToolCall
import com.google.ai.edge.litertlm.tool
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File

/**
 * Experimental Tensor G5 runtime. All engine mutations are serialized by LocalModelManager's
 * inference mutex. The cancel gate protects the active native conversation from close races.
 * No automatic execution of native tool callbacks: Harness retains its existing approval path.
 */
internal class LiteRtTpuRuntime(private val context: Context) {
    private var engine: Engine? = null
    private data class EngineKey(val id: String, val path: String, val tokens: Int, val vision: Boolean)
    private var key: EngineKey? = null
    private val gate = Any()
    private var active: Conversation? = null
    private var activeId: String? = null
    private var stopped = false

    fun release(id: String? = null): Boolean {
        if (engine == null || (id != null && key?.id != id)) return false
        try { engine?.close() } finally { engine = null; key = null }
        return true
    }

    fun cancel(id: String? = null) {
        synchronized(gate) {
            if (activeId != null && (id == null || activeId == id)) {
                stopped = true
                active?.let { runCatching { it.cancelProcess() } }
            }
        }
    }

    private fun begin(id: String) = synchronized(gate) { activeId = id; stopped = false }
    private fun checkRunning() = synchronized(gate) { if (stopped) throw CancellationException("TPU inference stopped") }
    private fun end() = synchronized(gate) { active = null; activeId = null }

    @OptIn(ExperimentalApi::class)
    private fun ensureEngine(id: String, model: File, tokens: Int, vision: Boolean = false): Engine {
        require(Build.VERSION.SDK_INT >= 36 && Build.SOC_MODEL.replace('_', ' ').equals("Tensor G5", true)) {
            "This experimental backend requires Android 16+ and a Google Tensor G5."
        }
        val libs = context.applicationInfo.nativeLibraryDir
        check(File(libs, "libLiteRtDispatch_GoogleTensor.so").isFile) { "Tensor dispatch runtime missing from APK." }
        val next = EngineKey(id, model.absolutePath, tokens, vision)
        if (key == next) engine?.let { return it }
        release()
        ExperimentalFlags.enableBenchmark = true
        val created = Engine(EngineConfig(modelPath = model.absolutePath,
            backend = Backend.NPU(libs), visionBackend = if (vision) Backend.CPU() else null, maxNumTokens = tokens))
        try { created.initialize() }
        catch (e: Throwable) { runCatching { created.close() }; throw e }
        engine = created; key = next
        return created
    }

    suspend fun load(id: String, model: File, tokens: Int) = withContext(Dispatchers.IO) {
        begin(id)
        try { ensureEngine(id, model, tokens); checkRunning(); currentCoroutineContext().ensureActive() }
        catch (e: Throwable) { release(); throw e }
        finally { end() }
    }

    @OptIn(ExperimentalApi::class)
    suspend fun generate(id: String, model: File, limits: LocalModelLimits, request: ByteArray,
        images: Array<ByteArray>, outputCap: Int): Pair<String, JsonObject> = coroutineScope {
        require(images.all { it.isNotEmpty() }) { "Empty image input." }
        var imageIndex = 0
        val payload = Json.parseToJsonElement(request.toString(Charsets.UTF_8)).jsonObject
        val messages = payload.getValue("messages").jsonArray.map { it.jsonObject }
        val toolDefinitions = payload["tools"]?.jsonArray.orEmpty().map { it.jsonObject.getValue("function").jsonObject }
        val system = messages.filter { it.getValue("role").jsonPrimitive.content == "system" }
            .joinToString("\n") { it.getValue("content").jsonPrimitive.content }.takeIf { it.isNotBlank() }
        val roles = messages.filter { it.getValue("role").jsonPrimitive.content != "system" }
        require(roles.isNotEmpty()) { "No user or tool input." }
        val callNames = mutableMapOf<String, String>()
        val turns = roles.map { item ->
            val parts = when (val content = item["content"]) {
                is JsonPrimitive -> listOf(Content.Text(content.content))
                is JsonArray -> content.map { raw ->
                    val part = raw.jsonObject
                    when (part.getValue("type").jsonPrimitive.content) {
                        "text" -> Content.Text(part.getValue("text").jsonPrimitive.content)
                        "media_marker" -> {
                            require(imageIndex < images.size) { "Missing screenshot bytes." }
                            Content.ImageBytes(images[imageIndex++])
                        }
                        else -> error("Unsupported LiteRT content part.")
                    }
                }
                else -> error("Missing message content.")
            }
            val text = parts.filterIsInstance<Content.Text>().joinToString("") { it.text }
            when (item.getValue("role").jsonPrimitive.content) {
                "user" -> Message.user(Contents.of(parts))
                "assistant" -> {
                    val calls = item["tool_calls"]?.jsonArray.orEmpty().map { raw ->
                        val call = raw.jsonObject
                        val function = call.getValue("function").jsonObject
                        val name = function.getValue("name").jsonPrimitive.content
                        callNames[call.getValue("id").jsonPrimitive.content] = name
                        val args = function.getValue("arguments").let {
                            if (it is JsonPrimitive && it.isString) Json.parseToJsonElement(it.content).jsonObject else it.jsonObject
                        }
                        ToolCall(name, args.mapValues { (_, v) -> nativeValue(v) })
                    }
                    Message.model(Contents.of(parts), calls)
                }
                "tool" -> {
                    val name = item["tool_call_id"]?.jsonPrimitive?.content?.let { callNames[it] }
                        ?: item["name"]?.jsonPrimitive?.content
                        ?: error("Cannot match tool response to its original call.")
                    Message.tool(Contents.of(listOf(Content.ToolResponse(name, text)) + parts.filterIsInstance<Content.ImageBytes>()))
                }
                else -> error("Unsupported chat role.")
            }
        }
        require(imageIndex == images.size) { "Screenshot count does not match the chat history." }
        // LiteRT requires one driving user/tool message. Merge contiguous tool results into one turn.
        val merged = mutableListOf<Message>()
        for (message in turns) {
            if (message.role.value == "tool" && merged.lastOrNull()?.role?.value == "tool") {
                val previous = merged.removeAt(merged.lastIndex)
                merged += Message.tool(Contents.of(previous.contents.contents + message.contents.contents))
            } else merged += message
        }
        require(merged.last().role.value in setOf("user", "tool")) { "A user or tool response must end the request." }
        val providers = toolDefinitions.map { definition ->
            tool(object : OpenApiTool {
                override fun getToolDescriptionJsonString() = definition.toString()
                override fun execute(paramsJsonString: String): String = error("Native tool execution is disabled.")
            })
        }
        begin(id)
        val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { cancel(id) }
        }
        try {
            withContext(Dispatchers.IO) {
                val runtime = ensureEngine(id, model, limits.context, vision = images.isNotEmpty())
                checkRunning()
                val maxOutput = minOf(limits.output, outputCap.coerceAtLeast(1))
                val cfg = ConversationConfig(systemInstruction = system?.let { Contents.of(it) },
                    initialMessages = merged.dropLast(1), tools = providers, automaticToolCalling = false,
                    samplerConfig = SamplerConfig(40, 0.95, 0.2),
                    maxOutputToken = maxOutput)
                val conversation = runtime.createConversation(cfg)
                try {
                    synchronized(gate) { active = conversation }
                    checkRunning()
                    val response = conversation.sendMessage(merged.last(), maxOutputToken = maxOutput,
                        thinkingConfig = ThinkingConfig(enableThinking = payload["enable_thinking"]?.jsonPrimitive?.booleanOrNull == true))
                    checkRunning()
                    currentCoroutineContext().ensureActive()
                    val metrics = runCatching { conversation.getBenchmarkInfo() }.getOrNull()
                    val result = buildJsonObject {
                        put("ended", true)
                        put("backend", "TPU")
                        if (metrics != null) {
                            put("input", metrics.lastPrefillTokenCount)
                            put("output", metrics.lastDecodeTokenCount)
                            put("prefill_tps", metrics.lastPrefillTokensPerSecond)
                            put("decode_tps", metrics.lastDecodeTokensPerSecond)
                            put("ttft_seconds", metrics.timeToFirstTokenInSecond)
                        }
                        putJsonArray("calls") {
                            response.toolCalls.forEach { call ->
                                add(buildJsonObject {
                                    put("name", call.name)
                                    put("arguments", JsonObject(call.arguments.mapValues { (_, v) -> jsonValue(v) }))
                                })
                            }
                        }
                    }
                    val answer = response.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                    answer to result
                } finally {
                    synchronized(gate) { active = null; conversation.close() }
                }
            }
        } finally {
            end()
            watcher.cancel()
        }
    }

    private fun nativeValue(v: JsonElement): Any? = when (v) {
        JsonNull -> null
        is JsonObject -> v.mapValues { (_, x) -> nativeValue(x) }
        is JsonArray -> v.map { nativeValue(it) }
        is JsonPrimitive -> if (v.isString) v.content else v.booleanOrNull ?: v.longOrNull ?: v.doubleOrNull ?: v.content
    }

    private fun jsonValue(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> require(k is String); k to jsonValue(x) })
        is Iterable<*> -> JsonArray(v.map { jsonValue(it) })
        else -> error("Unsupported native tool argument type: ${v.javaClass.simpleName}")
    }
}
