# Licences de l'application iOS

L'écran « Licences » de l'app iOS (issue #142) lit des données écrites au build par la tâche Gradle
`:shared:writeIosLicenses`, que la phase « Compile Kotlin Framework » du projet Xcode lance puis copie
dans l'app (dossier `licenses/`). Le format est celui de l'app Android : `libraries.json` comme
l'écrit le plugin AboutLibraries, `notices.json` pour le code embarqué, un texte par licence.

La tâche prend :

- les bibliothèques Kotlin que lie le framework `Shared`, lues dans les dépendances `iosArm64` : leur
  licence est donnée par groupe dans `libraries.json` (clé `kotlin`) ;
- les paquets Swift de `Package.resolved`, décrits un par un dans `libraries.json` (clé
  `swiftPackages`), avec le commit auquel leur licence et le code qu'ils embarquent ont été vérifiés ;
- les avis du code embarqué par ces paquets (clé `notices`) : un texte de `notices/`, ou une licence
  par son identifiant ;
- les textes de licence : `LICENSES/` à la racine du repo, ou `texts/` ici.

Le build échoue quand une bibliothèque Kotlin n'a pas de licence connue, quand `Package.resolved`
épingle un paquet non décrit ou à un autre commit que celui de la description, ou quand une licence
n'a pas de texte. Après une mise à jour d'un paquet Swift : relire sa licence et celles de ses
sous-modules à son nouveau commit, mettre à jour `libraries.json`, `notices/` et
`THIRD_PARTY_NOTICES.md`.

`scripts/check-ios-licenses.py`, lancé par `scripts/test-ios.sh`, vérifie la copie dans l'app.

Textes relevés le 13 décembre 2026 aux commits de `Package.resolved` (sources dans `libraries.json`) :
`texts/BoringSSL.txt` (LICENSE de boringssl-SwiftPM 0.7.2), `notices/protobuf.txt`,
`notices/utf8_range.txt`, `notices/nlohmann-json.txt`, et `notices/murmurhash3.txt` (en-tête de
`MurmurHash3.cpp`, domaine public).
