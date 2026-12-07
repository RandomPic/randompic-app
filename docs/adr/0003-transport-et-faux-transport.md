# ADR 0003 — Interface de transport et faux transport en mémoire

**Statut :** Acceptée (6 déc. 2026) · **Décisions source :**
[D3 — Partage du code](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D3-partage-du-code.md),
[D2 — Jeu croisé](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D2-jeu-croise-ios-android.md) (ouverte)
· **Issue :** #13

## Contexte

- D3 place l'interface du transport dans `shared/` et son implémentation radio dans chaque appli.
  Le transport iOS, et peut-être celui d'Android, dépendent de D2, qui reste ouverte jusqu'au
  checkpoint 2.
- La radio ne se teste ni sur émulateur ni sur simulateur (audit §6). Sans faux transport, le
  multijoueur ne se teste que sur de vrais téléphones.
- Les contrôleurs de session (#14, #15), les simulations de parties (#16) et le mode « joueurs
  simulés » de l'appli debug (#19) reposent sur ce faux transport.

## Décision

**Interface** (`com.randompic.transport`) : celle du prototype (`SessionTransport`,
`TransportEvent`, `PendingConnection`), sans type Android ni Nearby, avec trois précisions :

- `events` a un seul collecteur, le contrôleur de session, et un événement émis avant la collecte
  est gardé. Le prototype utilisait un `SharedFlow` qui perdait les événements émis sans abonné.
- `Failure` porte une `TransportOperation` (énumération) et, quand c'est le cas, l'endpoint et le
  `mediaId` concernés, au lieu de deux chaînes. Un contrôleur peut ainsi réagir à « la photo m1 de
  ce joueur n'est pas arrivée ».
- `disconnect()` arrête aussi la publicité et la découverte (le prototype les arrêtait toujours
  juste avant) et ne produit aucun événement sur l'appareil qui l'appelle ; les pairs reçoivent
  `Disconnected`.

La confirmation par code à 4 chiffres reste dans l'interface : aucune connexion avant que les deux
côtés aient accepté.

**Faux transport** (`com.randompic.transport.fake`) : `FakeNetwork` crée des appareils
(`FakeTransport`) qui se découvrent, se connectent et échangent messages et fichiers en mémoire.

- **Temps** : celui des coroutines du scope donné. Sous `runTest`, il est virtuel : une simulation
  ne coûte rien en temps réel et, avec la même graine et les mêmes appels, donne toujours les mêmes
  événements aux mêmes instants. Les contrôleurs utiliseront la même horloge, donc pas de deuxième
  horloge à synchroniser.
- **Modèle**, jamais plus indulgent qu'une vraie radio : découverte et poignée de main immédiates ;
  messages en ordre sur chaque lien, après la latence ; fichiers à part (latence plus taille sur
  débit), donc un message peut doubler une photo ; coupure et départ brutaux, ce qui est en vol est
  perdu ; chaque message passe par `ProtocolCodec` dans les deux sens.
- **Pannes** : latence et débit par lien (`setConditions`), coupure d'un lien (`cut`), coupure au
  milieu du prochain transfert à une progression donnée (`cutDuringNextTransfer`).
- Le faux transport est dans `commonMain`, pas dans les tests, parce que l'appli debug en aura
  besoin (#19). Il n'est pas thread-safe : on l'appelle depuis le thread de son dispatcher.

## Conséquences

- #17 (Nearby) doit respecter ce contrat : événements gardés jusqu'à la collecte (canal non
  borné), `Failure` typée, pas d'acceptation automatique, et pas de `Disconnected` local après
  `disconnect()` (à filtrer si Nearby en produit un).
- iOS (M2) : une classe Swift implémente mal une interface Kotlin qui expose un `Flow`. Le
  transport iOS passera par un adaptateur Kotlin dans `iosMain` qui reçoit des rappels du code
  Swift et les transforme en `events`. À concevoir avec D2.
- #19 doit vérifier que le faux transport n'est pas dans le build release (R8 retire le code non
  utilisé).
- Tout fichier de `transport/` lance les émulateurs de la CI (filtre de `ci.yml`).

## Options écartées

- **Faux transport dans `commonTest`** : l'appli debug (#19) ne pourrait pas s'en servir.
- **Horloge virtuelle propre au faux transport** (file d'événements avancée à la main) : elle
  divergerait des minuteurs des contrôleurs, qui tournent sur les coroutines.
- **Pertes de messages aléatoires** : on suppose qu'une connexion établie livre ses messages ou
  tombe, comme un flux fiable. On simule donc la coupure, pas la perte isolée. À revoir si les
  tests sur vrais appareils montrent le contraire.
