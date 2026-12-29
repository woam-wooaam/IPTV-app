# Mon IPTV

Lecteur IPTV pour téléphone Android et Android TV (Android 7 ou plus récent).

## Fonctions

- Listes M3U / M3U Plus : lien, fichier, ou deux listes publiques proposées
- Identifiant et mot de passe : serveur Xtream (l'adresse seule suffit, l'app construit `get.php`) ou lien M3U protégé (HTTP Basic)
- Classement : Direct, Films, Séries, Favoris, puis par catégorie
- Lecture avec un lecteur externe (VLC, MX Player…)
- Dossier des enregistrements au choix, sur clé ou mémoire interne (`Places`, `FolderPicker`)
- Contrôle de la place sur chaque support, avec nettoyage des restes (`Leftovers`, `StorageCheck`)
- Accueil par rayons (`Shelves`), versions d'un film regroupées (`Films`), recherche par titre approché, genre, année ou langue (`Search`)
- Classement des films et séries par genre, année et langue, même quand le fournisseur ne précise rien
- Qualité d'enregistrement réglable, et compression des enregistrements (expérimental)
- Téléchargement d'une saison entière, avec file d'attente
- Pause des téléchargements, et reprise au même endroit après une coupure
- Qualité et débit automatiques ou limités à la main, pour la lecture et pour l'enregistrement
- Reprise des films, épisodes et enregistrements arrêtés avant la fin
- Filtre par pays, région ou langue : `tvg-country`, `tvg-id`, `tvg-language`, catégorie (`FR FILMS`, `EU | FR | SPORT`, drapeaux), préfixe du titre, lignes de séparation, catégorie voisine, puis base publique ; section et filtres gardés au prochain lancement
- Son Dolby (AC3, E-AC3, TrueHD), DTS et MPEG décodé dans l'application, quel que soit l'appareil
- Vignettes : image de la liste, sinon base publique iptv-org (CC0), sinon image prise pendant la lecture ; enregistrements illustrés par une image de la vidéo
- Fiche pour chaque film et série : résumé, affiche, casting, note, bande-annonce YouTube, épisodes par saison. Sources : fournisseur Xtream, Wikipédia (page exacte d'après le numéro Wikidata), TMDB si une clé personnelle est saisie
- Cache d'images limité (300 Mo par défaut, 100 Mo ou 1 Go au choix) : les moins utilisées partent en premier
- Lecture HLS, DASH, MPEG-TS, MP4, MKV ; choix du son et des sous-titres ; format d'image
- Enregistrement en arrière-plan : HLS (y compris AES-128 et son séparé), MPEG-TS, MP4, MKV
- Stockage interne, carte SD, clé ou disque USB ; déplacement d'un stockage à l'autre
- Envoi du téléphone vers la TV sur le réseau local (`Receiver`, `Sender`, `TvLink`) : recherche automatique, accord donné sur la TV, reprise après coupure ; ports 8091 (TCP) et 8092 (UDP), sans chiffrement
- Partage : conversion MP4 sans perte (FFmpeg), feuille de partage Android, page Wi-Fi avec QR code, copie vers la galerie vidéo

Non pris en charge : flux protégés par DRM, enregistrement DASH, liens YouTube / Dailymotion / Twitch, RTMP / RTSP / UDP.

## Télécommande

| Touche | Pendant la lecture |
|---|---|
| OK | Afficher les commandes |
| Haut / Bas, CH+ / CH- | Changer de chaîne |
| Gauche / Droite | Reculer / avancer de 10 s (vidéos) |
| REC | Lancer ou arrêter l'enregistrement |

Dans la liste : appui long sur OK (ou touche Menu) pour enregistrer ou ajouter aux favoris.

## Code

- `app/src/main/java/fr/moniptv/core` : playlists, pays, enregistreur (Java pur, testable sur PC)
- `app/src/main/java/fr/moniptv` : écrans, lecteur, service d'enregistrement
- `exoplayer/` : ExoPlayer 2.11.8, non modifié (Google, licence Apache 2.0)
- `native/` : décodeurs audio et conversion MP4 FFmpeg 4.2, script de compilation et essais ; les bibliothèques compilées sont dans `app/src/main/lib/`
- `tools/`, `apistubs/`, `stubs/` : outils et déclarations utilisés seulement à la compilation
- `tests/` : `ParserTest`, `RecorderTest` avec `server.py`

## Mises à jour

L'application est native : une mise à jour est une installation Android normale, que la personne confirme. Listes, favoris et enregistrements restent.

1. L'application lit `releases/latest` sur api.github.com : au démarrage (une fois toutes les 6 heures au plus) ou par le menu des listes.
2. Si le numéro `-buildN` est plus grand que le sien, elle propose l'installation.
3. Elle télécharge l'APK dans son cache et refuse tout fichier dont le paquet, la signature ou le numéro ne conviennent pas (`Updater.java`).
4. Android demande confirmation et vérifie la signature une seconde fois.

**Le dépôt doit être public** : GitHub répond 404 aux demandes sans compte sur un dépôt privé.

### Publier une version

1. Modifier le code et `NOUVEAUTES.md`.
2. Augmenter `code` (et `version`) dans `version.json`.
3. Pousser sur `main`. GitHub Actions compile, teste, contrôle la clé et le numéro, puis crée la release.

Il faut une seule fois ajouter le secret `SIGNING_KEY` (Settings > Secrets and variables > Actions) : le fichier `signing.keystore` encodé en base64. Sans lui, Actions compile mais ne publie rien.

Perdre la clé rend toute mise à jour impossible : en garder une copie hors ligne, jamais dans le dépôt.

## Compiler

Sous Ubuntu 24.04 : installer les paquets listés en tête de `build.sh`, puis `bash build.sh`. Sans `signing.keystore`, l'APK reçoit une clé de test.

Recompiler les décodeurs audio n'est utile que pour les changer : `bash native/build_native.sh <FFmpeg> <bionic>`.

## Licences des composants

- ExoPlayer 2.11.8, Google : Apache 2.0 (`exoplayer/LICENSE`) ; `native/jni/ffmpeg_jni.cc` en vient aussi, modifié pour supporter les changements de format du son en cours de lecture
- FFmpeg 4.2, non modifié, commit [84357c09ef](https://github.com/FFmpeg/FFmpeg/tree/84357c09eff91397a9429fe0a29c105d1a278557) : LGPL 2.1 (`native/COPYING.LGPLv2.1`) ; compilé avec les en-têtes bionic 731631f300
- Fiches : TMDB (This product uses the TMDB API but is not endorsed or certified by TMDB) et Wikipédia (CC BY-SA)
- Logos : base [iptv-org/database](https://github.com/iptv-org/database), CC0, téléchargée par l'application

## Essai sur émulateurs

Pousser une branche `essai/…` lance l'application sur Android 7, 11 (TV) et 14, avec une fausse liste (`tests/emulator`). Les captures arrivent sur les branches `captures/…`. Cette compilation est faite avec une clé jetable et n'est jamais publiée.

Le message du commit choisit l'étendue. Sans indication : les trois appareils, essai court (accueil, fiche, lecture, enregistrement).

- `[complet]` : tout
- `[parcours dossier,menage]` : essai court plus ces parties (`accueil`, `recherche`, `menage`, `dossier`)
- `[appareils tv]` : seulement ceux-là (`tv`, `tel14`, `tel7`)

Une version n'est publiée que si les trois appareils ont réussi avec exactement ce contenu (`tools/check-trial.sh`).
