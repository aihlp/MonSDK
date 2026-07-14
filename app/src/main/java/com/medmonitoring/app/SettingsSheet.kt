package com.medmonitoring.app

import android.app.AlarmManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.medmonitoring.core.ui.theme.LocalProgramVisuals
import com.medmonitoring.app.ui.MedViewModel
import com.medmonitoring.app.ui.localizedResource
import com.medmonitoring.core.config.ConfigStrictMode
import com.medmonitoring.core.domain.model.DataActionType
import com.medmonitoring.core.domain.model.ReminderTypeDefinition
import com.medmonitoring.core.domain.model.SettingsSectionType
import com.medmonitoring.core.reminders.scheduleAlarm
import com.medmonitoring.core.storage.entity.ReminderEntity
import java.util.UUID
import android.app.Activity
import android.content.ContextWrapper
import com.medmonitoring.core.premium.PremiumStatus
import com.medmonitoring.core.premium.PromoCodeResult
import com.medmonitoring.core.premium.AppFeature
import com.medmonitoring.core.premium.PremiumPolicy
import com.medmonitoring.core.ai.AiModelRegistry
import com.medmonitoring.core.ai.AiSettingsContract

/** Sections grouped under "Health tracking" — kept visually distinct from Reminders/Data/About
 * since they're all about what gets tracked, not how the app behaves. Sensor Laboratory is its
 * own group (raw sensor/threshold detail is a different kind of content from Units/Health Connect
 * and was making the Health card too dense). */
private val healthTrackingSectionTypes = setOf(
    SettingsSectionType.UnitsSection,
    SettingsSectionType.HealthConnectSection,
    SettingsSectionType.DevicesSection
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSheet(viewModel: MedViewModel, onDismiss: () -> Unit, onOpenAi: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val reminders by viewModel.reminders.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sections = viewModel.uiDefinition.settingsSections
        .filter { ConfigStrictMode.assertSettingsSectionAllowed(viewModel.uiDefinition, it) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.md)
        ) {
            Text(
                stringResource(R.string.settings),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = LocalProgramVisuals.current.spacing.screenHorizontalDp.dp, vertical = 12.dp)
            )

            // Order: Premium, AI, Reminders, Data, Health, Sensor Lab.
            SettingsGroupCard(Icons.Default.Star, premiumAccent, stringResource(R.string.premium_title)) {
                PremiumSettings(viewModel)
            }

            SettingsGroupCard(Icons.Default.AutoAwesome, aiAccent, stringResource(R.string.ai_assistant_section)) {
                AiAssistantSettings(viewModel, onOpenAi)
            }

            if (SettingsSectionType.RemindersSection in sections) {
                SettingsGroupCard(Icons.Default.Notifications, remindersAccent, stringResource(R.string.reminders)) {
                    SettingsSection(SettingsSectionType.RemindersSection, viewModel, context, reminders)
                }
            }

            if (SettingsSectionType.DataExportImportSection in sections) {
                SettingsGroupCard(Icons.Default.Download, dataAccent, stringResource(R.string.data_section)) {
                    SettingsSection(SettingsSectionType.DataExportImportSection, viewModel, context, reminders)
                }
            }

            SettingsGroupCard(Icons.Default.FavoriteBorder, healthAccent, stringResource(R.string.health_tracking_section)) {
                MedicationMonitoringToggle(viewModel)
                val healthSections = sections.filter { it in healthTrackingSectionTypes }
                healthSections.forEachIndexed { index, section ->
                    if (index > 0) HorizontalDivider()
                    SettingsSection(section, viewModel, context, reminders)
                }
            }

            if (SettingsSectionType.SensorLaboratorySection in sections) {
                SettingsGroupCard(Icons.Default.Sensors, sensorLabAccent, stringResource(R.string.sensor_lab_section)) {
                    SettingsSection(SettingsSectionType.SensorLaboratorySection, viewModel, context, reminders)
                }
            }

            if (SettingsSectionType.AboutSection in sections) {
                SettingsGroupCard(Icons.Default.Info, aboutAccent, stringResource(R.string.about)) {
                    SettingsSection(SettingsSectionType.AboutSection, viewModel, context, reminders)
                }
            }
        }
    }
}

