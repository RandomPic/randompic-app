# Corpus de photos de test

83 images pour tester l'import, les filtres, la suppression de l'EXIF et le tri par catégorie sur
émulateur, simulateur et JVM (issue #77, stratégie de test §2.5).

- **Toutes les images sont dessinées par le code** de
  [`scripts/generate-test-corpus.py`](../../scripts/generate-test-corpus.py) : aucune photo réelle,
  aucune personne réelle. Licences : [LICENSES.md](LICENSES.md) (CC0).
- Ce sont des dessins stylisés, pas des photos : ils suffisent pour l'import, les dossiers, les
  dates, l'EXIF et le mappage des catégories, mais pas pour juger la qualité d'un classifieur sur une
  vraie galerie. Les chiffres de précision mesurés ici (#79) restent à confirmer sur vrais
  téléphones.
- [`expected.json`](expected.json) décrit chaque image : `category` (catégorie attendue), `variant`
  (sous-type dessiné), `album` (dossier où la ranger), `takenAt` (date de prise de vue, UTC), `exif`
  (présence d'EXIF), `gps` (coordonnées GPS dans l'EXIF).

| Catégorie | Contenu |
|---|---|
| `document` | lettre, formulaire, tableau imprimé, page de livre, note manuscrite, posés sur une table |
| `receipt` | tickets de caisse |
| `whiteboard` | tableaux blancs au feutre |
| `painting` | tableaux (peintures) encadrés au mur |
| `screenshot` | captures d'écran de téléphone (discussion, liste, page web, réglages), en PNG surtout |
| `portrait`, `group` | visages dessinés, seuls ou à trois (dont un selfie en HEIC) |
| `landscape` | montagne, lac, plage, champ, coucher de soleil, ville de nuit (dont 3 avec GPS, 1 en HEIC) |
| `food`, `animal`, `object` | plats, chats, chiens, oiseaux, tasse, immeuble, fleurs (dont 1 en PNG) |
| `blurry`, `dark` | photos très floues ou très sombres |

## Utiliser le corpus

```
scripts/seed-android-gallery.sh                 # pousse le corpus dans l'émulateur Android lancé
scripts/seed-ios-simulator.sh                   # l'ajoute au simulateur iOS démarré (sur Mac)
python3 scripts/generate-large-gallery.py       # dessine 5 000 photos minuscules datées dans build/
scripts/seed-android-gallery.sh build/large-gallery
```

Pour modifier le corpus : changer `PLAN` dans le script, relancer
`python3 scripts/generate-test-corpus.py` (il faut `pip install pillow pillow-heif`), et committer
les images, `expected.json` et `LICENSES.md`. `TestCorpusTest` (`./gradlew :shared:jvmTest`) vérifie
que les trois restent d'accord.
