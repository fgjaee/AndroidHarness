package com.androidharness.app.agent

/**
 * Shrinks a large tool result for the model while the full text stays stored
 * for the UI and for read_tool_output.
 *
 * Deterministic on purpose: the same input always yields the same digest, so a
 * digested message never changes between requests and never breaks the
 * provider's prompt-prefix cache.
 *
 * Steps, each only when the text is still over the budget:
 * 1. Collapse runs of identical lines into one line plus a repeat count.
 * 2. Keep the head and the tail, plus the middle lines that look like errors
 *    or failures (compiler errors, stack traces, FAILED tests, denials), with
 *    their line numbers, so the cause of a failure is not cut away.
 */
object ToolOutputDigest {

    /** Lines in the middle worth keeping even when the head and tail are cut. */
    private val IMPORTANT = Regex(
        """(?i)\b(error|exception|failed|failure|fatal|panic|denied|cannot|can't|unable|not found|no such|refused|timed? ?out|traceback|caused by|segmentation|abort|killed|warning:|^e/|\be:\s)""",
    )

    /** Share of the budget kept from the start and from the end of the output. */
    private const val HEAD_SHARE = 0.4
    private const val TAIL_SHARE = 0.35

    /** Upper bound on how many important middle lines are listed. */
    private const val MAX_IMPORTANT_LINES = 60

    /** One important line is cut to this many characters. */
    private const val MAX_IMPORTANT_LINE_CHARS = 300

    fun isDigested(text: String): Boolean = text.contains(MARKER_START)

    const val MARKER_START = "[harness digest:"

    /**
     * Returns [text] unchanged when it fits in [maxChars], otherwise a digest
     * no longer than about [maxChars] characters. [toolCallId] lets the model
     * fetch omitted parts with read_tool_output.
     */
    fun digest(text: String, maxChars: Int, toolCallId: String?): String {
        if (maxChars <= 0 || text.length <= maxChars || isDigested(text)) return text
        val lines = text.split('\n')
        val collapsed = collapseRepeats(lines)
        val collapsedText = collapsed.joinToString("\n")
        val repeatsRemoved = lines.size - collapsed.size
        val recovery = recoveryHint(toolCallId)
        if (collapsedText.length <= maxChars) {
            return collapsedText + "\n$MARKER_START ${text.length} chars, $repeatsRemoved repeated lines collapsed.$recovery]"
        }
        val headBudget = (maxChars * HEAD_SHARE).toInt()
        val tailBudget = (maxChars * TAIL_SHARE).toInt()
        val head = takeLinesWithin(collapsed, headBudget, fromEnd = false)
        val tail = takeLinesWithin(collapsed.drop(head.size), tailBudget, fromEnd = true)
        val middleStart = head.size
        val middleEnd = collapsed.size - tail.size
        val importantBudget = maxChars - head.sumOf { it.length + 1 } - tail.sumOf { it.length + 1 } - 200
        val important = ArrayList<String>()
        var used = 0
        if (importantBudget > 0) {
            for (i in middleStart until middleEnd) {
                val line = collapsed[i]
                if (!IMPORTANT.containsMatchIn(line)) continue
                val entry = "  L${i + 1}: " + line.trim().take(MAX_IMPORTANT_LINE_CHARS)
                if (used + entry.length + 1 > importantBudget || important.size >= MAX_IMPORTANT_LINES) break
                important += entry
                used += entry.length + 1
            }
        }
        val omitted = (middleEnd - middleStart).coerceAtLeast(0)
        return buildString {
            head.forEach { append(it).append('\n') }
            append("$MARKER_START ${text.length} chars total; $omitted lines omitted here")
            if (repeatsRemoved > 0) append(", $repeatsRemoved repeated lines collapsed")
            append('.')
            append(recovery)
            append("]\n")
            if (important.isNotEmpty()) {
                append("[error-like lines from the omitted part]\n")
                important.forEach { append(it).append('\n') }
                append("[end of error-like lines]\n")
            }
            tail.forEachIndexed { i, line -> append(line); if (i < tail.lastIndex) append('\n') }
        }
    }

    /**
     * Unlike digest's stable, idempotent normal path, pressure relief may need
     * to reduce a previously digested result to a smaller budget. Keep its
     * real call ID and error excerpts rather than inventing original line numbers.
     */
    fun fit(text: String, maxChars: Int, toolCallId: String?): String {
        if (maxChars <= 0 || text.length <= maxChars) return text
        val current = digest(text, maxChars, toolCallId)
        if (current.length <= maxChars) return current
        val pointer = "$MARKER_START context pressure; earlier digest excerpt.${recoveryHint(toolCallId)}]\n"
        if (pointer.length >= maxChars) return TaskContextRecovery.excerpt(pointer, maxChars)
        val room = maxChars - pointer.length
        val important = current.lineSequence().filter { IMPORTANT.containsMatchIn(it) }
            .take(6).map { TaskContextRecovery.excerpt(it, 180) }.joinToString("\n")
        val errors = if (important.isBlank()) "" else
            TaskContextRecovery.excerpt(important, room / 3) + "\n"
        return pointer + errors + TaskContextRecovery.excerpt(current, room - errors.length)
    }

    private fun recoveryHint(toolCallId: String?): String = toolCallId?.let {
        " Full output kept on device: read_tool_output tool_call_id=${kotlinx.serialization.json.JsonPrimitive(it)} with offset/limit."
    }.orEmpty()

    /** Runs of the same line become the line and a "(repeated N more times)" note. */
    internal fun collapseRepeats(lines: List<String>): List<String> {
        if (lines.size < 3) return lines
        val out = ArrayList<String>(lines.size)
        var i = 0
        while (i < lines.size) {
            var j = i + 1
            while (j < lines.size && lines[j] == lines[i]) j++
            val run = j - i
            out += lines[i]
            if (run > 2) out += "  … (previous line repeated ${run - 1} more times)"
            else if (run == 2) out += lines[i]
            i = j
        }
        return out
    }

    private fun takeLinesWithin(lines: List<String>, budget: Int, fromEnd: Boolean): List<String> {
        val picked = ArrayList<String>()
        var used = 0
        val order = if (fromEnd) lines.indices.reversed() else lines.indices
        for (i in order) {
            val line = lines[i]
            val cost = line.length + 1
            if (used + cost > budget) {
                // A single very long line still contributes its visible part.
                if (picked.isEmpty() && budget > 64) picked += if (fromEnd) line.takeLast(budget - 1) else line.take(budget - 1)
                break
            }
            picked += line
            used += cost
        }
        return if (fromEnd) picked.asReversed() else picked
    }
}