// Distinct, meaningful accents per group so the settings list reads as clearly separated
// sections at a glance rather than one long undifferentiated scroll.
private val premiumAccent = Color(0xFFB7791F)
private val aiAccent = Color(0xFF7C3AED)
private val healthAccent = Color(0xFF0F766E)
private val remindersAccent = Color(0xFFC2410C)
private val dataAccent = Color(0xFF1D4ED8)
private val aboutAccent = Color(0xFF475569)
private val sensorLabAccent = Color(0xFF0369A1)

@Composable
private fun SettingsGroupCard(
    icon: ImageVector,
    accentColor: Color,
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppSpacing.md),
        shape = RoundedCornerShape(16.dp),
        color = accentColor.copy(alpha = 0.06f),
        border = androidx.compose.foundation.BorderStroke(1.dp, accentColor.copy(alpha = 0.18f))
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = AppSpacing.sm)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = AppSpacing.md, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .background(accentColor.copy(alpha = 0.16f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    title.uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor
                )
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = AppSpacing.md),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.sm)
            ) {
                content()
            }
        }
    }
}

@Composable
private fun MedicationMonitoringToggle(viewModel: MedViewModel) {
    val collectionState by viewModel.collectionSettings.state.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.medication_monitoring), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.medication_monitoring_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = collectionState.medicationMonitoringEnabled,
            onCheckedChange = { viewModel.collectionSettings.setMedicationMonitoringEnabled(it) }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiAssistantSettings(viewModel: MedViewModel, onOpenAi: (Boolean) -> Unit) {
    val settings by viewModel.aiSettings.collectAsState()
    val models by viewModel.aiModels.collectAsState()
    val downloadStatus by viewModel.aiModelDownloadStatus.collectAsState()
    val premiumStatus by viewModel.premiumRepository.status.collectAsState()
    var showLocalModelDialog by remember { mutableStateOf(false) }
    val aiPremiumAvailable = PremiumPolicy.hasAccess(AppFeature.AI_ASSISTANT, premiumStatus)
    val aiControlsEnabled = settings.enabled && aiPremiumAvailable
    val registryFallback = AiModelRegistry.recommendedModels.map {
        com.medmonitoring.core.storage.entity.AiModelEntity(
            id = it.id,
            displayName = it.displayName,
            repo = it.repo,
            quantization = it.quantization,
            sizeMb = it.sizeMb,
            minRamGb = it.minRamGb,
            recommendedRamGb = it.recommendedRamGb,
            downloadUrl = it.downloadUrl,
            status = it.status.name,
            localPath = null,
            updatedAt = 0L
        )
    }
    val visibleModels = models.ifEmpty { registryFallback }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        !aiPremiumAvailable -> stringResource(R.string.ai_premium_required)
                        settings.enabled -> stringResource(R.string.ai_enabled)
                        else -> stringResource(R.string.ai_disabled)
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
            }
            Switch(
                checked = settings.enabled && aiPremiumAvailable,
                enabled = aiPremiumAvailable,
                onCheckedChange = viewModel::setAiEnabled
            )
        }
        Text(
            stringResource(
                R.string.ai_personalization,
                when (settings.personalizationStatus) {
                    "ready" -> stringResource(R.string.ai_personalization_ready)
                    "partial" -> stringResource(R.string.ai_personalization_partial)
                    else -> stringResource(R.string.ai_personalization_none)
                }
            ),
            style = MaterialTheme.typography.bodyMedium
        )
        // Raw DOWNLOADING/READY/ERROR enum text and the internal llama.cpp "runtime available"
        // line are implementation jargon, not something a user can act on — only surface a
        // friendly status while a download is actually progressing.
        downloadStatus?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AiModeButton(
                selected = settings.mode == AiSettingsContract.MODE_BASIC,
                enabled = aiControlsEnabled,
                label = stringResource(R.string.ai_basic_mode),
                modifier = Modifier.widthIn(min = 160.dp),
                onClick = { viewModel.setAiMode(AiSettingsContract.MODE_BASIC) }
            )
            AiModeButton(
                selected = settings.mode == AiSettingsContract.MODE_LOCAL_MODEL,
                enabled = aiControlsEnabled,
                label = if (settings.mode == AiSettingsContract.MODE_LOCAL_MODEL) {
                    stringResource(R.string.ai_manage_models)
                } else {
                    stringResource(R.string.ai_local_model_mode)
                },
                modifier = Modifier.widthIn(min = 160.dp),
                onClick = { showLocalModelDialog = true }
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ai_notify_analysis_ready), Modifier.weight(1f))
            Switch(
                checked = settings.notifyAnalysisReady,
                enabled = aiControlsEnabled,
                onCheckedChange = viewModel::setAiNotifyAnalysisReady
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ai_daily_motivation), Modifier.weight(1f))
            Switch(
                checked = settings.dailyMotivationEnabled,
                enabled = aiControlsEnabled,
                onCheckedChange = viewModel::setAiDailyMotivation
            )
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                enabled = aiControlsEnabled,
                onClick = { onOpenAi(false) },
                modifier = Modifier.widthIn(min = 160.dp)
            ) {
                Text(
                    stringResource(R.string.ai_open_assistant),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalButton(
                enabled = aiControlsEnabled,
                onClick = { onOpenAi(true) },
                modifier = Modifier.widthIn(min = 160.dp)
            ) {
                Text(
                    stringResource(R.string.ai_configure),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
    if (showLocalModelDialog) {
        ModelPickerSheet(
            visibleModels = visibleModels,
            downloadStatus = downloadStatus,
            onDownload = { viewModel.requestModelDownload(it) },
            onUseModel = {
                viewModel.setAiMode(AiSettingsContract.MODE_LOCAL_MODEL)
                showLocalModelDialog = false
            },
            onStayBasic = {
                viewModel.setAiMode(AiSettingsContract.MODE_BASIC)
                showLocalModelDialog = false
            },
            onDismiss = { showLocalModelDialog = false }
        )
    }
}

// A narrow centered AlertDialog forces long model names/specs to wrap almost vertically at large
// font scale (confirmed: near-unreadable on this app's elderly-user target at font_scale 1.3+),
// and gives no visible affordance that the model list scrolls. A full-width ModalBottomSheet with
// its drag handle fixes both: full device width for text, and the handle + natural sheet height
// make "there's more below" obvious without a separate scroll indicator.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPickerSheet(
    visibleModels: List<com.medmonitoring.core.storage.entity.AiModelEntity>,
    downloadStatus: String?,
    onDownload: (String) -> Unit,
    onUseModel: () -> Unit,
    onStayBasic: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = (LocalConfiguration.current.screenHeightDp.dp * 0.85f))
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = AppSpacing.md, vertical = AppSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.md)
        ) {
            Text(
                stringResource(R.string.ai_models_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(R.string.ai_models_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            downloadStatus?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            visibleModels.forEach { model -> ModelCard(model, onDownload, onUseModel) }
            TextButton(
                onClick = onStayBasic,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text(stringResource(R.string.ai_stay_basic)) }
        }
    }
}

@Composable
private fun ModelCard(
    model: com.medmonitoring.core.storage.entity.AiModelEntity,
    onDownload: (String) -> Unit,
    onUseModel: () -> Unit
) {
    val (badgeLabel, badgeColor) = when (model.status) {
        "DOWNLOADING" -> stringResource(R.string.ai_status_downloading_badge) to MaterialTheme.colorScheme.primary
        "READY" -> stringResource(R.string.ai_status_ready_badge) to Color(0xFF15803D)
        "ERROR" -> stringResource(R.string.ai_status_error_badge) to MaterialTheme.colorScheme.error
        else -> stringResource(R.string.ai_status_available) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = badgeColor.copy(alpha = 0.05f),
        border = androidx.compose.foundation.BorderStroke(1.dp, badgeColor.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(model.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.ai_model_specs, model.sizeMb, model.minRamGb, model.recommendedRamGb),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Surface(color = badgeColor.copy(alpha = 0.15f), shape = RoundedCornerShape(8.dp)) {
                    Text(
                        badgeLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            if (model.recommendedRamGb >= 4 && model.status != "READY") {
                Text(
                    stringResource(R.string.ai_low_ram_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            when (model.status) {
                "READY" -> Button(
                    onClick = onUseModel,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(stringResource(R.string.ai_use_model)) }
                "DOWNLOADING" -> Button(
                    enabled = false,
                    onClick = {},
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(stringResource(R.string.ai_downloading)) }
                "ERROR" -> Button(
                    onClick = { onDownload(model.id) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(stringResource(R.string.ai_retry)) }
                else -> Button(
                    onClick = { onDownload(model.id) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(stringResource(R.string.ai_download)) }
            }
        }
    }
}

@Composable
private fun AiModeButton(
    selected: Boolean,
    enabled: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = if (selected) {
        ButtonDefaults.buttonColors()
    } else {
        ButtonDefaults.filledTonalButtonColors()
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        colors = colors,
        contentPadding = PaddingValues(horizontal = 8.dp)
    ) {
        Text(label, maxLines = 2, overflow = TextOverflow.Clip)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PremiumSettings(viewModel: MedViewModel) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val status by viewModel.premiumRepository.status.collectAsState()
    val billingState by viewModel.billingManager.state.collectAsState()
    var showDialog by remember { mutableStateOf(false) }
    val config = viewModel.program.premiumConfig

    LaunchedEffect(Unit) {
        viewModel.premiumRepository.refreshTrial()
        viewModel.billingManager.connect(config)
    }

    val statusText = when (val current = status) {
        is PremiumStatus.Trial -> stringResource(R.string.premium_trial_until, current.expiresAt.toString().take(10))
        PremiumStatus.Basic -> stringResource(R.string.premium_basic_plan)
        is PremiumStatus.Premium -> when (current.productId) {
            "promo_lifetime" -> stringResource(R.string.premium_unlimited_promo)
            "promo_extended" -> stringResource(R.string.premium_extended_promo, current.expiresAt?.toString()?.take(10).orEmpty())
            else -> stringResource(R.string.premium_active_subscription)
        }
    }
    val isPremium = status is PremiumStatus.Premium

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            statusText,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge
        )
        Button(onClick = { showDialog = true }) {
            Text(if (isPremium) stringResource(R.string.manage) else stringResource(R.string.upgrade))
        }
    }

    if (showDialog) {
        var promo by remember { mutableStateOf("") }
        var promoMessage by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(stringResource(R.string.premium_access_title)) },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) { Text(stringResource(R.string.close)) }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Restate the current plan here too — this dialog is the one place users
                    // check "am I premium?", so it must answer that on its own, not just imply
                    // it via which buttons happen to be visible.
                    Text(
                        statusText,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isPremium) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                    Text(stringResource(R.string.premium_restore_note))
                    if (!isPremium) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                        Button(
                            enabled = activity != null,
                            onClick = {
                                activity?.let { viewModel.billingManager.launchPurchase(it, config.monthlyProductId) }
                            }
                        ) { Text(stringResource(R.string.premium_monthly_price)) }
                        FilledTonalButton(
                            enabled = activity != null,
                            onClick = {
                                activity?.let { viewModel.billingManager.launchPurchase(it, config.yearlyProductId) }
                            }
                        ) { Text(stringResource(R.string.premium_yearly_price)) }
                        }
                    }
                    TextButton(onClick = { viewModel.billingManager.restorePurchases() }) {
                        Text(stringResource(R.string.restore_purchase))
                    }
                    HorizontalDivider()
                    Text(stringResource(R.string.developer_promo_code), style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = promo,
                        onValueChange = { promo = it },
                        label = { Text(stringResource(R.string.promo_code_label)) },
                        shape = MaterialTheme.shapes.small,
                        singleLine = true
                    )
                    val appliedLifetime = stringResource(R.string.promo_applied_lifetime)
                    val appliedExtended = stringResource(R.string.promo_applied_extended)
                    val invalidPromo = stringResource(R.string.promo_invalid)
                    Button(onClick = {
                        promoMessage = when (viewModel.premiumRepository.applyPromoCode(promo, config)) {
                            PromoCodeResult.APPLIED_LIFETIME -> appliedLifetime
                            PromoCodeResult.APPLIED_EXTENDED -> appliedExtended
                            PromoCodeResult.INVALID -> invalidPromo
                        }
                    }) { Text(stringResource(R.string.apply_promo)) }
                    promoMessage?.let { Text(it) }
                    billingState.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun SettingsSection(section: SettingsSectionType, viewModel: MedViewModel, context: Context, reminders: List<ReminderEntity>) {
    when (section) {
        SettingsSectionType.DevicesSection ->
            ListItem(
                headlineContent = { Text(stringResource(R.string.devices)) },
                supportingContent = { Text(stringResource(R.string.device_integrations_disabled)) }
            )
        SettingsSectionType.HealthConnectSection ->
            com.medmonitoring.core.ui.settings.HealthConnectSettings(
                dataSource = viewModel.healthConnectDataSource,
                settings = viewModel.collectionSettings
            )
        SettingsSectionType.SensorLaboratorySection ->
            com.medmonitoring.core.ui.settings.SensorLaboratory(
                program = viewModel.program,
                registry = viewModel.sensorRegistry,
                settings = viewModel.collectionSettings,
                healthConnectDataSource = viewModel.healthConnectDataSource
            )
        SettingsSectionType.UnitsSection ->
            Column {
                Text(stringResource(R.string.units), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.units_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        SettingsSectionType.RemindersSection ->
            RemindersSettings(viewModel, context, reminders)
        SettingsSectionType.DataExportImportSection ->
            DataExportImportSettings(viewModel, context)
        SettingsSectionType.AboutSection ->
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun DataExportImportSettings(viewModel: MedViewModel, context: Context) {
    val exportCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
                writer.write(viewModel.exportCsvText())
            }
        }
    }
    val importCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val csv = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            viewModel.importCsv(csv)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (viewModel.program.dataActions.any { it.type == DataActionType.ExportCsv }) {
            Button(onClick = { exportCsvLauncher.launch("${viewModel.program.programId}.csv") }) { Text(stringResource(R.string.export_csv)) }
        }
        if (viewModel.program.dataActions.any { it.type == DataActionType.ImportCsv }) {
            FilledTonalButton(onClick = { importCsvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/*")) }) { Text(stringResource(R.string.import_csv)) }
        }
    }
}

@Composable
private fun RemindersSettings(viewModel: MedViewModel, context: Context, reminders: List<ReminderEntity>) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    var editing by remember { mutableStateOf<ReminderEntity?>(null) }
    val reminderTypes = viewModel.program.reminderTypes
    val defaultReminderType = reminderTypes.firstOrNull()
    val defaultReminderLabel = viewModel.program.eventInputs.firstOrNull()?.let { input ->
        localizedResource(input.labelKey, input.defaultName.ifBlank { input.label })
    } ?: defaultReminderType?.localizedLabel().orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.sm)) {
        Button(onClick = {
            editing = ReminderEntity(
                UUID.randomUUID().toString(),
                defaultReminderType?.id.orEmpty(),
                defaultReminderLabel,
                19,
                30,
                "Daily",
                true
            )
        }) { Text(stringResource(R.string.create_reminder)) }
        reminders.forEach {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "${it.label} ${"%02d:%02d".format(it.hour, it.minute)}",
                    Modifier
                        .weight(1f)
                        .widthIn(min = 160.dp),
                    maxLines = 3,
                    overflow = TextOverflow.Clip
                )
                IconButton(onClick = { editing = it }) { Icon(Icons.Default.Edit, null) }
                Switch(checked = it.enabled, onCheckedChange = { enabled ->
                    val updated = it.copy(enabled = enabled)
                    viewModel.upsertReminder(updated)
                    if (enabled) scheduleAlarm(context, alarmManager, updated)
                })
                IconButton(onClick = { viewModel.deleteReminder(it.id) }) { Icon(Icons.Default.Delete, null) }
            }
        }
    }
    editing?.let { reminder ->
        ReminderEditorDialog(
            initial = reminder,
            reminderTypes = reminderTypes,
            onDismiss = { editing = null },
            onSave = {
                viewModel.upsertReminder(it)
                if (it.enabled) scheduleAlarm(context, alarmManager, it)
                editing = null
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderEditorDialog(
    initial: ReminderEntity,
    reminderTypes: List<ReminderTypeDefinition>,
    onDismiss: () -> Unit,
    onSave: (ReminderEntity) -> Unit
) {
    var type by remember(initial.id) { mutableStateOf(initial.type) }
    var label by remember(initial.id) { mutableStateOf(initial.label) }
    var repeat by remember(initial.id) { mutableStateOf(initial.repeat) }
    var hour by remember(initial.id) { mutableStateOf(initial.hour) }
    var minute by remember(initial.id) { mutableStateOf(initial.minute) }
    var showTypeMenu by remember { mutableStateOf(false) }
    var showRepeatMenu by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    val timePickerState = rememberTimePickerState(initialHour = hour, initialMinute = minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reminder)) },
        confirmButton = {
            TextButton(onClick = {
                onSave(initial.copy(type = type, label = label, hour = hour, minute = minute, repeat = repeat))
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box {
                    OutlinedButton(onClick = { showTypeMenu = true }) { Text(reminderTypeLabel(type, reminderTypes)) }
                    DropdownMenu(
                        expanded = showTypeMenu,
                        onDismissRequest = { showTypeMenu = false },
                        shape = MaterialTheme.shapes.small
                    ) {
                        reminderTypes.forEach { reminderType ->
                            DropdownMenuItem(
                                text = { Text(reminderType.localizedLabel()) },
                                onClick = {
                                    type = reminderType.id
                                    showTypeMenu = false
                                }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.label)) },
                    shape = MaterialTheme.shapes.small
                )
                OutlinedButton(onClick = { showTimePicker = true }) { Text("%02d:%02d".format(hour, minute)) }
                Box {
                    OutlinedButton(onClick = { showRepeatMenu = true }) { Text(repeatLabel(repeat)) }
                    DropdownMenu(
                        expanded = showRepeatMenu,
                        onDismissRequest = { showRepeatMenu = false },
                        shape = MaterialTheme.shapes.small
                    ) {
                        listOf(
                            "Once" to stringResource(R.string.once),
                            "Daily" to stringResource(R.string.daily),
                            "Weekdays" to stringResource(R.string.weekdays),
                            "Custom days" to stringResource(R.string.custom_days)
                        ).forEach { (value, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { repeat = value; showRepeatMenu = false })
                        }
                    }
                }
            }
        }
    )
    if (showTimePicker) {
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    hour = timePickerState.hour
                    minute = timePickerState.minute
                    showTimePicker = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { showTimePicker = false }) { Text(stringResource(R.string.cancel)) } },
            text = { TimePicker(timePickerState) }
        )
    }
}

@Composable
private fun reminderTypeLabel(value: String, reminderTypes: List<ReminderTypeDefinition>): String =
    reminderTypes.firstOrNull { it.id == value }?.localizedLabel() ?: value

@Composable
private fun ReminderTypeDefinition.localizedLabel(): String = localizedResource(labelKey, label)

@Composable
private fun repeatLabel(value: String): String {
    return when (value) {
        "Once" -> stringResource(R.string.once)
        "Daily" -> stringResource(R.string.daily)
        "Weekdays" -> stringResource(R.string.weekdays)
        "Custom days" -> stringResource(R.string.custom_days)
        else -> value
    }
}

