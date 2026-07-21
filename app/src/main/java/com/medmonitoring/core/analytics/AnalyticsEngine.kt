package com.medmonitoring.core.analytics

import com.medmonitoring.core.config.metricId
import com.medmonitoring.core.domain.model.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Formats a metric value at its configured canonical precision (0 for most metrics, e.g. 1 for
 * mmol/L glucose). Rounding everything to an int here and letting AnalyticsUnitFormatter re-derive
 * the display unit from that rounded string would silently double-round sub-1 metrics.
 */
private fun Double.formatAtPrecision(decimalPlaces: Int): String =
    if (decimalPlaces <= 0) roundToInt().toString() else String.format(Locale.US, "%.${decimalPlaces}f", this)

/**
 * "Robust Shift Method": replaces p-value/t-test significance (which produces false positives on
 * small, irregularly logged datasets) with a Confidence Score = |Cliff's Delta| x sample-size weight
 * x source-reliability weight. Cliff's Delta is a non-parametric rank-based effect size (compares
 * medians, robust to outliers) instead of comparing means.
 */
private fun List<Double>.medianOrNull(): Double? {
    if (isEmpty()) return null
    val sorted = sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
}

/** Pairwise rank comparison in [-1.0, 1.0]; O(n^2), negligible for the on-device record counts (N<1000) this runs against. */
private fun cliffsDelta(a: List<Double>, b: List<Double>): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    var greater = 0
    var less = 0
    for (x in a) {
        for (y in b) {
            if (x > y) greater++ else if (x < y) less++
        }
    }
    return (greater - less).toDouble() / (a.size.toDouble() * b.size.toDouble())
}

private const val SAMPLE_SIZE_WEIGHT_TARGET = 30.0
/** Source reliability weight: automatic/system-derived tags (sensors, calendar, mandatory fields) are
 * never missed by the user, so a true WITH/WITHOUT partition is trustworthy. Manual tags can be
 * forgotten, so "untagged" doesn't reliably mean "absent" - this mathematically caps how confident a
 * manual-tag finding can ever be on a small sample. */
const val AUTOMATIC_TAG_RELIABILITY = 1.0
const val MANUAL_TAG_RELIABILITY = 0.75
/**
 * Two-tier surfacing instead of one binary cutoff: withholding a real (if uncertain) pattern is its
 * own failure mode, as destructive as showing noise dressed up as certainty. Below MODERATE, the
 * effect is statistical noise and is dropped. From MODERATE to STRONG, the pattern is real but the
 * sample is too small/unreliable to assert a health outcome - shown as an informational early signal
 * (Neutral severity) rather than hidden. At or above STRONG, it's asserted with full Risk/Positive
 * severity. Both reliability weights mean a manual tag needs more separation or more records than an
 * automatic one to reach the same tier - by design (see MANUAL_TAG_RELIABILITY).
 */
const val MODERATE_CONFIDENCE_THRESHOLD = 0.15
const val STRONG_CONFIDENCE_THRESHOLD = 0.35

private data class RobustShift(
    val delta: Double,
    val confidence: Double,
    val taggedMedian: Double,
    val referenceMedian: Double
)

private fun robustShift(tagged: List<Double>, reference: List<Double>, reliability: Double): RobustShift? {
    val taggedMedian = tagged.medianOrNull() ?: return null
    val referenceMedian = reference.medianOrNull() ?: return null
    val delta = cliffsDelta(tagged, reference)
    val limitingSize = minOf(tagged.size, reference.size)
    val sizeWeight = (limitingSize / SAMPLE_SIZE_WEIGHT_TARGET).coerceAtMost(1.0)
    val confidence = abs(delta) * sizeWeight * reliability
    return RobustShift(delta, confidence, taggedMedian, referenceMedian)
}

sealed interface AnalyticsRule {
    val id: String
    fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding>
}

@Singleton
class AnalyticsEngine @Inject constructor() {
    fun calculate(
        records: List<UserRecord>,
        schema: ProgramAnalyticsSchema,
        rawSourceEvents: List<RawSourceEvent> = emptyList(), // Deprecated: extracted from UserRecord instead
        integrations: PlatformIntegrationConfig = PlatformIntegrationConfig()
    ): AnalyticsState {
        val dashboardMetrics = buildDashboardMetrics(records, schema)
        val dataSummary = buildDataSummary(records, schema)
        val ruleFindings = schema.rules.flatMap { it.evaluate(records, schema) }
        val escalation = buildDoctorRecommendation(ruleFindings, records.size)
        val allFindings = (listOfNotNull(escalation) + ruleFindings)
            .sortedWith(
                compareBy<Finding> { if (it.type == "clinical_escalation") 0 else 1 }
                    .thenBy { it.severity.priority }
                    .thenByDescending { it.confidence ?: 0.0 }
                    .thenBy { it.stableKey }
            )
        val sensorDataCards = buildSensorDataCards(records, integrations)
        return AnalyticsState(
            dashboardMetrics = dashboardMetrics,
            showcaseFindings = allFindings.take(10).map { it.toCardModel() },
            allFindings = allFindings,
            dataSummary = dataSummary,
            analysisLevel = analysisLevelFor(records.size),
            sensorDataCards = sensorDataCards
        )
    }

