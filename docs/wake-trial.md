# OMNIAI — expérimentation du réveil local

Le réveil n'est pas permanent. L'utilisateur démarre une session de 5 minutes dans Android > Configurer le réveil vocal local. Le téléchargement volontaire du modèle français Vosk (environ 42 Mo) est vérifié par SHA-256 avant extraction bornée dans le stockage privé. Le moteur est Vosk Android 0.3.75, JNA 5.18.1, modèle vosk-model-small-fr-0.22 (Apache 2.0). Sources : https://alphacephei.com/vosk/models ; https://central.sonatype.com/artifact/com.alphacephei/vosk-android ; empreinte recoupée sur https://huggingface.co/localstack/vosk-models/blob/main/vosk-model-small-fr-0.22.zip et https://github.com/BartekReterski/VoskModels/releases/tag/v1. Le téléchargement officiel n'a pas été exécuté dans cet environnement.

L'écoute nécessite le micro et une notification visible avec bouton Arrêter, uniquement après action explicite dans l'activité. Elle s'arrête au verrouillage, à la première détection, à l'ouverture manuelle du vocal ou au bout de cinq minutes. Pas de redémarrage automatique, d'enregistrement audio, d'envoi audio, ni de commandes exécutées depuis la transcription du mot-clé. Le service n'est pas exporté. La demande d'affichage passe par le VoiceInteractionService sélectionné par Android, sans données d'écran ; une notification offre un accès manuel si le système ne montre pas le panneau.

## Tests nécessaires
- Installation du modèle, intégrité, RAM, batterie, et refus de permissions.
- Mesurer sur téléphone les détections de OMNIAI et Hey OMNIAI, les accents, le bruit, les faux positifs, et le passage dans l'assistant par défaut.
- Vérifier l'arrêt en quittant le vocal, au verrouillage, via notification, si le micro est occupé, et à la limite de temps. Vérifier que Play Protect accepte l'APK. Android peut refuser l'accès ou l'affichage selon l'appareil.
- Les tests unitaires de la phrase ne constituent pas un test acoustique.
- Le moteur de diffusion expérimental exige encore de véritables poids convertis et validés et un téléphone compatible. Google recommande 8 Go de RAM pour son exemple : https://codelabs.developers.google.com/mp-image-generation-basic-android . Ne pas activer par défaut, ne pas annoncer de génération photoréaliste opérationnelle.
- Aucun APK de production signé ni paiement engagé.
