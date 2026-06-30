package com.medmonitoring

import com.medmonitoring.core.ai.AiPromptBuilder
import com.medmonitoring.core.ai.AiQuestionResponseGrammar
import com.medmonitoring.core.ai.AiResponseGrammar
import com.medmonitoring.core.ai.AiGoalSource
import com.medmonitoring.core.ai.AiGoalStatus
import com.medmonitoring.core.analytics.AnalyticsEngine
import com.medmonitoring.core.domain.model.ActionEvent
import com.medmonitoring.core.domain.model.DataQuality
import com.medmonitoring.core.domain.model.Observation
import com.medmonitoring.core.domain.model.RecordSource
import com.medmonitoring.core.domain.model.SourceType
import com.medmonitoring.core.domain.model.UserRecord
import com.medmonitoring.core.storage.entity.AiProfileFactEntity
import com.medmonitoring.core.storage.entity.GoalEntity
import com.medmonitoring.program.bloodpressure.BloodPressureDefinitions
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Locale

class AiAnalysisWorkerTest {
    private val TEST_MODEL_PATH = "/data/test/model.gguf"

    @Test
    fun promptContainsSafetyRulesAndStrictJsonContract() {
        val analytics = AnalyticsEngine().calculate(emptyList(), BloodPressureDefinitions.analyticsConfig)

        val prompt = AiPromptBuilder().buildDailyPrompt(
            program = BloodPressureDefinitions.program,
            records = emptyList(),
            analytics = analytics,
            anamnesis = "No known restrictions.",
            profileFacts = emptyList(),
            checklist = emptyList()
        )

        // Prompt format: compact JSON variables (see AiPromptBuilder.renderPrompt), not XML tags.
        // The "reasoning" field and XML data tags were deliberately removed earlier (a 0.5B model
        // burned its token budget on a duplicated "reasoning" field that was never read downstream).
        assertTrue(prompt.contains("Do not diagnose"))
        assertTrue(prompt.contains("JSON only"))
        assertTrue(prompt.contains("Output JSON fields: summary,analysis,recommendations,checklist,confidence,alert."))
        assertFalse(prompt.contains("\"reasoning\""))
        assertTrue(prompt.contains("recommendations"))
        assertTrue(prompt.contains("confidence"))
        assertFalse(prompt.contains("findingIndex"))
        assertTrue(AiResponseGrammar.gbnf.contains("\"\\\"summary\\\"\""))
        assertFalse(AiResponseGrammar.gbnf.contains("\"\\\"findingIndex\\\"\""))
        assertTrue(AiResponseGrammar.gbnf.contains("\"\\\"recommendations\\\"\""))
        assertTrue(AiResponseGrammar.gbnf.contains("\"\\\"checklist\\\"\""))
        assertTrue(AiResponseGrammar.gbnf.contains("\"\\\"alert\\\"\""))
        assertTrue(prompt.contains("\"recordCount\""))
        assertTrue(prompt.contains("\"keyMetrics\""))
        assertTrue(prompt.contains("\"riskFindingCount\""))
        assertTrue(prompt.contains("\"patientContext\""))
        assertTrue(prompt.contains("No known restrictions."))
        assertFalse(prompt.contains("\"coverage\""))
        assertFalse(prompt.contains("\"unavailableMetrics\""))
        assertFalse(prompt.contains("\"availableContextSources\""))
        assertFalse(prompt.contains("\"appContext\""))
        assertFalse(prompt.contains("\"evidence\""))
        assertFalse(prompt.contains("\"recentRecords\""))
        assertTrue("Daily prompt should stay compact for phone inference, was ${prompt.length} chars", prompt.length < 3000)
        assertFalse(prompt.contains(BloodPressureDefinitions.program.programId))
    }

