package com.omniai.app

/**
 * Only direct creation commands. Do not intercept questions, image search,
 * explanations, or requests to analyze an attached image.
 */
internal enum class ImageCreationRequest { STUDIO, ILLUSTRATION, PHOTOREALISTIC, UNSPECIFIED }

internal fun imageCreationRequest(message: String): ImageCreationRequest? {
    val text = VoiceCommands.normalize(message).trim()
    if (text in setOf("studio images", "ouvre le studio images", "ouvrir le studio images")) return ImageCreationRequest.STUDIO
    val command = Regex("^(?:(?:peux tu|pourrais tu) )?(?:genere|generer|cree|creer|dessine|dessiner|fais|faire|produis|produire)(?: moi)? (?:une? |des |la |le |les )?(.+)$")
        .matchEntire(text) ?: return null
    val subject = command.groupValues[1]
    if (Regex("^(?:photo|photographie|image photorealiste|image realiste|portrait realiste)\\b").containsMatchIn(subject)) {
        return ImageCreationRequest.PHOTOREALISTIC
    }
    if (Regex("^(?:illustration|dessin|image|art|composition|visuel)\\b").containsMatchIn(subject)) {
        return if (Regex("\\b(?:geometrique|abstrait|abstraite)\\b").containsMatchIn(subject))
            ImageCreationRequest.ILLUSTRATION else ImageCreationRequest.UNSPECIFIED
    }
    return null
}

/** Preserve the explicit description for review; never generate or send it automatically. */
internal fun photoPromptFromRequest(message: String): String {
    val normalized = VoiceCommands.normalize(message)
    val match = Regex("^(?:(?:peux tu|pourrais tu) )?(?:genere|generer|cree|creer|fais|faire|produis|produire)(?: moi)? (?:une? |des |la |le |les )?(?:photographie|photo|image photorealiste|image realiste|portrait realiste)(?: ia)?(?: (.*))?$").matchEntire(normalized)
    return match?.groupValues?.get(1)?.replace(Regex("^(?:d un |d une |de |du |des )"), "")?.take(600).orEmpty()
}

internal fun imageCreationReply(request: ImageCreationRequest): String = when (request) {
    ImageCreationRequest.PHOTOREALISTIC ->
        "J’ouvre le mode Photo réaliste dans le Studio. Vérifie la disponibilité du moteur et confirme la génération ; elle n’est pas disponible sans fournisseur configuré."
    ImageCreationRequest.UNSPECIFIED ->
        "Le Studio images propose des illustrations géométriques par thèmes et des retouches simples. Il ne peut pas encore créer librement une image à partir de cette description."
    ImageCreationRequest.ILLUSTRATION, ImageCreationRequest.STUDIO ->
        "Le Studio images permet de choisir un thème, une palette et un format pour créer une illustration géométrique."
}
