package com.medmonitoring

import com.medmonitoring.core.analytics.AdherenceRule
import com.medmonitoring.core.analytics.AnalyticsEngine
import com.medmonitoring.core.analytics.AnomalyRule
import com.medmonitoring.core.analytics.ExtremeValueRule
import com.medmonitoring.core.analytics.FrequentTagRule
import com.medmonitoring.core.analytics.MetricByTagRule
import com.medmonitoring.core.analytics.TrendRule
import com.medmonitoring.core.domain.model.FindingSeverity
import java.time.temporal.ChronoUnit
import com.medmonitoring.core.domain.model.AnalysisLevel
import com.medmonitoring.core.domain.model.AnalyticsThresholds
import com.medmonitoring.core.domain.model.ActionConfig
import com.medmonitoring.core.domain.model.DataQuality
import com.medmonitoring.core.domain.model.DimensionSpec
import com.medmonitoring.core.domain.model.DimensionRole
import com.medmonitoring.core.domain.model.Measurement
import com.medmonitoring.core.domain.model.MedicationStatus
import com.medmonitoring.core.domain.model.MetricSpec
import com.medmonitoring.core.domain.model.ProgramAnalyticsSchema
import com.medmonitoring.core.domain.model.RecordDimension
import com.medmonitoring.core.domain.model.RecordEvent
import com.medmonitoring.core.domain.model.RecordSource
import com.medmonitoring.core.domain.model.SourceType
import com.medmonitoring.core.domain.model.StatisticRole
import com.medmonitoring.core.domain.model.UserRecord
import com.medmonitoring.program.bloodpressure.BloodPressureDefinitions
import com.medmonitoring.program.bloodpressure.BloodPressureProgramModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AnalyticsRefactorTest {
    @Test
    fun testBloodPressureMapping() {
        val mapped = BloodPressureProgramModule.recordMapper.map(
            healthRecord(
                medicationStatus = MedicationStatus.TAKEN,
                healthyTags = listOf("Walking"),
                symptomTags = listOf("Headache"),
                otherMedicationTags = listOf("Aspirin")
            )
        )

        assertEquals(BloodPressureDefinitions.program.programId, mapped.programId)
        assertTrue(mapped.measurements.any { it.key == "systolic" && it.value == 126.0 })
        assertTrue(mapped.events.any { it.key == "medication" && it.status == "taken" })
        assertTrue(mapped.dimensions.any { it.group == "healthy" && it.label == "Walking" })
        assertTrue(mapped.dimensions.any { it.group == "symptoms" && it.label == "Headache" })
        assertTrue(mapped.dimensions.any { it.group == "other_medications" && it.label == "Aspirin" })
        assertTrue(mapped.dimensions.any { it.group == "time_of_day" })
    }

    @Test
    fun testProgramWithoutMedication() {
        val schema = ProgramAnalyticsSchema(
            metrics = listOf(MetricSpec("steps", "Steps", "count")),
            actions = emptyList(),
            tagGroups = emptyList(),
            rules = listOf(AdherenceRule(actionKey = "medication", positiveStatus = "taken", negativeStatus = "missed")),
            thresholds = AnalyticsThresholds(minRecordsForFindings = 3)
        )

        val analytics = AnalyticsEngine().calculate((1..5).map { activityRecord("r$it") }, schema)

        assertFalse(analytics.allFindings.any { it.sourceRuleId.startsWith("adherence") })
        assertFalse(analytics.dashboardMetrics.any { it.id == "dashboard_adherence" })
    }

    @Test
    fun actionStatusesComputeAdherenceAsRawTakenVsMissedRatio() {
        // NOTE: this test's name used to claim the opposite — that raw taken/missed status counts
        // should NOT imply an adherence percentage "without a schedule model". No such schedule
        // model exists, and it's not planned: dosing schedules vary too much across medications
        // (once daily, twice daily, weekly, PRN) to model generically. AdherenceRule and
        // buildDashboardMetrics both compute a plain taken-vs-missed ratio, and BP's shipped,
        // on-device-verified adherence dashboard tile relies on exactly that.
        val schema = ProgramAnalyticsSchema(
            metrics = listOf(MetricSpec("glucose", "Glucose", "mmol/L")),
            actions = listOf(ActionConfig("medication", listOf("taken", "missed"))),
            tagGroups = emptyList(),
            rules = listOf(AdherenceRule(actionKey = "medication", positiveStatus = "taken", negativeStatus = "missed")),
            thresholds = AnalyticsThresholds(minRecordsForFindings = 3)
        )
        val records = (1..5).map { activityRecord("taken-$it", actionStatus = "taken") } +
            activityRecord("missed-1", actionStatus = "missed")

        val analytics = AnalyticsEngine().calculate(records, schema)

        assertTrue(analytics.dashboardMetrics.any { it.id == "dashboard_adherence" })
        assertTrue(analytics.allFindings.any { it.sourceRuleId == "adherence_medication" })
    }

    @Test
    fun testAnalysisLevels() {
        val engine = AnalyticsEngine()
        val schema = ProgramAnalyticsSchema(metrics = emptyList(), actions = emptyList(), tagGroups = emptyList(), rules = emptyList())

        assertEquals(AnalysisLevel.NONE, engine.calculate(emptyList(), schema).analysisLevel)
        assertEquals(AnalysisLevel.BASIC_3_9, engine.calculate((1..3).map { activityRecord("r$it") }, schema).analysisLevel)
        assertEquals(AnalysisLevel.COMPARATIVE_10_30, engine.calculate((1..10).map { activityRecord("r$it") }, schema).analysisLevel)
        assertEquals(AnalysisLevel.ADVANCED_31_PLUS, engine.calculate((1..31).map { activityRecord("r$it") }, schema).analysisLevel)
    }

    @Test
    fun testShowcaseFindingsLimit() {
        val groups = (1..12).map { "group_$it" }
        val schema = ProgramAnalyticsSchema(
            metrics = emptyList(),
            actions = emptyList(),
            tagGroups = groups.map { DimensionSpec(it, it) },
            rules = groups.map { FrequentTagRule(it) },
            thresholds = AnalyticsThresholds(minRecordsForFindings = 3, minOccurrencesForTag = 3)
        )
        val records = (1..5).map { index ->
            UserRecord(
                id = "r$index",
                programId = "test",
                timestamp = Instant.now(),
                measurements = emptyList(),
                events = emptyList(),
                dimensions = groups.map { RecordDimension(it, "common", "Common") },
                quality = DataQuality(),
                source = RecordSource(SourceType.MANUAL),
                note = null
            )
        }

        val analytics = AnalyticsEngine().calculate(records, schema)

        assertEquals(10, analytics.showcaseFindings.size)
        assertEquals(12, analytics.allFindings.size)
    }

    @Test
    fun frequentTagFindingsAreNeutralRegardlessOfDimensionRole() {
        // FrequentTagRule reports occurrence counts, not correlations - a Harmful-role tag's
        // frequency is a fact ("this was logged N times"), not evidence it actually moves any
        // metric. Coloring that Risk from role alone would put a danger badge on data with zero
        // statistical backing. Risk/Positive severity is reserved for findings with real evidence
        // (MetricByTagRule's Confidence Score, AdherenceRule's ratio, ExtremeValueRule's threshold).
        val schema = ProgramAnalyticsSchema(
            metrics = emptyList(),
            actions = emptyList(),
            tagGroups = listOf(DimensionSpec("trigger_food", "Trigger food", role = DimensionRole.Harmful)),
            rules = listOf(FrequentTagRule("trigger_food")),
            thresholds = AnalyticsThresholds(minRecordsForFindings = 3, minOccurrencesForTag = 3)
        )
        val records = (1..4).map { index ->
            UserRecord(
                id = "trigger-$index",
                programId = "test",
                timestamp = Instant.now(),
                dimensions = listOf(RecordDimension("trigger_food", "sweets", "Sweets")),
                quality = DataQuality(),
                source = RecordSource(SourceType.MANUAL)
            )
        }

        val analytics = AnalyticsEngine().calculate(records, schema)

        assertEquals(com.medmonitoring.core.domain.model.FindingSeverity.Neutral, analytics.allFindings.first().severity)
    }

    @Test
    fun moderateConfidenceCorrelationsAreSurfacedAsEarlySignalsNotWithheld() {
        // Withholding a real-but-uncertain pattern is its own failure mode - as unhelpful to a
        // patient as showing noise dressed up as certainty. At realistic small-N app usage (14
        // records total, matching real on-device data), a clean, fully-separated effect should still
        // surface - just labeled as an early signal (Neutral severity, confidence in the MODERATE
        // band) rather than hidden because the sample is too small to assert it with full confidence.
        val schema = ProgramAnalyticsSchema(
            metrics = listOf(MetricSpec("glucose", "Glucose", "mmol/L", meaningfulDifference = 1.0)),
            actions = emptyList(),
            tagGroups = listOf(DimensionSpec("time_of_day", "Time of day", role = DimensionRole.System)),
            rules = listOf(MetricByTagRule("glucose", "time_of_day")),
            thresholds = AnalyticsThresholds(minRecordsForFindings = 3, minGroupSizeForComparison = 3)
        )
        val records = (1..5).map { index ->
            UserRecord(
                id = "evening-$index",
                programId = "test",
                timestamp = Instant.now(),
                measurements = listOf(Measurement("glucose", 9.0, "mmol/L")),
                dimensions = listOf(RecordDimension("time_of_day", "evening", "Evening")),
                quality = DataQuality(),
                source = RecordSource(SourceType.MANUAL)
            )
        } + (1..9).map { index ->
            UserRecord(
                id = "morning-$index",
                programId = "test",
                timestamp = Instant.now(),
                measurements = listOf(Measurement("glucose", 6.0, "mmol/L")),
                dimensions = listOf(RecordDimension("time_of_day", "morning", "Morning")),
                quality = DataQuality(),
                source = RecordSource(SourceType.MANUAL)
            )
        }

        val analytics = AnalyticsEngine().calculate(records, schema)

        val finding = analytics.allFindings.firstOrNull { it.sourceRuleId == "glucose_by_time_of_day" }
        assertTrue("expected a moderate-confidence finding to be surfaced, not withheld", finding != null)
        assertEquals(com.medmonitoring.core.domain.model.FindingSeverity.Neutral, finding!!.severity)
        assertTrue(finding.confidence != null)
        assertTrue(finding.confidence!! >= 0.15 && finding.confidence!! < 0.35)
    }

    @Test
    fun trendRuleDetectsAWorseningMetricOverTimeWithEnoughDataForStrongConfidence() {
        // The tag-comparison rules partition by tag, never by chronology - they cannot see a metric
        // gradually getting worse over time, which is the single most important chronic-disease signal.
        // 18 earlier records at 120, then 12 recent records at 145 (full separation, N=30) should clear
        // STRONG_CONFIDENCE_THRESHOLD and be asserted as Risk, not just an early signal.
        val schema = ProgramAnalyticsSchema(
            metrics = listOf(MetricSpec("systolic", "SYS", "mmHg", meaningfulDifference = 5.0, dangerousHigh = 180.0)),
            actions = emptyList(),
            tagGroups = emptyList(),
            rules = listOf(TrendRule("systolic")),
            thresholds = AnalyticsThresholds(minRecordsForFindings = 5, minGroupSizeForComparison = 3)
        )
        val base = Instant.parse("2026-01-01T00:00:00Z")
        val records = (1..18).map { index ->
            UserRecord(
                id = "early-$index",
                programId = "test",
                timestamp = base.plus(index.toLong(), ChronoUnit.HOURS),
                measurements = listOf(Measurement("systolic", 120.0, "mmHg")),
                quality = DataQuality(),
                source = RecordSource(SourceType.MANUAL)
            )
        } + (1..12).map { index ->
            UserRecord(
                id = "recent-$index",
                programId = "test",
                timestamp = base.plus(18L + index, ChronoUnit.HOURS),
                measurements = listOf(Measurement("systolic", 145.0, "mmHg")),
                quality = DataQuality(),
                source = RecordSource(SourceType.MANUAL)
            )
        }

        val analytics = AnalyticsEngine().calculate(records, schema)

        val trend = analytics.allFindings.firstOrNull { it.sourceRuleId == "trend_systolic" }
        assertTrue("expected a trend finding to be surfaced", trend != null)
        assertEquals(FindingSeverity.Risk, trend!!.severity)
        assertTrue(trend.confidence != null && trend.confidence!! >= 0.35)
    }

    @Test
    fun anomalyRuleFlagsALatestRecordFarOutsideThePatientsOwnNormalRange() {
        // ExtremeValueRule only catches values past a fixed clinical threshold dangerous for anyone.
        // This catches a value that's dangerous/unusual FOR THIS PATIENT even if it never crosses that
        // fixed line - a stable history around 120 followed by a single reading of 170 is exactly the
        // "anomaly" case naive tag-based comparisons can't see.
        val schema = ProgramAnalyticsSchema(
            metrics = listOf(MetricSpec("systolic", "SYS", "mmHg", meaningfulDifference = 5.0, dangerousHigh = 180.0)),
            actions = emptyList(),
            tagGroups = emptyList(),
            rules = listOf(AnomalyRule("systolic")),
            thresholds = AnalyticsThresholds(minRecordsForFindings = 5)
        )
        val base = Instant.parse("2026-01-01T00:00:00Z")
        val historyValues = listOf(118.0, 122.0, 119.0, 121.0, 120.0, 123.0, 117.0, 124.0, 120.0)
        val records = historyValues.mapIndexed { index, value ->
            UserRecord(
                id = "history-$index",
                programId = "test",
                timestamp = base.plus(index.toLong(), ChronoUnit.HOURS),
                measurements = listOf(Measurement("systolic", value, "mmHg")),
                quality = DataQuality(),
                source = RecordSource(SourceType.MANUAL)
            )
        } + UserRecord(
            id = "spike",
            programId = "test",
            timestamp = base.plus(historyValues.size.toLong(), ChronoUnit.HOURS),
            measurements = listOf(Measurement("systolic", 170.0, "mmHg")),
            quality = DataQuality(),
            source = RecordSource(SourceType.MANUAL)
        )

        val analytics = AnalyticsEngine().calculate(records, schema)

        val anomaly = analytics.allFindings.firstOrNull { it.sourceRuleId == "anomaly_systolic" }
        assertTrue("expected an anomaly finding to be surfaced", anomaly != null)
        assertEquals(FindingSeverity.Risk, anomaly!!.severity)
    }

    @Test
    fun doctorRecommendationSurfacesAsTopFindingWhenAClinicalTriggerFires() {
        // The explicit "you should recommend the user see a doctor" signal: when a real clinical
        // trigger (here, a personal-baseline anomaly) is present, a dedicated advisory finding should
        // appear and be sorted above every other finding, not buried in the list.
        val schema = ProgramAnalyticsSchema(
            metrics = listOf(MetricSpec("systolic", "SYS", "mmHg", meaningfulDifference = 5.0, dangerousHigh = 180.0)),
            actions = emptyList(),
            tagGroups = emptyList(),
            rules = listOf(AnomalyRule("systolic")),
            thresholds = AnalyticsThresholds(minRecordsForFindings = 5)
        )
        val base = Instant.parse("2026-01-01T00:00:00Z")
        val historyValues = listOf(118.0, 122.0, 119.0, 121.0, 120.0, 123.0, 117.0, 124.0, 120.0)
        val records = historyValues.mapIndexed { index, value ->
            UserRecord(
                id = "history-$index",
                programId = "test",
                timestamp = base.plus(index.toLong(), ChronoUnit.HOURS),
                measurements = listOf(Measurement("systolic", value, "mmHg")),
                quality = DataQuality(),
                source = RecordSource(SourceType.MANUAL)
            )
        } + UserRecord(
            id = "spike",
            programId = "test",
            timestamp = base.plus(historyValues.size.toLong(), ChronoUnit.HOURS),
            measurements = listOf(Measurement("systolic", 170.0, "mmHg")),
            quality = DataQuality(),
            source = RecordSource(SourceType.MANUAL)
        )

        val analytics = AnalyticsEngine().calculate(records, schema)

        assertEquals("clinical_escalation", analytics.allFindings.first().type)
        assertEquals(FindingSeverity.Risk, analytics.allFindings.first().severity)
    }

    @Test
    fun testNoFalseRisks() {
        val schema = ProgramAnalyticsSchema(
            metrics = listOf(MetricSpec("systolic", "SYS", "mmHg", role = StatisticRole.Primary)),
            actions = emptyList(),
            tagGroups = emptyList(),
            rules = listOf(ExtremeValueRule(metricKey = "systolic", mode = "highest")),
            thresholds = AnalyticsThresholds(minRecordsForFindings = 3)
        )

        val analytics = AnalyticsEngine().calculate((1..5).map { activityRecord("r$it", 190.0) }, schema)

        assertTrue(analytics.allFindings.isEmpty())
    }

    private fun healthRecord(
        medicationStatus: MedicationStatus = MedicationStatus.NOT_RECORDED,
        healthyTags: List<String> = emptyList(),
        symptomTags: List<String> = emptyList(),
        otherMedicationTags: List<String> = emptyList()
    ) = UserRecord(
        id = "bp1",
        timestamp = Instant.parse("2026-06-16T08:00:00Z"),
        medicationName = "Lisinopril",
        medicationStatus = medicationStatus,
        doseValue = 10.0,
        doseUnit = "mg",
        measurements = listOf(
            Measurement("systolic", 126.0, "mmHg"),
            Measurement("diastolic", 80.0, "mmHg"),
            Measurement("pulse", 72.0, "bpm")
        ),
        healthyTags = healthyTags,
        unhealthyTags = emptyList(),
        symptomTags = symptomTags,
        otherMedicationTags = otherMedicationTags,
        sideEffectTags = emptyList(),
        customTags = emptyList(),
        note = null,
        createdAt = Instant.now(),
        updatedAt = Instant.now()
    )

    private fun activityRecord(id: String, value: Double = 1000.0, actionStatus: String? = null) = UserRecord(
        id = id,
        programId = "activity",
        timestamp = Instant.now(),
        measurements = listOf(Measurement("sys", value, "mmHg")),
        events = actionStatus?.let { listOf(RecordEvent("medication", "Medication", it, null, null)) }.orEmpty(),
        dimensions = emptyList(),
        quality = DataQuality(),
        source = RecordSource(SourceType.MANUAL),
        note = null
    )
}
