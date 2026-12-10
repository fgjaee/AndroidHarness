package com.androidharness.app.agent

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role

/**
 * Adapts tool-output trimming to how full the context is, so a run reaches
 * compaction later or not at all.
 *
 * Compaction costs an extra summary request and rebuilds the whole cached prefix.
 * Trimming old tool output costs nothing extra and only rewrites the trimmed
 * messages. Trimmed text stays readable through read_tool_output, so nothing is
 * lost; only what is resent shrinks.
 *
 * Tiers only move toward smaller output within a run: once a message is trimmed
 * it stays trimmed in the working history, so falling back below a tier never
 * re-expands anything and never causes a second rewrite.
 */
object ContextPressure {
    /** Share of the compaction threshold where trimming tightens. */
    const val TIGHT_AT = 0.6

    /** After relief the request must fit under this share of the threshold to skip compaction. */
    const val RELIEF_TARGET = 0.85

    /** Tool results shorter than this are never deduplicated; the pointer would not save much. */
    const val MIN_DEDUPE_CHARS = 400

    /** A tighter version of [base] for a context past [TIGHT_AT]. */
    fun tighten(base: HygienePolicy): HygienePolicy = base.copy(
        recentFull = maxOf(2, base.recentFull - 2),
        staleMaxChars = maxOf(800, base.staleMaxChars / 2),
        freshMaxChars = if (base.freshMaxChars <= 0) 16_000 else minOf(base.freshMaxChars, 12_000),
    )

    /** The hygiene policy for a request whose previous estimate was [used] of [threshold] tokens. */
    fun policyFor(base: HygienePolicy, used: Int, threshold: Int): HygienePolicy =
        if (threshold > 0 && used >= threshold * TIGHT_AT) tighten(base) else base

    /** The strongest trimming applied before falling back to a summary. */
    fun reliefPolicy(base: HygienePolicy): HygienePolicy = HygienePolicy(
        recentFull = 2,
        freshMaxChars = if (base.freshMaxChars <= 0) 8_000 else minOf(base.freshMaxChars, 8_000),
        staleMaxChars = 600,
        staleBatch = 1,
        maxImages = minOf(base.maxImages, 1),
    )

    /** Deduplicated and strongly trimmed history; the stored transcript is untouched. */
    fun relieve(history: List<ChatMessage>, base: HygienePolicy): List<ChatMessage> =
        ContextHygiene.shrinkToolResults(dedupe(history), reliefPolicy(base))

    /**
     * Replaces an older tool result with a pointer when a later result of the same
     * tool has exactly the same text (re-reading an unchanged file, re-running a
     * status command). The latest copy stays; the call ids stay paired.
     */
    fun dedupe(history: List<ChatMessage>): List<ChatMessage> {
        val latestByContent = HashMap<Pair<String?, String>, String?>()
        val out = ArrayList<ChatMessage>(history.size)
        for (m in history.asReversed()) {
            if (m.role != Role.TOOL || m.text.length < MIN_DEDUPE_CHARS || m.imageData.isNotEmpty()) { out += m; continue }
            val key = m.toolName to m.text
            val later = latestByContent[key]
            if (later == null && key !in latestByContent) {
                latestByContent[key] = m.toolCallId
                out += m
            } else {
                out += m.copy(text = "[Same output as the later ${m.toolName ?: "tool"} result tool_call_id=${later ?: "unknown"}; " +
                    "read_tool_output with tool_call_id=${m.toolCallId} shows this copy.]")
            }
        }
        return out.asReversed()
    }
}
