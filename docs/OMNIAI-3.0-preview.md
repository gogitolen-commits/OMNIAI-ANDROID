# OMNIAI 3.0.0-preview.1 — reprise

Base : version 2.6.0, commit 794b43e60edbbb87f9cd36a4dc846f1c187f3c51. Les fichiers non publiés de la tâche Codex interrompue ne sont pas inclus. Cette branche ne modifie ni la version publique ni Supabase.

## Utilisation

Dans le panneau vocal, dire ou saisir :
- « Calcule vingt et un fois deux ».
- « Enchaîne : calcule deux fois trois puis recherche les planètes puis ouvre Chrome ». Vérifier la liste affichée et toucher Démarrer les tâches. Maximum cinq tâches. Les recherches utilisent uniquement les sujets explicitement dictés, avec sources affichées. Les ouvertures externes et brouillons doivent être en dernier. L’envoi de messages et l’enregistrement des rendez-vous restent sous le contrôle de l’utilisateur.
- Dans Vision Live (partage volontaire et limité dans le temps), poser une question sur l'écran puis une question de suivi comme « Et sa couleur ? ». Le contexte (trois échanges au maximum) ne vaut que pour la même image récente, identifiée par égalité stricte des pixels ; les réponses précédentes sont non vérifiées. Pas de synchronisation des captures ou de ce contexte.

## Validation

La première série de corrections (commit 6d4b5742bd3af0f34d0e4a185b018c25d64eae46) a passé GitHub Actions (run 48389838116). Vérifier séparément le statut du dernier commit de la PR #7 ; les nouveaux tests ne valent pas une certification sur téléphone.

## Limites et livraison

- Le système de tâches est un plan explicite déterministe, pas un agent généraliste autonome. Il ne crée pas de nouvelles actions depuis les résultats Web ou le modèle.
- Le modèle Qwen 0.8B et la reconnaissance locale Android restent ceux de la 2.6.0. Aucun meilleur modèle n’a été validé sur téléphone.
- Le réveil permanent hors application et la génération photoréaliste restent indisponibles. Aucune permission supplémentaire.
- Le correctif des souvenirs ignore les entrées marquées supprimées lors de la détection des doublons ; il ne couvre pas tous les conflits possibles entre appareils.
- Tests physiques requis : voix, interruption, réveil visible, caméra, Vision Live et effacement du contexte, annulation de tâches en cours, absence de réseau, brouillon WhatsApp, mémoire, RAM, batterie, Google Play Protect.
- La CI peut produire un APK ARM64 de test signé avec une clé debug, distinct du certificat de production. Ne pas désinstaller la version stable ni perdre ses données pour l’essayer. Le certificat de production existant n’est pas accessible ici ; aucune livraison publique signée avec ce certificat n’est revendiquée.
