package com.androidharness.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.androidharness.app.AppContainer
import com.androidharness.app.R
import com.androidharness.app.agent.ExecutionProfile
import com.androidharness.app.agent.ExecutionProfiles
import com.androidharness.app.data.AppSettings
import com.androidharness.app.data.SpendingLimits
import com.androidharness.app.ui.common.formatTokenCount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Execution profile, context budget, spending limits and the request audit, in Agent settings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CostControlsSection(container: AppContainer, settings: AppSettings, scope: CoroutineScope) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.cost_controls_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.cost_controls_intro), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            SettingsAnchor(R.string.cost_profile_title) { Column {
            Text(stringResource(R.string.cost_profile_title), style = MaterialTheme.typography.titleSmall)
            for (profile in ExecutionProfile.entries) {
                val (title, description) = when (profile) {
                    ExecutionProfile.ECONOMY -> R.string.cost_profile_economy to R.string.cost_profile_economy_desc
                    ExecutionProfile.BALANCED -> R.string.cost_profile_balanced to R.string.cost_profile_balanced_desc
                    ExecutionProfile.PERFORMANCE -> R.string.cost_profile_performance to R.string.cost_profile_performance_desc
                }
                Row(
                    Modifier.fillMaxWidth().selectable(selected = settings.executionProfile == profile, role = Role.RadioButton) {
                        scope.launch { container.settings.setExecutionProfile(profile) }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = settings.executionProfile == profile, onClick = null)
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(description), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            } }

            SettingsAnchor(R.string.cost_budget_title) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.cost_budget_title), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (choice in ExecutionProfiles.CONTEXT_BUDGET_CHOICES) {
                    val auto = ExecutionProfiles.policy(settings.executionProfile).autoContextBudget
                    val label = if (choice == 0) stringResource(R.string.cost_budget_auto) +
                        (if (auto > 0) " (${formatTokenCount(auto.toLong())})" else "") else formatTokenCount(choice.toLong())
                    FilterChip(selected = settings.contextBudgetTokens == choice, label = { Text(label) },
                        onClick = { scope.launch { container.settings.setContextBudgetTokens(choice) } })
                }
            }
            Text(stringResource(R.string.cost_budget_desc), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }

            var daily by rememberSaveable(settings.dailySpendLimit) { mutableStateOf(trimDollars(settings.dailySpendLimit)) }
            var chat by rememberSaveable(settings.sessionSpendLimit) { mutableStateOf(trimDollars(settings.sessionSpendLimit)) }
            var invalid by remember { mutableStateOf(false) }
            OutlinedTextField(daily, { daily = it; invalid = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.cost_daily_limit)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(chat, { chat = it; invalid = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.cost_chat_limit)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Text(stringResource(if (invalid) R.string.cost_limit_invalid else R.string.cost_limit_hint), style = MaterialTheme.typography.bodySmall,
                color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = {
                val d = daily.trim().ifEmpty { "0" }.toDoubleOrNull()
                val c = chat.trim().ifEmpty { "0" }.toDoubleOrNull()
                if (d == null || c == null || !d.isFinite() || !c.isFinite() || d < 0 || c < 0) invalid = true
                else scope.launch { container.settings.setDailySpendLimit(d); container.settings.setSessionSpendLimit(c) }
            }) { Text(stringResource(R.string.cost_limit_save)) }

            SubstepRoutingSettings(container, settings, scope)

            val today = container.spendLedger.today()
            Text(stringResource(R.string.cost_today, "$" + "%.4f".format(java.util.Locale.ROOT, today.cost), today.requests,
                formatTokenCount(today.inputTokens), formatTokenCount(today.outputTokens)), style = MaterialTheme.typography.bodyMedium)

            Text(stringResource(R.string.cost_audit_title), style = MaterialTheme.typography.titleSmall)
            val entries by container.requestAudit.entries.collectAsState()
            if (entries.isEmpty()) {
                Text(stringResource(R.string.cost_audit_empty), style = MaterialTheme.typography.bodySmall)
            } else {
                val summary = container.requestAudit.summary()
                Text(stringResource(R.string.cost_audit_summary, summary.requests, formatTokenCount(summary.averageTokens),
                    "%.0f%%".format(java.util.Locale.ROOT, summary.stableShare * 100), summary.headerBreaks),
                    style = MaterialTheme.typography.bodyMedium)
            }
            Text(stringResource(R.string.cost_audit_note), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (entries.isNotEmpty()) TextButton(onClick = { container.requestAudit.clear() }) { Text(stringResource(R.string.cost_audit_clear)) }
        }
    }
}

/** Opt-in cheaper model for compaction summaries. Off by default; never chosen automatically. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubstepRoutingSettings(container: AppContainer, settings: AppSettings, scope: CoroutineScope) {
    val providers by container.providers.providers.collectAsState(initial = emptyList())
    val enabledProviders = providers.filter { it.enabled }
    var providerId by rememberSaveable(settings.substepProviderId) { mutableStateOf(settings.substepProviderId) }
    var model by rememberSaveable(settings.substepModel) { mutableStateOf(settings.substepModel) }
    var on by rememberSaveable(settings.substepRouting) { mutableStateOf(settings.substepRouting) }
    LaunchedEffect(enabledProviders.map { it.id }) {
        if (providerId.isBlank()) enabledProviders.firstOrNull()?.let { providerId = it.id }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.cost_substep_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.cost_substep_desc), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = on, onCheckedChange = { checked ->
                on = checked
                if (!checked) scope.launch { container.settings.setSubstepRouting(false, providerId, model) }
            })
        }
        if (on) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (provider in enabledProviders) {
                    FilterChip(selected = providerId == provider.id, label = { Text(provider.name) }, onClick = { providerId = provider.id })
                }
            }
            OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.cost_substep_model)) })
            TextButton(enabled = providerId.isNotBlank() && model.isNotBlank(), onClick = {
                scope.launch { container.settings.setSubstepRouting(true, providerId, model) }
            }) { Text(stringResource(R.string.cost_substep_save)) }
            Text(stringResource(R.string.cost_substep_note), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun trimDollars(value: Double): String = if (value <= 0) "0" else SpendingLimits.formatDollars(value).trimEnd('0').trimEnd('.')