    private fun buildDashboardMetrics(records: List<UserRecord>, config: ProgramAnalyticsSchema): List<StatisticMetric> {
        val metrics = mutableListOf<StatisticMetric>()
        val trackedAction = config.actions.firstOrNull { it.statuses.size >= 2 }
        if (trackedAction != null) {
            val positiveStatus = trackedAction.statuses[0]
            val negativeStatus = trackedAction.statuses[1]
            val positive = records.countActions(trackedAction.key, positiveStatus)
            val negative = records.countActions(trackedAction.key, negativeStatus)
            val total = positive + negative
            // Suppress these tiles entirely when there's no tracked-action data yet, rather than
            // showing a misleading "Adherence: 0%" before the user has logged anything.
            if (total > 0) {
                metrics += StatisticMetric(
                    id = "dashboard_adherence",
                    label = "Adherence",
                    value = ((positive.toDouble() / total) * 100.0).roundToInt().toString(),
                    unit = "%",
                    role = StatisticRole.Percent,
                    sourceRuleId = "dashboard",
                    labelKey = "dashboard_adherence"
                )
                metrics += StatisticMetric(
                    id = "dashboard_missed_medication",
                    label = "Missed",
                    value = negative.toString(),
                    role = StatisticRole.Count,
                    sourceRuleId = "dashboard",
                    labelKey = "dashboard_missed_medication"
                )
            }
        }
        config.metrics.forEach { metric ->
            val average = records.metricValues(metric.key).averageOrNull()
            metrics += StatisticMetric(
                id = "dashboard_avg_${metric.key}",
                label = "Avg ${metric.label}",
                value = if (records.size < config.thresholds.minRecordsForDashboard || average == null) "-" else average.formatAtPrecision(metric.decimalPlaces),
                unit = metric.unit,
                role = metric.role,
                sourceRuleId = "dashboard",
                labelKey = "dashboard_avg_${metric.key}",
                unitKey = metric.unitKey
            )
        }
        metrics += StatisticMetric(
            id = "dashboard_records",
            label = "Records",
            value = records.size.toString(),
            role = StatisticRole.Count,
            sourceRuleId = "dashboard",
            labelKey = "dashboard_records"
        )
        if (config.dashboardMetricOrder.isEmpty()) return metrics
        val order = config.dashboardMetricOrder.withIndex().associate { it.value to it.index }
        return metrics.sortedBy { order[it.id] ?: Int.MAX_VALUE }
    }

    private fun buildDataSummary(records: List<UserRecord>, schema: ProgramAnalyticsSchema): DataSummary {
        return DataSummary(
            recordCount = records.size,
            metricCoverage = schema.metrics.associate { metric -> metric.key to records.metricValues(metric.key).size },
            eventCoverage = schema.actions.associate { action -> action.key to records.count { record -> record.events.any { it.key == action.key } } },
            dimensionCoverage = schema.tagGroups.associate { group -> group.key to records.count { record -> record.dimensions.any { it.group == group.key } } },
            minRecordsForDashboard = schema.thresholds.minRecordsForDashboard,
            minRecordsForFindings = schema.thresholds.minRecordsForFindings,
            minGroupSizeForComparison = schema.thresholds.minGroupSizeForComparison
        )
    }

    /**
     * Synthesizes a top-priority advisory when the evaluated findings include a clinically
     * significant pattern: an absolute danger-threshold breach (ExtremeValueRule), a personal-baseline
     * anomaly (AnomalyRule), or a confidently-worsening trend (TrendRule at Strong confidence). This is
     * the explicit "you should recommend the user see a doctor" signal - deliberately phrased as a
     * suggestion to consult a professional, never as a diagnosis, and only surfaces when at least one
     * trigger is itself backed by real evidence (never from a Moderate/early-signal-tier finding alone).
     */
    private fun buildDoctorRecommendation(findings: List<Finding>, recordCount: Int): Finding? {
        val triggers = findings.filter { finding ->
            finding.severity == FindingSeverity.Risk && when (finding.type) {
                "extreme_value", "metric_anomaly" -> true
                "metric_trend" -> finding.confidence != null && finding.confidence >= STRONG_CONFIDENCE_THRESHOLD
                else -> false
            }
        }
        if (triggers.isEmpty()) return null
        return Finding(
            stableKey = "doctor_recommendation",
            type = "clinical_escalation",
            title = "Consider talking to your doctor",
            message = "Recent patterns in your data may be worth discussing with a healthcare provider.",
            effectDirection = EffectDirection.UNKNOWN,
            severity = FindingSeverity.Risk,
            sourceRuleId = "doctor_recommendation",
            recordCount = recordCount,
            basis = "Based on ${triggers.size} flagged pattern(s) in your recent data.",
            titleKey = "finding_doctor_recommendation",
            messageKey = "msg_doctor_recommendation",
            basisKey = "basis_doctor_recommendation"
        )
    }