    @Test
    fun promptMarksRequestedLanguageAndKeepsStableLocalizationKeys() {
        val analytics = AnalyticsEngine().calculate(emptyList(), BloodPressureDefinitions.analyticsConfig)

        val prompt = AiPromptBuilder().buildDailyPrompt(
            program = BloodPressureDefinitions.program,
            records = emptyList(),
            analytics = analytics,
            anamnesis = "",
            profileFacts = emptyList(),
            checklist = emptyList(),
            locale = Locale("es")
        )

        assertTrue(prompt.contains("español (es)"))
        assertTrue(prompt.contains("Always output final text fields in español"))
        assertTrue(prompt.contains("\"locale\":\"es\""))
        assertFalse(prompt.contains("\"fallbackLocale\":\"en\""))
        assertFalse(prompt.contains("\"labelPolicy\""))
    }

    @Test
    fun promptUsesAnalyticsLayerRecordCountInsteadOfRecentRawRecordWindow() {
        val analytics = AnalyticsEngine().calculate(
            (1..5).map { record("r$it") },
            BloodPressureDefinitions.analyticsConfig
        )

        val prompt = AiPromptBuilder().buildDailyPrompt(
            program = BloodPressureDefinitions.program,
            records = emptyList(),
            analytics = analytics,
            anamnesis = "",
            profileFacts = emptyList(),
            checklist = emptyList()
        )

        assertTrue(prompt.contains("\"keyMetrics\""))
        assertTrue(prompt.contains("\"recordCount\":5"))
        assertTrue(prompt.contains("\"analysisLevel\":\"BASIC_3_9\""))
        assertTrue(prompt.contains("\"inputRecordCount\":0"))
        assertTrue(prompt.contains("If data is insufficient"))
        assertTrue(prompt.contains("Generate 1-3 personalized"))
        assertTrue(prompt.contains("\"hasEnoughData\":true"))
        assertTrue(prompt.contains("\"findingCount\""))
        assertTrue(AiPromptBuilder().buildDailyRequest(
            program = BloodPressureDefinitions.program,
            records = emptyList(),
            analytics = analytics,
            anamnesis = "",
            profileFacts = emptyList(),
            checklist = emptyList(),
            model = com.medmonitoring.core.ai.AiModelRegistry.recommendedModels.first(),
            modelPath = TEST_MODEL_PATH
        ).maxTokens >= 140)
    }

    @Test
    fun chatPromptUsesPatientContextWithoutContentClassification() {
        val analytics = AnalyticsEngine().calculate(
            (1..8).map { record("r$it") },
            BloodPressureDefinitions.analyticsConfig
        )

        val request = AiPromptBuilder().buildQuestionRequest(
            question = "Как дела",
            program = BloodPressureDefinitions.program,
            records = emptyList(),
            analytics = analytics,
            anamnesis = "",
            profileFacts = profileFacts(),
            checklist = emptyList(),
            model = com.medmonitoring.core.ai.AiModelRegistry.recommendedModels.first(),
            modelPath = TEST_MODEL_PATH,
            locale = Locale("ru", "RU")
        )

        assertTrue(request.prompt.contains("Output JSON fields: answer,needsClinician"))
        assertTrue(request.prompt.contains("русский (ru-RU)"))
        assertTrue(request.prompt.contains("Always output final text fields in русский"))
        assertTrue(request.prompt.contains("Consider patientContext and priorityFindings"))
        assertTrue(request.prompt.contains("Do not repeat or ask the profile setup questions"))
        assertTrue(request.prompt.contains("Do not create goals, reminders, recommendations"))
        assertTrue(request.prompt.contains("\"patientContext\""))
        assertTrue(request.prompt.contains("\"analyticsStatus\""))
        assertTrue(request.prompt.contains("\"keyMetrics\""))
        assertTrue(request.prompt.contains("\"priorityFindings\""))
        assertTrue(request.prompt.contains("\"age\":\"45\""))
        assertTrue(request.prompt.contains("\"gender\":\"мужчина\""))
        assertTrue(request.prompt.contains("\"limitations\":\"не бегать\""))
        assertTrue(request.prompt.contains("\"userMessage\":\"Как дела\""))
        assertFalse(request.prompt.contains("\"coverage\""))
        assertFalse(request.prompt.contains("\"availableContextSources\""))
        assertFalse(request.prompt.contains("\"appContext\""))
        assertFalse(request.prompt.contains("\"tagGroups\""))
        assertFalse(request.prompt.contains("\"evidence\""))
        assertTrue("Question prompt should stay compact for phone inference, was ${request.prompt.length} chars", request.prompt.length < 3000)
        assertTrue(AiQuestionResponseGrammar.gbnf.contains("\"\\\"answer\\\"\""))
        assertTrue(AiQuestionResponseGrammar.gbnf.contains("\"\\\"needsClinician\\\"\""))
        assertFalse(AiQuestionResponseGrammar.gbnf.contains("\"\\\"recommendation\\\"\""))
    }

