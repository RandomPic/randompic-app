# Fiches des stores

Ce dossier rassemble ce que les fiches Google Play et App Store montrent de RandomPic (issue #54).
La publication elle-même se fera depuis `randompic-release` (issue #58).

| Fichier | Usage |
|---|---|
| `play/icon-512.png` | Icône haute résolution de la fiche Google Play : 512 × 512, PNG 32 bits. |
| `play/<langue>/title.txt` | Nom de l'app sur Google Play (30 caractères au plus). |
| `play/<langue>/short_description.txt` | Description courte (80). |
| `play/<langue>/full_description.txt` | Description complète (4 000). |
| `app-store/<langue>/name.txt` | Nom sur l'App Store (30). |
| `app-store/<langue>/subtitle.txt` | Sous-titre (30). |
| `app-store/<langue>/promotional_text.txt` | Texte promotionnel, modifiable sans nouvelle version (170). |
| `app-store/<langue>/description.txt` | Description (4 000), la même que sur Google Play. |
| `app-store/<langue>/keywords.txt` | Mots-clés séparés par des virgules (100), sans ceux du nom ni du sous-titre. |

| `play/screenshots/<langue>/*.png` | Captures de la fiche Google Play, 1080 × 1920 (9:16), dans l'ordre de leur nom. |
| `app-store/screenshots/<langue>/*.png` | Captures de la fiche App Store, 1320 × 2868 (iPhone à écran de 6,9 pouces), sans canal alpha, dans l'ordre de leur nom. |
| `photos/round.jpg` | La photo montrée dans les captures. |

Langues : `fr-FR` et `en-US`. Les noms de fichiers sont ceux de fastlane (`supply` pour Google Play,
`deliver` pour l'App Store), pour que la publication puisse les reprendre tels quels.

`StoreListingTest` (tests unitaires Android) vérifie les limites de chaque champ, les mots-clés, et
qu'aucun texte ne nomme une autre plateforme ni une autre app : l'App Store refuse une fiche qui
parle d'Android (règle 2.3.10).

L'icône vient de l'icône adaptative d'Android (`androidApp/src/main/res/drawable/ic_launcher_*.xml`),
seule source du dessin. `node scripts/render-app-icon.mjs` redessine cette icône et celle de l'app
iOS (`iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/`) après un changement ; il lui faut Playwright
et son Chromium. `node scripts/render-app-icon.mjs --check` vérifie leur taille et leur format sans
navigateur, et `LauncherIconTest` (tests unitaires Android) qu'elles montrent toujours le dessin des
vecteurs : un vecteur changé sans redessiner les PNG fait échouer ce test.

## Captures

`StoreScreenshotsTest` (tests unitaires Android) dessine les captures de Google Play sur la JVM et
les compare à celles de `play/screenshots/`, comme les autres captures d'écran. Après un changement
d'écran voulu, `./gradlew :androidApp:testDebugUnitTest -PrecordScreenshots` les redessine : relis
les PNG avant de les ajouter.

Celles de l'App Store viennent de l'app iOS elle-même : `StoreScreenshotTests` (tests d'interface,
`scripts/test-ios.sh`, CI macOS) lance l'app de debug sur un simulateur d'iPhone Pro Max (celui de tous les tests iOS), en
français puis en anglais, avec `--store-screen <nom>` : l'app montre alors l'écran demandé avec les
mêmes joueurs, la même photo et les mêmes scores que les captures de Google Play
(`iosApp/iosApp/Debug/StoreScreens.swift`, absent des builds de release). La barre d'état affiche
9:41 et une batterie pleine. Une capture absente ou différente fait échouer le test et s'imprime en
base64 dans le journal de la CI, entre `BEGIN-IOS-SCREENSHOT store_<langue>_<nom>` et
`END-IOS-SCREENSHOT` : relis-la avant de l'ajouter. App Store Connect réduit ces captures pour les
iPhone plus petits.

`photos/round.jpg` est un dessin du corpus de test (`testdata/photos/group-02.jpg`, CC0), gardé
pour l'instant. Il pourra être remplacé plus tard par une photo libre de droits (CC0), sans personne
reconnaissable, dont la source sera notée ici ; il faudra alors redessiner les captures.
