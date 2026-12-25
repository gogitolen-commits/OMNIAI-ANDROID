# Studio IA optionnel

Android communique uniquement avec la fonction Supabase media-studio. Les traitements Media3 (extrait de 1 à 30 secondes, piste muette, zoom sur une photo, H.264) sont distincts. Ils n’exigent pas de serveur IA. L’export et les codecs nécessitent un essai matériel.

## Activation sur infrastructure existante

Déployer uniquement sur une machine disponible sans coût supplémentaire. Installer FFmpeg, PyTorch CUDA adapté au GPU, puis les dépendances de requirements.txt dans un environnement isolé. L’application Android ne contient ni les poids ni les secrets. Le service attend un GPU compatible bfloat16. Lancer depuis server/media avec `uvicorn worker:app --host 127.0.0.1 --port 8000 --workers 1 --no-access-log`. Utiliser un reverse proxy HTTPS authentifié, limiter le corps à 4,1 Mo et isoler le compte système, le stockage temporaire et les décodeurs. Ne pas journaliser les médias. Une seule instance par URL, sans répartition entre processus. Les tâches sont en RAM et un redémarrage les interrompt.

Placer les modèles Diffusers autorisés au format safetensors sous MODEL_ROOT (par défaut /models). Aucun téléchargement automatique.

| Répertoire | Modèle | Usage |
|---|---|---|
| wan-t2v | Wan-AI/Wan2.1-T2V-1.3B-Diffusers | texte vers vidéo et transformation vidéo |
| wan-i2v | Wan-AI/Wan2.1-I2V-14B-480P-Diffusers | image vers vidéo |
| sdxl | stabilityai/stable-diffusion-xl-base-1.0 | photo |
| instruct-pix2pix | timbrooks/instruct-pix2pix | retouche par instruction |

Consulter les licences de chaque poids. Le [projet Wan](https://github.com/Wan-Video/Wan2.1) annonce 8,19 Go de VRAM pour son petit moteur texte. Ce chiffre ne garantit pas la mémoire nécessaire avec Diffusers, surtout pour le modèle 14B. [LTX](https://huggingface.co/docs/diffusers/api/pipelines/ltx_video) est une autre piste sans essai matériel. [Hugging Face](https://huggingface.co/docs/inference-providers/pricing) indique que le compte gratuit ne reçoit pas de crédits mensuels. [Cloudflare](https://developers.cloudflare.com/workers-ai/platform/pricing/) indique un quota gratuit quotidien de 10 000 neurones. Le mode photo Cloudflare existant reste indépendant, sans bascule automatique.

Le serveur reçoit MEDIA_TOKEN aléatoire d’au moins 32 caractères. Configurer exclusivement dans les secrets Supabase MEDIA_PRIMARY_URL (origine HTTPS sans chemin), MEDIA_PRIMARY_TOKEN (même valeur), MEDIA_ALLOWED_USERS (UUID confirmés séparés par des virgules) et MEDIA_FREE_ONLY=true uniquement après vérification de l’absence de facturation. Ce drapeau ne vérifie pas le contrat du fournisseur. Pour un second serveur compatible, définir par exemple MEDIA_IMAGE_VIDEO_PROVIDER=SECONDARY, MEDIA_SECONDARY_URL et MEDIA_SECONDARY_TOKEN. Même principe pour TEXT_VIDEO, VIDEO_EDIT, IMAGE_EDIT et PHOTO. Ne pas changer le routage pendant un rendu.

## Limites et contrôles

Vérifier la configuration avec status, puis lancer un rendu volontaire depuis le Studio. Le contrôle préalable vérifie le matériel et la présence de model_index.json, sans charger les poids. Vérifier l’image ou la lecture du MP4 et l’export avant de valider. Entrées de 3 Mo maximum, sortie de 5 Mo maximum. Vidéo muette jusqu’à 49 images à 16 images/s en 832 × 480. La transformation ne garantit pas la fidélité des objets ou des personnages. Une seule tâche active à la fois. Annulation coopérative lors des étapes de diffusion, expiration des résultats après cinq minutes. La perte du réseau peut empêcher l’annulation distante. Aucune validation de qualité, de coût matériel ou de sécurité du contenu en production. Garder le pilote privé tant que les contrôles de contenu et les essais GPU ne sont pas validés.

## Photo Cloudflare

Le catalogue indique que l’ancien SDXL Lightning est indisponible. Pour une offre gratuite vérifiée, le serveur accepte PHOTO_CF_MODEL=flux-1-schnell avec PHOTO_ENABLED=true, PHOTO_FREE_PLAN_CONFIRMED=true, PHOTO_CF_ACCOUNT_ID, PHOTO_CF_TOKEN et PHOTO_ALLOWED_USERS. Ne communiquer aucun secret au client. [FLUX.1 Schnell](https://developers.cloudflare.com/workers-ai/models/flux-1-schnell/) fournit du JPEG base64 au format natif. Les exclusions sont des indications textuelles. L’adaptateur PNG historique reste accessible sur sélection explicite sdxl-lightning pour compatibilité, sans garantie de disponibilité. Ne pas annoncer un rendu avant réception et décodage.