    private fun buildSensorDataCards(
        records: List<UserRecord>,
        integrations: PlatformIntegrationConfig
    ): List<SensorDataCard> {
        if (records.isEmpty()) return emptyList()
        val sorted = records.sortedByDescending { it.timestamp }

        val cards = mutableListOf<SensorDataCard>()
        for (mapping in integrations.healthConnectMappings) {
            val recordType = mapping.recordType
            val metricKey = when (recordType) {
                HealthConnectRecordType.BLOOD_PRESSURE -> "systolic"
                HealthConnectRecordType.HEART_RATE -> "pulse"
                HealthConnectRecordType.BLOOD_GLUCOSE -> "glucose"
                HealthConnectRecordType.STEPS -> "steps"
                HealthConnectRecordType.WEIGHT -> "weight"
                HealthConnectRecordType.EXERCISE -> "exercise"
                HealthConnectRecordType.SLEEP -> "sleep"
                HealthConnectRecordType.RESTING_HEART_RATE -> "resting_heart_rate"
                HealthConnectRecordType.OXYGEN_SATURATION -> "oxygen_saturation"
            }

            val values = sorted.mapNotNull { it.measurement(metricKey)?.value }.take(20)
            if (values.isEmpty()) continue

            cards.add(
                SensorDataCard(
                    sensorKey = recordType.name,
                    label = mapping.complianceLabel.ifEmpty { recordType.name },
                    unit = when (recordType) {
                        HealthConnectRecordType.BLOOD_PRESSURE -> "mmHg"
                        HealthConnectRecordType.HEART_RATE -> "bpm"
                        HealthConnectRecordType.BLOOD_GLUCOSE -> "mmol/L"
                        HealthConnectRecordType.STEPS -> "steps"
                        HealthConnectRecordType.WEIGHT -> "kg"
                        HealthConnectRecordType.EXERCISE -> "min"
                        HealthConnectRecordType.SLEEP -> "hours"
                        HealthConnectRecordType.RESTING_HEART_RATE -> "bpm"
                        HealthConnectRecordType.OXYGEN_SATURATION -> "%"
                    },
                    latestValue = values.firstOrNull(),
                    last20Values = values.reversed(),
                    complianceReason = mapping.complianceReason
                )
            )
        }

        // Sensor Laboratory: every on-device hardware sensor the user has enabled (accelerometer,
        // pressure, light, humidity, proximity, etc). These are captured only on manual saves (see
        // NormalizerService.sensorContextValues), so this surfaces whatever the user has actually
        // been recording, not just the Health Connect subset above.
        for (sensor in integrations.hardwareSensors) {
            val metricKey = sensor.metricId()
            val values = sorted.mapNotNull { it.measurement(metricKey)?.value }.take(20)
            if (values.isEmpty()) continue

            cards.add(
                SensorDataCard(
                    sensorKey = metricKey,
                    label = sensor.displayName,
                    unit = sensor.unit,
                    latestValue = values.firstOrNull(),
                    last20Values = values.reversed()
                )
            )
        }
        return cards
    }
}

data class AdherenceRule(
    private val actionKey: String,
    private val positiveStatus: String,
    private val negativeStatus: String
) : AnalyticsRule {
    override val id = "adherence_$actionKey"

    override fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding> {
        if (schema.actions.none { it.key == actionKey }) return emptyList()
        if (records.size < schema.thresholds.minRecordsForFindings) return emptyList()
        val positive = records.countActions(actionKey, positiveStatus)
        val negative = records.countActions(actionKey, negativeStatus)
        val total = positive + negative
        if (total == 0) return emptyList()
        val percent = ((positive.toDouble() / total) * 100.0).roundToInt()
        return listOf(
            Finding(
                stableKey = id,
                type = "adherence",
                title = "Medication adherence",
                message = "$percent% of medication records were marked as $positiveStatus.",
                effectDirection = if (negative == 0) EffectDirection.HIGHER else EffectDirection.LOWER,
                evidence = listOf(
                    StatisticMetric("${id}_percent", "Adherence", percent.toString(), "%", StatisticRole.Percent, id, labelKey = "dashboard_adherence"),
                    StatisticMetric("${id}_missed", "Missed", negative.toString(), null, StatisticRole.Count, id, labelKey = "dashboard_missed_medication")
                ),
                basis = "Based on $total medication records.",
                titleKey = "finding_adherence",
                messageKey = "msg_adherence",
                basisKey = "basis_meds",
                severity = if (negative == 0) FindingSeverity.Positive else FindingSeverity.Risk,
                sourceRuleId = id,
                eventKey = actionKey,
                leftGroupLabel = positiveStatus,
                rightGroupLabel = negativeStatus,
                leftGroupSize = positive,
                rightGroupSize = negative,
                recordCount = records.size
            )
        )
    }
}

/**
 * Reports how often a tag was logged - a frequency fact, not a correlation. Severity is always
 * Neutral here: a tag's DimensionRole (Symptom/Harmful/Helpful) describes what kind of thing it IS,
 * not whether it's been shown to actually move any metric. Coloring this Risk/Positive from role
 * alone (the previous behavior) put a danger badge on a bare occurrence count with zero statistical
 * backing - exactly the "pretending to be analysis" problem the Confidence Score engine
 * (MetricByTagRule) exists to solve. Risk/Positive severity is now reserved exclusively for findings
 * that carry real evidence: AdherenceRule (an objective ratio), ExtremeValueRule (an objective
 * dangerous-threshold breach), and the comparison rules (a Confidence-Score-backed metric shift).
 */
