# ADR 0014 — Contrôleur des écrans partagé entre Android et iOS

**Statut :** Acceptée (12 déc. 2026) · **Décision source :**
[D3 — Partage du code](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D3-partage-du-code.md)
· **Issue :** #47 · **Remplace en partie :** ADR 0006

## Contexte

- L'ADR 0006 a mis la logique des écrans Android dans `GameViewModel` (`androidApp`) : créer la
  session hôte ou invitée, relayer chaque geste, traduire l'état des contrôleurs en `GameUiState`,
  piloter l'import de la galerie et son analyse. Rien de tout cela ne dépend d'Android, sauf
  l'héritage de `ViewModel` et `viewModelScope`.
- M3 (#47) demande les mêmes écrans en SwiftUI. Réécrire cette logique en Swift doublerait le code
  et ses tests, et les deux applis pourraient diverger : c'est ce que D3 veut éviter.
- Les parties simulées des builds debug (#19) étaient aussi du code commun, rangé dans `androidApp`.

## Décision

- **`GameController`** (`shared/`, package `com.randompic.app`) reprend tel quel le corps de
  l'ancien `GameViewModel`. Il reçoit le scope du fil principal au lieu de `viewModelScope`, et
  `close()` remplace `onCleared()`. `GameUiState`, `GameError` et `Role` le suivent.
- **Interfaces dans `shared/`, implémentations dans chaque appli** : `LocalPlayerStore`
  (préférences Android, `UserDefaults` iOS), `SessionFactory` (transport de l'appli),
  `SimulatedGames`, `MediaPreparer`, `MediaSource`.
- **Le nom du joueur est nettoyé par le contrôleur** (`sanitizeDisplayName`), pour que chaque appli
  n'ait pas à le refaire.
- **Android** : `GameViewModel` devient une enveloppe mince qui crée le contrôleur sur
  `viewModelScope` et lui passe chaque appel. Les écrans Compose et les tests du ViewModel ne
  changent pas.
- **iOS** : l'appli garde un `GameController` pour toute sa vie, sur `MainScope()`, et l'observe
  depuis Swift.
- **Parties simulées** : `FakeNetworkGames`, `SimulatedPlayer` et `LocalDeviceTransport` passent
  dans `com.randompic.app.simulation`. Chaque appli fournit ses fichiers (`MediaFiles`) et ses
  images d'exemple (`SampleImages`), et ne les branche qu'en debug.

## Conséquences

- Les deux applis montrent le même déroulé, avec les mêmes erreurs, par construction.
- `GameControllerTest` (commonTest) joue une partie simulée complète par le contrôleur ; il tourne
  sur la JVM, pour Android et sur le simulateur iOS. Les tests de `GameViewModel` restent dans
  `androidApp` et passent par l'enveloppe.
- Le code des parties simulées est maintenant dans `shared/`, donc dans les builds release.
  Aucune appli release ne l'appelle : R8 le retire de l'APK release, et `verifyReleaseBuild`
  (#82) interdit désormais aussi le package `com.randompic.app.simulation` (fichier Gradle, donc PR
  sensible). Sur iOS, seul le code `#if DEBUG` y fait appel.
