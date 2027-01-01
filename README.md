# OMNIAI Android

## 3.0.0 Preview 8 · Android ARM64

Dans OMNIAI Test 8, ouvrir Compte → IA locale, sélectionner Qwen3.5-2B Heretic, puis installer le texte seul (1 271 Mo). Le fichier [GGUF communautaire](https://huggingface.co/jordanwoodson/Qwen3.5-2B-heretic-GGUF/blob/c166d9f30a342a379bbe3299aef938834654e1aa/Qwen3.5-2B-heretic-Q4_K_M.gguf) est vérifié par taille et empreinte SHA-256 après téléchargement. Les réponses peuvent être erronées. Ce profil facultatif ne modifie pas les autorisations Android.

Pour tester, désactiver la préférence Apps Script et poser une question de texte hors ligne. Consulter « Dernier modèle utilisé » après génération. Si la mémoire est insuffisante, le 0.8B peut prendre le relais quand il est installé. La vision nécessite un profil distinct. Le paquet de test com.omniai.app.preview8 conserve les installations précédentes séparées et ne transfère pas leurs données locales.

## 3.0.0 Preview 7 · Android ARM64

L’APK de test OMNIAI Test utilise le paquet com.omniai.app.preview. L’installation est indépendante de la version publique et des anciennes préversions. Les données et modèles locaux ne sont pas transférés. Conserver les anciennes applications. Un compte partagé peut synchroniser des données selon ses réglages.

Dans Compte, choisir la langue de l’assistant pour le français, l’anglais ou l’espagnol. Le réglage du chat local et Supabase propose aussi le portugais ou l’arabe sur cet appareil. Il ne change pas Apps Script ni la voix.

Une fois les réponses Supabase autorisées, « Deuxième avis en ligne » envoie après confirmation le dernier message texte admissible, sans joindre l’historique ni les souvenirs. La synchronisation reste indépendante. Le libellé Qwen4 ARA exige que le serveur confirme le modèle. Son hébergement est en attente.


OMNIAI réunit l’assistant vocal Android, les raccourcis système, l’analyse locale et les conversations Supabase. Le projet conserve le paquet `com.omniai.app`.

## 3.0.0-preview.6 · PR 7

[Audit des neuf branches, fonctions disponibles dans le code et tests restant sur appareil](docs/reprise-3.0.md).

## Version 2.6.0 — préversion

Le panneau vocal est l'accueil. Cette version ajoute un moteur texte résident à durée limitée, les réponses vocales progressives, la synthèse de sources publiques et une analyse visuelle sur demande de l'image récente de Vision Live. Les outils Android, le studio, les comptes et Supabase sont conservés. [Tests, provenance et limites réelles](docs/OMNIAI-2.6-validation.md).

## Démarrer

Dans le chat, joins une image, ouvre l’appareil photo ou lance l’analyse d’un document depuis les icônes sous la saisie. Avec le modèle visuel installé, pose plusieurs questions sur l’image jointe. Le contexte conserve les trois derniers échanges. L’OCR local fournit au modèle un indice supplémentaire, susceptible d’erreurs. Pour une expression arithmétique simple reconnue sans ambiguïté, le calculateur fournit directement le résultat. Une image de chat, sa transcription visuelle et les échanges qui l’utilisent restent temporaires sur l’appareil. L’appareil photo et le sélecteur Android gèrent les accès. OMNIAI ne demande pas d’accès global à la caméra, aux contacts ni aux fichiers.

Le bouton **Micro** ouvre le mode vocal. Android détecte la fin de la phrase et OMNIAI traite la transcription. L’écoute reprend pendant une session ouverte, tant que le moteur vocal local est disponible. Pour interrompre une réponse, dis « Stop » ou « OMNIAI ». Tu peux aussi dire « OMNIAI » suivi de ta nouvelle question si le moteur reconnaît la phrase pendant la lecture, ou touche **Micro**. Les graphies « Omni AI » et « Omni A I » reconnues par Android sont acceptées. L’indicateur précise quand le micro local est actif. L’application utilise une voix française installée et affiche la réponse lorsque la synthèse locale manque.

Dis « OMNIAI, écris à Paul sur WhatsApp que je serai en retard ». Dans le brouillon, choisis le contact Android : son nom et son numéro s’affichent. Dis « remplace 18 h par 19 h », « ajoute à la fin À bientôt » ou « annule la correction ». Tu peux aussi dicter le message complet ou accepter une proposition de reformulation locale. Le bouton **Ouvrir dans WhatsApp** transmet le brouillon pour relecture et envoi dans WhatsApp. Le moteur n’envoie jamais le message lui-même.

## IA locale

Dans **Compte → IA locale**, télécharge **Qwen3.5-0.8B Q4_K_M**. Le modèle texte pèse 533 Mo. L’option **Texte et vision** ajoute le projecteur visuel F16 de 205 Mo, soit 738 Mo au total. Le modèle texte déjà installé est réutilisé. Cette version utilise une exécution CPU sur Android ARM64, à partir d’Android 9. Le téléchargement peut être interrompu puis repris. OMNIAI vérifie le SHA-256 avant d’installer le modèle et affiche un état pendant le chargement et la génération.

Pour les téléphones de 4 Go, OMNIAI conserve le modèle 0,8 milliard de paramètres. Avant une génération, il exige au moins 850 Mio disponibles pour le texte, ou 1 400 Mio pour la vision, et refuse de démarrer si Android signale une pression mémoire. Ces seuils sont des garde-fous ; ils ne garantissent pas les performances de chaque téléphone.

Le modèle traite les questions et les derniers tours sur l’appareil, sans compte ni quota par message. Les demandes de calcul passent par un moteur décimal qui indique les résultats arrondis. « Recherche sur Internet la Seine » consulte des sources publiques et affiche leurs liens dans le panneau vocal. Le parcours de recherche via le navigateur reste disponible dans les outils Android. Seuls les mots-clés sont transmis au moteur de recherche. Si la mémoire est activée, les souvenirs pertinents déjà synchronisés sont ajoutés au contexte. Le moteur limite les threads CPU, utilise trois tailles de contexte selon la demande et limite le CPU en mode économie d’énergie et libère le moteur après 45 secondes d’inactivité ou en cas de pression mémoire ; le parcours visuel reste ponctuel. Le bouton du chat permet d’interrompre la génération. Les commandes vocales explicites peuvent ouvrir une application ou régler le volume. Les demandes moins structurées sont interprétées par le modèle et validées par OMNIAI. Les messages WhatsApp et SMS restent des brouillons à vérifier dans l’application de destination.

Les poids sont ouverts sous licence Apache 2.0. Cette variante GGUF textuelle d’Unsloth est épinglée par révision et empreinte. Le moteur ARM64 embarqué est issu de llama.cpp b13024, sous licence MIT. [Qwen](https://huggingface.co/Qwen/Qwen3.5-0.8B) · [GGUF](https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/tree/6ab461498e2023f6e3c1baea90a8f0fe38ab64d0) · [llama.cpp](https://github.com/ggml-org/llama.cpp/releases/tag/b13024)

## Assistant Android

Dans **Android**, appuie sur **Définir OMNIAI comme assistant par défaut** et valide dans Android. Sur les appareils compatibles, le geste Assistant ou l’appui long sur Accueil ouvre l’orbe. **Tester l’assistant vocal** ouvre la même interface depuis OMNIAI. Le système gère l’autorisation du micro et le moteur vocal français.

- « Ouvre Chrome », « ouvre le Wi-Fi », « mets le volume à 40 % », « mets une alarme à 7 h 30 ».
- « Rappelle-moi à 18 h de réviser » ou « Rappelle-moi dans quinze minutes de réviser ». Les notifications requièrent l’autorisation Android et l’heure de livraison dépend du système.
- « Prépare un rendez-vous demain à 17 h : Dentiste » ouvre un brouillon à vérifier dans le calendrier.
- Les routines peuvent enchaîner plusieurs réglages de volume et pauses, et terminer en ouvrant une application, un réglage ou la carte. « Lance la routine Travail » l’exécute sur demande. Un rappel quotidien facultatif invite à lancer la routine. L’heure de livraison dépend d’Android.
- « Prépare un SMS à Alex disant J’arrive », « prépare un WhatsApp à Alex disant Bonjour » ou « appelle Alex ». Choisis le destinataire et valide l’envoi ou l’appel dans l’application ouverte.
- Sépare les commandes ordinaires par « puis ». Sur Android 12 ou supérieur, si la reconnaissance locale est disponible, le bouton **Écouter « Hey OMNIAI »** demande ton accord et écoute jusqu’à 30 secondes avec l’orbe visible. L’indicateur signale l’écoute locale et le bouton permet de l’arrêter. **Arrêter** coupe le micro et interrompt les commandes restantes. La saisie et le moteur de commandes fonctionnent hors ligne. La disponibilité de la dictée hors ligne dépend du moteur vocal installé.

## Analyse d’écran

Active **Autoriser le contexte d’écran dans l’assistant** dans l’onglet Android, puis lance OMNIAI avec le geste Assistant. Demande « résume l’écran », « explique l’écran », « où est le bouton Wi-Fi ? » ou « traduis l’écran en anglais ».

À partir d’Android 8, OMNIAI lit les libellés transmis par Android avec `AssistStructure` et le contexte de `AssistContent`. Si l’IA locale est installée, elle peut expliquer ou résumer ce texte sur demande. Le mode **Analyse en direct** actualise les libellés tant que la session reste ouverte et affiche son état. Android peut refuser de fournir le contexte. Les champs de saisie sont ignorés et les écrans associés aux mots de passe ou aux données financières détectées sont écartés. Le mode direct utilise le texte Android. Le bouton **Écran** de l’assistant système peut demander une capture ponctuelle si le contexte d’écran est autorisé. OMNIAI exige une fenêtre exploitable et analyse localement la capture fournie par Android. Hors de l’interface système, utilise une image ou une capture sélectionnée. Les applications protégées peuvent refuser de partager le contenu.

**Analyser une image ou un document · OCR local** ouvre le sélecteur Android. Il accepte des images, des fichiers texte et les trois premières pages d’un PDF. Sur une image choisie, il peut lire le texte et proposer des catégories visuelles probables avec le modèle de classification intégré. Les documents analysés, le texte extrait, les résumés et les traductions restent sur l’appareil. La première traduction entre deux langues peut télécharger des modèles. Les outils d’écran ne transmettent aucune image ni donnée d’analyse à Supabase.

## Autorisations

Au premier démarrage, tu peux lire le guide ou commencer à écrire directement. Retrouve ensuite **Autorisations OMNIAI** dans **Compte** ou **Android**.

- **Microphone** et **Rappels** ouvrent la demande Android après une action de ta part. Les paramètres de l’application servent à les retirer. La saisie et la liste des rappels restent accessibles.
- **Assistant par défaut** ouvre le choix Android. **Analyse de l’écran** contrôle séparément l’accès au texte visible fourni par Android.
- **Fichiers** et les brouillons utilisent les sélecteurs Android. **Synchronisation** permet de gérer ce que le compte envoie à Supabase.
- Le résumé des notifications porte sur les rappels actifs d’OMNIAI. Il ne requiert aucun accès aux notifications des autres applications.

Dans **Compte → Diagnostic de l’appareil**, vérifie le réseau, le modèle, le micro, l’accès au contexte et le mode économie d’énergie. Les défauts connus de DNS, de certificat et de serveur sont signalés dans le chat.

## Comptes, mémoire et serveur

Crée un compte dans **Compte**, confirme l’adresse avec le lien reçu, puis connecte-toi. Les jetons sont chiffrés avec Android Keystore. Les neuf tables et les politiques RLS du projet Supabase sont utilisées avec la clé publique et le jeton du compte.

- Les conversations et les autres données ont chacun un interrupteur de synchronisation par compte et par appareil. Après une mise à jour, choisis les catégories à synchroniser. Les modifications en attente reprennent au retour du réseau.
- Les réponses de secours via Supabase ont un réglage dédié. Dans l’onglet Android, le résumé affiche le nombre de notifications OMNIAI actives.
- Dans **Mémoire**, crée, recherche, modifie et efface les souvenirs. Une fois la mémoire activée, « Souviens-toi que… » enregistre un souvenir.
- Les routines s’exécutent sur demande. La synchronisation conserve leurs définitions et l’historique, sans exécuter d’action à la réception.
- `omniai-assistant` valide le jeton avec Supabase Auth et répond aux demandes. Lorsque le serveur est sélectionné dans les réglages et qu’aucun modèle distant n’est configuré, il peut retrouver des souvenirs et expliquer les fonctionnalités d’OMNIAI.
- Pour activer un moteur compatible Chat Completions, configure `OMNIAI_AI_BASE_URL`, `OMNIAI_AI_MODEL` et, si requis, `OMNIAI_AI_API_KEY` dans **Edge Function Secrets**. Le serveur transmet au modèle la demande et le contexte utile. L’APK ne contient aucun secret de fournisseur.
- Apps Script reste une option par appareil sous **Compte → Google Apps Script**. Son diagnostic distingue les réponses GET et POST ainsi que les refus d’authentification.

## Compilation

Utilise Java 17 ou supérieur, Gradle 8.9, le SDK Android 35 et Node.js 24 pour les tests de la fonction Supabase. La version minimale est Android 6.0. À partir d’Android 10, OMNIAI demande le rôle à Android. Les versions précédentes utilisent les réglages d’assistance.

```sh
gradle -PomniaiArm64Only=true testDebugUnitTest lintDebug assembleDebug assembleRelease
node --test supabase/functions/omniai-assistant/assistant.test.mjs
```

Dans **Actions → Build OMNIAI APK**, l’artefact **OMNIAI-test-arm64** contient l’APK de développement et son empreinte SHA-256. Il est conservé 14 jours. Pour mettre à jour une installation de production, utilise un APK signé avec sa clé de production. La clé de signature reste hors du dépôt et de GitHub Actions.

## Validation 2.1

Voir [l’audit, les tests et les limites](docs/OMNIAI-2.1-validation.md). Les parcours vocaux, caméra et WhatsApp doivent encore être vérifiés sur un téléphone réel.
