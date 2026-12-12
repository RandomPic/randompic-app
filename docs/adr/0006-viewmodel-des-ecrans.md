# ADR 0006 — ViewModel des écrans de jeu

**Statut :** Acceptée (8 déc. 2026) · **Décision source :**
[D3 — Partage du code](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D3-partage-du-code.md)
· **Issue :** #18

> Depuis l'ADR 0014 (#47), le corps de `GameViewModel` vit dans `shared/` (`GameController`), pour
> les écrans iOS ; `GameViewModel` n'en est plus qu'une enveloppe.

## Contexte

- Le `MainViewModel` du prototype contenait toute la logique de session ; elle vit désormais dans
  `HostSessionController` et `ClientSessionController` (ADR 0004).
- L'issue #18 demande un ViewModel mince, sans logique de jeu, testé avec de faux contrôleurs.

## Décision

- **Interfaces dans `shared/`** : `HostSession` et `ClientSession` (package
  `com.randompic.session`) décrivent ce que les écrans demandent aux contrôleurs, qui les
  implémentent. Le ViewModel Android ne voit que ces interfaces ; l'écran iOS (M2) pourra faire de
  même.
- **`GameViewModel`** (`androidApp`, package `com.randompic.android.game`) : un seul ViewModel pour
  tous les écrans. Il crée la session hôte ou invitée par une `SessionFactory`, relaie chaque action
  et transforme l'état du contrôleur en un `GameUiState` unique. Il ne contient ni règle de jeu ni
  message réseau.
- **Une session à la fois** : héberger, chercher une partie ou quitter ferme la session en cours.
  Quand la session invitée se termine (hôte perdu, hôte parti), le ViewModel la lâche et garde la
  raison pour l'afficher ; la recherche suivante crée un nouveau contrôleur, comme le veut ADR 0004.
- **Un transport pour toute la vie du ViewModel** : `NearbySessionFactory` crée le transport Nearby
  à la première session et le réutilise ; il est libéré quand le ViewModel est détruit.
- **Erreurs typées** : `GameError` enveloppe `HostError` ou `ClientError` ; les écrans les
  traduisent en texte.
- **Import provisoire (M0)** : `PickedPhotos` donne un identifiant aléatoire à chaque photo choisie
  dans le sélecteur système, une seule fois par photo. L'import de D1 le remplace en M1.
- **Pas de framework d'injection** : les dépendances sont passées au constructeur ; Hilt, utilisé
  par le prototype, n'apporte rien pour un seul ViewModel.

## Conséquences

- `GameViewModelTest` vérifie le relais et le rendu avec de faux contrôleurs, sur la JVM.
- `GameViewModelPartyTest` joue une partie complète entre deux ViewModels, avec les vrais
  contrôleurs sur le faux réseau de `shared/`.
- Les menus de modes lisent `GameViewModel.availableModes` (`GameModePresets.beta`, sans Speed,
  décision D7).
