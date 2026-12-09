# OMNIAI — expérimentation diffusion locale

Le studio standard conserve ses modes Qwen, composition géométrique et retouche de portrait. Il n'embarque pas MediaPipe Image Generator.

Le profil expérimental se compile avec la propriété Gradle `omniaiExperimentalStudio=true` ; il ajoute la dépendance MediaPipe Image Generator 0.10.26 et demande au minimum Android API 24. Cette API est dépréciée, non maintenue activement. Ne pas publier ce profil comme APK stable avant validation.

## État

- Adaptateur de diffusion, cinq thèmes de nature/art abstrait, progression par étapes, annulation coopérative, contrôle RAM et température.
- Modèle de fondation converti : NON fourni. Aucun téléchargement ni import de modèle arbitraire. Le moteur ne démarre pas si le répertoire interne `diffusion-model` est absent ou vide.
- À valider avant distribution : source et licence des poids, intégrité de l'intégralité du modèle converti, compatibilité GPU/OpenCL, génération et sécurité des résultats, mémoire, annulation et stabilité sur téléphone réel.
- Les seuils de RAM sont conservateurs et non mesurés sur le téléphone cible. L'annulation peut attendre la fin d'une itération native.
- Sortie carrée uniquement ; pas de photoréalisme garanti, ni de modification générative de photos.

Documentation du SDK : https://developers.google.com/edge/mediapipe/solutions/vision/image_generator/android

Aucun service cloud, coût d'API ni clé API.
