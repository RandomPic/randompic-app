# ADR 0009 — Sélection des photos : source, chaîne de filtres et cache d'analyse

**Statut :** Acceptée (10 déc. 2026) · **Issue :** #33 · **Décision :**
[D1](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D1-import-des-photos.md)

## Contexte

D1 fixe le principe : accès à la galerie (complet ou limité), repli sur le sélecteur système,
filtres automatiques combinés, tirage au hasard puis filtrage jusqu'au minimum, analyse mémorisée.
Android (M1) puis iOS (M2) doivent partager ces règles.

## Décision

Tout est dans `shared/`, package `com.randompic.media` :

- **`MediaSource`** : `access` (`FULL`, `LIMITED`, `PICKER`) et `listPhotos()`, qui rend des
  `PhotoInfo` sans pixels (id stable, URI, dates, album, captures, selfies). La galerie et le
  sélecteur sont deux implémentations de la même interface : le reste de l'import ignore laquelle
  le joueur a obtenue.
- **`MediaFilter`** : `accepts(photo, analysis)`, et `needsAnalysis` pour les filtres qui ont besoin
  du classifieur. Filtres livrés : période, albums exclus, captures, selfies, catégories exclues.
  Un nouveau filtre est une nouvelle implémentation ; rien d'autre ne change (test
  `aNewFilterPlugsIntoTheChainAsItIs`).
- **`PhotoCategory`** est une classe valeur et non une énumération : la liste des catégories dépend
  des modèles de chaque plateforme (D1) et s'allonge sans toucher aux filtres.
- **`PhotoClassifier`** : classe une photo sur l'appareil (ML Kit sur Android, #36).
- **`AnalysisCache`** : une analyse par id de photo, valable pour sa date de modification. Une photo
  modifiée est réanalysée. `InMemoryAnalysisCache` sert aux tests. `StoredAnalysisCache` (#37)
  garde le cache entre deux lancements dans un `AnalysisStore` (un fichier privé par plateforme) :
  un texte d'une ligne par photo, précédé de la version du classifieur, qui l'invalide quand le
  modèle change. Une analyse non fiable (classifieur en échec) n'est jamais mémorisée.
- **`GalleryAnalyzer`** (#37) : analyse dans le salon les photos sans analyse à jour, celles que les
  filtres gratuits du joueur gardent d'abord, les plus récentes d'abord ; enregistre toutes les
  25 photos et à l'arrêt ; s'arrête au premier échec du classifieur.
- **`PhotoSelection.select(count)`** : mélange la liste, applique d'abord les filtres gratuits, puis,
  seulement pour les photos qu'ils gardent, l'analyse (depuis le cache ou le classifieur), et
  s'arrête au nombre demandé.

## Conséquences

- Sur une fausse galerie de 10 000 photos, 50 photos sont choisies en analysant une soixantaine de
  photos ; un second passage n'en analyse aucune.
- La liste complète des photos (sans pixels) est lue à chaque sélection : quelques dizaines de
  millisecondes pour une grande galerie, à mesurer sur vrai appareil.
- Ni les catégories, ni le cache, ni les albums ou URI ne quittent l'appareil (D1, bug-reporting
  §3) : aucun de ces types n'est transporté par le protocole.