data class FrequentTagRule(private val groupKey: String) : AnalyticsRule {
    override val id = "frequent_tag_$groupKey"

    override fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding> {
        val dimension = schema.tagGroups.firstOrNull { it.key == groupKey } ?: return emptyList()
        if (records.size < schema.thresholds.minRecordsForFindings) return emptyList()
        val top = records.flatMap { record -> record.dimensions.filter { it.group == groupKey } }
            .groupingBy { it.label }
            .eachCount()
            .entries
            .filter { it.value >= schema.thresholds.minOccurrencesForTag }
            .maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key })
            ?: return emptyList()
        val groupLabel = dimension.label
        return listOf(
            Finding(
                stableKey = "${id}_${top.key.sanitizeId()}",
                type = "dimension_frequency",
                title = "Frequent ${groupLabel.lowercase()}",
                message = "${top.key} appeared in ${top.value} of ${records.size} records.",
                effectDirection = EffectDirection.UNKNOWN,
                evidence = listOf(StatisticMetric("${id}_count", "Occurrences", top.value.toString(), null, StatisticRole.Count, id, labelKey = "occurrences")),
                basis = "Based on ${records.size} records.",
                titleKey = "finding_frequent_prefix",
                messageKey = "msg_frequent",
                basisKey = "basis_records",
                severity = FindingSeverity.Neutral,
                sourceRuleId = id,
                dimensionKey = groupKey,
                leftGroupLabel = top.key,
                leftGroupSize = top.value,
                recordCount = records.size
            )
        )
    }
}

/** Same frequency-fact-not-correlation reasoning as [FrequentTagRule] - always Neutral severity. */
data class FrequentTagCombinationRule(private val groups: List<String>) : AnalyticsRule {
    override val id = "frequent_combination_${groups.joinToString("_")}"

    override fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding> {
        if (records.size < schema.thresholds.minRecordsForFindings) return emptyList()
        val combinations = records.flatMap { record ->
            val perGroup = groups.map { group -> record.dimensions.filter { it.group == group }.map { it.label }.distinct() }
            if (perGroup.any { it.isEmpty() }) emptyList() else perGroup.cartesianProduct().map { it.joinToString(" + ") }
        }
        val top = combinations.groupingBy { it }
            .eachCount()
            .entries
            .filter { it.value >= schema.thresholds.minOccurrencesForCombination }
            .maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key })
            ?: return emptyList()
        return listOf(
            Finding(
                stableKey = "${id}_${top.key.sanitizeId()}",
                type = "dimension_combination",
                title = "Frequent combination",
                message = "${top.key} appeared together in ${top.value} records.",
                effectDirection = EffectDirection.UNKNOWN,
                evidence = listOf(StatisticMetric("${id}_count", "Together", top.value.toString(), null, StatisticRole.Count, id, labelKey = "together")),
                basis = "Based on ${records.size} records.",
                titleKey = "finding_combination",
                messageKey = "msg_combination",
                basisKey = "basis_records",
                severity = FindingSeverity.Neutral,
                sourceRuleId = id,
                dimensionKey = groups.joinToString("+"),
                leftGroupLabel = top.key,
                leftGroupSize = top.value,
                recordCount = records.size
            )
        )
    }
}

private const val MAX_TAG_SHIFT_FINDINGS_PER_GROUP = 3

/**
 * Finds individual tags (not whole tag groups) whose presence is associated with a real shift in a
 * metric, using the Robust Shift Method instead of a naive per-tag average comparison: a tag like
 * "June" (auto-generated, present on 90% of records) would otherwise produce spurious "findings" from
 * sample-size coincidence alone. The Confidence Score formula suppresses that automatically since it
 * penalizes the smaller side of the comparison, not just whichever side looks tagged.
 *
 * Data stratification: System-role groups (e.g. time_of_day) are derived automatically from the
 * timestamp, so a record's absence of the tag is a reliable negative - compared WITH vs WITHOUT.
 * All other (user-toggled) tag groups can be forgotten by the user, so "untagged" doesn't reliably
 * mean "didn't happen" - compared WITH vs the GLOBAL BASELINE (all records) instead, and weighted
 * down via MANUAL_TAG_RELIABILITY.
 */
data class MetricByTagRule(private val metricKey: String, private val tagGroupKey: String) : AnalyticsRule {
    override val id = "${metricKey}_by_$tagGroupKey"

