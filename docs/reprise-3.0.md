# OMNIAI 3.0 preview.6 • audit et validation

Cette préversion ARM64 cible Android 15 et requiert Android 7 au minimum. Les fonctions IA et le micro local ont des exigences supplémentaires. Une compilation réussie ne mesure ni la précision sur téléphone ni la consommation de batterie.

## Provenance

La branche de la PR 7 a été reprise à 9e311f5, plus récent que 3403811. Les six branches codex sont des ancêtres Git de cette base. Leurs sommets sont 1c45620 (1.4.0), 61ee9b9 (1.5.0), 7f58276 (1.6.0), a8b9bc9 (1.6.1), 6fdaf96 (2.0) et 794b43e (2.1, incluant 2.6.0). La fusion de chatgpt/omniai-p3-android à 87400e5 apporte trois commits supplémentaires. Les trois fichiers propres à main (8247110) concernent Pages et la publication signée. Ils restent sur main pour préserver le parcours de distribution. Les PR 3 à 7 forment une série dépendante.

## État du code et limites

| Domaine | Présent | Reste à valider ou à développer |
|---|---|---|
| P1 | Qwen 0.8B et 2B, contexte limité, calcul, sources publiques, téléchargements vérifiés, secours Supabase volontaire, client Apps Script | Comparatif sur téléphone, disponibilité du serveur et intégration Gemini réelle |
| P2 | Vosk français pendant 5 min avec notification et arrêt au verrouillage. Dictée locale Android 12+, choix de cinq langues pour la conversation Qwen, changement automatique facultatif Android 14+ | Les langues et voix dépendent des modèles système. Les commandes et le réveil restent français. Vérifier micro, interruption, sélecteur Assistant et geste Accueil |
| P3 | Routines, rappels par compte, cartes, pauses, minuteurs de 1 seconde à 24 h, alarmes, calendrier, brouillons | Android et les applications destinataires contrôlent la suite. Les notifications lues sont celles des rappels OMNIAI uniquement |
| P4 | Vision Live Android 10+, OCR, questions locales, refus des réponses périmées, images, PDF, traduction | Tester refus, verrouillage, changement de fenêtre, écrans protégés et suppression des temporaires. L’analyse générative est sur demande et le filtre de confidentialité reste heuristique |
| P5 | Studio, illustrations et appel authentifié à generate-photo v5, FLUX.1 Schnell sur sélection explicite et ancien adaptateur PNG, un résultat par demande | Fournisseur non vérifié en conditions réelles. Compte confirmé et autorisé, secrets et offre gratuite configurés côté serveur requis. Sujets limités. Pas de génération par image de référence validée |
| P6 | Import, détourage de portrait, rotation, miroir, filtres, comparaison et retour sur la dernière retouche en mémoire | Les copies déjà enregistrées restent dans la bibliothèque. Pas de restauration générative ni de modification sémantique validée |
| P7 et P8 | Studio Media3 et [serveur Wan](../server/media/README.md) ajoutés | Encodage matériel, modèles et rendus réels non vérifiés |
| P9 et P10 | Historique et recherche locale par compte, mémoire facultative, préférences, interface vocale, galerie | Mode privé complet, export global et récupération des données à valider ou développer |
| P11 | Auth, synchronisation et fonctions serveur existantes | Projet gratuit relancé. Migration omniai_initial_private_memory et 36 politiques avec référence à auth.uid() vérifiées sur 9 tables. Tests croisés avec deux comptes à refaire |
| P12 et P13 | CI Android, APK de test, Pages sur main | Signature de production, installation, mise à jour sans perte, Play Protect, RAM, autonomie et distribution publique à valider |

## Reproduction

La CI exécute les tests Node des deux fonctions, les tests JVM, lint, les assemblages debug et release, puis vérifie le manifeste fusionné, la signature debug, les bibliothèques ARM64 et l’alignement. Le profil expérimental est compilé séparément. Le rapport XML et l’APK de test sont distribués séparément. La signature debug peut différer de celle d’une installation existante.

Le script scripts/verify_wake_model.py télécharge le modèle français 0.22 de 42 233 323 octets, contrôle son SHA-256 et teste les résultats finaux. Le run 51779254674 a reconnu 12 appels et rejeté 72 cas négatifs aux débits 115, 145 et 175. Ces exemples synthétiques ont servi au réglage de la grammaire. Ils ne constituent pas un échantillon indépendant. Vosk Python et Vosk Android sont des versions distinctes. Un son initial inconnu de 120 ms maximum peut être accepté devant le nom complet. Mesurer les faux réveils avec des voix humaines, du bruit et des conversations ordinaires avant diffusion.

La validation du serveur utilise des réponses fournisseur contrôlées. Aucun test n’exige un achat ou une clé de fournisseur dans l’APK. L’URL du site reste https://gogitolen-commits.github.io/OMNIAI-ANDROID/.

## Serveur multimédia

Les fonctions media-studio et generate-photo déployées refusent les requêtes sans session avec HTTP 401. Le serveur de calcul GPU reste à fournir. Les tests du serveur FastAPI couvrent le refus sans jeton, l’absence des poids, l’isolation des tâches et l’annulation. FFmpeg extrait 25 images de 832 × 480 depuis un fichier MP4 de test synthétique de 1,6 seconde. Aucun de ces tests ne produit une vidéo par diffusion.
