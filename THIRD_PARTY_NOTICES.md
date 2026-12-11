# Composants tiers

Le code de RandomPic est sous la licence du fichier [`LICENSE`](LICENSE). Ce fichier liste ce qui
vient d'ailleurs et garde sa propre licence. Les textes des licences sont dans
[`LICENSES/`](LICENSES/).

Dernière vérification : 11 décembre 2026, à partir des POM Maven de la configuration
`releaseRuntimeClasspath` de `androidApp` et des fichiers du dépôt.

## Fichiers tiers présents dans le dépôt

| Fichier | Origine | Licence |
|---|---|---|
| `androidApp/src/main/assets/models/mobilenet_v2_1.0_224_quant.tflite` | MobileNet V2, The TensorFlow Authors (Google), voir [`NOTICE.md`](androidApp/src/main/assets/models/NOTICE.md) | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| `androidApp/src/main/assets/models/imagenet_labels.txt` | Étiquettes ImageNet publiées par TensorFlow, voir [`NOTICE.md`](androidApp/src/main/assets/models/NOTICE.md) | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar` | Gradle Wrapper, Gradle Inc. et contributeurs | [Apache 2.0](LICENSES/Apache-2.0.txt) |

Les images de `testdata/photos/` sont dessinées par `scripts/generate-test-corpus.py` et placées
dans le domaine public ([CC0 1.0](LICENSES/CC0-1.0.txt)) : voir
[`testdata/photos/LICENSES.md`](testdata/photos/LICENSES.md). Leur texte utilise la police par défaut
de Pillow, Aileron Regular (Sorkin Type), elle aussi sous CC0 1.0. Les captures d'écran de référence
de `androidApp/src/test/screenshots/` sont des rendus des écrans de l'app.

## Bibliothèques livrées dans l'application Android

Les 122 modules de `releaseRuntimeClasspath`, regroupés par éditeur :

| Bibliothèques | Éditeur | Licence |
|---|---|---|
| `androidx.*` (Jetpack Compose, Activity, Lifecycle, Core, SavedState…) | Android Open Source Project | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| `org.jetbrains.kotlin:kotlin-stdlib`, `org.jetbrains:annotations` | JetBrains | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-*`, `kotlinx-serialization-*` | JetBrains | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| `com.google.ai.edge.litert:litert`, `litert-api` | Google | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| `com.google.guava:*`, `com.google.errorprone:error_prone_annotations`, `com.google.j2objc:j2objc-annotations` | Google | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| `org.jspecify:jspecify` | JSpecify | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| `com.google.android.gms:play-services-nearby`, `play-services-base`, `play-services-basement`, `play-services-tasks` | Google | [Android Software Development Kit License](https://developer.android.com/studio/terms) (non libre, redistribution permise dans une app) |

La licence Apache 2.0 demande de remettre une copie de la licence et les avis `NOTICE` à qui reçoit
l'application. L'écran « Licences » de l'app, qui les affichera, est suivi par une issue à part
(avant la beta sur les stores).

## Outils de développement et de test

Ils ne sont pas livrés dans l'application : Gradle et le plugin Android (Apache 2.0), JUnit 4
(Eclipse Public License 1.0), Robolectric (MIT), Roborazzi (Apache 2.0), AndroidX Test (Apache 2.0).
Les scripts Python utilisent Pillow (licence MIT-CMU), pillow-heif (BSD-3-Clause) et ai-edge-litert
(Apache 2.0), installés à part et non copiés ici. Le relais des bug reports (`tools/report-worker/`)
n'a aucune dépendance npm.
