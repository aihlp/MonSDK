package com.medmonitoring.core.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.medmonitoring.app.R
import com.medmonitoring.core.domain.model.UniversalProgramDefinition
import com.medmonitoring.core.ingestion.SensorRegistry
import com.medmonitoring.core.ingestion.HealthConnectDataSource
import androidx.health.connect.client.PermissionController
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import com.medmonitoring.core.ingestion.PeriodicSyncWorker
import com.medmonitoring.core.domain.model.HealthConnectMappingRole
import com.medmonitoring.core.domain.model.HealthConnectRecordType
import com.medmonitoring.core.settings.CollectionSettings

@Composable
fun SensorLaboratory(
    program: UniversalProgramDefinition,
    registry: SensorRegistry,
    settings: CollectionSettings,
    healthConnectDataSource: HealthConnectDataSource
) {
    val sensors by registry.sensors.collectAsState()
    val collectionSettings by settings.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingHealthConnectType by remember { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { permissions ->
        pendingHealthConnectType?.let { type ->
            val recordType = HealthConnectRecordType.valueOf(type)
            if (!permissions.containsAll(healthConnectDataSource.permissionsFor(recordType))) {
                settings.setHealthConnectTypeEnabled(type, false)
            }
        }
        pendingHealthConnectType = null
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (sensors.isNotEmpty() || program.integrations.healthConnectMappings.isNotEmpty()) {
            Text(
                stringResource(R.string.sensor_lab_intro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (sensors.isEmpty()) {
            Text(stringResource(R.string.sensor_no_sensors), style = MaterialTheme.typography.bodyMedium)
        }
        sensors.forEachIndexed { index, sensor ->
            if (index > 0) HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(sensor.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        when {
                            !sensor.available -> stringResource(R.string.sensor_unavailable)
                            sensor.currentValue == null -> stringResource(R.string.sensor_waiting_value)
                            else -> "%.1f %s".format(sensor.currentValue, sensor.unit).trim()
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = sensor.id in collectionSettings.enabledSensorIds,
                    enabled = sensor.available,
                    onCheckedChange = { settings.setSensorEnabled(sensor.id, it) }
                )
            }
        }
        program.integrations.healthConnectMappings
            .filter { mapping ->
                mapping.role == HealthConnectMappingRole.PRIMARY_METRIC ||
                    mapping.metricMappings.isNotEmpty() ||
                    mapping.rules.isNotEmpty()
            }
            .forEachIndexed { index, mapping ->
                if (index > 0 || sensors.isNotEmpty()) HorizontalDivider()
                val primary = mapping.role == HealthConnectMappingRole.PRIMARY_METRIC
                val enabled = primary || mapping.recordType.name in collectionSettings.enabledHealthConnectTypes
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            mapping.recordType.name.replace('_', ' ').lowercase().replaceFirstChar(Char::uppercase),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            if (primary) stringResource(R.string.health_connect_primary_metric) else stringResource(R.string.health_connect_optional_context),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = enabled,
                        enabled = !primary && healthConnectDataSource.isAvailable(),
                        onCheckedChange = { checked ->
                            settings.setHealthConnectTypeEnabled(mapping.recordType.name, checked)
                            scope.launch {
                                PeriodicSyncWorker.resetChangesToken(context)
                            }
                            if (checked) {
                                pendingHealthConnectType = mapping.recordType.name
                                permissionLauncher.launch(healthConnectDataSource.permissionsFor(mapping.recordType))
                            }
                        }
                    )
                }
            }
    }
}
