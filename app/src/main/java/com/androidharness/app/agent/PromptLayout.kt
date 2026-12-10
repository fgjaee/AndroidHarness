package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role

/**
 * Keeps the start of every request byte-identical between rounds so providers
 * with prefix caching (DeepSeek, OpenAI, OpenRouter, Anthropic breakpoints,
 * most OpenAI-compatible gateways) bill it as cached input.
 *
 * Before this, the todo list, its "not updated for N rounds" counter and plugin
 * hook notes were appended to the system prompt. The counter alone changed the
 * system prompt on every round once it reached 3, and OpenAI-compatible
 * requests fold mid-history system notes into the system prompt as well, so
 * every request of a long task paid full uncached price.
 *
 * Volatile per-round text now travels at the tail: appended to the newest user
 * or tool message of the request copy only. The stored chat and the working
 * history never contain it, so the next round's prefix still matches up to
 * where this round's tail began.
 */
object PromptLayout {

    const val OPEN = "<harness_context>"
    const val CLOSE = "</harness_context>"

    /** The tail block, or "" when there is nothing volatile to send. */
    fun block(parts: List<String>): String {
        val body = parts.map(String::trim).filter(String::isNotEmpty).joinToString("\n\n")
        if (body.isEmpty()) return ""
        return "$OPEN\nRefreshed by the app for this step; not written by the user.\n$body\n$CLOSE"
    }

    /**
     * Request copy of [messages] with [block] attached to the last message.
     * Returns null when the last message cannot carry it (assistant or system
     * last, or no messages), so the caller falls back to the system prompt.
     */
    fun attach(messages: List<ChatMessage>, block: String): List<ChatMessage>? {
        if (block.isEmpty()) return messages
        val last = messages.lastOrNull() ?: return null
        if (last.role != Role.USER && last.role != Role.TOOL) return null
        val text = if (last.text.isEmpty()) block else last.text + "\n\n" + block
        return messages.dropLast(1) + last.copy(text = text)
    }

    /**
     * What a round sends: the stable system prompt and the history with the
     * volatile block at its tail. When the tail cannot carry the block it goes
     * to the end of the system prompt, which is the old behaviour.
     */
    fun compose(systemPrompt: String, messages: List<ChatMessage>, volatile: String): Pair<String, List<ChatMessage>> {
        if (volatile.isEmpty()) return systemPrompt to messages
        val attached = attach(messages, volatile)
        return if (attached != null) systemPrompt to attached else (systemPrompt + "\n\n" + volatile) to messages
    }
}
