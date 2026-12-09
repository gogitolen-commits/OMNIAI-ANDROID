# OMNIAI 2.6.0 — validation et limites

Base conservée : PR #6, branche `codex/omniai-2.1`, commit `c060a4dad654687265810530d2d973534ed7fe1e` (2.5.1). Version 2.6.0, code 18. Aucun changement du schéma Supabase, des RLS ou des secrets. Aucun service payant.

## Changements

- Compatibilité API 23 : gardes sur les notifications, canaux et `stopForeground`. Vision Live reste réservée à Android 10+.
- Moteur texte résident : même llama.cpp b13024 et mêmes poids Qwen, processus privé relié par socket Unix dans le dossier privé de l'application. Aucun port TCP ni serveur accessible sur le réseau. Contexte borné à 3072 tokens, une génération à la fois. Arrêt immédiat du processus sur annulation ; éviction après 45 secondes sans requête, pression mémoire, changement de modèle ou passage à la vision. Pas de maintien si économie d'énergie ou température élevée. Retour au moteur précédent si le démarrage échoue avant toute réponse affichée.
- Réponses progressives dans le panneau vocal : affichage pendant la génération, lecture des phrases terminées, identifiants TTS distincts, suppression de la file à l'interruption. Historique borné à huit tours dans le prompt. Les autres parcours conservent leurs réponses complètes.
- Recherche : douze fournisseurs (ajout GBIF et USGS), consultation de deux sources complémentaires selon le sujet, liens réels et erreurs de fournisseur visibles. Synthèse locale des extraits avec citations contrôlées ; retour aux extraits si les citations sont invalides. Ce contrôle ne prouve pas la véracité du résumé. Aucun souvenir, contact ou contexte d'écran n'est ajouté aux requêtes publiques.
- Correction du filtre qui confondait les dates et grands nombres publics avec un numéro privé. Les requêtes utilisateur conservent leur filtre strict.
- Vision Live : une seule image récente, réduite et filtrée avec le texte OCR, conservée en RAM. Analyse multimodale uniquement sur demande, avec le modèle et son projecteur installés. Image temporaire privée supprimée à la fin de l'opération ; l'arrêt du partage annule aussi la génération. Aucun envoi de capture vers Supabase. Ce n'est pas une interprétation multimodale continue à chaque seconde. Un écran sans texte accepté reste indisponible pour ce parcours.

## Vérifications réalisées

- Profil standard : tests JUnit, `lintDebug`, APK debug et release compilés. Audit du manifeste fusionné : dix permissions attendues ; aucun service d'accessibilité, lecteur de notifications ou overlay. Le service de capture est non exporté et limité au type `mediaProjection`.
- Profil expérimental : tests JUnit, `lintDebug` et APK debug compilés avec `omniaiExperimentalStudio=true`. Une compilation réussie ne démontre pas la génération d'images.
- Sept tests Node de la fonction Supabase passent. Aucun test avec des données de compte privées ni migration de base.
- Les douze fournisseurs répondent HTTP 200 avec des données JSON/XML lisibles depuis l'environnement de développement, le 9 décembre 2026. Open-Meteo requiert deux appels (géocodage et météo). Résultats et délais : [public-sources.json](validation-2.6/public-sources.json). Ce n'est pas un test du réseau du téléphone.
- Protocole du moteur résident réellement exercé avec Qwen3.5-0.8B et le binaire Linux de la même version : deux requêtes SSE successives, réponses terminées sans recharger le processus. Premiers fragments à 7,079 s et 1,322 s ; durées 55,988 s et 2,579 s pour deux questions différentes, pendant une compilation concurrente. Ces mesures ne sont pas une comparaison contrôlée ni une promesse Android. Mémoire résidente observée : environ 857 Mio, hors application. Résultats bruts : [resident-linux.json](validation-2.6/resident-linux.json).
- **Qualité insuffisante sur ce petit échantillon** : explication incorrecte de la couleur du ciel et capitale du Gabon erronée. Le modèle léger peut produire des erreurs même très simples. La recherche sourcée et le calculateur réduisent certains risques, sans certifier les réponses générales. Aucun gain de raisonnement mesuré n'est revendiqué. Le modèle 2B n'a pas été réévalué dans cette passe.

## Android et ressources

APK ARM64 : Android 6+ pour les outils compatibles ; IA native Android 9+, Vision Live Android 10+, reconnaissance vocale strictement locale Android 12+ si disponible. Voix française locale à installer dans le moteur TTS du téléphone.

Poids séparés de l'APK, SHA-256 vérifié : Qwen3.5-0.8B Q4_K_M, environ 533 Mo + projecteur 205 Mo ; Qwen3.5-2B Q4_K_M, environ 1 281 Mo + projecteur 668 Mo. Le 0.8B est le choix prudent sur un téléphone de 4 Go. Garde-fous de RAM disponible : 850 Mio texte / 1 400 Mio vision pour le 0.8B, 1 900 / 2 800 Mio pour le 2B. Il s'agit de seuils logiciels, pas de performances mesurées sur chaque appareil.

À vérifier sur téléphone ARM64 : exécution du nouveau serveur natif et éviction, micro et TTS simultanés, interruption, température et autonomie, appui long Accueil selon constructeur, capture et arrêt/verrouillage, WhatsApp/SMS avec contact choisi, mise à jour conservant les données. Aucun téléphone physique n'est connecté ; la validation complète n'est donc pas acquise. La signature existante est conservée, mais l'acceptation Play Protect n'est pas garantie par la signature ou le lint.

## Image Studio

Le studio existant conserve illustrations géométriques, composition assistée par Qwen, import, retouches, variantes, bibliothèque, favoris, export et détourage de portraits ML Kit. Ces fonctions ne constituent pas un moteur de diffusion photoréaliste.

Le profil MediaPipe 0.10.26 reste isolé et expérimental : API dépréciée, poids convertis absents. `stable-diffusion.cpp` a été examiné comme piste maintenue ; la publication `master-1206-baf0da0` ne fournit pas de binaire Android. Une intégration exige encore compilation ARM64, sélection/licence et intégrité des poids, adaptation mémoire/GPU, puis essais de génération et d'annulation sur appareil. Aucune fausse génération ni service payant n'est ajouté. Voir [l'état expérimental](image-studio-experimental.md).

## Provenance native

Serveur ajouté depuis l'archive officielle llama.cpp b13024 Android ARM64 (même version que les bibliothèques existantes), SHA-256 archive `2574238ef5ed5bf9039e3761631de84568cb3b6f06d1165933c206ced095dbf7`. Symboles de débogage retirés ; licence MIT déjà incluse dans les assets. Segments ELF alignés sur 16 Kio.

- `libomniai_server.so` : `db82377125f69e87c06b402bba1af072e2a4c4cc9945946e4d6378cc213a84d7`
- `libllama-server-impl.so` : `da7e180364e961c04eb86b56f952341061101e087c0f7b1bc71810c4b44594c3`

La livraison est une **préversion signée**, pas une certification d'application prête pour tous les téléphones.
