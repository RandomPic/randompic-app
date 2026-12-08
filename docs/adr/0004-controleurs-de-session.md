# ADR 0004 — Contrôleurs de session

**Statut :** Acceptée (8 déc. 2026) · **Décision source :**
[D3 — Partage du code](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D3-partage-du-code.md)
· **Issues :** #14 (hôte), #15 (client)

## Contexte

- Dans le prototype, `MainViewModel` (≈ 500 lignes, Android) fait tout : autorité de l'hôte,
  relais des photos, minuteur, identité, import (audit §3.5). Rien de cela n'est testable sans
  téléphone, ni réutilisable sur iOS.
- D3 met la logique de session dans `shared/`. ADR 0003 donne l'interface de transport et le faux
  transport sur lesquels la tester.

## Décision

La logique de session est découpée en deux classes de `commonMain`, package
`com.randompic.session` : `HostSessionController` (#14) et `ClientSessionController` (#15). Le
ViewModel Android et l'écran iOS ne font plus que relayer les actions de l'utilisateur et afficher
l'état.

Pour le contrôleur hôte :

- **Dépendances injectées** : le `SessionTransport`, un `CoroutineScope` (celui du ViewModel dans
  l'appli), le joueur local (`LocalPlayer`), l'horloge, le `Random` et le `DiagnosticLog`. Le
  moteur est construit à l'intérieur avec la même horloge et le même `Random`.
- **Horloge** : une fonction `() -> Long` en millisecondes « murales », comme le prototype, parce
  que les clients comparent `Round.startedAt` à leur propre horloge (faille S3, corrigée en M1).
  En test, c'est le temps virtuel du scope, celui du faux transport : une seule horloge.
- **État** : un seul `StateFlow<HostSessionState>` (session, connexions en attente, URI de la
  photo du round, erreur). Un `StateFlow` se lit depuis Swift ; l'adaptateur iOS viendra en M2.
- **Erreurs** : un type `HostError` et non du texte ; chaque appli écrit le message dans sa langue.
- **Fil d'exécution** : aucune synchronisation. Tout passe par le dispatcher du scope (le thread
  principal), comme le faux transport.
- **Cycle de vie** : `start()` lance la collecte des événements et la publicité, `close()` termine
  la session pour tous et efface les photos reçues. Un contrôleur sert une seule session.

Le comportement est celui du prototype, failles comprises (S1 à S4, B4) : chacune est corrigée par
son issue de M1, avec un test qui la démontre.

Pour le contrôleur client (#15), mêmes choix : mêmes dépendances (sans moteur, `Random` ni
diagnostics : le client ne calcule rien), un `StateFlow<ClientSessionState>`, un type
`ClientError`, et `start()` puis `leave()`. L'état porte une **phase** (`IDLE`, `DISCOVERING`,
`CONNECTING`, `JOINED`, `ENDED`) au lieu du couple `role` / `discovering` du prototype. Le client
n'accepte les messages et la connexion que de l'hôte qu'il a demandé. Une fois la session finie
(départ, hôte perdu ou `Bye`), le contrôleur ne fait plus rien : l'appli en crée un neuf, sur le
même transport, pour rejoindre à nouveau.

## Conséquences

- Les simulations de parties (#16) et le mode « joueurs simulés » de l'appli debug (#19) pilotent
  ces contrôleurs sur le faux transport.
- Écart voulu avec le prototype : l'hôte garde **une liste** de connexions en attente (le
  prototype n'en gardait qu'une, la dernière écrasait les précédentes et rendait impossible
  d'accepter deux invités arrivés en même temps). Le texte d'un `Bye` reçu d'un invité n'est plus
  affiché : c'est du texte venu d'un autre téléphone.
- Écarts voulus côté client, tous testés :
  - les photos importées avant la connexion sont annoncées à l'hôte juste après le `Hello` ; le
    prototype les perdait sans rien dire ;
  - l'erreur qui met fin à la session (hôte perdu, `Bye`) reste affichée ; le prototype l'effaçait
    aussitôt en remettant l'état à zéro ;
  - le texte d'un `Bye` de l'hôte n'est pas affiché : seul le refus d'identifiant est reconnu
    (`PlayerIdRejected`), le reste devient `HostEndedSession` ;
  - une poignée de main qui échoue (hôte parti, plus visible) ramène à `IDLE` au lieu de laisser
    l'écran d'attente ouvert.
- Rejoindre ne marche qu'au salon : le moteur n'ajoute un joueur qu'en `LOBBY`, comme le
  prototype. Un joueur qui revient en pleine partie reste connecté sans être joueur ; la reprise en
  cours de partie est la reconnexion de M4 (spec §4).
- Le faux transport peut renvoyer une photo reçue depuis son URI locale, comme un vrai appareil
  depuis un fichier : c'est ce que fait l'hôte quand il relaie.