    override fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding> {
        if (records.size < schema.thresholds.minRecordsForFindings) return emptyList()
        val metric = schema.metrics.firstOrNull { it.key == metricKey } ?: return emptyList()
        val group = schema.tagGroups.firstOrNull { it.key == tagGroupKey } ?: return emptyList()
        val isReliablePartition = group.role == DimensionRole.System
        val reliability = if (isReliablePartition) AUTOMATIC_TAG_RELIABILITY else MANUAL_TAG_RELIABILITY
        val baseline = records.metricValues(metricKey)
        val distinctTags = records.flatMap { record -> record.dimensions.filter { it.group == tagGroupKey } }
            .groupingBy { it.label }
            .eachCount()
            .filterValues { it >= schema.thresholds.minGroupSizeForComparison }
            .keys
            .sorted()

        val findings = distinctTags.mapNotNull { tagLabel ->
            val taggedRecords = records.filter { record -> record.dimensions.any { it.group == tagGroupKey && it.label == tagLabel } }
            val tagged = taggedRecords.metricValues(metricKey)
            if (tagged.size < schema.thresholds.minGroupSizeForComparison) return@mapNotNull null
            val reference = if (isReliablePartition) {
                records.filterNot { record -> record.dimensions.any { it.group == tagGroupKey && it.label == tagLabel } }.metricValues(metricKey)
            } else {
                baseline
            }
            if (reference.size < schema.thresholds.minGroupSizeForComparison) return@mapNotNull null
            val referenceLabel = if (isReliablePartition) "Other" else "Overall"
            comparisonFinding(
                id = "${id}_${tagLabel.sanitizeId()}",
                sourceRuleId = id,
                metricKey = metricKey,
                type = "metric_by_tag_shift",
                title = "${metric.label} with $tagLabel",
                leftLabel = referenceLabel,
                rightLabel = tagLabel,
                leftValues = reference,
                rightValues = tagged,
                unit = metric.unit,
                config = schema,
                basis = "Based on ${tagged.size} $tagLabel days and ${reference.size} other records.",
                recordCount = records.size,
                dimensionKey = tagGroupKey,
                higherIsBetter = metric.higherIsBetter(),
                reliability = reliability,
                titleKey = "finding_tag_shift",
                messageKey = "msg_tag_shift",
                basisKey = "basis_tag_shift",
                messageBuilder = { taggedValue, referenceValue, unitText ->
                    "On $tagLabel days, ${metric.label} averaged $taggedValue$unitText vs your typical $referenceValue$unitText."
                }
            ).firstOrNull()
        }
        return findings.sortedByDescending { it.confidence ?: 0.0 }.take(MAX_TAG_SHIFT_FINDINGS_PER_GROUP)
    }
}

/**
 * Compares a metric's average between records where ALL of [tagGroupKeys] are present together and
 * records where they are not. Generalizes [MetricByTagRule] to a combination of dimensions.
 */
data class MetricByTagCombinationRule(
    private val metricKey: String,
    private val tagGroupKeys: List<String>
) : AnalyticsRule {
    override val id = "${metricKey}_by_${tagGroupKeys.joinToString("_")}"

    override fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding> {
        if (records.size < schema.thresholds.minRecordsForFindings) return emptyList()
        if (tagGroupKeys.size < 2) return emptyList()
        val metric = schema.metrics.firstOrNull { it.key == metricKey } ?: return emptyList()
        if (tagGroupKeys.any { key -> schema.tagGroups.none { it.key == key } }) return emptyList()
        val hasAll = { record: UserRecord ->
            tagGroupKeys.all { group -> record.dimensions.any { it.group == group } }
        }
        val combined = records.filter(hasAll).metricValues(metricKey)
        val rest = records.filterNot(hasAll).metricValues(metricKey)
        if (combined.size < schema.thresholds.minGroupSizeForComparison ||
            rest.size < schema.thresholds.minGroupSizeForComparison
        ) {
            return emptyList()
        }
        return comparisonFinding(
            id = id,
            sourceRuleId = id,
            metricKey = metricKey,
            type = "metric_by_dimension_combination",
            title = "${metric.label} with ${tagGroupKeys.joinToString(" + ") { it.replace('_', ' ') }}",
            leftLabel = "Other",
            rightLabel = "Combined",
            leftValues = rest,
            rightValues = combined,
            unit = metric.unit,
            config = schema,
            basis = "Based on ${combined.size} combined and ${rest.size} other records.",
            recordCount = records.size,
            dimensionKey = tagGroupKeys.joinToString("+"),
            higherIsBetter = metric.higherIsBetter(),
            reliability = MANUAL_TAG_RELIABILITY
        )
    }
}

data class MetricByActionStatusRule(
    private val metricKey: String,
    private val actionKey: String,
    private val statuses: List<String>
) : AnalyticsRule {
    override val id = "${metricKey}_by_${actionKey}_status"

    override fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding> {
        if (schema.actions.none { it.key == actionKey }) return emptyList()
        if (records.size < schema.thresholds.minRecordsForFindings || statuses.size < 2) return emptyList()
        val metric = schema.metrics.firstOrNull { it.key == metricKey } ?: return emptyList()
        val leftStatus = statuses[0]
        val rightStatus = statuses[1]
        val left = records.filter { it.hasActionStatus(actionKey, leftStatus) }.metricValues(metricKey)
        val right = records.filter { it.hasActionStatus(actionKey, rightStatus) }.metricValues(metricKey)
        if (left.size < schema.thresholds.minGroupSizeForComparison || right.size < schema.thresholds.minGroupSizeForComparison) return emptyList()
        return comparisonFinding(
            id = id,
            sourceRuleId = id,
            metricKey = metricKey,
            type = "metric_by_event",
            title = "${metric.label}: $rightStatus vs $leftStatus",
            leftLabel = leftStatus.replaceFirstChar { it.uppercase() },
            rightLabel = rightStatus.replaceFirstChar { it.uppercase() },
            leftValues = left,
            rightValues = right,
            unit = metric.unit,
            config = schema,
            basis = "Based on ${left.size} $leftStatus and ${right.size} $rightStatus records.",
            recordCount = records.size,
            eventKey = actionKey,
            higherIsBetter = metric.higherIsBetter(),
            // Medication status is a mandatory field on every record (not an optional behavior tag the
            // user can forget to log), so taken/missed is a trustworthy complete partition.
            reliability = AUTOMATIC_TAG_RELIABILITY
        )
    }
}

