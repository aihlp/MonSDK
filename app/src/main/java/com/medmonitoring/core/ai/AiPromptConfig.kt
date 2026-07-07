package com.medmonitoring.core.ai

data class AiPromptTaskConfig(
    val taskId: String,
    val maxTokens: Int,
    val outputContract: String,
    val role: String,
    val instructions: List<String>,
    val variables: List<String>
)

object AiPromptTaskId {
    const val CHAT_MESSAGE = "chat.message"
    const val PERIOD_ANALYSIS = "analysis.period_summary"
}

object AiPromptConfig {
    const val jsonOnly = "Return valid JSON only. No markdown. No extra text."

    const val languagePolicy =
        "Always output final text fields in {languageName}. Keep JSON keys in English. Use localized, common health terms."

    const val medicalSafetyPolicy =
        "Do not diagnose disease, prescribe treatment, change medication, or suggest dose changes."

    val periodAnalysis = AiPromptTaskConfig(
        taskId = AiPromptTaskId.PERIOD_ANALYSIS,
        // Schema has 6 fields incl. a 1-3 item recommendations array; small models (0.5B) run
        // verbose despite word-count instructions, so this needs real headroom or generation
        // gets cut off mid-string before the closing braces (confirmed via raw-output logging
        // on-device: a 260-token budget truncated before "recommendations" was ever reached).
        maxTokens = 700,
        outputContract = "Output JSON fields: summary,analysis,recommendations,checklist,confidence,alert.",
        role = "You are an expert health data analyst.",
        instructions = listOf(
            "Base analysis STRICTLY on the provided JSON variables below. No external facts.",
            "Use keyMetrics as aggregates, not raw records.",
            "Use priorityFindings as evidence, not answer options.",
            "summary: maximum 40 words. analysis: maximum 60 words.",
            "If data is insufficient, set confidence=low and ask for one concrete next record.",
            "Generate 1-3 personalized, actionable recommendations.",
            "Do not repeat rejected recommendations.",
            "For repeated symptoms or unsafe values, explain safety meaning and recommend clinician contact if repeated, worse, or paired with unsafe readings."
        ),
        variables = listOf("patientContext", "goalContext", "analyticsStatus", "keyMetrics", "priorityFindings")
    )

    val chatMessage = AiPromptTaskConfig(
        taskId = AiPromptTaskId.CHAT_MESSAGE,
        // Was 130: small on-device models routinely overrun the "60 words" instruction below (same
        // failure mode documented for periodAnalysis above), so generation hit the token budget
        // mid-string before the closing JSON brace. That doesn't just truncate the visible text - it
        // makes parseQuestionResponse() fail outright (no balanced JSON to parse), which surfaced as
        // "no AI response at all" for any answer that happened to run long (e.g. multi-step coping
        // exercises), rather than a merely-short one.
        maxTokens = 320,
        outputContract = "Output JSON fields: answer,needsClinician.",
        role = "You are a calm health assistant with health monitoring data context.",
        instructions = listOf(
            "Answer the user's current message directly and naturally.",
            "Consider patientContext and priorityFindings; use analytics only when relevant.",
            "For repeated symptoms or unsafe values, explain the safety meaning instead of generic tracking advice.",
            "Do not repeat or ask the profile setup questions from patientContext.",
            "Do not ask a follow-up question unless the user explicitly asks to configure their profile.",
            "Do not create goals, reminders, recommendations, or checklist items in chat.",
            "If the provided data does not support a health-data answer, say what is missing.",
            "answer: maximum 60 words.",
            "needsClinician: true only for dangerous values, severe symptoms, or medication-safety questions."
        ),
        variables = listOf("patientContext", "goalContext", "analyticsStatus", "keyMetrics", "priorityFindings", "userMessage")
    )
}
