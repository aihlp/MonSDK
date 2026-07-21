package com.medmonitoring.program.pulse

import com.medmonitoring.core.analytics.AdherenceRule
import com.medmonitoring.core.analytics.AnomalyRule
import com.medmonitoring.core.analytics.ExtremeValueRule
import com.medmonitoring.core.analytics.FrequentTagRule
import com.medmonitoring.core.analytics.MetricByTagRule
import com.medmonitoring.core.analytics.TrendRule
import com.medmonitoring.core.config.HealthContextCatalog
import com.medmonitoring.core.domain.model.*
import com.medmonitoring.core.premium.PremiumConfig

object PulseDefinitions {
    private val vitalPalette = MetricZonePalette(
        normalAccentHex = "#0F766E",
        normalSurfaceHex = "#F0FDF4",
        cautionAccentHex = "#D97706",
        cautionSurfaceHex = "#FFFBEB",
        dangerAccentHex = "#DC2626",
        dangerSurfaceHex = "#FEF2F2"
    )

    private val visualConfig = ProgramVisualConfig(
        theme = ThemeConfig(
            seedColorHex = "#0F766E",
            lightColors = StaticColorSchemeConfig(
                primary = "#0F766E",
                onPrimary = "#FFFFFF",
                primaryContainer = "#CCFBF1",
                secondary = "#2563EB",
                onSecondary = "#FFFFFF",
                surface = "#FFFFFF",
                surfaceVariant = "#F8FAFC",
                onSurface = "#111827",
                onSurfaceVariant = "#64748B",
                outline = "#CBD5E1",
                outlineVariant = "#E2E8F0",
                error = "#DC2626",
                onError = "#FFFFFF"
            ),
            darkColors = StaticColorSchemeConfig(
                primary = "#5EEAD4",
                onPrimary = "#042F2E",
                primaryContainer = "#134E4A",
                secondary = "#93C5FD",
                onSecondary = "#172554",
                surface = "#0F172A",
                surfaceVariant = "#1E293B",
                onSurface = "#E5E7EB",
                onSurfaceVariant = "#CBD5E1",
                outline = "#64748B",
                outlineVariant = "#334155",
                error = "#FCA5A5",
                onError = "#450A0A"
            ),
            useDynamicColor = false
        ),
        severityPalette = mapOf(
            SeverityLevel.Normal to SemanticColorConfig("#15803D", "#F0FDF4", "#BBF7D0"),
            SeverityLevel.Elevated to SemanticColorConfig("#D97706", "#FFFBEB", "#FDE68A"),
            SeverityLevel.High to SemanticColorConfig("#EA580C", "#FFF7ED", "#FED7AA"),
            SeverityLevel.Critical to SemanticColorConfig("#DC2626", "#FEF2F2", "#FECACA"),
            SeverityLevel.Neutral to SemanticColorConfig("#64748B", "#F8FAFC", "#CBD5E1")
        ),
        tagPalettes = mapOf(
            TagColorRole.Healthy to SemanticColorConfig("#15803D", "#F0FDF4", "#BBF7D0"),
            TagColorRole.Unhealthy to SemanticColorConfig("#DC2626", "#FEF2F2", "#FECACA"),
            TagColorRole.Symptom to SemanticColorConfig("#7C3AED", "#F5F3FF", "#DDD6FE"),
            TagColorRole.Medication to SemanticColorConfig("#2563EB", "#EFF6FF", "#BFDBFE"),
            TagColorRole.Neutral to SemanticColorConfig("#64748B", "#F8FAFC", "#CBD5E1")
        ),
        components = ComponentStyleConfig(
            appBar = AppBarStyleConfig(
                iconResourceName = "ic_app_logo"
            ),
            saveAction = SaveActionStyleConfig(
                gradientHex = listOf("#0F766E", "#14B8A6")
            )
        )
    )

