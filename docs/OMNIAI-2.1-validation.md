# OMNIAI 2.1 — audit et validation

## Base examinée avant modification

PR #5, commit `6fdaf96788d9fd79d5806dff1b0d924d37408531`, vérifications GitHub réussies, aucune revue humaine soumise. La PR 2.1 est empilée sur `codex/omniai-2.0`. Elle ne fusionne pas les PR précédentes.

L’audit a porté sur VoicePanel, VoiceServices, WakePhrase, LocalAi, les prompts, DraftActivity, le rappel mémoire, le manifeste et le workflow. Les comptes, le schéma Supabase, les RLS et les secrets ne sont pas modifiés.

## Défauts traités

- La surveillance des interruptions s’arrêtait à la première reconnaissance non pertinente ou expiration. Elle reprend maintenant tant que la réponse, la session visible et l’autorisation restent actives. Les résultats partiels ne lancent pas une nouvelle commande tronquée.
- L’initialisation tardive de la voix ajoutait un délai au premier échange. Elle commence à l’ouverture du panneau. Un échec de synthèse reste un état explicite : il ne bloque plus les échanges suivants. La qualité et l’intonation dépendent toujours de la voix française locale installée.
- La détection acceptait seulement « OMNIAI » écrit d’un seul bloc. Les variantes espacées françaises sont reconnues en début de phrase, sans approximation des noms. La normalisation de l’écho est identique pour la lecture et la reconnaissance.
- La correction vocale remplaçait tout le message. Elle peut maintenant remplacer un passage unique, ajouter du texte ou annuler. Les substitutions ambiguës et les demandes d’envoi sont refusées dans ce mode. La reformulation ne remplace pas un brouillon modifié entre-temps.
- Le contact choisi n’actualisait pas le libellé du destinataire. Son nom et son numéro choisis sont maintenant affichés ; une saisie manuelle invalide ce libellé. Aucun accès global aux contacts n’est ajouté.
- L’OCR était utilisé après la génération visuelle uniquement pour le calcul et son bitmap n’était pas libéré explicitement. Les ressources sont maintenant libérées à la fin effective de ML Kit, y compris après une expiration. Le texte OCR borné aide la génération et les calculs simples exacts évitent une génération inutile.
- La conversation visuelle ne conservait qu’un échange. Les trois derniers sont transmis dans un budget borné, explicitement non vérifiés. Les questions « que vois-tu ? » avec une image jointe restent dans le parcours image.
- Le rappel mémoire des suivis « et sa couleur ? » ignorait le sujet précédent. Le rappel peut reprendre la dernière question utilisateur, seulement pour un suivi détecté. Les souvenirs supprimés sont exclus.
- Les dégradés et les traits du logo sont réutilisés au lieu d’être alloués à chaque image de l’animation. Les animations se coupent en économie d’énergie. La génération vérifie la RAM disponible avant de lancer le processus local. Le processus reste libéré après chaque réponse pour éviter une occupation permanente de mémoire.

## Activation hors application : étude des API officielles

Le [VoiceInteractionService sélectionné](https://developer.android.com/reference/android/service/voice/VoiceInteractionService) est maintenu par Android. Cela ne donne pas à tout APK un détecteur matériel pour une phrase personnalisée. Dans [le code AOSP examiné](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/android/service/voice/VoiceInteractionService.java), les créations de détecteurs concernés sont `@SystemApi`/`@hide`, certaines requièrent `MANAGE_HOTWORD_DETECTION` ; la voie DSP dépend aussi du matériel et de l’enrôlement du mot. Aucune réflexion ni permission privilégiée n’est ajoutée.

[SpeechRecognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer) n’est pas conçu comme un détecteur permanent. OMNIAI utilise `createOnDeviceSpeechRecognizer` sur Android 12+ disponible, pendant une session volontaire visible, avec arrêt à la fermeture ou au passage en arrière-plan. Les restrictions des [services microphone](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone) s’appliquent aussi à une éventuelle future solution. Aucun service de micro permanent n’est ajouté en 2.1. Le geste Assistant et l’appui long sur Accueil restent dépendants du système et du constructeur.

## Modèle et performances

Qwen3.5-0.8B Q4_K_M et projecteur F16 épinglés à la même révision, 533 + 205 Mo, llama.cpp b13024 CPU ARM64. Le modèle est conservé pour limiter les ressources sur les appareils de 4 Go. Une augmentation du nombre de paramètres n’a pas été présentée comme une amélioration sans mesure.

Les seuils de RAM disponible sont conservateurs : 850 Mio texte, 1 400 Mio vision, avec refus si Android signale `lowMemory`. Ils ne constituent pas une certification sur un téléphone de 4 Go. Le contexte visuel reste à 2 048 jetons, au plus 768 jetons image et une image de bord maximal 768 pixels. Les petits textes et les graphiques denses peuvent rester illisibles.

## Tests et limites

41 tests unitaires Android (10 nouveaux), 7 tests Supabase, compilation debug/release et lint Android : réussis lors de la validation locale. Le workflow GitHub est étendu à la branche de base de la PR #5. Le manifeste fusionné de livraison est contrôlé avec `.github/verify-apk-access.py` ; aucune nouvelle permission n’est ajoutée.

Le script `tools/vision_benchmark.py` génère trois fixtures synthétiques et utilise le moteur multimodal réel avec les poids épinglés. Les résultats bruts sont dans [vision-2.1-results.json](vision-2.1-results.json). L’OCR hôte est **Tesseract**, et non ML Kit Android : cette comparaison ne valide pas l’OCR du téléphone. Les durées ont été mesurées pendant des compilations concurrentes ; elles ne démontrent pas un gain de vitesse sur Android.

| Cas synthétique | Modèle brut 2.0 | Modèle brut 2.1 final | Traitement dans l’application |
| --- | --- | --- | --- |
| Graphique : maximum B = 27 unités | B, 27 | B, 27 | Analyse multimodale, unités vérifiables |
| Interface : conserver les modifications | Mauvais conseil : Annuler | Même erreur | La vérification locale demande un libellé de sauvegarde reconnu ; sans preuve, elle répond explicitement qu’elle ne peut pas identifier le bouton |
| Carré bleu et cercle orange | Formes identifiées, texte imaginaire ajouté | Carré bleu et forme ronde orange | Réponse multimodale ; aucune exactitude générale garantie |

Le garde-fou de guidage vérifie uniquement des intentions explicites de sauvegarde, annulation et suppression avec des libellés OCR exacts. Il est testé avec des labels présents, absents et ambigus. Il ne permet pas d’affirmer que toutes les erreurs visuelles sont corrigées. **Une amélioration considérable et générale de la précision n’est pas démontrée.** Le modèle demeure limité pour les exercices complexes, les graphiques denses et les petits détails.

Pic du processus multimodal Linux : 1 089 Mio ; générations finales brutes : environ 18 à 32 secondes. Ces chiffres excluent Android, la voix et l’application et ne certifient pas une consommation totale de RAM ou un délai sur téléphone. Les calculs simples et le guidage vérifié évitent l’inférence multimodale lorsqu’ils suffisent.

Aucun téléphone connecté (`adb devices` vide), aucune accélération KVM disponible. Aucun parcours appareil réel ne sera déclaré validé : écoute simultanée à la synthèse, fin des phrases, qualité vocale, reprise après photo, WhatsApp, caméra, geste Assistant, capture autorisée et verdict Play Protect restent à vérifier sur appareil compatible. La réussite du lint et du contrôle du manifeste ne garantit pas le verdict Google. Les captures protégées et les envois finaux restent sous contrôle d’Android et de l’utilisateur.
