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

## Bibliothèques livrées dans l'application iOS

Le framework `Shared` (code de `shared/`) embarque la bibliothèque standard Kotlin/Native et
`kotlinx-coroutines`, `kotlinx-serialization` (JetBrains, [Apache 2.0](LICENSES/Apache-2.0.txt)).

Le SDK Nearby Connections de Google arrive par Swift Package Manager (issue #43), aux commits fixés
dans `iosApp/iosApp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved`, vérifiés
le 11 décembre 2026 :

| Composant | Origine (commit) | Licence |
|---|---|---|
| Nearby Connections (`NearbyConnections`) | [google/nearby](https://github.com/google/nearby) (`ab274ae`) | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| UKEY2, sous-module de Nearby | [google/ukey2](https://github.com/google/ukey2) (`34c625a`) | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| Protocol Buffers, sous-module de Nearby | [protocolbuffers/protobuf](https://github.com/protocolbuffers/protobuf) (`5a5c44c`) | [BSD-3-Clause](https://github.com/protocolbuffers/protobuf/blob/5a5c44c0cfb4926249e2ae6024acdda513cbd3ff/LICENSE) ; `utf8_range` : [MIT](https://github.com/protocolbuffers/protobuf/blob/5a5c44c0cfb4926249e2ae6024acdda513cbd3ff/third_party/utf8_range/LICENSE) |
| JSON for Modern C++, sous-module de Nearby | [nlohmann/json](https://github.com/nlohmann/json) (`bc889af`) | [MIT](https://github.com/nlohmann/json/blob/bc889afb4c5bf1c0d8ee29ef35eaaf4c8bef8a5d/LICENSE.MIT) |
| MurmurHash3, sous-module de Nearby | [aappleby/smhasher](https://github.com/aappleby/smhasher) (`61a0530`) | Domaine public (en-tête du fichier source) |
| Abseil, empaqueté pour SwiftPM | [bourdakos1/abseil-cpp-SwiftPM](https://github.com/bourdakos1/abseil-cpp-SwiftPM), branche `jan-lts` (`ecabd65`) | [Apache 2.0](LICENSES/Apache-2.0.txt) |
| BoringSSL, empaqueté pour SwiftPM | [firebase/boringssl-SwiftPM](https://github.com/firebase/boringssl-SwiftPM) 0.7.2 (`734a824`) | [OpenSSL, SSLeay, ISC et MIT](https://github.com/firebase/boringssl-SwiftPM/blob/734a8247442fde37df4364c21f6a0085b6a36728/LICENSE) |

La licence OpenSSL de BoringSSL demande de mentionner « This product includes software developed by
the OpenSSL Project for use in the OpenSSL Toolkit » ; les licences BSD et MIT demandent de reproduire
leur texte avec l'application. Ces textes, relevés aux mêmes commits, sont dans
[`iosApp/licenses/`](iosApp/licenses/README.md) ; le build les copie dans l'app pour son écran « Licences ».

## Outils de développement et de test

Ils ne sont pas livrés dans l'application : Gradle et le plugin Android (Apache 2.0), le plugin Gradle
AboutLibraries, qui écrit au build la liste des bibliothèques de l'écran « Licences » (Apache 2.0), JUnit 4
(Eclipse Public License 1.0), Robolectric (MIT), Roborazzi (Apache 2.0), AndroidX Test (Apache 2.0).
Les scripts Python utilisent Pillow (licence MIT-CMU), pillow-heif (BSD-3-Clause) et ai-edge-litert
(Apache 2.0), installés à part et non copiés ici. Le relais des bug reports (`tools/report-worker/`)
n'a aucune dépendance npm.
