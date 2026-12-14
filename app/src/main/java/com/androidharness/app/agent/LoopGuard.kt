package com.androidharness.app.agent

import com.androidharness.app.tools.ToolResult
import com.androidharness.app.core.ToolCallData
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Stops a run from paying for the same action over and over.
 *
 * An exact tool call (same name and arguments) that already ran
 * [MAX_IDENTICAL] times in this run and returned the same result every time is
 * not executed again; the model gets a short note pointing at the earlier
 * result instead. Calls whose results change (a build after an edit, a log
 * that grew) are never blocked, and polling tools are exempt.
 *
 * State lives in the run's per-run map under a private prefix so the agent
 * loop's signatures stay unchanged.
 */
internal object LoopGuard {
    const val MAX_IDENTICAL = 3
    const val MAX_BLOCKED_WITHOUT_PROGRESS = 6

    /** Waiting and polling legitimately repeat with the same answer. */
    val EXEMPT = setOf("ask_user", "subagent_wait", "subagent_status", "bg_list", "browser_wait_for", "browser_screenshot")

    private const val PREFIX = "\u0000loop:"
    private const val BLOCKS = "\u0000loop-blocks"

    fun isState(key: String): Boolean = key.startsWith(PREFIX) || key == BLOCKS

    /** Object property ordering and insignificant JSON whitespace are not progress. */
    fun signature(call: ToolCallData): String {
        fun canonical(value: JsonElement): JsonElement = when (value) {
            is JsonObject -> JsonObject(value.toSortedMap().mapValues { canonical(it.value) })
            is JsonArray -> JsonArray(value.map(::canonical))
            else -> value
        }
        val args = runCatching { canonical(Json.parseToJsonElement(call.argumentsJson)).toString() }
            .getOrDefault(call.argumentsJson.trim())
        return "${call.name}:${call.workspaceId.orEmpty()}:$args"
    }

    fun recordBlocked(state: MutableMap<String, String>): Int = synchronized(state) {
        ((state[BLOCKS]?.toIntOrNull() ?: 0) + 1).also { state[BLOCKS] = it.toString() }
    }

    fun shouldPause(state: MutableMap<String, String>): Boolean =
        (state[BLOCKS]?.toIntOrNull() ?: 0) >= MAX_BLOCKED_WITHOUT_PROGRESS

    /** The note to return instead of running [signature] again, or null to run it. */
    fun check(state: MutableMap<String, String>, toolName: String, signature: String): String? {
        if (toolName in EXEMPT) return null
        val entry = state[PREFIX + signature]?.let(::parse) ?: return null
        if (entry.count < MAX_IDENTICAL) return null
        val blocks = recordBlocked(state)
        val base = "Loop guard: this exact $toolName call already ran ${entry.count} times in this task and returned the same result " +
            "each time (latest: tool_call_id=${entry.lastCallId}). Running it again will not change anything. " +
            "Use that result (read_tool_output can page through it), change the arguments, or take a different approach."
        return if (blocks >= MAX_IDENTICAL) "$base This task has now repeated itself $blocks times: stop, and tell the user what is blocking progress."
            else base
    }

    /** Records a finished call; an identical result extends the streak, a different one restarts it. */
    fun record(state: MutableMap<String, String>, toolName: String, signature: String, callId: String, result: ToolResult) {
        if (toolName in EXEMPT) return
        val key = PREFIX + signature
        val digest = (result.ok.toString() + "\u0000" + result.output).hashCode().toString(16)
        val previous = state[key]?.let(::parse)
        val count = if (previous != null && previous.resultDigest == digest) previous.count + 1 else 1
        state[key] = "$count|$digest|$callId"
        // A genuinely changed result or successful first execution is evidence
        // that the task is not simply spinning on blocked calls.
        if ((previous != null && previous.resultDigest != digest) || (previous == null && result.ok)) {
            synchronized(state) { state.remove(BLOCKS) }
        }
    }

    private data class Entry(val count: Int, val resultDigest: String, val lastCallId: String)

    private fun parse(raw: String): Entry? {
        val parts = raw.split('|', limit = 3)
        if (parts.size != 3) return null
        return Entry(parts[0].toIntOrNull() ?: return null, parts[1], parts[2])
    }
}
