# ADR 0011 — Projet Xcode de l'app iOS

**Statut :** Acceptée (11 déc. 2026) · **Décision source :**
[D3 — Partage du code entre Android et iOS](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D3-partage-du-code.md)

## Contexte

L'app iOS (issue #42) est en SwiftUI et utilise le framework `Shared` produit par `shared/`
([ADR 0001](0001-kotlin-multiplatform.md)). Les agents travaillent dans un conteneur Linux : ils ne
peuvent ni ouvrir Xcode ni compiler pour iOS. Le projet est vérifié par la CI macOS
(`.github/workflows/ci-ios.yml`, `scripts/test-ios.sh`) et, quand c'est possible, sur le Mac du porteur
du projet.

## Décision

- **Un projet Xcode versionné** (`iosApp/iosApp.xcodeproj`), sans outil de génération (XcodeGen,
  Tuist) : pas de dépendance de plus, et le projet s'ouvre tel quel dans Xcode. Il reste petit : les
  sources sont listées une à une, et tout fichier Swift ajouté doit l'être dans `project.pbxproj`.
- **Framework `Shared` statique**, construit par la phase « Compile Kotlin Framework » de la cible
  `iosApp` (`./gradlew :shared:embedAndSignAppleFrameworkForXcode`, comme le modèle officiel de
  Kotlin Multiplatform). Xcode le trouve dans `shared/build/xcode-frameworks/<configuration>/<sdk>`.
- **Pas de fichier `Info.plist`** : Xcode le génère (`GENERATE_INFOPLIST_FILE`), les clés sont des
  réglages `INFOPLIST_KEY_*` du projet. Une permission iOS ajoutée plus tard (photos, réseau local)
  passe par ces réglages, donc par `project.pbxproj`, fichier sensible.
- **Tests XCTest sans app hôte** (`iosAppTests`) : ils lient `Shared` eux-mêmes et rejouent
  `protocol/vectors/`, copiés dans le bundle de test par une référence de dossier.
- **iOS 16 minimum**, iPhone seulement, portrait. Identifiant `com.randompic`, provisoire (D7).
- La CI choisit le premier simulateur iPhone disponible par son identifiant, car les noms changent
  avec chaque version de Xcode. Les builds de simulateur ne sont pas signés (`CODE_SIGNING_ALLOWED=NO`).

## Conséquences

- Une erreur dans `project.pbxproj` ne se voit qu'en CI macOS ou sur un Mac : la CI iOS tourne sur
  toute PR qui touche `iosApp/`.
- La signature et le compte Apple Developer viendront avec la distribution (M5), hors de ce repo.
- Si le projet grossit au point que l'édition à la main devient risquée, passer à un générateur se
  décidera dans une nouvelle ADR.
