package com.androidharness.app.phone

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import com.androidharness.app.agent.TaskPaused
import com.androidharness.app.tools.ToolFailure
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

enum class PhoneActionOutcome { SUCCESS, FAILURE }

data class PhoneActionRecord(
    val id: Long,
    val tool: String,
    val summary: String,
    val outcome: PhoneActionOutcome,
    val timestamp: Long,
    val detail: String? = null,
)

data class PhoneObservationPreview(
    val capturedAt: Long = 0L,
    val source: String = "none",
    val foregroundPackage: String? = null,
    val elementCount: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val note: String? = null,
)

data class PhoneAgentState(
    val sessionId: String? = null,
    val packages: List<String> = emptyList(),
    val route: List<String> = emptyList(),
    val active: Boolean = false,
    val startedAt: Long = 0L,
    val lastTool: String? = null,
    val lastActivityAt: Long = 0L,
    val observation: PhoneObservationPreview = PhoneObservationPreview(),
    val actions: List<PhoneActionRecord> = emptyList(),
    val previewRevision: Long = 0L,
    val pauseRequested: Boolean = false,
    val emergencyStop: Boolean = false,
)

/**
 * Process-wide live state of the phone agent. Fed by the existing phone tools
 * ([phoneAgentTools]) and read by the dashboard and floating overlay.
 */
object PhoneAgentMonitor {
    private const val MAX_ACTIONS = 200
    private const val PREVIEW_WIDTH = 420

    private val sequence = AtomicLong(0L)
    private val _state = MutableStateFlow(PhoneAgentState())
    val state: StateFlow<PhoneAgentState> = _state

    /** Latest preview bitmap; replaced (never recycled in place) so Compose can draw it safely. */
    @Volatile
    var preview: Bitmap? = null
        private set

    /** Throws when the dashboard asked for a pause or an emergency stop is latched. */
    fun beforeTool(sessionId: String?) {
        val snapshot = _state.value
        if (snapshot.emergencyStop) {
            throw ToolFailure("Emergency stop is active. Clear it from the Phone Agent dashboard before using phone tools.")
        }
        if (snapshot.pauseRequested && (snapshot.sessionId == null || snapshot.sessionId == sessionId)) {
            throw TaskPaused("Phone agent paused from the Phone Agent dashboard.")
        }
    }

