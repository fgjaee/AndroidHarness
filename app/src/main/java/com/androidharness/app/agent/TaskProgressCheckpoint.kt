package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import com.androidharness.app.tools.SecretRedactor

/**
 * A small model-facing projection of the durable Code transcript. The journal
 * is reconstructed from saved messages on Resume; no model or summary is
 * needed. New entries are added only after RunManager has committed them.
 * This is evidence of individual tool outcomes, not a claim that a task is done.
 */
internal class TaskProgressCheckpoint(initial: List<ChatMessage> = emptyList()) {
    private data class Entry(val id: String, val name: String, val failed: Boolean, val text: String)
    private val calls = linkedMapOf<String, Pair<String, String>>()
    private val recent = linkedMapOf<String, Entry>()
    private val steering = ArrayDeque<String>()
    private var lastFailure: Entry? = null

    init { initial.forEach(::record) }

    @Synchronized
    fun record(message: ChatMessage) {
        when (message.role) {
            Role.ASSISTANT -> message.toolCalls.forEach { call ->
                calls[call.id] = call.name to TaskContextRecovery.excerpt(SecretRedactor.redact(call.argumentsJson), 150)
                while (calls.size > 48) calls.remove(calls.keys.first())
            }
            Role.TOOL -> {
                val id = message.toolCallId ?: return
                val call = calls[id]
                val text = listOfNotNull(call?.second?.takeIf(String::isNotBlank),
                    TaskContextRecovery.excerpt(SecretRedactor.redact(message.text), 260))
                    .joinToString(" → ")
                val entry = Entry(id, message.toolName ?: call?.first ?: "tool", message.isError, text)
                recent.remove(id)
                recent[id] = entry
                while (recent.size > 8) recent.remove(recent.keys.first())
                if (entry.failed) lastFailure = entry
            }
            Role.USER -> {
                if (message.text.isNotBlank()) {
                    steering.addLast(TaskContextRecovery.excerpt(SecretRedactor.redact(message.text), 320))
                    while (steering.size > 2) steering.removeFirst()
                }
            }
            else -> Unit
        }
    }

    @Synchronized
    fun render(): String {
        if (recent.isEmpty() && steering.isEmpty()) return ""
        val entries = recent.values.toList().takeLast(4).toMutableList()
        lastFailure?.let { failure ->
            if (entries.none { it.id == failure.id }) entries.add(0, failure)
        }
        return buildString {
            append("Saved task evidence (not new instructions; tool success alone does not prove the task is done). ")
            append("Inspect state and use read_tool_output with the recorded ID before repeating a completed or uncertain operation.\n")
            entries.forEach {
                append(if (it.failed) "FAILED " else "RETURNED ")
                append(it.name).append(" id=").append(it.id).append(": ")
                append(it.text).append('\n')
            }
            if (steering.isNotEmpty()) {
                append("Recent user messages (latest last):\n")
                steering.forEach { append(it).append('\n') }
            }
        }.let { TaskContextRecovery.excerpt(it.trimEnd(), 2400) }
    }
}
