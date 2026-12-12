# P0 — Assistant vocal

## Lot de développement
- Synthèse française locale conservée ; trois vitesses réglables et mémorisées uniquement sur l'appareil.
- Bouton Interrompre la réponse : annule la génération, arrête la lecture et met le microphone en pause. Reprise par action volontaire.
- Comparaison de l'interruption avec le texte effectivement lu par la synthèse, plutôt qu'avec la réponse affichée entière.
- Réveil Android dans le panneau : seule la première transcription finale exacte du nom déclenche une nouvelle écoute ; aucune commande incorporée dans la phrase de réveil n'est exécutée.
- Vosk hors panneau : expérimentation volontaire de cinq minutes et notification d'arrêt inchangées. La grammaire expérimentale n'est pas validée et n'est pas activée.
- Aucun changement du serveur ou du site.

## Validation
Tester sur téléphone déverrouillé : micro refusé, moteur français absent, trois débits de lecture, interruption pendant génération et pendant lecture, reprise manuelle, absence de réactivation involontaire, phrase de réveil isolée et commande séparée. Tester les faux déclenchements, les accents et le bruit avec des personnes consentantes. Pas de validation acoustique revendiquée par les tests unitaires. Respecter les protections Android.
