# Qwen4 ARA pour le chat en ligne OMNIAI

Le profil est optionnel. Il ne modifie ni le moteur Android hors ligne ni les autorisations des commandes. Seuls les appels déjà dirigés vers omniai-assistant utilisent ce profil. Les messages, l’historique et les souvenirs inclus dans ces appels seront transmis au serveur choisi. Héberger sur une machine de confiance avec journalisation des contenus désactivée.

## Installation sur le serveur Linux

Prévoir plus de 35 Go de disque et assez de mémoire pour les poids, le contexte et le moteur. Installer hf, openssl, curl, Python 3 et une version de llama-server compatible Qwen4 et LoRA. Vérifier les licences et les révisions avant utilisation en production.

1. Lancer `bash server/ara/run.sh download` pour obtenir [Qwen4 GGUF](https://huggingface.co/unsloth/Qwen4-35B-A3B-GGUF) et [ARA v2 trial-38](https://huggingface.co/rockerBOO/Qwen4-35B-A3B-heretic-ara-lora).
2. Lancer `bash server/ara/run.sh serve`. Vérifier dans les journaux de démarrage que les deux fragments et l’adaptateur sont chargés.
3. Depuis un autre terminal, exécuter `bash server/ara/run.sh check`. Le test vérifie que llama.cpp déclare trial-38 seul actif au poids 1, puis contrôle l’alias et la réponse attendue. Le nom déclaré ne certifie pas l’intégrité des poids. Garder /lora-adapters privé.
4. Configurer un proxy HTTPS avec limitation de débit vers 127.0.0.1:8080. Exposer uniquement POST /v1/chat/completions. Conserver l’en-tête Authorization. Vérifier que la génération tient dans le délai de 16 secondes et tester les réponses en français.

## Activation

Conserver les anciennes valeurs pour le retour arrière. Dans les secrets des fonctions Supabase, renseigner ensemble OMNIAI_AI_BASE_URL (URL HTTPS du proxy terminée par /v1), OMNIAI_AI_MODEL (omniai-qwen4-ara) et OMNIAI_AI_API_KEY (contenu de ~/.local/share/omniai-ara/api.key, ou du répertoire ARA_DIR choisi). Ne jamais intégrer la clé à l’APK ou au dépôt.

Avec un compte confirmé, tester le chat Supabase en ligne et vérifier le mode model. Couper ensuite le serveur et vérifier la réponse de secours ou le message d’indisponibilité. Restaurer les trois anciennes valeurs pour revenir au fournisseur précédent.
