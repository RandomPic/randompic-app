# ADR 0018 : ouvrir la manche quand la photo est partout

**Statut :** Acceptée (30 déc. 2026) · **Issue :** #241 · **Décision produit :** D9

## Contexte

- Le minuteur partait au tirage de la photo. Un téléphone lent perdait une partie de son temps de
  réponse, ce que le bonus de rapidité et le mode Éclair (10 s pour voter) rendraient injuste.
- D9 demande une manche qui commence quand la photo est sur tous les téléphones, un temps mesuré depuis
  l'affichage, et un hôte qui refuse un temps impossible (audit S3).

## Décision

- **Une manche est tirée fermée, puis ouverte** (`Round.isOpen`, `GameEvent.OpenRound`). Fermée, elle n'a
  ni échéance ni vote. À l'ouverture, `startedAt` et `deadlineAtMs` partent de maintenant.
- **Chaque invité dit à l'hôte qu'il a la photo** (`NetMessage.PhotoReady`, protocole 7), une fois par
  manche, le propriétaire compris. L'hôte ouvre dès que tous les joueurs présents l'ont dit et qu'il
  l'a lui-même.
- **L'attente est bornée.** L'hôte attend la photo de son propriétaire 15 s au plus, puis saute la manche
  (`DEFAULT_PHOTO_ARRIVAL_TIMEOUT_MS`, inchangé). Une fois qu'il l'a, il attend les autres 8 s au plus
  (`DEFAULT_PHOTO_SPREAD_TIMEOUT_MS`), puis ouvre. Un joueur parti ou coupé n'est plus attendu ; revenu
  pendant l'attente, il l'est de nouveau.
- **Personne n'apprend qui a déjà la photo** : le premier à l'avoir est son propriétaire (audit S2).
  L'hôte garde cette liste hors de `Session`, et tous les écrans montrent la même attente, même celui
  qui a déjà la photo.
- **Le téléphone qui vote mesure le temps**, depuis l'ouverture ou depuis l'arrivée de sa photo si elle
  vient après. **L'hôte ramène ce temps entre deux bornes** qu'il mesure lui-même : jamais plus que
  depuis l'ouverture, jamais moins que depuis l'affichage, moins 2 s pour le trajet des messages
  (`VOTE_TRAVEL_MS`). Le vote compte quand même : un réseau lent ne doit pas le faire perdre.

## Conséquences

- Une version 6 et une version 7 de l'app ne jouent pas ensemble.
- « La photo est là » veut dire reçue en entier, pas décodée : un fichier illisible n'empêche pas la
  manche de s'ouvrir, et ce téléphone garde son écran d'attente.
- Une appli modifiée peut encore gagner jusqu'à 2 s, ou annoncer sa photo en retard pour paraître lente :
  l'hôte ne peut pas distinguer ce cas d'un lien lent. Acceptable entre amis dans la même pièce.
- Les 8 s et les 2 s sont à régler après les essais sur de vrais téléphones.