data class ExtremeValueRule(private val metricKey: String, private val mode: String) : AnalyticsRule {
    override val id = "${mode}_$metricKey"

    override fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding> {
        if (records.size < schema.thresholds.minRecordsForFindings) return emptyList()
        val metric = schema.metrics.firstOrNull { it.key == metricKey } ?: return emptyList()
        val threshold = if (mode == "lowest") metric.dangerousLow else metric.dangerousHigh
        if (threshold == null) return emptyList()
        val values = records.mapNotNull { record -> record.measurement(metricKey)?.let { record to it } }
        val selected = when (mode) {
            "lowest" -> values.minByOrNull { it.second.value }
            else -> values.maxByOrNull { it.second.value }
        } ?: return emptyList()
        val exceedsDanger = if (mode == "lowest") selected.second.value < threshold else selected.second.value > threshold
        if (!exceedsDanger) return emptyList()
        val value = selected.second.value.formatAtPrecision(metric.decimalPlaces)
        val label = if (mode == "lowest") "Lowest" else "Highest"
        return listOf(
            Finding(
                stableKey = id,
                type = "extreme_value",
                title = "$label ${metric.label} recorded",
                message = "$label ${metric.label} was $value ${metric.unit}.",
                effectDirection = if (mode == "lowest") EffectDirection.LOWER else EffectDirection.HIGHER,
                evidence = listOf(StatisticMetric("${id}_value", metric.label, value, metric.unit, metric.role, id, labelKey = metric.labelKey, unitKey = metric.unitKey)),
                basis = "Based on ${records.size} records.",
                titleKey = "finding_extreme",
                messageKey = "msg_extreme",
                basisKey = "basis_records",
                severity = FindingSeverity.Risk,
                sourceRuleId = id,
                metricKey = metricKey,
                recordCount = records.size
            )
        )
    }
}

private const val TREND_WINDOW_FRACTION = 0.4
private const val MIN_TREND_WINDOW = 3

/**
 * Detects whether a metric is trending up or down over time - the "negative trend" / "positive
 * trend" case the per-tag comparison rules can't see, since they partition by tag, never by
 * chronology. Splits time-ordered records into a recent window vs the earlier baseline and runs them
 * through the same Robust Shift Method (Cliff's Delta + Confidence Score) as the tag-comparison rules.
 * Chronological order is never something the user can mislog or forget (unlike a manual tag), so this
 * always uses AUTOMATIC_TAG_RELIABILITY.
 */
data class TrendRule(private val metricKey: String) : AnalyticsRule {
    override val id = "trend_$metricKey"

    override fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding> {
        if (records.size < schema.thresholds.minRecordsForFindings) return emptyList()
        val metric = schema.metrics.firstOrNull { it.key == metricKey } ?: return emptyList()
        val ordered = records.sortedBy { it.timestamp }.mapNotNull { record -> record.measurement(metricKey)?.let { record.timestamp to it.value } }
        val windowSize = maxOf(MIN_TREND_WINDOW, (ordered.size * TREND_WINDOW_FRACTION).roundToInt())
        val baselineSize = ordered.size - windowSize
        if (baselineSize < schema.thresholds.minGroupSizeForComparison || windowSize < schema.thresholds.minGroupSizeForComparison) return emptyList()
        val recent = ordered.takeLast(windowSize).map { it.second }
        val baseline = ordered.dropLast(windowSize).map { it.second }
        return comparisonFinding(
            id = id,
            sourceRuleId = id,
            metricKey = metricKey,
            type = "metric_trend",
            title = "${metric.label} trend",
            leftLabel = "Earlier",
            rightLabel = "Recent",
            leftValues = baseline,
            rightValues = recent,
            unit = metric.unit,
            config = schema,
            basis = "Based on your last $windowSize records vs your previous $baselineSize.",
            recordCount = records.size,
            higherIsBetter = metric.higherIsBetter(),
            reliability = AUTOMATIC_TAG_RELIABILITY,
            titleKey = "finding_trend",
            messageKey = "msg_trend",
            basisKey = "basis_trend",
            messageBuilder = { recentValue, earlierValue, unitText ->
                val direction = when {
                    recentValue.toDouble() > earlierValue.toDouble() -> "rose to"
                    recentValue.toDouble() < earlierValue.toDouble() -> "fell to"
                    else -> "stayed at"
                }
                "Over your last $windowSize records, ${metric.label} $direction $recentValue$unitText from $earlierValue$unitText."
            }
        )
    }
}

