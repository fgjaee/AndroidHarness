package com.androidharness.app.ui.phone

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.androidharness.app.AppContainer
import com.androidharness.app.agent.TaskRecord
import com.androidharness.app.phone.PhoneAgentMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Persistent preferences for the floating phone agent control. */
object PhoneAgentOverlaySettings {
    private const val PREFS = "phone_agent_overlay"
    private var prefs: android.content.SharedPreferences? = null

    val enabled = MutableStateFlow(true)
    val collapsed = MutableStateFlow(true)
    val offsetX = MutableStateFlow(0f)
    val offsetY = MutableStateFlow(120f)

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        enabled.value = p.getBoolean("enabled", true)
        collapsed.value = p.getBoolean("collapsed", true)
        offsetX.value = p.getFloat("offset_x", 0f)
        offsetY.value = p.getFloat("offset_y", 120f)
    }

    fun setEnabled(value: Boolean) {
        enabled.value = value
        prefs?.edit()?.putBoolean("enabled", value)?.apply()
    }

    fun setCollapsed(value: Boolean) {
        collapsed.value = value
        prefs?.edit()?.putBoolean("collapsed", value)?.apply()
    }

    fun setOffset(x: Float, y: Float) {
        offsetX.value = x
        offsetY.value = y
        prefs?.edit()?.putFloat("offset_x", x)?.putFloat("offset_y", y)?.apply()
    }
}

@Composable
fun PhoneAgentOverlayHost(container: AppContainer, onOpenDashboard: () -> Unit) {
    val context = LocalContext.current
    remember { PhoneAgentOverlaySettings.init(context); true }
    val enabled by PhoneAgentOverlaySettings.enabled.collectAsStateWithLifecycle()
    val collapsed by PhoneAgentOverlaySettings.collapsed.collectAsStateWithLifecycle()
    val offsetX by PhoneAgentOverlaySettings.offsetX.collectAsStateWithLifecycle()
    val offsetY by PhoneAgentOverlaySettings.offsetY.collectAsStateWithLifecycle()
    val monitor by PhoneAgentMonitor.state.collectAsStateWithLifecycle()
    val running by container.runManager.runningSessionIds.collectAsStateWithLifecycle()
    val providers by container.providers.providers.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()

    if (!enabled) return

    val sessionId = monitor.sessionId
    val emptyRecord = remember { MutableStateFlow(TaskRecord()) }
    val recordFlow = remember(sessionId) {
        sessionId?.let { container.runManager.controls.flow(it) } ?: emptyRecord
    }
    val record by recordFlow.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current

    val screenW = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenH = with(density) { configuration.screenHeightDp.dp.toPx() }
    val cardWidth = with(density) { (if (collapsed) 170 else 280).dp.toPx() }
    val cardHeight = with(density) { (if (collapsed) 56 else 300).dp.toPx() }
    val maxX = (screenW - cardWidth).coerceAtLeast(0f)
    val maxY = (screenH - cardHeight).coerceAtLeast(0f)
    val x = offsetX.coerceIn(0f, maxX)
    val y = offsetY.coerceIn(0f, maxY)

    val paused = record.status == "paused" || monitor.pauseRequested
    val runningNow = record.status == "running" || sessionId in running
    val statusText = when {
        monitor.emergencyStop -> "EMERGENCY STOP"
        paused -> "PAUSED"
        runningNow -> "RUNNING"
        monitor.active -> "PHONE ACTIVE"
        else -> "IDLE"
    }
    val statusColor = when {
        monitor.emergencyStop || paused -> Color(0xFFEF6C00)
        runningNow -> Color(0xFF2E7D32)
        else -> MaterialTheme.colorScheme.outline
    }

    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(x.roundToInt(), y.roundToInt()),
        properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Card(
            modifier = Modifier.width(if (collapsed) 170.dp else 280.dp),
            shape = RoundedCornerShape(18.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier
                        .pointerInput(maxX, maxY) {
                            detectDragGestures(
                                onDragEnd = { PhoneAgentOverlaySettings.setOffset(x, y) },
                                onDragCancel = { PhoneAgentOverlaySettings.setOffset(x, y) },
                            ) { change, drag ->
                                change.consume()
                                PhoneAgentOverlaySettings.setOffset(
                                    (x + drag.x).coerceIn(0f, maxX),
                                    (y + drag.y).coerceIn(0f, maxY),
                                )
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(50))
                            .background(statusColor),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (collapsed) "Phone · $statusText" else "Phone Agent · $statusText",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    IconButton(
                        onClick = { PhoneAgentOverlaySettings.setCollapsed(!collapsed) },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            if (collapsed) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                            contentDescription = if (collapsed) "Expand phone agent controls" else "Collapse phone agent controls",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (!collapsed) {
                    val objective = record.goal?.text?.takeIf { it.isNotBlank() }
                    Text(
                        objective ?: "No active phone objective",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                    Spacer(Modifier.width(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        if (paused) {
                            Button(
                                onClick = {
                                    PhoneAgentMonitor.clearPause()
                                    val id = sessionId ?: return@Button
                                    scope.launch {
                                        val key = providers.firstOrNull()?.let { container.providers.apiKey(it.id) }.orEmpty()
                                            .ifBlank { container.providers.harnessApiKey() }
                                        container.runManager.resumeTask(id, key)
                                    }
                                },
                                enabled = sessionId != null && !monitor.emergencyStop,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) { Icon(Icons.Outlined.PlayArrow, null, Modifier.size(16.dp)); Text("Resume", style = MaterialTheme.typography.labelSmall) }
                        } else {
                            Button(
                                onClick = { PhoneAgentMonitor.requestPause() },
                                enabled = sessionId != null && runningNow && !monitor.emergencyStop,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) { Icon(Icons.Outlined.Pause, null, Modifier.size(16.dp)); Text("Pause", style = MaterialTheme.typography.labelSmall) }
                        }
                        Button(
                            onClick = {
                                sessionId?.let { container.runManager.stop(it) }
                                PhoneAgentMonitor.clearPause()
                                PhoneAgentMonitor.endSession()
                            },
                            enabled = sessionId != null && (runningNow || paused || record.status == "interrupted") && !monitor.emergencyStop,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) { Icon(Icons.Outlined.Stop, null, Modifier.size(16.dp)); Text("Cancel", style = MaterialTheme.typography.labelSmall) }
                    }
                    if (monitor.emergencyStop) {
                        Button(
                            onClick = { PhoneAgentMonitor.clearEmergencyStop() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF6C00)),
                            modifier = Modifier.padding(top = 4.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) { Text("Clear emergency stop", style = MaterialTheme.typography.labelSmall) }
                    } else {
                        Button(
                            onClick = {
                                PhoneAgentMonitor.requestEmergencyStop()
                                sessionId?.let { container.runManager.stop(it) }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                            modifier = Modifier.padding(top = 4.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) { Icon(Icons.Outlined.Warning, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Emergency stop", style = MaterialTheme.typography.labelSmall) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                        TextButton(onClick = onOpenDashboard) {
                            Icon(Icons.Outlined.OpenInNew, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Dashboard", style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { PhoneAgentOverlaySettings.setEnabled(false) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Hide floating control", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
