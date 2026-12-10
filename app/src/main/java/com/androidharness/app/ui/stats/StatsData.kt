package com.androidharness.app.ui.stats

import com.androidharness.app.data.db.ModelUsagePojo
import com.androidharness.app.data.db.SessionEntity
import com.androidharness.app.data.db.StatsUsagePojo
import com.androidharness.app.data.db.TaskUsagePojo
import java.time.Instant
import java.time.ZoneId

internal data class StatsWindow(val since: Long, val until: Long)

internal enum class StatsRange(val label: String, private val days: Long?) {
    DAY("Today", 1),
    WEEK("1 week", 7),
    MONTH("1 month", 30),
    LIFETIME("Lifetime", null);

    fun window(now: Long, zone: ZoneId = ZoneId.systemDefault()): StatsWindow {
        val count = days ?: return StatsWindow(0, Long.MAX_VALUE)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return StatsWindow(today.minusDays(count - 1).atStartOfDay(zone).toInstant().toEpochMilli(),
            today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
    }
}

internal data class StatsBundle(
    val input: Long = 0,
    val output: Long = 0,
    val cached: Long = 0,
    val cacheWrite: Long = 0,
    val requests: Long = 0,
    val sessionCount: Int = 0,
    /** Best session cache hit rate from usage in the selected window. */
    val peakHitRate: Double? = null,
    /** Requests whose cache numbers the provider reported; the rest are app estimates. */
    val reportedRequests: Long = 0,
    /** Requests with a dated usage row; Lifetime totals can also include older undated session totals. */
    val datedRequests: Long = requests,
) {
    val freshInput: Long get() = (input - cached - cacheWrite).coerceAtLeast(0)
    val inputPerRequest: Long? get() = if (requests > 0) input / requests else null
    val outputPerRequest: Long? get() = if (requests > 0) output / requests else null
    /** Share of requests with provider-reported cache usage, or null without dated requests. */
    val reportedShare: Double? get() = if (datedRequests > 0) reportedRequests.toDouble() / datedRequests else null
}

/** One conversation's usage in the window; [rows] keep the per-model split for pricing. */
internal data class SessionUsage(val sessionId: String, val title: String, val rows: List<StatsUsagePojo>) {
    val input: Long get() = rows.sumOf { it.inputTokens }
    val output: Long get() = rows.sumOf { it.outputTokens }
    val cached: Long get() = rows.sumOf { it.cachedTokens }
    val requests: Long get() = rows.sumOf { it.requests }
    val hitRate: Double? get() = if (input > 0) cached.toDouble() / input else null
}

internal data class StatsSnapshot(
    val bundle: StatsBundle = StatsBundle(),
    val byModel: List<ModelUsagePojo> = emptyList(),
    val bySession: List<SessionUsage> = emptyList(),
)

/** Conversations with dated usage in the window, largest first. Deleted chats keep their usage under a short id. */
internal fun sessionBreakdown(rows: List<StatsUsagePojo>, titles: Map<String, String>, limit: Int = 10): List<SessionUsage> =
    rows.groupBy { it.sessionId }
        .map { (id, sessionRows) -> SessionUsage(id, chatLabel(id, titles), sessionRows) }
        .sortedByDescending { it.input + it.output }
        .take(limit)

/** The hero, breakdown and cache metrics share one dated request snapshot. */
internal fun statsSnapshot(
    rows: List<StatsUsagePojo>,
    lifetimeSessions: List<SessionEntity>? = null,
    titles: Map<String, String> = emptyMap(),
): StatsSnapshot {
    // Older versions saved only session totals. Keep them in Lifetime without
    // inventing dates for those requests or attributing them to a recent chat touch.
    val totals = lifetimeSessions?.map { s ->
        StatsUsagePojo(s.id, "", "", s.totalInputTokens, s.totalOutputTokens,
            s.totalCachedTokens, s.totalCacheWriteTokens, s.requestCount)
    } ?: rows
    val sessionTotals = totals.groupBy { it.sessionId }
    val bundle = StatsBundle(totals.sumOf { it.inputTokens }, totals.sumOf { it.outputTokens },
        totals.sumOf { it.cachedTokens }, totals.sumOf { it.cacheWriteTokens }, totals.sumOf { it.requests },
        sessionTotals.size, sessionTotals.values.mapNotNull { session ->
            val input = session.sumOf { it.inputTokens }
            if (input > 0) session.sumOf { it.cachedTokens }.toDouble() / input else null
        }.maxOrNull(), rows.sumOf { it.reportedRequests }, rows.sumOf { it.requests })
    val models = rows.groupBy { it.providerName to it.model }.map { (identity, modelRows) ->
        ModelUsagePojo(identity.first, identity.second, modelRows.sumOf { it.inputTokens },
            modelRows.sumOf { it.outputTokens }, modelRows.sumOf { it.cachedTokens },
            modelRows.sumOf { it.cacheWriteTokens }, modelRows.sumOf { it.requests },
            peakInputTokens = modelRows.sumOf { it.peakInputTokens },
            peakOutputTokens = modelRows.sumOf { it.peakOutputTokens },
            peakCachedTokens = modelRows.sumOf { it.peakCachedTokens },
            peakCacheWriteTokens = modelRows.sumOf { it.peakCacheWriteTokens })
    }.sortedByDescending { it.totalTokens }
    return StatsSnapshot(bundle, models, sessionBreakdown(rows, titles))
}

/** What started a usage group: a task run or one of the requests made beside it. */
internal enum class TaskKind { TASK, SIDE_QUESTION, GOAL_CHECK, LIVE_MODE }

internal fun taskKind(turnId: String): TaskKind = when {
    turnId.startsWith("btw:") -> TaskKind.SIDE_QUESTION
    turnId.startsWith("goal:") -> TaskKind.GOAL_CHECK
    turnId.startsWith("live:") -> TaskKind.LIVE_MODE
    else -> TaskKind.TASK
}

/** One task's usage (all models), labeled with its first prompt and chat title. */
internal data class TaskUsage(
    val sessionId: String,
    val turnId: String,
    val kind: TaskKind,
    val label: String,
    val chatTitle: String,
    val rows: List<TaskUsagePojo>,
) {
    val input: Long get() = rows.sumOf { it.inputTokens }
    val output: Long get() = rows.sumOf { it.outputTokens }
    val cached: Long get() = rows.sumOf { it.cachedTokens }
    val requests: Long get() = rows.sumOf { it.requests }
    val startedAt: Long get() = rows.minOf { it.startedAt }
    val endedAt: Long get() = rows.maxOf { it.endedAt }
    val hitRate: Double? get() = if (input > 0) cached.toDouble() / input else null
    val inputPerRequest: Long? get() = if (requests > 0) input / requests else null
}

/**
 * Tasks with usage in the window, largest first. Side questions, goal checks and
 * Live Mode turns are grouped per chat so the list shows real tasks first.
 */
internal fun taskBreakdown(rows: List<TaskUsagePojo>, titles: Map<String, String>, limit: Int = 10): List<TaskUsage> {
    val grouped = rows.groupBy { row ->
        val kind = taskKind(row.turnId)
        if (kind == TaskKind.TASK) row.sessionId to row.turnId else row.sessionId to kind.name
    }
    return grouped.map { (key, taskRows) ->
        val kind = taskKind(taskRows.first().turnId)
        val chat = chatLabel(key.first, titles)
        val label = when (kind) {
            TaskKind.TASK -> taskRows.firstNotNullOfOrNull { it.prompt?.lineSequence()?.firstOrNull { line -> line.isNotBlank() }?.trim() }
                ?.take(80) ?: "Task ${key.second.take(8)}"
            TaskKind.SIDE_QUESTION -> "Side questions"
            TaskKind.GOAL_CHECK -> "Goal checks"
            TaskKind.LIVE_MODE -> "Live Mode"
        }
        TaskUsage(key.first, key.second, kind, label, chat, taskRows)
    }.sortedByDescending { it.input + it.output }.take(limit)
}

/** A chat's title, "Automation planning" for the automation planner's requests, else a short id. */
internal fun chatLabel(sessionId: String, titles: Map<String, String>): String =
    titles[sessionId]?.takeIf { it.isNotBlank() }
        ?: if (sessionId == com.androidharness.app.automation.AutomationAiPlanner.USAGE_SESSION) "Automation planning" else "Chat ${sessionId.take(8)}"
