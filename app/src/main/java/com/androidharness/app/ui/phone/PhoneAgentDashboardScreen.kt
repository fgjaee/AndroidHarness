package com.androidharness.app.ui.phone

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.androidharness.app.AppContainer
import com.androidharness.app.agent.TaskRecord
import com.androidharness.app.automation.AutomationSchedule
import com.androidharness.app.automation.AutomationStatus
import com.androidharness.app.automation.AutomationTask
import com.androidharness.app.data.AppSettings
import com.androidharness.app.phone.HarnessPhoneService
import com.androidharness.app.phone.PhoneActionOutcome
import com.androidharness.app.phone.PhoneActionRecord
import com.androidharness.app.phone.PhoneAgentFormat
import com.androidharness.app.phone.PhoneAgentMonitor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val GoodGreen = Color(0xFF2E7D32)
private val BadRed = Color(0xFFC62828)
private val WarnAmber = Color(0xFFEF6C00)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneAgentDashboardScreen(container: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val monitor by PhoneAgentMonitor.state.collectAsStateWithLifecycle()
    val runningSessions by container.runManager.runningSessionIds.collectAsStateWithLifecycle()
    val sessions by container.sessions.sessions.collectAsStateWithLifecycle(initialValue = emptyList())
    val projects by container.db.dao().projectsFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val tasks by container.automation.repository.tasks.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val providers by container.providers.providers.collectAsStateWithLifecycle(initialValue = emptyList())

    val sessionId = monitor.sessionId
    val emptyRecord = remember { MutableStateFlow(TaskRecord()) }
    val recordFlow = remember(sessionId) {
        sessionId?.let { container.runManager.controls.flow(it) } ?: emptyRecord
    }
    val record by recordFlow.collectAsStateWithLifecycle()
    var accessibilityOn by remember { mutableStateOf(HarnessPhoneService.current != null) }
    var liveTick by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        while (isActive) {
            accessibilityOn = HarnessPhoneService.current != null
            if (accessibilityOn) PhoneAgentMonitor.captureLivePreview()
            liveTick = System.currentTimeMillis()
            delay(2500)
        }
    }

    val session = sessions.firstOrNull { it.id == sessionId }
    val goal = record.goal
    val objective = goal?.text?.takeIf { it.isNotBlank() } ?: session?.title?.takeIf { it.isNotBlank() }
    val doneParts = goal?.parts?.count { it.done } ?: 0
    val totalParts = goal?.parts?.size ?: 0
    val status = when {
        monitor.emergencyStop -> "EMERGENCY STOP"
        record.status == "paused" || monitor.pauseRequested -> "PAUSED"
        record.status == "running" || sessionId in runningSessions -> "RUNNING"
        record.status == "interrupted" -> "INTERRUPTED"
        else -> "IDLE"
    }
    val activeProvider = providers.firstOrNull { it.id == settings.activeProviderId } ?: providers.firstOrNull()
    val providerKey = activeProvider?.let { container.providers.apiKey(it.id) }
    val backendConnected = activeProvider != null && !providerKey.isNullOrBlank()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Phone Agent") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { scope.launch { PhoneAgentMonitor.captureLivePreview() } }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh preview")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            StatusCard(status, record, monitor.lastTool, sessionId, runningSessions, providers, activeProvider, backendConnected, accessibilityOn) {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }

            SectionCard("Current objective") {
                if (objective == null) {
                    Text("No objective recorded for this session. Start an agent task and approve phone control to see it here.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(objective, style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (totalParts > 0) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { doneParts.toFloat() / totalParts }, modifier = Modifier.fillMaxWidth())
                        Text("$doneParts of $totalParts goal steps done", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (record.status == "running") {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                if (!record.reason.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(record.reason!!, style = MaterialTheme.typography.bodySmall, color = WarnAmber)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Status: ${record.status} · tool: ${monitor.lastTool ?: "none"} · last activity: ${if (monitor.lastActivityAt > 0) ago(monitor.lastActivityAt) else "never"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard("Execution controls") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (monitor.pauseRequested || record.status == "paused") {
                        Button(
                            onClick = {
                                val id = sessionId ?: return@Button
                                PhoneAgentMonitor.clearPause()
                                scope.launch {
                                    val key = activeProvider?.let { container.providers.apiKey(it.id) }.orEmpty()
                                        .ifBlank { container.providers.harnessApiKey() }
                                    container.runManager.resumeTask(id, key)
                                }
                            },
                            enabled = sessionId != null && !monitor.emergencyStop,
                            modifier = Modifier.weight(1f),
                        ) { Icon(Icons.Outlined.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Resume") }
                    } else {
                        FilledTonalButton(
                            onClick = { PhoneAgentMonitor.requestPause() },
                            enabled = sessionId != null && record.status == "running" && !record.status.equals("paused") && !monitor.emergencyStop,
                            modifier = Modifier.weight(1f),
                        ) { Icon(Icons.Outlined.Pause, null); Spacer(Modifier.width(4.dp)); Text("Pause") }
                    }
                    OutlinedButton(
                        onClick = {
                            sessionId?.let { container.runManager.stop(it) }
                            PhoneAgentMonitor.clearPause()
                            PhoneAgentMonitor.endSession()
                        },
                        enabled = sessionId != null && (record.status == "running" || record.status == "paused" || record.status == "interrupted") && !monitor.emergencyStop,
                        modifier = Modifier.weight(1f),
                    ) { Icon(Icons.Outlined.Stop, null); Spacer(Modifier.width(4.dp)); Text("Cancel") }
                }
                if (monitor.pauseRequested && record.status != "paused") {
                    Text("Pause requested — the phone agent pauses before its next action.", style = MaterialTheme.typography.labelSmall, color = WarnAmber)
                }
                Spacer(Modifier.height(4.dp))
                if (monitor.emergencyStop) {
                    Button(
                        onClick = { PhoneAgentMonitor.clearEmergencyStop() },
                        colors = ButtonDefaults.buttonColors(containerColor = WarnAmber),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Clear emergency stop") }
                } else {
                    Button(
                        onClick = {
                            PhoneAgentMonitor.requestEmergencyStop()
                            sessionId?.let { container.runManager.stop(it) }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BadRed),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Icon(Icons.Outlined.Warning, null); Spacer(Modifier.width(6.dp)); Text("Emergency stop") }
                }
            }

            SectionCard("Floating control overlay") {
                val overlayEnabled by PhoneAgentOverlaySettings.enabled.collectAsStateWithLifecycle()
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Show compact control over other apps", style = MaterialTheme.typography.bodyMedium)
                        Text("Drag to move, tap the arrow to collapse; hide it here or with its close button.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(
                        checked = overlayEnabled,
                        onCheckedChange = { PhoneAgentOverlaySettings.init(context); PhoneAgentOverlaySettings.setEnabled(it) },
                    )
                }
            }

            SectionCard("Live screen observation") {
                val preview = PhoneAgentMonitor.preview
                val observation = monitor.observation
                if (preview != null && !preview.isRecycled) {
                    Image(
                        bitmap = preview.asImageBitmap(),
                        contentDescription = "Live screen preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            observation.note ?: if (accessibilityOn) "Waiting for the first screen capture…" else "Accessibility service is off",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "source=${observation.source} · app=${observation.foregroundPackage ?: "?"} · elements=${observation.elementCount} · " +
                        "captured=${if (observation.capturedAt > 0) ago(observation.capturedAt) else "never"} · previewTick=${ago(liveTick)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (observation.note != null) {
                    Text(observation.note!!, style = MaterialTheme.typography.labelSmall, color = WarnAmber)
                }
                if (!accessibilityOn) {
                    Spacer(Modifier.height(4.dp))
                    Text("Enable AndroidHarness Phone Agent in Accessibility settings to capture the live screen.", style = MaterialTheme.typography.bodySmall)
                }
            }

            SectionCard("Token usage & estimated cost") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Metric("Input", PhoneAgentFormat.formatTokens(session?.totalInputTokens ?: 0), Modifier.weight(1f))
                    Metric("Output", PhoneAgentFormat.formatTokens(session?.totalOutputTokens ?: 0), Modifier.weight(1f))
                    Metric("Run tokens", PhoneAgentFormat.formatTokens(record.usedTokens), Modifier.weight(1f))
                    Metric("Est. cost", PhoneAgentFormat.formatCost(record.usedCost), Modifier.weight(1f))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Session total input/output from saved usage; run tokens and cost update live from the active task.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard("Action history") {
                if (monitor.actions.isEmpty()) {
                    Text("No phone actions recorded yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    monitor.actions.take(40).forEach { ActionRow(it) }
                }
            }

            SectionCard("Saved automations") {
                val project = projects.firstOrNull { it.id == session?.projectId } ?: projects.firstOrNull()
                Button(
                    onClick = {
                        val title = objective?.take(60)?.ifBlank { null } ?: return@Button
                        if (project == null) return@Button
                        container.automation.repository.save(
                            AutomationTask(
                                title = title,
                                prompt = objective,
                                projectId = project.id,
                                projectName = project.name,
                                providerId = settings.activeProviderId,
                                model = settings.activeModel,
                                schedule = AutomationSchedule.MANUAL,
                            ),
                        )
                    },
                    enabled = !objective.isNullOrBlank() && project != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(6.dp)); Text(if (project == null) "Create a project to save automations" else "Save current objective as automation") }
                Spacer(Modifier.height(6.dp))
                if (tasks.isEmpty()) {
                    Text("No saved automations yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    tasks.forEach { task ->
                        AutomationRow(
                            task = task,
                            onRun = { container.automation.runNow(task.id) },
                            onDelete = {
                                container.automation.repository.delete(task.id)
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun StatusCard(
    status: String,
    record: TaskRecord,
    lastTool: String?,
    sessionId: String?,
    runningSessions: Set<String>,
    providers: List<com.androidharness.app.llm.ProviderConfig>,
    activeProvider: com.androidharness.app.llm.ProviderConfig?,
    backendConnected: Boolean,
    accessibilityOn: Boolean,
    onOpenAccessibility: () -> Unit,
) {
    SectionCard("Status") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        when (status) {
                            "RUNNING" -> GoodGreen
                            "PAUSED", "EMERGENCY STOP", "INTERRUPTED" -> WarnAmber
                            else -> MaterialTheme.colorScheme.outline
                        },
                    ),
            )
            Spacer(Modifier.width(8.dp))
            Text(status, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text(
                if (sessionId != null) "session ${sessionId.take(8)}${if (sessionId in runningSessions) " · active" else ""}" else "no phone session",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            StatusChip(
                label = "Backend",
                value = if (backendConnected) activeProvider?.name ?: activeProvider?.model ?: "Connected" else if (activeProvider != null) "Missing API key" else "Not configured",
                good = backendConnected,
                modifier = Modifier.weight(1f),
            )
            StatusChip(
                label = "Accessibility",
                value = if (accessibilityOn) "Connected" else "Off",
                good = accessibilityOn,
                modifier = Modifier.weight(1f),
            )
        }
        if (!accessibilityOn) {
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onOpenAccessibility) {
                Icon(Icons.Outlined.AccessibilityNew, null)
                Spacer(Modifier.width(6.dp))
                Text("Open Accessibility settings")
            }
        }
        if (providers.isNotEmpty() && !backendConnected) {
            Text("Add an API key for the active backend in Providers settings.", style = MaterialTheme.typography.labelSmall, color = WarnAmber)
        }
    }
}

@Composable
private fun StatusChip(label: String, value: String, good: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = if (good) GoodGreen else BadRed)
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ActionRow(action: PhoneActionRecord) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            if (action.outcome == PhoneActionOutcome.SUCCESS) "✓" else "✕",
            color = if (action.outcome == PhoneActionOutcome.SUCCESS) GoodGreen else BadRed,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(action.summary, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${action.tool} · ${timeOf(action.timestamp)}${action.detail?.takeIf { it.isNotBlank() }?.let { " · ${it.take(90)}" } ?: ""}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AutomationRow(task: AutomationTask, onRun: () -> Unit, onDelete: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(task.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${task.schedule} · ${task.lastStatus}" + (task.lastMessage?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onRun, enabled = task.lastStatus != AutomationStatus.RUNNING && task.lastStatus != AutomationStatus.QUEUED) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null)
            Text("Replay")
        }
        IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, contentDescription = "Delete ${task.title}") }
    }
}

private fun timeOf(timestamp: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestamp))

private fun ago(timestamp: Long): String {
    if (timestamp <= 0L) return "never"
    val seconds = ((System.currentTimeMillis() - timestamp) / 1000).coerceAtLeast(0)
    return "${PhoneAgentFormat.formatDuration(seconds * 1000)} ago"
}
