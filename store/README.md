# Fiches des stores

Ce dossier rassemble ce que les fiches Google Play et App Store montrent de RandomPic (issue #54).
La publication elle-même se fera depuis `randompic-release` (issue #58).

| Fichier | Usage |
|---|---|
| `play/icon-512.png` | Icône haute résolution de la fiche Google Play : 512 × 512, PNG 32 bits. |

L'icône vient de l'icône adaptative d'Android (`androidApp/src/main/res/drawable/ic_launcher_*.xml`),
seule source du dessin. `node scripts/render-app-icon.mjs` redessine cette icône et celle de l'app
iOS (`iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/`) après un changement ; il lui faut Playwright
et son Chromium. `node scripts/render-app-icon.mjs --check` vérifie leur taille et leur format sans
navigateur, et `LauncherIconTest` (tests unitaires Android) qu'elles montrent toujours le dessin des
vecteurs : un vecteur changé sans redessiner les PNG fait échouer ce test.