    val program = UniversalProgramDefinition(
        programId = "pulse-oxygen-monitor",
        displayName = "Pulse & Oxygen Analytics",
        displayNameKey = "program_pulse_name",
        medicationName = "",
        defaultDose = 0.0,
        metrics = emptyList(),
        metricComponents = listOf(
            MetricComponent(
                id = "pulse",
                label = "Pulse",
                unit = "bpm",
                inputRange = 30..220,
                normalRange = 60..100,
                cautionRange = 50..110,
                inputStyle = MetricInputStyle.HorizontalWheel,
                palette = vitalPalette,
                aggregationStrategy = AggregationStrategy.Average,
                defaultValue = 70,
                labelKey = "pulse"
            ),
            MetricComponent(
                id = "resting_heart_rate",
                label = "Resting Heart Rate",
                unit = "bpm",
                inputRange = 30..150,
                normalRange = 50..80,
                cautionRange = 40..90,
                inputStyle = MetricInputStyle.HorizontalWheel,
                palette = vitalPalette,
                aggregationStrategy = AggregationStrategy.Average,
                defaultValue = 60,
                labelKey = "metric_resting_heart_rate"
            ),
            MetricComponent(
                id = "oxygen_saturation",
                label = "Oxygen Saturation",
                unit = "%",
                inputRange = 50..100,
                normalRange = 95..100,
                cautionRange = 90..94,
                inputStyle = MetricInputStyle.HorizontalWheel,
                palette = vitalPalette,
                aggregationStrategy = AggregationStrategy.Average,
                defaultValue = 98,
                labelKey = "metric_oxygen_saturation"
            ),
            MetricComponent("steps", "Steps", "steps", 0..50000, inputStyle = MetricInputStyle.NumericField, palette = vitalPalette, aggregationStrategy = AggregationStrategy.Average, defaultValue = null, isRequired = false, isTracked = false, isVisible = false),
            MetricComponent("exercise", "Exercise", "min", 0..600, inputStyle = MetricInputStyle.NumericField, palette = vitalPalette, aggregationStrategy = AggregationStrategy.Average, defaultValue = null, isRequired = false, isTracked = false, isVisible = false),
            MetricComponent("sleep", "Sleep", "hours", 0..24, inputStyle = MetricInputStyle.NumericField, palette = vitalPalette, aggregationStrategy = AggregationStrategy.Average, defaultValue = null, isRequired = false, isTracked = false, isVisible = false)
        ) + HealthContextCatalog.hiddenSensorMetricComponents(vitalPalette),
        recordSchema = RecordField.entries,
        tagGroups = listOf(
            TagGroupDefinition(
                id = "healthy",
                title = "Healthy",
                icon = "activity",
                colorRole = TagColorRole.Healthy,
                colorHex = "#15803D",
                tags = listOf("Walking", "Cardio", "Good Sleep", "Breathing Exercises", "Vegetables"),
                otherEnabled = true,
                titleKey = "group_healthy",
                tagKeys = mapOf(
                    "Walking" to "tag_walking",
                    "Cardio" to "tag_cardio",
                    "Good Sleep" to "tag_good_sleep",
                    "Breathing Exercises" to "tag_breathing_exercises",
                    "Vegetables" to "tag_vegetables"
                )
            ),
            TagGroupDefinition(
                id = "unhealthy",
                title = "Unhealthy",
                icon = "warning",
                colorRole = TagColorRole.Unhealthy,
                colorHex = "#DC2626",
                tags = listOf("Alcohol", "Smoking", "Fast Food", "Caffeine", "Poor Sleep", "Stress", "Long Sitting"),
                otherEnabled = true,
                titleKey = "group_unhealthy",
                tagKeys = mapOf(
                    "Alcohol" to "tag_alcohol",
                    "Smoking" to "tag_smoking",
                    "Fast Food" to "tag_fast_food",
                    "Caffeine" to "tag_caffeine",
                    "Poor Sleep" to "tag_poor_sleep",
                    "Stress" to "tag_stress",
                    "Long Sitting" to "tag_long_sitting"
                )
            ),
            TagGroupDefinition(
                id = "symptoms",
                title = "Symptoms",
                icon = "symptoms",
                colorRole = TagColorRole.Symptom,
                colorHex = "#7C3AED",
                tags = listOf("Shortness of breath", "Dizziness", "Fatigue", "Fast Heartbeat", "Chest Pain"),
                otherEnabled = true,
                titleKey = "group_symptoms",
                tagKeys = mapOf(
                    "Shortness of breath" to "tag_shortness_of_breath",
                    "Dizziness" to "tag_dizziness",
                    "Fatigue" to "tag_fatigue",
                    "Fast Heartbeat" to "tag_fast_heartbeat",
                    "Chest Pain" to "tag_chest_pain"
                )
            ),
            TagGroupDefinition(
                id = "custom",
                title = "Custom",
                icon = "custom",
                colorRole = TagColorRole.Neutral,
                colorHex = "#64748B",
                tags = emptyList(),
                otherEnabled = true,
                titleKey = "group_custom"
            )
        ),
        eventInputs = listOf(
            EventInputDefinition(
                key = "medication",
                label = "Medication",
                labelKey = "medication",
                statuses = listOf(
                    EventStatusDefinition("taken", "Taken", "taken", positive = true),
                    EventStatusDefinition("missed", "Missed", "missed")
                )
            )
        ),
        recordScreenBlocks = listOf(
            WidgetType.GraphWidget,
            WidgetType.DateTimeWidget,
            WidgetType.EventStatusWidget,
            WidgetType.SingleHorizontalWheelInputWidget,
            WidgetType.TagGroupsWidget,
            WidgetType.NoteWidget,
            WidgetType.SaveButtonWidget
        ),
        statisticsScreenBlocks = listOf(
            WidgetType.AnalyticsSummaryWidget,
            WidgetType.AnalyticsDetailsWidget,
            WidgetType.HistoryWidget
        ),
        settingsSections = listOf(
            SettingsSectionType.UnitsSection,
            SettingsSectionType.RemindersSection,
            SettingsSectionType.DataExportImportSection,
            SettingsSectionType.HealthConnectSection,
            SettingsSectionType.SensorLaboratorySection,
            SettingsSectionType.AboutSection
        ),
        analyticsRules = listOf(
            AnalyticsRuleDefinition("averages", "Average pulse and oxygen", "rule_averages"),
            AnalyticsRuleDefinition("frequencies", "Frequent contexts", "rule_frequencies")
        ),
        reminderTypes = listOf(
            ReminderTypeDefinition("measurement", "Measurement", "measurement"),
            ReminderTypeDefinition("medication", "Medication", "medication")
        ),
        dataActions = listOf(
            DataActionDefinition(DataActionType.ExportCsv, "Export CSV", "export_csv"),
            DataActionDefinition(DataActionType.ImportCsv, "Import CSV", "import_csv")
        ),
        graphDefinition = GraphDefinition(
            metrics = listOf("pulse", "resting_heart_rate", "oxygen_saturation"),
            series = listOf(
                GraphSeriesDefinition("pulse", "Pulse", GraphSeriesType.Line, "#0F766E", "pulse"),
                GraphSeriesDefinition("resting_heart_rate", "Resting", GraphSeriesType.Line, "#2563EB", "metric_resting_heart_rate"),
                GraphSeriesDefinition("oxygen_saturation", "Oxygen", GraphSeriesType.Line, "#DC2626", "metric_oxygen_saturation")
            ),
            yAxisStrategy = AxisScaleStrategy.PaddedDataRange,
            minPadding = 5,
            maxPadding = 5,
            visibleRecordCount = 7,
            lineThicknessDp = 16f,
            lineCurvature = 1f,
            horizontalPastScroll = true,
            showGrid = true,
            showAxisLabels = true,
            showLegend = true,
            showTapMarker = true,
            safeZones = listOf(
                GraphSafeZoneDefinition("pulse", 60..100, "#15803D", 0.12f),
                GraphSafeZoneDefinition("oxygen_saturation", 95..100, "#DC2626", 0.12f)
            ),
            pointOverlay = GraphPointOverlayDefinition("pulse", "●", 60..100, "#15803D", "#DC2626"),
            emptyState = EmptyStateDefinition(
                title = "No pulse data",
                message = "Add pulse and oxygen readings to see trends.",
                actionLabel = "Add reading",
                imageResourceName = "onboarding_blood_pressure",
                imageContentDescription = "Pulse monitoring",
                instructions = listOf("Record pulse and oxygen.", "Add context tags."),
                titleKey = "ai_no_data_title",
                messageKey = "ai_no_data_body",
                actionLabelKey = "save_record",
                imageContentDescriptionKey = "program_pulse_name",
                instructionKeys = listOf("pulse", "group_custom")
            )
        ),
        saveActionDefinition = SaveActionDefinition("{pulse} bpm · {oxygen_saturation}% SpO2", "Save reading"),
        editAffordance = EditAffordanceDefinition(EditAffordanceIcon.MaterialEdit, "#64748B", 16),
        visualConfig = visualConfig,
        autoCollection = AutoCollectionConfig(
            recordSlots = listOf(
                RecordSlotDefinition("morning", 5, 11),
                RecordSlotDefinition("day", 11, 17),
                RecordSlotDefinition("evening", 17, 23),
                RecordSlotDefinition("night", 23, 5)
            )
        ),
        integrations = PlatformIntegrationConfig(
            hardwareSensors = HealthContextCatalog.hardwareSensors,
            healthConnectMappings = listOf(
                HealthConnectMapping(
                    recordType = HealthConnectRecordType.HEART_RATE,
                    metricMappings = mapOf("beatsPerMinute" to "pulse"),
                    role = HealthConnectMappingRole.PRIMARY_METRIC,
                    complianceLabel = "Heart Rate",
                    complianceReason = "Primary measurement for monitoring cardiovascular health."
                ),
                HealthConnectMapping(
                    recordType = HealthConnectRecordType.RESTING_HEART_RATE,
                    metricMappings = mapOf("beatsPerMinute" to "resting_heart_rate"),
                    role = HealthConnectMappingRole.PRIMARY_METRIC,
                    complianceLabel = "Resting Heart Rate",
                    complianceReason = "Resting heart rate is a key indicator of cardiovascular fitness."
                ),
                HealthConnectMapping(
                    recordType = HealthConnectRecordType.OXYGEN_SATURATION,
                    metricMappings = mapOf("percentage" to "oxygen_saturation"),
                    role = HealthConnectMappingRole.PRIMARY_METRIC,
                    complianceLabel = "Oxygen Saturation",
                    complianceReason = "Blood oxygen levels are critical for respiratory health monitoring."
                ),
                HealthConnectMapping(
                    recordType = HealthConnectRecordType.STEPS,
                    metricMappings = mapOf("count" to "steps"),
                    role = HealthConnectMappingRole.CONTEXT_TAG,
                    complianceLabel = "Daily Steps",
                    complianceReason = "Physical activity impacts heart rate and overall cardiovascular health.",
                    rules = listOf(SensorRule("hc.steps.count", TransformType.TAG, threshold = 3000.0, targetTag = "Active Walking"))
                ),
                HealthConnectMapping(
                    recordType = HealthConnectRecordType.EXERCISE,
                    metricMappings = mapOf("durationMinutes" to "exercise"),
                    role = HealthConnectMappingRole.CONTEXT_TAG,
                    complianceLabel = "Exercise Sessions",
                    complianceReason = "Exercise frequency and duration are important for heart health.",
                    rules = listOf(SensorRule("hc.exercise.durationMinutes", TransformType.TAG, threshold = 10.0, targetTag = "Workout"))
                ),
                HealthConnectMapping(
                    recordType = HealthConnectRecordType.SLEEP,
                    metricMappings = mapOf("durationHours" to "sleep"),
                    role = HealthConnectMappingRole.CONTEXT_TAG,
                    complianceLabel = "Sleep Duration",
                    complianceReason = "Sleep quality affects heart rate variability and recovery.",
                    rules = listOf(SensorRule("hc.sleep.durationHours", TransformType.TAG, threshold = 7.0, targetTag = "Good Sleep"))
                )
            ),
            backgroundReadEnabled = true
        ),
        localization = ProgramLocalizationConfig(
            appNameStringKey = "app_name",
            programNameStringKey = "program_pulse_name",
            translatableStringKeys = setOf(
                "app_name", "program_pulse_name", "pulse", "metric_resting_heart_rate", "metric_oxygen_saturation",
                "group_healthy", "tag_walking", "tag_cardio", "tag_good_sleep", "tag_breathing_exercises", "tag_vegetables",
                "group_unhealthy", "tag_alcohol", "tag_smoking", "tag_fast_food", "tag_caffeine", "tag_poor_sleep", "tag_stress", "tag_long_sitting",
                "group_symptoms", "tag_shortness_of_breath", "tag_dizziness", "tag_fatigue", "tag_fast_heartbeat", "tag_chest_pain",
                "group_custom", "group_time_of_day", "group_context",
                "medication", "taken", "missed", "measurement", "rule_averages", "rule_frequencies",
                "dashboard_avg_pulse", "dashboard_avg_resting_heart_rate", "dashboard_avg_oxygen_saturation", "dashboard_records",
                "export_csv", "import_csv", "ai_no_data_title", "ai_no_data_body", "save_record"
            )
        ),
        aiPromptRoles = AiPromptRoleConfig(
            periodAnalysisRole = "You are a heart rate and oxygen monitoring data analyst.",
            chatRole = "You are a calm health assistant with heart rate, resting heart rate, oxygen saturation, and context-tag data."
        ),
        aiOnboardingQuestions = listOf(
            AiOnboardingQuestionConfig("main_goal", "What is your main goal with pulse and oxygen monitoring?", "ai_question_pulse_main_goal", contextKey = "goal"),
            AiOnboardingQuestionConfig("age", "Enter your age.", "ai_question_age", AiOnboardingAnswerType.Number, contextKey = "age")
        ),
        medicationMonitoringDefaultEnabled = false,
        premiumConfig = PremiumConfig("pulse_monthly", "pulse_yearly")
    )

