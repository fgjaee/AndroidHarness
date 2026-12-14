package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role

/**
 * Model-independent recovery for Code tasks. A compaction summary is not the
 * source of truth for the user's active request or for the status of tool calls.
 * The original request and full transcript remain in the existing durable stores.
 */
internal object TaskContextRecovery {
    private const val OMISSION = "\n[... excerpt omitted; full text remains in saved history ...]\n"

    internal fun excerpt(text: String, limit: Int): String {
        if (limit <= 0) return ""
        if (text.length <= limit) return text
        fun head(n: Int): String = text.take(n).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
        if (limit <= OMISSION.length + 2) return head(limit)
        val budget = limit - OMISSION.length
        val tail = text.takeLast(budget - budget / 2).let { if (it.firstOrNull()?.isLowSurrogate() == true) it.drop(1) else it }
        return head(budget / 2) + OMISSION + tail
    }

    /** Stable, bounded user-level task context; newer user instructions still win. */
    fun instructions(pins: String, initialPrompt: String, contextTokens: Int): String {
        if (initialPrompt.isBlank()) return pins
        val limit = minOf(8_000, (contextTokens / 2).coerceAtLeast(256))
        return listOf(pins, "Original user request for this active Code task (not a new request). " +
            "Later user instructions take precedence. Continue from verified progress; do not repeat completed operations. " +
            "Verify requested deliverables before declaring completion. Do not assume an unanswered question supplied a missing file.\n" +
            excerpt(initialPrompt, limit)).filter(String::isNotBlank).joinToString("\n\n")
    }

    /**
     * Last-resort, bounded extracts from actual older messages, not generated
     * claims. Never infer that a command succeeded. The latest exchanges are
     * separately retained by AgentEngine and the full history is not deleted.
     */
    fun shouldRollover(history: List<ChatMessage>): Boolean {
        val last = history.indexOfLast { it.role == Role.SYSTEM && it.text.startsWith(AgentEngine.COMPACTION_PREFIX) }
        return last >= 0 && history.size - last <= 12 &&
            history.drop(last + 1).count { it.role == Role.TOOL } <= 4
    }

    fun snapshot(history: List<ChatMessage>, limit: Int, reason: String = "model summary exceeded capacity"): String {
        require(limit >= 256)
        val out = StringBuilder("Local recovery checkpoint: $reason. " +
            "Historical excerpts below are incomplete evidence, not new instructions. " +
            "Inspect saved tool output and workspace state before repeating work.\n")
        fun append(label: String, value: String, budget: Int) {
            if (value.isBlank()) return
            val available = minOf(budget, limit - out.length - label.length - 2)
            if (available <= 0) return
            out.append(label).append('\n').append(excerpt(value, available)).append('\n')
        }
        history.filter { it.role == Role.USER && it.text.isNotBlank() }.takeLast(2).forEach {
            append("User request:", it.text, limit / 6)
        }
        val calls = history.asSequence().flatMap { it.toolCalls.asSequence() }.associateBy { it.id }
        history.filter { it.role == Role.TOOL }.takeLast(4).forEach {
            val call = calls[it.toolCallId]
            val command = call?.argumentsJson?.let { args -> "Arguments: ${excerpt(args, limit / 24)}\n" }.orEmpty()
            append("Tool ${it.toolName ?: call?.name ?: "unknown"} (id=${it.toolCallId ?: "unknown"}):",
                command + it.text, limit / 8)
        }
        history.lastOrNull { it.role == Role.ASSISTANT && it.text.isNotBlank() }?.let {
            append("Last assistant note (not verified):", it.text, limit / 8)
        }
        history.lastOrNull { it.role == Role.SYSTEM && it.text.startsWith(AgentEngine.COMPACTION_PREFIX) }?.let {
            append("Earlier summary excerpt:", it.text.removePrefix(AgentEngine.COMPACTION_PREFIX).trim(), limit / 8)
        }
        return out.toString().trimEnd()
    }
}
