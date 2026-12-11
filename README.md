# randompic-app

Code de RandomPic, jeu de soirée multijoueur local pour Android et iOS : chaque joueur importe des
photos, l'app en tire une au hasard, et tout le monde vote pour deviner à qui elle appartient. Pas de
compte ni de serveur de jeu : tout passe entre les téléphones présents dans la pièce.

- **Cahier des charges** : [randompic-spec](https://github.com/RandomPic/randompic-spec) (décisions,
  spec produit, audit et plan).
- **Règles pour les agents** : [CLAUDE.md](CLAUDE.md).
- **Décisions d'architecture** : [docs/adr/](docs/adr/).

## Structure

Kotlin Multiplatform avec des interfaces natives ([ADR 0001](docs/adr/0001-kotlin-multiplatform.md),
décision D3).

| Dossier | Contenu |
|---|---|
| `shared/` | Module Kotlin Multiplatform : modèle, moteur de jeu, modes, protocole réseau, contrôleurs de session, diagnostics, faux transport. Cibles JVM, Android et iOS (framework `Shared`). |
| `androidApp/` | Application Android (Kotlin, Jetpack Compose), `applicationId` `com.randompic`. |
| `iosApp/` | Application iOS (Swift, SwiftUI), projet Xcode `iosApp.xcodeproj` ([ADR 0011](docs/adr/0011-projet-xcode-ios.md)). |
| `protocol/vectors/` | Vecteurs de test du protocole, partagés par les deux applis. |
| `tools/report-worker/` | Worker des bug reports (décision D4). |
| `docs/adr/` | Décisions d'architecture. |
| `gradle/libs.versions.toml` | Catalogue des versions (Kotlin, AGP, bibliothèques, SDK Android). |

## Construire et tester

Prérequis : JDK 17 ou plus récent, et le SDK Android (`ANDROID_HOME`, ou `sdk.dir` dans
`local.properties`) avec la plateforme `android-37.2`.

```
./gradlew :shared:jvmTest                 # tests de shared/ sur la JVM
./gradlew :shared:testAndroidHostTest     # tests de shared/ pour la cible Android
./gradlew :androidApp:testDebugUnitTest   # tests unitaires Android
./gradlew :androidApp:lintDebug           # lint Android
./gradlew :androidApp:assembleDebug       # APK debug
./gradlew :androidApp:assembleRelease     # APK release, avec R8
```

Les simulations de parties à N joueurs sont des tests de `shared/` : elles tournent avec
`:shared:jvmTest`.

## Branches

`dev` est la branche par défaut et reçoit toutes les PR. `main` ne reçoit que les versions validées
par le porteur du projet.

## Licence

Tous droits réservés : le code est public pour être lu, pas pour être réutilisé. Voir
[`LICENSE`](LICENSE). Les composants tiers gardent leur licence :
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
