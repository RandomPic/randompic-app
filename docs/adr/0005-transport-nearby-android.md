# ADR 0005 — Transport Nearby Connections sur Android, testable sans téléphone

**Statut :** Acceptée (8 déc. 2026), code déplacé dans `shared/` par l'[ADR 0012](0012-transport-nearby-partage.md) · **Décisions source :**
[D2 — Jeu croisé](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D2-jeu-croise-ios-android.md) (ouverte),
[D3 — Partage du code](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D3-partage-du-code.md)
· **Issue :** #17 · **Complète :** ADR 0003

## Contexte

- `NearbySessionTransport` du prototype appelait directement `ConnectionsClient` et `Payload`, des
  classes des Google Play services qu'on ne peut pas construire dans un test JVM. Il n'était donc
  testé que sur appareil, et la radio ne marche ni sur émulateur ni entre deux émulateurs (backlog
  du prototype : `STATUS_RADIO_ERROR`).
- Le porteur du projet ne testera sur vrais téléphones qu'en fin de projet : tout ce qui peut être
  vérifié avant doit l'être sur la JVM.

## Décision

Le transport est coupé en deux, dans `androidApp/.../transport/` :

- **`NearbyClient`** : l'interface des appels Nearby utilisés, en types Kotlin simples (pas de
  `Payload`). Ses rappels passent par `NearbyListener`.
- **`GmsNearbyClient`** : sa seule implémentation réelle, une traduction un pour un vers les Play
  services, sans logique. Elle est vérifiée par les tests instrumentés (permissions, lecture des
  photos, paramètres acceptés par Nearby).
- **`NearbySessionTransport`** : toute la logique (contrat de l'ADR 0003, poignée de main,
  en-têtes de photo, diagnostics, filtrage des rappels après `disconnect()`). Elle ne dépend que de
  `NearbyClient` et se teste sur la JVM.

En test, `FakeNearbyRadio` (`androidApp/src/test`) simule Nearby d'après sa documentation :
découverte par service et stratégie, même code à 4 chiffres des deux côtés, connexion après les
deux acceptations, fichiers annoncés puis terminés, option « le fichier double son en-tête »,
échec de transfert, et `stopAllEndpoints` qui rappelle aussi l'appareil local. Une partie
complète entre les vrais contrôleurs de `shared/` y tourne (`NearbyPartySimulationTest`).

`MediaPayloadAssembler` ne dépend plus d'un `Context` : il reçoit son dossier et la fonction qui
donne l'URI d'un fichier.

## Conséquences

- Une erreur de logique du transport se voit dans `:androidApp:testDebugUnitTest`, en quelques
  secondes, sans émulateur.
- Ce que la simulation ne prouve pas : le comportement réel de la radio (débits, coupures,
  rappels réels de Nearby). C'est l'objet de l'essai entre émulateurs (#80) et des tests sur
  appareils.
- La suite de contrat des transports (#74) pourra tourner aussi sur `NearbySessionTransport` +
  `FakeNearbyRadio`.
- Le transport iOS (M2, selon D2) peut suivre le même découpage.

## Options écartées

- **Mocker les classes Play services** (Mockito, Robolectric) : on testerait des appels, pas un
  comportement, et Robolectric n'est pas encore en place (#75).
- **Tout tester sur émulateur** : lent, coûteux en minutes de CI, et la radio n'y marche pas.
