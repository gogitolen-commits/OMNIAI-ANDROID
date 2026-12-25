# Priorité 3 — Contrôle Android

Premier lot : extension des plans explicites de 2 à 5 étapes avec pauses (1–30 secondes par pause, 60 secondes au total), rappels locaux et recherche cartographique terminale. Le plan exige toujours une confirmation ; aucune commande issue du modèle ou des résultats Web n'est exécutée. Un changement de compte, le verrouillage, la fermeture du panneau ou une annulation arrête les étapes suivantes. Une action externe remet la main à Android ; pas d'envoi automatique de messages ni de contournement de permissions.

Les tests unitaires portent sur la validation du plan et les limites. Les essais physiques doivent vérifier l'annulation pendant une pause, le refus des notifications, la remise à Android et l'arrêt lors d'un changement de compte. Aucun changement Supabase ou site. Ce lot est isolé afin de ne pas annuler la compilation du lot vocal.

## Routines et historique
Aperçu des étapes, confirmation avant lancement manuel, refus des noms dupliqués après normalisation, conservation de l'identifiant de commande lors de la modification, notifications conditionnées au compte actif et à la routine encore activée. Horaires approximatifs selon Android. Les notifications proposent d'ouvrir OMNIAI, elles ne lancent pas d'actions sensibles en arrière-plan. L'historique distingue les actions locales enregistrées et les demandes transmises à Android. Vérifier la compilation et les scénarios réels sur téléphone avant publication.
