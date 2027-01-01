package com.omniai.app

internal fun resolveTextLanguage(default: String, overrideCode: String?) = when (overrideCode) {
    "pt" -> "pt"
    "ar" -> "ar"
    else -> default
}

internal fun extraTextReply(text: String, memories: List<String>, language: String): String? {
    fun pick(pt: String, ar: String) = if (language == "ar") ar else pt
    return when (text) {
        "ola", "oi", "bom dia", "مرحبا", "اهلا", "السلام عليكم", "bonjour", "hello" ->
            pick("Olá! Como posso ajudar?", "مرحبًا! كيف يمكنني مساعدتك؟")
        "tudo bem", "como vai", "كيف حالك" -> pick("Tudo bem! E você?", "بخير، شكرًا! وأنت؟")
        "obrigado", "obrigada", "شكرا" -> pick("De nada!", "على الرحب والسعة!")
        "ok", "certo", "حسنا" -> pick("Certo!", "حسنًا!")
        "tchau", "ate logo", "مع السلامة" -> pick("Até logo!", "إلى اللقاء!")
        "ajuda", "مساعدة" -> pick("Posso ajudar com suas memórias e atalhos Android.", "يمكنني مساعدتك في الذكريات واختصارات أندرويد.")
        else -> if (memories.isEmpty()) null else (listOf(pick("Memórias relevantes", "ذكريات ذات صلة")) +
            memories.map { "• $it" }).joinToString("\n")
    }
}
