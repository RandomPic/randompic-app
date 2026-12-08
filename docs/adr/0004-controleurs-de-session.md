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

## Conséquences

- Les simulations de parties (#16) et le mode « joueurs simulés » de l'appli debug (#19) pilotent
  ces contrôleurs sur le faux transport.
- Écart voulu avec le prototype : l'hôte garde **une liste** de connexions en attente (le
  prototype n'en gardait qu'une, la dernière écrasait les précédentes et rendait impossible
  d'accepter deux invités arrivés en même temps). Le texte d'un `Bye` reçu d'un invité n'est plus
  affiché : c'est du texte venu d'un autre téléphone.
- Le faux transport peut renvoyer une photo reçue depuis son URI locale, comme un vrai appareil
  depuis un fichier : c'est ce que fait l'hôte quand il relaie.
