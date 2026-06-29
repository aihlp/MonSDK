package com.medmonitoring.core.ai

object AiResponseGrammar {
    val schemaDescription: String = """
        {
          "reasoning": "short evidence chain based only on provided data",
          "summary": "brief progress summary",
          "analysis": "correlation/risk analysis",
          "recommendations": [{"title":"...","action":"...","rationale":"..."}],
          "checklist": ["one short goal title"],
          "confidence": "high|medium|low",
          "alert": boolean
        }
    """.trimIndent()

    val gbnf: String = build(allowInsufficientData = true)

    @Suppress("UNUSED_PARAMETER")
    fun build(allowInsufficientData: Boolean): String {
        return """
        root ::= ws "{" ws reasoning-field ws "," ws summary-field ws "," ws analysis-field ws "," ws recommendations-field ws "," ws checklist-field ws "," ws confidence-field ws "," ws alert-field ws "}" ws
        reasoning-field ::= "\"reasoning\"" ws ":" ws string
        summary-field ::= "\"summary\"" ws ":" ws summary
        analysis-field ::= "\"analysis\"" ws ":" ws string
        recommendations-field ::= "\"recommendations\"" ws ":" ws recommendations
        checklist-field ::= "\"checklist\"" ws ":" ws checklist
        confidence-field ::= "\"confidence\"" ws ":" ws confidence
        alert-field ::= "\"alert\"" ws ":" ws boolean
        summary ::= string
        recommendations ::= "[" ws recommendation-object (ws "," ws recommendation-object)? (ws "," ws recommendation-object)? ws "]"
        recommendation-object ::= "{" ws title-field ws "," ws action-field ws "," ws rationale-field ws "}"
        title-field ::= "\"title\"" ws ":" ws string
        action-field ::= "\"action\"" ws ":" ws string
        rationale-field ::= "\"rationale\"" ws ":" ws string
        checklist ::= "[" ws checklist-item ws "]"
        checklist-item ::= string
        confidence ::= "\"high\"" | "\"medium\"" | "\"low\""
        string ::= "\"" chars "\""
        chars ::= ([^"\\] | escape)*
        escape ::= "\\" (["\\/bfnrt] | "u" hex hex hex hex)
        hex ::= [0-9a-fA-F]
        boolean ::= "true" | "false"
        ws ::= [ \t\n\r]*
        """.trimIndent()
    }
}

object AiQuestionResponseGrammar {
    val gbnf: String = """
        root ::= ws "{" ws answer-field ws "," ws safety-field ws "}" ws
        answer-field ::= "\"answer\"" ws ":" ws string
        safety-field ::= "\"needsClinician\"" ws ":" ws boolean
        string ::= "\"" chars "\""
        chars ::= ([^"\\] | escape)*
        escape ::= "\\" (["\\/bfnrt] | "u" hex hex hex hex)
        hex ::= [0-9a-fA-F]
        boolean ::= "true" | "false"
        ws ::= [ \t\n\r]*
    """.trimIndent()
}