private const val ANOMALY_ROBUST_Z_THRESHOLD = 3.0

/**
 * Flags the most recent record as a personal-baseline anomaly using a median + MAD (median absolute
 * deviation) robust z-score - independent of ExtremeValueRule's fixed clinical threshold, which only
 * catches values that are dangerous for anyone. This catches values that are dangerous/unusual *for
 * this specific patient* even when below that fixed threshold (e.g. a patient whose normal systolic
 * runs low spiking to a value still under the universal "danger" line but far outside their own
 * normal range). MAD instead of standard deviation for the same outlier-robustness reason the rest of
 * this engine uses medians over means.
 */
data class AnomalyRule(private val metricKey: String) : AnalyticsRule {
    override val id = "anomaly_$metricKey"

    override fun evaluate(records: List<UserRecord>, schema: ProgramAnalyticsSchema): List<Finding> {
        if (records.size < schema.thresholds.minRecordsForFindings + 1) return emptyList()
        val metric = schema.metrics.firstOrNull { it.key == metricKey } ?: return emptyList()
        val ordered = records.sortedBy { it.timestamp }.mapNotNull { record -> record.measurement(metricKey)?.value }
        if (ordered.size < schema.thresholds.minRecordsForFindings + 1) return emptyList()
        val latest = ordered.last()
        val history = ordered.dropLast(1)
        val median = history.medianOrNull() ?: return emptyList()
        val mad = history.map { abs(it - median) }.medianOrNull() ?: return emptyList()
        if (mad <= 0.0) return emptyList()
        // 0.6745 is the standard constant scaling MAD to be comparable to a normal-distribution sigma.
        val robustZ = 0.6745 * (latest - median) / mad
        if (abs(robustZ) < ANOMALY_ROBUST_Z_THRESHOLD) return emptyList()
        val meaningfulDifference = metric.meaningfulDifference ?: 0.0
        if (abs(latest - median) < meaningfulDifference) return emptyList()
        val decimalPlaces = metric.decimalPlaces
        val latestRounded = latest.formatAtPrecision(decimalPlaces)
        val medianRounded = median.formatAtPrecision(decimalPlaces)
        val higherIsBetter = metric.higherIsBetter()
        val isHigher = latest > median
        return listOf(
            Finding(
                stableKey = id,
                type = "metric_anomaly",
                title = "Unusual ${metric.label.lowercase()} reading",
                message = "Your latest ${metric.label} ($latestRounded ${metric.unit}) is far outside your usual range (typically around $medianRounded ${metric.unit}).",
                effectDirection = if (isHigher) EffectDirection.HIGHER else EffectDirection.LOWER,
                evidence = listOf(
                    StatisticMetric("${id}_latest", "Latest", latestRounded, metric.unit, StatisticRole.Primary, id, labelKey = metric.labelKey),
                    StatisticMetric("${id}_typical", "Typical", medianRounded, metric.unit, StatisticRole.Primary, id, labelKey = "anomaly_typical")
                ),
                basis = "Based on your last ${history.size} records.",
                titleKey = "finding_anomaly",
                messageKey = "msg_anomaly",
                basisKey = "basis_records",
                severity = when (higherIsBetter) {
                    true -> if (isHigher) FindingSeverity.Positive else FindingSeverity.Risk
                    false -> if (isHigher) FindingSeverity.Risk else FindingSeverity.Positive
                    null -> FindingSeverity.Risk
                },
                sourceRuleId = id,
                metricKey = metricKey,
                recordCount = records.size
            )
        )
    }
}