    val ui = ProgramUiDefinition(
        recordScreenBlocks = program.recordScreenBlocks,
        statisticsScreenBlocks = program.statisticsScreenBlocks,
        settingsSections = program.settingsSections,
        recordBlocks = listOf(
            RecordBlockDefinition(WidgetType.GraphWidget),
            RecordBlockDefinition(WidgetType.DateTimeWidget),
            RecordBlockDefinition(WidgetType.EventStatusWidget, "medication"),
            RecordBlockDefinition(WidgetType.SingleHorizontalWheelInputWidget, "pulse"),
            RecordBlockDefinition(WidgetType.SingleHorizontalWheelInputWidget, "resting_heart_rate"),
            RecordBlockDefinition(WidgetType.SingleHorizontalWheelInputWidget, "oxygen_saturation"),
            RecordBlockDefinition(WidgetType.TagGroupsWidget),
            RecordBlockDefinition(WidgetType.NoteWidget),
            RecordBlockDefinition(WidgetType.SaveButtonWidget)
        )
    )

    val analyticsConfig = ProgramAnalyticsSchema(
        metrics = listOf(
            MetricConfig("pulse", "Pulse", "bpm", StatisticRole.Primary, meaningfulDifference = 5.0, dangerousHigh = 120.0, dangerousLow = 40.0, labelKey = "pulse"),
            MetricConfig("resting_heart_rate", "Resting", "bpm", StatisticRole.Primary, meaningfulDifference = 3.0, dangerousHigh = 100.0, dangerousLow = 40.0, labelKey = "metric_resting_heart_rate"),
            MetricConfig("oxygen_saturation", "Oxygen", "%", StatisticRole.Primary, meaningfulDifference = 1.0, dangerousLow = 90.0, labelKey = "metric_oxygen_saturation")
        ),
        actions = listOf(ActionConfig("medication", listOf("taken", "missed"))),
        tagGroups = listOf(
            TagGroupConfig("healthy", "Healthy", "group_healthy", DimensionRole.Helpful),
            TagGroupConfig("unhealthy", "Unhealthy", "group_unhealthy", DimensionRole.Harmful),
            TagGroupConfig("symptoms", "Symptoms", "group_symptoms", DimensionRole.Symptom),
            TagGroupConfig("custom", "Custom", "group_custom", DimensionRole.Custom),
            TagGroupConfig("time_of_day", "Time of day", "group_time_of_day", DimensionRole.System),
            TagGroupConfig("context", "Health context", "group_context", DimensionRole.System)
        ),
        rules = listOf(
            AdherenceRule("medication", "taken", "missed"),
            ExtremeValueRule("pulse", "highest"),
            ExtremeValueRule("resting_heart_rate", "highest"),
            ExtremeValueRule("oxygen_saturation", "lowest"),
            FrequentTagRule("healthy"),
            FrequentTagRule("unhealthy"),
            FrequentTagRule("symptoms"),
            FrequentTagRule("context"),
            MetricByTagRule("pulse", "healthy"),
            MetricByTagRule("pulse", "unhealthy"),
            MetricByTagRule("pulse", "context"),
            TrendRule("pulse"),
            TrendRule("oxygen_saturation"),
            AnomalyRule("pulse")
        ),
        dashboardMetricOrder = listOf("dashboard_avg_pulse", "dashboard_avg_resting_heart_rate", "dashboard_avg_oxygen_saturation", "dashboard_records")
    )
}
