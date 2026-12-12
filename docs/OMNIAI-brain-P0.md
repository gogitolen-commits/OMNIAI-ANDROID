# P0 — Cerveau IA

Lot de développement : deux profils Qwen existants, calcul local, recherche explicite, contexte recent borné, mémoire facultative, réponses locales et en ligne distinguées, limite de longueur affichée, recours au serveur avec consentement explicite et option déjà activée. Pas de transmission automatique en cas d'échec local. Aucun nouveau fournisseur, aucune modification de Supabase ou du site.

## Validation
- Vérifier compilation, tests unitaires et lint sur ce commit.
- Tester les deux modèles installés sur ARM64, sans réseau, sur questions simples, calculs, résumés, français/anglais/espagnol, demandes longues et suivi de conversation.
- Vérifier qualité, temps de réponse et mémoire disponible sur téléphone. Un petit modèle peut se tromper. Aucun benchmark réel ou égalité avec un modèle cloud n'est revendiqué.
- Vérifier que le bouton de secours serveur apparaît uniquement pour un compte ayant autorisé les réponses en ligne et qu'une confirmation est requise.
- Le modèle serveur doit être configuré par un opérateur autorisé ; ne pas engager de dépenses ni transmettre de secrets. La CI ne valide pas les poids ni les performances physiques.
- Priorités vocal, Vision Live, Studio et site : non modifiées par ce lot.

## Réponse progressive et annulation
Le chat texte local affiche la réponse progressivement en mémoire, sans enregistrer de fragment incomplet. Le bouton Arrêter, le changement de conversation ou de compte et la fermeture définitive interrompent la requête. Tester une rotation pendant la génération, l'annulation puis un nouvel envoi, et vérifier l'absence de fragments dans l'historique ou la synchronisation.

## Accès au chat texte
L’accueil vocal reste l’écran principal. Le bouton Chat texte et conversations ouvre explicitement le chat historique sans lancer le micro ; l’accès est aussi disponible depuis Compte. Après le guide des autorisations et après une rotation Android, le chat reste accessible. Tester le retour à l’accueil vocal, l’ouverture sans permission du micro, une conversation hors ligne, l’annulation et le secours serveur.

Contrôle du serveur le 12 décembre : omniai-assistant version 2 est ACTIVE. Cela confirme le déploiement, pas la présence d'un modèle distant configuré ni une réponse réelle du fournisseur. Aucun changement de production effectué.
