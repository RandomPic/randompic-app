# ADR 0012 — Un seul transport Nearby pour Android et iOS, dans `shared/`

**Statut :** Proposée (11 déc. 2026) · **Décisions source :**
[D2 — Jeu croisé](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D2-jeu-croise-ios-android.md) (ouverte),
[D3 — Partage du code](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D3-partage-du-code.md)
· **Issue :** #43 · **Remplace en partie :** ADR 0005 (emplacement du code)

## Contexte

- L'option a de D2 fait jouer iOS avec le SDK Nearby Connections en Swift (issue #43). Ce SDK a
  les mêmes notions que celui d'Android : service, stratégie, poignée de main avec code, octets,
  fichiers, progression des transferts.
- Toute la logique du transport Android (contrat de l'ADR 0003, en-têtes de photo, filtre des
  photos de l'issue #22, diagnostics, rappels ignorés après `disconnect()`) est dans
  `NearbySessionTransport`, qui ne parle qu'à l'interface `NearbyClient` (ADR 0005). Rien dans
  cette logique ne dépend d'Android, sauf trois détails : `ConcurrentHashMap`, `java.io.File` et
  `InputStream`.
- La réécrire en Swift, c'est deux transports à garder identiques, dont un sans la soixantaine de tests qui
  protègent le premier.

## Décision

La logique passe dans `shared/src/commonMain/.../transport/nearby/`, et chaque app ne garde que
sa traduction un pour un du SDK :

- **`NearbyClient`, `NearbyListener`, `NearbySessionTransport`, `MediaPayloadAssembler`** :
  dans `shared/`, sans API de plateforme. `NEARBY_SERVICE_ID` et `DEFAULT_NEARBY_STRATEGY` y sont
  donc les mêmes pour les deux apps, condition pour qu'elles se trouvent.
- **Concurrence** : un verrou réentrant (`ReentrantLock` de Java sur la JVM et Android,
  `NSRecursiveLock` sur iOS) remplace les `ConcurrentHashMap`. Il garde toute la tenue des
  comptes d'un rappel, plus sûr que des opérations atomiques une par une. Il doit être réentrant :
  le faux Nearby rappelle le transport depuis l'appel lui-même.
- **Fichiers reçus** : `MediaPayloadAssembler` garde la logique (en-tête et fichier dans les deux
  ordres, nom d'attente, noms échappés) et passe par l'interface `ReceivedMediaFiles` pour copier,
  vérifier l'image, renommer, supprimer et lister. Android l'implémente avec `DirectoryMediaFiles`
  (un dossier du cache privé) ; iOS l'implémentera sur `FileManager`. `IncomingFile` ne sait plus
  que se fermer : c'est le `ReceivedMediaFiles` de chaque app qui lit les octets de son SDK
  (`StreamIncomingFile` sur Android).
- **Tests** : `FakeNearbyRadio`, les tests du transport, la suite de contrat et la partie
  simulée passent dans `shared/src/commonTest`, avec `InMemoryMediaFiles` pour les fichiers. Ils
  tournent donc sur la JVM, sur l'hôte Android et sur le simulateur iOS (CI macOS).

## Conséquences

- Un correctif du transport vaut pour les deux apps, et ses tests tournent sur les deux.
- L'adaptateur Swift `NearbyConnectionsClient` (`iosApp/iosApp/Transport/`) traduit le
  `ConnectionManager` du SDK en `NearbyClient`, sans logique de jeu ; `iosNearbySessionTransport`
  (`shared/src/iosMain`) l'assemble avec `FileManagerMediaFiles`. Le SDK n'a pas de version publiée :
  il est fixé à un commit, ses dépendances aussi (`Package.resolved`), et la CI n'en prend pas
  d'autre. Supports radio et limites : [rapport du SDK iOS](../tests/rapport-sdk-nearby-ios.md).
- Le transport TCP + mDNS de l'option c (#44) pourra suivre le même découpage s'il est retenu.
- `androidApp/build.gradle.kts` compile encore le dossier `contract/` de `shared` pour les tests
  Android, alors que plus aucun test Android ne l'utilise : à retirer dans une PR qui touche ce
  fichier (sensible).

## Options écartées

- **Réécrire le transport en Swift** : deux logiques à tenir identiques, et la version iOS sans
  ses tests.
- **Dépendance `atomicfu`** pour les verrous : une dépendance de plus pour deux classes ; le
  verrou fait 20 lignes.
