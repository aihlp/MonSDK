package com.medmonitoring

import com.medmonitoring.core.analytics.AnalyticsEngine
import com.medmonitoring.core.analytics.AnalyticsUnitFormatter
import com.medmonitoring.core.config.ConfigAudit
import com.medmonitoring.core.domain.model.*
import com.medmonitoring.core.domain.model.MetricUnitFormatter
import com.medmonitoring.core.program.GenericProgramRecordMapper
import com.medmonitoring.core.ai.AiModelRegistry
import com.medmonitoring.core.ai.AiPromptBuilder
import com.medmonitoring.program.diabetes.DiabetesProgramModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DiabetesProgramFixtureTest {
    private val module = DiabetesProgramModule

    @Test
    fun diabetesProgramPassesConfigAuditWithoutBaseCodeChanges() {
        assertEquals(emptyList<String>(), ConfigAudit.validate(module.program, module.ui))
    }

    @Test
    fun diabetesProgramUsesGlucoseAndWeightAsPrimaryHealthConnectMetrics() {
        val mappings = module.program.integrations.healthConnectMappings

        assertEquals(
            setOf(HealthConnectRecordType.BLOOD_GLUCOSE, HealthConnectRecordType.WEIGHT),
            mappings.filter { it.role == HealthConnectMappingRole.PRIMARY_METRIC }.map { it.recordType }.toSet()
        )
        // Blood pressure is intentionally present, but only as a CONTEXT_TAG (high readings become a
        // "High BP" tag on diabetes records) — it must never be a PRIMARY_METRIC for this program.
        assertFalse(
            mappings.any { it.recordType == HealthConnectRecordType.BLOOD_PRESSURE && it.role == HealthConnectMappingRole.PRIMARY_METRIC }
        )
        assertEquals(mapOf("level" to "glucose"), mappings.first { it.recordType == HealthConnectRecordType.BLOOD_GLUCOSE }.metricMappings)
        assertEquals(mapOf("weight" to "weight"), mappings.first { it.recordType == HealthConnectRecordType.WEIGHT }.metricMappings)
    }

    @Test
    fun diabetesProgramUsesBloodPressureContextCollectionPattern() {
        val mappings = module.program.integrations.healthConnectMappings
        val contextMappings = mappings.filter { it.role == HealthConnectMappingRole.CONTEXT_TAG }

        assertEquals(
            setOf(
                HealthConnectRecordType.BLOOD_PRESSURE,
                HealthConnectRecordType.STEPS,
                HealthConnectRecordType.EXERCISE,
                HealthConnectRecordType.SLEEP
            ),
            contextMappings.map { it.recordType }.toSet()
        )
        // Context-tag mappings still carry non-empty metricMappings: the raw value (steps count,
        // sleep hours, etc.) is stored as a hidden measurement for SensorDataCard and correlation
        // findings, in addition to the derived boolean tag from the sensor rule below.
        assertTrue(contextMappings.all { it.metricMappings.isNotEmpty() })
        assertTrue(contextMappings.all { it.rules.isNotEmpty() })
        assertTrue(module.program.integrations.backgroundReadEnabled)
        assertTrue(module.program.integrations.hardwareSensors.isNotEmpty())
    }

    @Test
    fun glucoseWheelInputDeclaresDecimalStepAndUnitModesOnInputBlock() {
        val block = module.ui.recordBlocks.first { it.configId == "glucose" }
        val inputConfig = block.inputConfig ?: error("glucose record block has no inputConfig")
        val modes = inputConfig.unitModes

        assertEquals(0.1, inputConfig.step, 0.0)
        assertEquals(1, inputConfig.decimalPlaces)
        assertEquals(listOf("mmol_l", "mg_dl"), modes.map { it.id })
        assertEquals("mmol/L", modes[0].unit)
        assertEquals("mg/dL", modes[1].unit)
        assertEquals(1.0 / 18.0182, modes[1].toCanonicalFactor, 0.000001)
        assertEquals(0.1, modes[0].step ?: 0.0, 0.0)
        assertEquals(1, modes[0].decimalPlaces)
        assertEquals(1.0, modes[1].step ?: 0.0, 0.0)
        assertEquals(0, modes[1].decimalPlaces)
    }

    @Test
    fun activeUnitFormatterConvertsDisplayValuesWithoutChangingCanonicalStorage() {
        val preferences = mapOf("glucose" to "mg_dl", "weight" to "lb")
        val glucose = module.program.metricComponents.first { it.id == "glucose" }
        val weight = module.program.metricComponents.first { it.id == "weight" }

        val glucoseDisplay = MetricUnitFormatter.displayValue(glucose, 4.7, module.program, module.ui, preferences)
        val weightDisplay = MetricUnitFormatter.displayValue(weight, 80.0, module.program, module.ui, preferences)
        val canonicalGlucose = MetricUnitFormatter.fromDisplay("glucose", 130.8, module.program, module.ui, preferences)

        assertEquals("mg/dL", glucoseDisplay.unit)
        assertEquals("85", glucoseDisplay.valueText)
        assertEquals("lb", weightDisplay.unit)
        assertEquals("176", weightDisplay.valueText)
        assertEquals(7.259, canonicalGlucose, 0.001)
    }

    @Test
    fun analyticsUnitFormatterAppliesActiveUnitPreferencesToPromptMetrics() {
        val records = (1..5).map { index ->
            UserRecord(
                id = "unit-$index",
                programId = module.program.programId,
                timestamp = Instant.parse("2026-06-2${index}T08:00:00Z"),
                measurements = listOf(Measurement("glucose", 4.7, "mmol/L"), Measurement("weight", 80.0, "kg"))
            )
        }
        val analytics = AnalyticsEngine().calculate(records, module.analytics)
        val displayAnalytics = AnalyticsUnitFormatter.apply(
            analytics = analytics,
            program = module.program,
            ui = module.ui,
            unitPreferences = mapOf("glucose" to "mg_dl", "weight" to "lb")
        )

        val glucose = displayAnalytics.dashboardMetrics.first { it.id == "dashboard_avg_glucose" }
        val weight = displayAnalytics.dashboardMetrics.first { it.id == "dashboard_avg_weight" }

        assertEquals("85", glucose.value)
        assertEquals("mg/dL", glucose.unit)
        assertEquals("176", weight.value)
        assertEquals("lb", weight.unit)
    }

    @Test
    fun weightWheelInputUsesSharedHorizontalWheelConfig() {
        // Weight isn't its own record block: it's the tracked source inside the "bmi"
        // ComputedMetricInputWidget block, keyed by metric id in inputConfigs.
        val block = module.ui.recordBlocks.first { it.configId == "bmi" }
        val metric = module.program.metricComponents.first { it.id == "weight" }
        val inputConfig = block.inputConfigs["weight"] ?: error("bmi record block has no weight inputConfig")
        val modes = inputConfig.unitModes

        assertEquals(1.0, inputConfig.step, 0.0)
        assertEquals(0, inputConfig.decimalPlaces)
        assertEquals(listOf("kg", "lb", "st"), modes.map { it.id })
        assertEquals("kg", metric.unit)
        assertEquals("metric_weight", metric.labelKey)
    }

    @Test
    fun heightIsStableProfileInputForBmiAndNotARecordWheel() {
        val height = module.program.metricComponents.first { it.id == "height" }
        val bmi = module.program.metricComponents.first { it.id == "bmi" }
        val heightConfig = bmi.computedFrom?.sourceInputConfigs?.get("height")

        assertFalse(module.ui.recordBlocks.any { it.configId == "height" })
        assertEquals(1.0, heightConfig?.step ?: 0.0, 0.0)
        assertEquals(listOf("cm", "in"), heightConfig?.unitModes?.map { it.id })
        assertEquals("cm", height.unit)
        assertEquals("metric_height", height.labelKey)
        assertFalse(bmi.isRequired)
        assertEquals(ComputedMetricFormula.BMI, bmi.computedFrom?.formula)
        assertEquals(listOf("weight", "height"), bmi.computedFrom?.sourceMetricIds)
    }

    @Test
    fun glucoseGraphDoesNotMixWeightScaleIntoPrimaryChart() {
        assertEquals(listOf("glucose"), module.program.graphDefinition.metrics)
        assertFalse(module.program.graphDefinition.series.any { it.metricId == "weight" })
    }

    @Test
    fun diabetesAnalyticsAndAiPromptAreNotBloodPressureSpecific() {
        val records = (1..5).map { index ->
            UserRecord(
                id = "glucose-$index",
                programId = module.program.programId,
                timestamp = Instant.parse("2026-06-2${index}T08:00:00Z"),
                measurements = listOf(
                    Measurement("glucose", 5.5 + index, "mmol/L"),
                    Measurement("weight", 82.0 + index, "kg"),
                    Measurement("height", 187.0, "cm"),
                    Measurement("bmi", (82.0 + index) / (1.87 * 1.87), "kg/m2")
                ),
                dimensions = listOf(RecordDimension("meal_context", "fasting", "Fasting"))
            )
        }
        val mapped = GenericProgramRecordMapper(module.program).mapAll(records)
        val analytics = AnalyticsEngine().calculate(mapped, module.analytics)
        val request = AiPromptBuilder().buildDailyRequest(
            program = module.program,
            records = mapped,
            analytics = analytics,
            anamnesis = "Type 2 diabetes self-monitoring.",
            model = AiModelRegistry.recommendedModels.first(),
            modelPath = "/data/test/model.gguf"
        )

        assertEquals(5, analytics.dataSummary.recordCount)
        assertTrue(analytics.allFindings.any { it.dimensionKey == "meal_context" })
        assertTrue(analytics.dashboardMetrics.any { it.id == "dashboard_avg_glucose" })
        assertTrue(analytics.dashboardMetrics.any { it.id == "dashboard_avg_weight" })
        assertTrue(analytics.dashboardMetrics.any { it.id == "dashboard_avg_bmi" })
        assertFalse(analytics.dashboardMetrics.any { it.id == "dashboard_adherence" })
        assertFalse(analytics.dashboardMetrics.any { it.id == "dashboard_missed_medication" })
        assertTrue(request.prompt.contains("\"recordCount\":5"))
        assertTrue(request.prompt.contains("glucose", ignoreCase = true))
        assertTrue(request.prompt.contains("weight", ignoreCase = true))
        assertTrue(request.prompt.contains("bmi", ignoreCase = true))
        assertFalse(request.prompt.contains("blood-pressure-monitor"))
        assertFalse(request.prompt.contains("systolic", ignoreCase = true))
        assertFalse(request.prompt.contains("diastolic", ignoreCase = true))
    }

    @Test
    fun diabetesTagsUseSharedProgramGroupsWithMealContextExtension() {
        assertEquals(
            listOf("healthy", "unhealthy", "meal_context", "symptoms", "other_medications", "custom"),
            module.program.tagGroups.map { it.id }
        )
        assertEquals(
            listOf("healthy", "unhealthy", "meal_context", "symptoms", "other_medications", "custom", "time_of_day", "context"),
            module.analytics.tagGroups.map { it.key }
        )
    }

    @Test
    fun sixDiabetesRecordsWithMedicationEventsProduceAdherenceAndEarlyContextFindings() {
        // Diabetes (insulin/metformin) tracks medication the same way BP does — once real "taken"/
        // "missed" events exist, both the dashboard tile and the adherence finding card should
        // appear, same as any other program (AdherenceRule is now registered for Diabetes too).
        val records = (1..6).map { index ->
            UserRecord(
                id = "six-$index",
                programId = module.program.programId,
                timestamp = Instant.parse("2026-06-${10 + index}T20:00:00Z"),
                measurements = listOf(Measurement("glucose", if (index <= 5) 8.0 else 6.0, "mmol/L")),
                events = listOf(RecordEvent("medication", "Insulin", if (index <= 5) "taken" else "missed", null, "units")),
                dimensions = if (index <= 3) listOf(RecordDimension("unhealthy", "Alcohol", "Alcohol")) else emptyList()
            )
        }

        val analytics = AnalyticsEngine().calculate(records, module.analytics)

        assertTrue(analytics.dashboardMetrics.any { it.id == "dashboard_adherence" })
        assertTrue(analytics.dashboardMetrics.any { it.id == "dashboard_missed_medication" })
        assertTrue(analytics.allFindings.any { it.dimensionKey == "unhealthy" })
        assertTrue(analytics.allFindings.any { it.type == "adherence" })
    }

    @Test
    fun diabetesDashboardOmitsAdherenceTileWhenNoMedicationEventsRecordedYet() {
        // Without medication events, showing "Adherence: 0%" would be misleading empty-state noise.
        val records = (1..5).map { index ->
            UserRecord(
                id = "no-meds-$index",
                programId = module.program.programId,
                timestamp = Instant.parse("2026-06-1${index}T08:00:00Z"),
                measurements = listOf(Measurement("glucose", 6.0, "mmol/L"))
            )
        }

        val analytics = AnalyticsEngine().calculate(records, module.analytics)

        assertFalse(analytics.dashboardMetrics.any { it.id == "dashboard_adherence" })
        assertFalse(analytics.dashboardMetrics.any { it.id == "dashboard_missed_medication" })
    }

    @Test
    fun glucosePatternRequiresConcreteTagCombinationAndComparisonGroup() {
        // 30-vs-30 (not the old 4-vs-8) so the Robust Shift Method's sample-size weight
        // (min(1.0, N/30)) reaches its ceiling — a 4-record manual-tag group is exactly the kind of
        // small/unreliable sample the Confidence Score is designed to suppress as noise.
        val records = (1..60).map { index ->
            val alcoholEvening = index <= 30
            UserRecord(
                id = "pattern-$index",
                programId = module.program.programId,
                timestamp = Instant.parse("2026-06-01T00:00:00Z").plusSeconds(index * 3600L),
                measurements = listOf(Measurement("glucose", if (alcoholEvening) 10.5 else 6.0, "mmol/L")),
                dimensions = buildList {
                    if (alcoholEvening) add(RecordDimension("unhealthy", "Alcohol", "Alcohol"))
                    add(RecordDimension("time_of_day", if (alcoholEvening) "Evening" else "Morning", if (alcoholEvening) "Evening" else "Morning"))
                }
            )
        }

        val analytics = AnalyticsEngine().calculate(records, module.analytics)

        // MetricByTagCombinationRule still compares the combination against its complement using
        // generic Combined/Other labels.
        assertTrue(analytics.allFindings.any {
            it.sourceRuleId == "glucose_by_unhealthy_time_of_day" &&
                it.leftGroupLabel == "Other" &&
                it.rightGroupLabel == "Combined" &&
                it.leftGroupSize == 30 &&
                it.rightGroupSize == 30
        })
        // MetricByTagRule now names the literal tag ("Alcohol") and compares it against the global
        // baseline (all 60 records, manual tags can be forgotten so a clean WITHOUT group isn't
        // trustworthy) rather than just the records explicitly missing the tag.
        assertTrue(analytics.allFindings.any {
            it.sourceRuleId == "glucose_by_unhealthy" &&
                it.leftGroupLabel == "Overall" &&
                it.rightGroupLabel == "Alcohol" &&
                it.rightGroupSize == 30 &&
                it.leftGroupSize == 60 &&
                (it.confidence ?: 0.0) > 0.0
        })
    }
}
