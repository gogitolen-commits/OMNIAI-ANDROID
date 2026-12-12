# OMNIAI 3.0 — validation de livraison

Les fonctions intégrées ne sont pas toutes validées sur téléphone. Ne pas publier une version stable sur la seule base de tests synthétiques.

## Fonctionnalités
- Chat local Qwen, OCR, assistant vocal, actions Android, mémoire facultative, plans de tâches, Vision Live, Studio images : intégrés, essais physiques nécessaires.
- Studio Photo distant : interface guidée, exclusions, formats et repli vers les illustrations. Le fournisseur reste désactivé sans configuration autorisée. Les illustrations locales ne sont pas des photos.
- Réveil Vosk : session volontaire, notification visible, arrêt après cinq minutes et au verrouillage, accès manuel de secours. Les grammaires expérimentales ne sont pas activées dans Android.

## Résultats connus
- Build n°154 réussie sur ace857f ; APK debug distinct du certificat de production.
- Test acoustique n°11 sur cca535f : Android publié 0/12 détections, 0/72 faux déclenchements ; grammaire simple 8/12 et 9/72 ; grammaire avec phrases concurrentes 8/12 et 5/72. Les deux méthodes expérimentales sont insuffisantes. Ajouter des voix et des phrases indépendantes, sans optimiser uniquement sur ce corpus.
- Site officiel : publication GitHub Pages n°4 réussie. Version 2.6 signée conservée.
- Vérifier la CI sur le dernier commit.

## Essais physiques
Conserver l'installation et les données existantes. Un APK debug ne constitue pas une mise à jour de production. Respecter Play Protect.
1. Vérifier le lancement hors ligne, le refus des permissions et l'arrêt de la voix.
2. Tester la voix française, les interruptions et le raccourci d'assistance. Mesurer les appels OMNIAI et phrases ordinaires avec du bruit et plusieurs voix consentantes. Vérifier l'arrêt au verrouillage et par la notification.
3. Vision Live : démarrer avec le dialogue Android, analyser une image non sensible, changer d'écran, arrêter, vérifier l'effacement du contexte.
4. Studio : composer un exemple, modifier une description, choisir format et exclusion, vérifier l'indisponibilité du fournisseur et le repli local. Si un fournisseur est autorisé et configuré sans dépenses, tester une image de nature, l'annulation, l'export et les refus.
5. Chat Qwen, calcul, recherche, tâches, brouillons et mémoire : tester les parcours locaux et erreurs réseau. Mesurer RAM et batterie.
6. Vérifier tests Android, serveur, lint, compilation, signature et empreinte sur le même commit.

## Blocages de livraison
- Réveil acoustique non validé.
- Aucune génération photo distante réelle vérifiée ; configuration par un opérateur autorisé après contrôle de la gratuité et des conditions d'accès, sans partage de secrets.
- Aucun téléphone de test ni certificat privé de production accessible depuis GitHub. Ne pas fusionner vers une livraison stable avant validation.
- Aucun abonnement, aucun changement des tables Supabase ou des règles RLS, aucune dépense autorisée.