    fun publishStart(sessionId: String?, apps: Collection<String>, route: List<String>) {
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                sessionId = sessionId ?: it.sessionId,
                packages = apps.toList(),
                route = route,
                active = true,
                startedAt = now,
                lastTool = "phone_start",
                lastActivityAt = now,
                observation = PhoneObservationPreview(capturedAt = 0L, note = "Run approved for ${apps.joinToString()}"),
            )
        }
        recordAction("phone_start", "Approved ${apps.joinToString()}", true, sessionId, null)
    }

    fun publishObservation(sessionId: String?, bitmap: Bitmap?, foregroundPackage: String?, elementCount: Int) {
        val now = System.currentTimeMillis()
        if (bitmap != null && !bitmap.isRecycled) {
            preview = scalePreview(bitmap)
        }
        _state.update {
            it.copy(
                sessionId = sessionId ?: it.sessionId,
                active = true,
                lastTool = "phone_observe",
                lastActivityAt = now,
                previewRevision = it.previewRevision + 1,
                observation = PhoneObservationPreview(
                    capturedAt = now,
                    source = "observation",
                    foregroundPackage = foregroundPackage,
                    elementCount = elementCount,
                    width = bitmap?.width ?: 0,
                    height = bitmap?.height ?: 0,
                ),
            )
        }
    }

    fun publishLivePreview(bitmap: Bitmap?, foregroundPackage: String?, note: String?) {
        val now = System.currentTimeMillis()
        if (bitmap != null && !bitmap.isRecycled) preview = scalePreview(bitmap)
        _state.update {
            it.copy(
                previewRevision = it.previewRevision + 1,
                observation = it.observation.copy(
                    capturedAt = if (bitmap != null) now else it.observation.capturedAt,
                    source = if (bitmap != null) "live" else it.observation.source,
                    foregroundPackage = foregroundPackage ?: it.observation.foregroundPackage,
                    width = bitmap?.width ?: it.observation.width,
                    height = bitmap?.height ?: it.observation.height,
                    note = note,
                ),
            )
        }
    }

    fun recordAction(
        tool: String,
        summary: String,
        success: Boolean,
        sessionId: String?,
        detail: String?,
    ) {
        val now = System.currentTimeMillis()
        val record = PhoneActionRecord(
            id = sequence.incrementAndGet(),
            tool = tool,
            summary = summary.take(160),
            outcome = if (success) PhoneActionOutcome.SUCCESS else PhoneActionOutcome.FAILURE,
            timestamp = now,
            detail = detail?.take(240),
        )
        _state.update { state ->
            state.copy(
                sessionId = sessionId ?: state.sessionId,
                lastTool = tool,
                lastActivityAt = now,
                actions = (listOf(record) + state.actions).take(MAX_ACTIONS),
            )
        }
    }

    fun requestPause() {
        _state.update { it.copy(pauseRequested = true) }
    }

    fun clearPause() {
        _state.update { it.copy(pauseRequested = false) }
    }

    fun requestEmergencyStop() {
        _state.update { it.copy(emergencyStop = true, pauseRequested = false, active = false) }
    }

    fun clearEmergencyStop() {
        _state.update { it.copy(emergencyStop = false) }
    }

    fun endSession(owner: String? = null) {
        _state.update { if (owner == null || it.sessionId == owner) it.copy(active = false, pauseRequested = false) else it }
    }

    /** Captures the live screen through the accessibility service for the preview card. */
    suspend fun captureLivePreview() {
        val service = HarnessPhoneService.current
        if (service == null) {
            publishLivePreview(null, null, "Accessibility service is off")
            return
        }
        val bitmap = screenshot(service)
        if (bitmap == null) {
            publishLivePreview(null, service.rootInActiveWindow?.packageName?.toString(), "Screen capture blocked (secure screen or capture unavailable)")
            return
        }
        val pkg = service.rootInActiveWindow?.packageName?.toString()
        publishLivePreview(bitmap, pkg, null)
        bitmap.recycle()
    }

    private suspend fun screenshot(service: HarnessPhoneService): Bitmap? =
        if (Build.VERSION.SDK_INT < 30) null else withTimeoutOrNull(4000) {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val buffer = result.hardwareBuffer
                        val copy = try {
                            Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.let { hardware ->
                                try { hardware.copy(Bitmap.Config.ARGB_8888, false) } finally { hardware.recycle() }
                            }
                        } catch (_: Exception) {
                            null
                        } finally {
                            buffer.close()
                        }
                        if (cont.isActive) cont.resume(copy) else copy?.recycle()
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                })
            }
        }

    private fun scalePreview(source: Bitmap): Bitmap {
        val width = source.width.coerceAtLeast(1)
        val height = source.height.coerceAtLeast(1)
        if (width <= PREVIEW_WIDTH) return source.copy(Bitmap.Config.ARGB_8888, false)
        val scaledHeight = (height.toLong() * PREVIEW_WIDTH / width).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, PREVIEW_WIDTH, scaledHeight, true)
    }
}

/** Pure text/formatting helpers shared by the dashboard UI and unit tests. */
object PhoneAgentFormat {
    fun formatTokens(tokens: Long): String = when {
        tokens < 1_000 -> tokens.toString()
        tokens < 1_000_000 -> {
            val thousands = tokens / 1_000.0
            if (thousands == thousands.toLong().toDouble()) "${thousands.toLong()}k" else "%.1fk".format(thousands)
        }
        else -> "%.2fM".format(tokens / 1_000_000.0)
    }

    fun formatCost(cost: Double): String = when {
        cost <= 0.0 -> "$0.0000"
        cost < 0.0001 -> "<$0.0001"
        cost < 1.0 -> "$%.4f".format(cost)
        else -> "$%.2f".format(cost)
    }

    fun formatDuration(millis: Long): String {
        val totalSeconds = (millis / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return if (minutes > 0) "${minutes}m ${seconds}s" else "${seconds}s"
    }

    fun goalProgress(goal: GoalStateView?): Pair<Int, Int>? {
        val parts = goal?.parts?.filter { it.isNotBlank() } ?: return null
        if (parts.isEmpty()) return null
        return goal.doneParts to parts.size
    }

    fun summarizeAction(args: kotlinx.serialization.json.JsonObject): String {
        val action = (args["action"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.ifBlank { "action" } ?: "action"
        val target = listOf("package_name", "element", "x", "y")
            .mapNotNull { key -> (args[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { "$key=$it" } }
            .joinToString(" ")
        return if (target.isBlank()) action else "$action · $target"
    }
}

/** Plain snapshot of the active goal used by pure progress formatting. */
data class GoalStateView(val parts: List<String>, val doneParts: Int)