    @Test
    fun periodAnalysisPromptIncludesPriorityFindingsAndGoalHistory() {
        val analytics = AnalyticsEngine().calculate(
            (1..5).map { record("r$it") },
            BloodPressureDefinitions.analyticsConfig
        )

        val request = AiPromptBuilder().buildDailyRequest(
            program = BloodPressureDefinitions.program,
            records = emptyList(),
            analytics = analytics,
            anamnesis = "",
            profileFacts = profileFacts(),
            checklist = emptyList(),
            goals = goals(),
            model = com.medmonitoring.core.ai.AiModelRegistry.recommendedModels.first(),
            modelPath = TEST_MODEL_PATH,
            locale = Locale("ru", "RU")
        )

        assertTrue(request.prompt.contains("\"priorityFindings\""))
        assertTrue(request.prompt.contains("rejected:"))
        assertTrue(request.prompt.contains("achieved:"))
        assertFalse(request.prompt.contains("\"coverage\""))
        assertFalse(request.prompt.contains("\"availableContextSources\""))
        assertFalse(request.prompt.contains("\"tagGroups\""))
        assertFalse(request.prompt.contains("\"evidence\""))
        assertTrue("Analysis prompt should stay compact, was ${request.prompt.length} chars", request.prompt.length < 4200)
    }

    private fun profileFacts() = listOf(
        AiProfileFactEntity("main_goal", "main_goal", "держать давление стабильным", 1L),
        AiProfileFactEntity("age", "age", "45", 1L),
        AiProfileFactEntity("gender", "gender", "мужчина", 1L),
        AiProfileFactEntity("limitations", "limitations", "не бегать", 1L)
    )

    private fun goals() = listOf(
        goal("g1", "Measure after dinner", AiGoalStatus.REJECTED, AiGoalSource.AI_RECOMMENDATION, 5L),
        goal("g2", "Measure before breakfast", AiGoalStatus.ACHIEVED, AiGoalSource.AI_RECOMMENDATION, 4L),
        goal("g3", "Take evening reading", AiGoalStatus.ACCEPTED, AiGoalSource.CHAT, 3L)
    )

    private fun goal(
        id: String,
        title: String,
        status: String,
        source: String,
        updatedAt: Long
    ) = GoalEntity(
        id = id,
        programId = BloodPressureDefinitions.program.programId,
        title = title,
        description = "",
        targetMetricKey = null,
        targetValue = null,
        unit = null,
        progressValue = null,
        enabled = true,
        status = status,
        source = source,
        sourceRef = null,
        completedAt = if (status == AiGoalStatus.ACHIEVED) updatedAt else null,
        createdAt = updatedAt,
        updatedAt = updatedAt
    )

    private fun record(id: String) = UserRecord(
        id = id,
        programId = BloodPressureDefinitions.program.programId,
        timestamp = Instant.now(),
        measurements = listOf(
            Observation("systolic", 138.0, "mmHg", group = "blood_pressure"),
            Observation("diastolic", 88.0, "mmHg", group = "blood_pressure"),
            Observation("pulse", 90.0, "bpm")
        ),
        events = listOf(ActionEvent("medication", "Lisinopril", "taken", 10.0, "mg")),
        dimensions = emptyList(),
        quality = DataQuality(),
        source = RecordSource(SourceType.MANUAL),
        note = null
    )
}
