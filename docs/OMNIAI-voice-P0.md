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

## Recherche acoustique supplémentaire
Le test n°18 a confirmé 0/12 détections du moteur publié, 8/12 et 5/72 faux déclenchements pour la grammaire équilibrée. Le nouveau corpus explore deux voix synthétiques, deux vitesses, les scores de confiance des mots et les phrases alternatives « Bonjour assistant » et « Assistant vocal ». Ces alternatives restent des candidats facultatifs, pas un changement du mot d'activation. Le test de référence reste bloquant ; aucun score synthétique ne valide le microphone d'un téléphone. Aucune nouvelle méthode n'est activée automatiquement.
