# ADR 0007 — Tests d'écran et captures sur la JVM (Robolectric + Roborazzi)

**Statut :** Acceptée (9 déc. 2026) · **Issue :** #75 · **Stratégie :**
[Tester RandomPic sans vrais téléphones](https://github.com/RandomPic/randompic-spec/blob/main/docs/tests/2026-12-08-strategie-de-test.md), §1 et §2.8

## Contexte

- Le conteneur des sessions Claude n'a pas de KVM : pas d'émulateur. Les tests Compose de
  `androidTest` (`GameScreensTest`, `MainActivityTest`) ne tournent qu'en CI, environ 8 minutes
  d'émulateur par run, sur un budget de 2 000 minutes par mois.
- Personne ne regarde les écrans avant les tests sur vrais appareils de fin décembre : une
  régression visuelle passerait inaperçue jusque-là.

## Options

| | Robolectric + Roborazzi | Compose Preview Screenshot Testing (Google) |
|---|---|---|
| Maturité | Robolectric 4.18.1 et Roborazzi 1.81.0, versions stables | Plugin `com.android.compose.screenshot` encore en alpha (0.0.1-alpha16) |
| Ce qui se teste | Tout composable, l'activité réelle, les clics et assertions Compose | Seulement des fonctions `@Preview`, sans interaction ni activité |
| Où | Tests unitaires (`src/test`), lancés par `testDebugUnitTest` | Source set `screenshotTest` à part, tâches dédiées |
| Build | Deux dépendances de test, aucun plugin | Un plugin Gradle de plus, propriété expérimentale à activer |

## Décision

- **Robolectric + Roborazzi**, en `testImplementation` via le catalogue de versions, **sans le
  plugin Gradle de Roborazzi** : `androidApp/build.gradle.kts` règle lui-même les propriétés
  `roborazzi.test.verify` / `roborazzi.test.record`, et déclare le dossier des références comme
  entrée des tests (une référence changée relance les tests, jamais de résultat en cache).
- **Par défaut, les tests vérifient** : `./gradlew :androidApp:testDebugUnitTest` compare chaque
  capture à sa référence et échoue sur une différence (image de comparaison dans
  `androidApp/build/outputs/roborazzi/`).
- **Enregistrer les références** après un changement d'écran voulu :
  `./gradlew :androidApp:testDebugUnitTest -PrecordScreenshots`, puis relire les PNG modifiés dans
  le diff de la PR.
- **Rendu fixé** (`ScreenshotConfig.kt`) : SDK 36 (le targetSdk), `en-rUS`, 360 × 720 dp en mdpi
  (petits PNG), mode système clair, `GraphicsMode.NATIVE` ; le thème de l'app est sombre et
  unique. Les références vivent dans `androidApp/src/test/screenshots/`.
- Les tests d'écran de la JVM sont dans le package `com.randompic.android.screenshots`. Les tests
  instrumentés restent en `androidTest` pour ce que seul un vrai Android vérifie (permissions,
  Nearby, sélecteur de photos).

## Conséquences

- Robolectric exige Java 21 pour dessiner avec le SDK 36 : la CI et les postes passent au JDK 21
  (le bytecode reste en Java 17).

- Les agents voient et vérifient les écrans en local, gratuitement, et la CI les vérifie dans le job
  de tests unitaires existant, sans émulateur.
- Le rendu de Robolectric n'est pas celui d'un téléphone : il protège des régressions, il ne
  remplace pas le coup d'œil sur vrais appareils.
- Le mode graphique natif télécharge `org.robolectric:nativeruntime-dist-compat` (environ 165 Mo)
  depuis Maven Central à chaque conteneur neuf. Le 9 déc. 2026, Maven Central a refusé ce fichier au
  conteneur des sessions (HTTP 429, limite de débit) alors que la CI le reçoit : un agent bloqué
  ainsi le signale au lieu de contourner.
