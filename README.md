# randompic-app

Code de RandomPic, jeu de soirée multijoueur local pour Android et iOS. Le cahier des charges est
dans [randompic-spec](https://github.com/RandomPic/randompic-spec).

## Structure (décision D3)

| Dossier | Contenu |
|---|---|
| `shared/` | Module Kotlin Multiplatform : modèle, moteur de jeu, protocole réseau, contrôleurs de session. Cibles JVM et Android (iOS en M2). |
| `androidApp/` | Application Android (Kotlin, Jetpack Compose), `applicationId` `com.randompic`. |
| `iosApp/` | Application iOS (Swift, SwiftUI), à partir de M2. |

## Construire et tester

Prérequis : JDK 17 ou plus récent, et le SDK Android (`ANDROID_HOME`, ou `sdk.dir` dans
`local.properties`) avec la plateforme `android-37.2`.

```
./gradlew :shared:jvmTest :androidApp:assembleDebug
```
