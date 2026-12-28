# ADR 0017 : revenir dans une partie après une coupure

**Statut :** Acceptée (28 déc. 2026) · **Issue :** #236

## Contexte

- La spec (§8) demande un délai de grâce quand une connexion tombe pendant une manche, sans que
  l'absent bloque le résultat. Le code retirait le joueur tout de suite.
- Un joueur revenu pendant la partie n'était ni accepté ni refusé : bloqué sur « Connexion… », il
  comptait pourtant à moitié (ses votes et ses photos entraient dans la partie).

## Décision

- **La place attend 2 minutes** (`DEFAULT_COME_BACK_MS`) : le temps de lire le message, de
  retrouver l'hôte et de comparer le code. Le joueur garde son score et son vote déjà envoyé. La
  partie n'attend ni son vote ni ses photos, et son prénom n'est pas proposé. Passé ce délai, ou au
  retour au salon, il quitte la partie.
- **Le retour suit le chemin d'une connexion normale**, avec l'identifiant aléatoire que l'appareil
  garde (`Player.id`) : l'hôte compare le code et accepte, comme la première fois.
- **Seuls les joueurs de la partie rentrent.** Les autres reçoivent `Bye("Game in progress")` et un
  message qui dit d'attendre le salon.
- **Les photos reviennent si le téléphone les a encore.** L'invité garde ses copies préparées et leurs
  identifiants pendant ces 2 minutes, puis les efface. À son retour il renvoie le même manifeste : les
  photos retrouvées rejoignent le tirage, les autres le quittent. Aucune photo nouvelle n'entre en
  cours de partie.
- **Quitter exprès n'est pas une coupure** : l'invité envoie `Bye` avant de fermer, et sa place part
  tout de suite. Si ce message se perd, l'hôte attend le délai, sans gêner la partie.
- **Le protocole ne change pas.** Qui est absent reste chez l'hôte : `awayPlayerIds` et
  `photosAwayPlayerIds` ne sont jamais envoyés (`@Transient`, et vidés par `viewFor`).

## Conséquences

- Une photo dont le propriétaire vient de partir est jouée jusqu'au bout si l'hôte l'a déjà ; sa
  manche n'est sautée que si l'hôte ne l'a pas.
- Tant que l'hôte n'a pas vu la coupure, le même identifiant depuis une autre connexion reste refusé :
  personne ne peut prendre la place d'un joueur présent.
- Si le système a tué l'appli de l'invité, il retrouve sa place et son score, mais pas ses photos.
- Rien ne survit à l'arrêt de l'hôte.