private fun comparisonFinding(
    id: String,
    sourceRuleId: String,
    metricKey: String,
    type: String,
    title: String,
    leftLabel: String,
    rightLabel: String,
    leftValues: List<Double>,
    rightValues: List<Double>,
    unit: String,
    config: ProgramAnalyticsSchema,
    basis: String,
    recordCount: Int,
    dimensionKey: String? = null,
    eventKey: String? = null,
    /**
     * Direction of "good" for this metric (e.g. true for mood/energy, false for blood pressure).
     * Null when ambiguous (both dangerousLow and dangerousHigh configured, or neither) — in that
     * case severity is Neutral rather than guessing, since "higher = risk" is not universally true
     * and was previously misclassifying findings (e.g. a higher mood average on "negative emotions"
     * days was being reported as Risk purely because it was numerically higher).
     */
    higherIsBetter: Boolean?,
    /** Source reliability weight for the Confidence Score - see AUTOMATIC_TAG_RELIABILITY / MANUAL_TAG_RELIABILITY. */
    reliability: Double,
    titleKey: String = "finding_comparison",
    messageKey: String = "msg_comparison",
    basisKey: String = if (eventKey != null) "basis_comparison" else "basis_tagged_comparison",
    /**
     * Overrides the canonical English message text. The default "{group} average was X vs Y for
     * {group}" template reads as a comparison-table caption, not a sentence — fine for two named
     * categorical groups (Taken/Missed, Combined/Other), but unreadable once the "group" is a literal
     * tag value (e.g. "Joy average was 6 for Overall"). This canonical text also feeds the AI prompt
     * directly (AiPromptBuilder.toBriefJson), so it must read clearly in English regardless of locale.
     */
    messageBuilder: ((taggedValue: String, referenceValue: String, unit: String) -> String)? = null
): List<Finding> {
    val matchedMetric = config.metrics.firstOrNull { it.key == metricKey }
    val shift = robustShift(rightValues, leftValues, reliability) ?: return emptyList()
    val meaningfulDifference = matchedMetric?.meaningfulDifference ?: 0.0
    val medianDifference = abs(shift.taggedMedian - shift.referenceMedian)
    // Clinical significance gate: a statistically clean shift below the metric's real-world threshold
    // (e.g. <5 mmHg for blood pressure) is not worth surfacing even with a strong Cliff's Delta.
    if (medianDifference < meaningfulDifference) return emptyList()
    if (shift.confidence < MODERATE_CONFIDENCE_THRESHOLD) return emptyList()
    val isStrongEvidence = shift.confidence >= STRONG_CONFIDENCE_THRESHOLD
    val decimalPlaces = matchedMetric?.decimalPlaces ?: 0
    val rightRounded = shift.taggedMedian.formatAtPrecision(decimalPlaces)
    val leftRounded = shift.referenceMedian.formatAtPrecision(decimalPlaces)
    return listOf(
        Finding(
            stableKey = id,
            type = type,
            title = title,
            message = messageBuilder?.invoke(rightRounded, leftRounded, unit)
                ?: "$rightLabel average was $rightRounded $unit vs $leftRounded $unit for $leftLabel.",
            effectDirection = when {
                shift.taggedMedian > shift.referenceMedian -> EffectDirection.HIGHER
                shift.taggedMedian < shift.referenceMedian -> EffectDirection.LOWER
                else -> EffectDirection.SAME
            },
            evidence = listOf(
                StatisticMetric("${id}_right", rightLabel, rightRounded, unit, StatisticRole.Primary, id, labelKey = rightLabel.analyticsLabelKey()),
                StatisticMetric("${id}_left", leftLabel, leftRounded, unit, StatisticRole.Primary, id, labelKey = leftLabel.analyticsLabelKey())
            ),
            basis = basis,
            titleKey = titleKey,
            messageKey = messageKey,
            basisKey = basisKey,
            // Below the "strong" tier, the shift is real but not yet certain enough to assert a
            // health outcome - shown as an informational early signal rather than a confident claim.
            severity = if (!isStrongEvidence) FindingSeverity.Neutral else when (higherIsBetter) {
                true -> if (shift.taggedMedian > shift.referenceMedian) FindingSeverity.Positive else FindingSeverity.Risk
                false -> if (shift.taggedMedian > shift.referenceMedian) FindingSeverity.Risk else FindingSeverity.Positive
                null -> FindingSeverity.Neutral
            },
            sourceRuleId = sourceRuleId,
            metricKey = metricKey,
            dimensionKey = dimensionKey,
            eventKey = eventKey,
            leftGroupLabel = leftLabel,
            rightGroupLabel = rightLabel,
            leftGroupSize = leftValues.size,
            rightGroupSize = rightValues.size,
            recordCount = recordCount,
            confidence = shift.confidence
        )
    )
}

private fun String.analyticsLabelKey(): String? = when (lowercase()) {
    "tagged" -> "tagged"
    "other" -> "other"
    "taken" -> "taken"
    "missed" -> "missed"
    else -> null
}

private fun UserRecord.measurement(metricKey: String): Measurement? = measurements.firstOrNull { it.key == metricKey }

private fun UserRecord.hasActionStatus(actionKey: String, status: String): Boolean {
    return events.any { it.key == actionKey && it.status.equals(status, ignoreCase = true) }
}

private fun List<UserRecord>.metricValues(metricKey: String): List<Double> {
    return mapNotNull { it.measurement(metricKey)?.value }
}

private fun List<UserRecord>.countActions(actionKey: String, status: String): Int {
    return count { it.hasActionStatus(actionKey, status) }
}

private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()

private fun List<List<String>>.cartesianProduct(): List<List<String>> {
    return fold(listOf(emptyList())) { acc, values -> acc.flatMap { prefix -> values.map { prefix + it } } }
}

private fun String.sanitizeId(): String {
    return lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
}

private val FindingSeverity.priority: Int
    get() = when (this) {
        FindingSeverity.Risk -> 0
        FindingSeverity.Positive -> 1
        FindingSeverity.Neutral -> 2
    }

/**
 * Direction of "good" inferred from which danger threshold is configured: only dangerousHigh set
 * (e.g. BP systolic, pulse) means lower is better; only dangerousLow set (e.g. mood, energy) means
 * higher is better. Both set (a safe middle range, e.g. glucose, BMI) or neither set is ambiguous —
 * a comparison finding can't claim a direction there, so callers treat null as Neutral.
 */
private fun MetricConfig.higherIsBetter(): Boolean? = when {
    dangerousHigh != null && dangerousLow == null -> false
    dangerousLow != null && dangerousHigh == null -> true
    else -> null
}
