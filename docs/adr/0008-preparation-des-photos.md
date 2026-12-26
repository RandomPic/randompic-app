# ADR 0008 — Préparation des photos avant envoi

**Statut :** Acceptée (10 déc. 2026) · **Issue :** #23 (audit S5) · **Spec :** `PRIVACY.md` de
[randompic-spec](https://github.com/RandomPic/randompic-spec)

## Contexte

Le prototype envoyait le fichier choisi dans la galerie octet pour octet, avec son EXIF : position
GPS, marque et modèle de l'appareil, date de prise de vue. `PRIVACY.md` promet le contraire. Une
photo de téléphone pèse aussi 3 à 8 Mo, lents à faire passer par la radio.

## Décision

- **Interface `MediaPreparer` dans `shared/`** (`com.randompic.media`) : `prepare(sourceUri)`
  renvoie l'URI d'une copie préparée, ou `null` si la photo ne se lit pas ; `clear()` efface toutes
  les copies. Chaque appli l'implémente avec les codecs de sa plateforme (iOS en M2). Les règles
  communes y vivent aussi : `PREPARED_MAX_SIDE_PX` = 1 600 px, qualité JPEG 85, et `preparedSize`,
  qui réduit sans jamais agrandir.
- **Android : `AndroidMediaPreparer`**, sans dépendance nouvelle. `BitmapFactory` décode avec un
  sous-échantillonnage en puissance de deux, une seule `Matrix` réduit à la taille cible et
  applique l'orientation EXIF (lue par `android.media.ExifInterface`, API 24+), puis
  `Bitmap.compress` écrit un JPEG neuf, qui ne contient aucun bloc EXIF.
- **Seule la copie préparée entre dans le jeu** : la validation de la revue
  (`GameController.confirmPhotos`) prépare chaque photo gardée et ne propose à la session que les
  copies. Une photo qui ne se prépare pas est écartée.
- **Stockage** : `cacheDir/prepared_media`, privé à l'appli. Les copies sont effacées à la fin de
  la session (`GameViewModel.endSession`) ; l'effacement au démarrage suivant (processus tué)
  relève de #24.

## Conséquences

- Les photos envoyées pèsent quelques centaines de Ko, ce qui accélère les manches.
- Le décodage se fait au moment de l'import, sur `Dispatchers.IO` : l'import de nombreuses photos
  prend quelques secondes, sans bloquer l'écran.
- `ImageDecoder` (API 28+) gérerait l'orientation tout seul, mais la version minimale est 26 : on
  garde `BitmapFactory` partout, pour un seul chemin de code.
- Les formats que `BitmapFactory` ne lit pas sur l'appareil (HEIC avant Android 9) ne peuvent pas
  être importés. À vérifier sur vrais appareils.
