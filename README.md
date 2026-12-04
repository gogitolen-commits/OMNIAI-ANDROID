# OMNIAI Android

Première base native Android pour OMNIAI.

## Contenu
- Application Android native Kotlin.
- Écran d'accueil minimal.
- Raccourcis vers les réglages Android (paramètres généraux, Wi-Fi, Bluetooth).
- GitHub Actions pour compiler un APK de débogage.

## Compiler
Dans GitHub : ouvrir **Actions** puis lancer **Build OMNIAI APK** avec **Run workflow**.
L'APK sera disponible dans l'artefact `OMNIAI-debug-apk`.

## Sécurité
Ne place aucune clé API, mot de passe ou jeton dans le dépôt ni dans l'application cliente.
La connexion Gemini doit passer par un serveur sécurisé.
Les actions sensibles du téléphone restent soumises aux autorisations et confirmations Android.

## Limites de cette première base
Cette version n'est pas encore connectée à Gemini et ne réalise pas de contrôle système avancé.
Elle ouvre uniquement les écrans de paramètres Android prévus par le système.
