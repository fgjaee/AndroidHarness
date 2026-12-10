package com.androidharness.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidharness.app.AppContainer
import com.androidharness.app.R
import com.androidharness.app.data.env.CapabilityLevel
import com.androidharness.app.data.env.EnvState
import com.androidharness.app.data.env.ShizukuState
import com.androidharness.app.data.env.UserServiceState
import com.androidharness.app.ui.theme.LocalStatusColors
import kotlinx.coroutines.launch

/**
 * One glance at every execution backend: app shell, Linux environment, Shizuku,
 * Wireless ADB and root. Reads state only; "Check again" re-probes connections
 * the same way the Troubleshooting page does, without requesting new access.
 */
@Composable
internal fun BackendCapabilitiesCard(
    container: AppContainer,
    envState: EnvState,
    shizukuState: ShizukuState,
    serviceState: UserServiceState,
) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    val rootState by container.deviceAccess.root.state.collectAsState()
    // Recomputed whenever a backend's state changes or the user asks to check again.
    val rows = remember(envState, shizukuState, serviceState, rootState, refresh) { container.deviceAccess.capabilities() }
    val ok = LocalStatusColors.current.success
    Card(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.backend_dashboard_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.backend_dashboard_intro), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            rows.forEach { row ->
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val (icon, tint) = when (row.level) {
                        CapabilityLevel.READY -> Icons.Outlined.CheckCircle to ok
                        CapabilityLevel.NEEDS_ACTION -> Icons.Outlined.RadioButtonUnchecked to MaterialTheme.colorScheme.onSurfaceVariant
                        CapabilityLevel.UNAVAILABLE -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.error
                    }
                    Icon(icon, null, tint = tint, modifier = Modifier.padding(top = 2.dp).size(20.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(row.name, style = MaterialTheme.typography.titleSmall)
                        Text(row.status, style = MaterialTheme.typography.bodyMedium)
                        Text(row.enables, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        row.nextStep?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
            TextButton(onClick = { scope.launch { runCatching { container.deviceAccess.checkConnections() }; refresh++ } }) {
                Text(stringResource(R.string.backend_dashboard_check))
            }
        }
    }
}
