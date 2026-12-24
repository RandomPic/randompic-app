# ADR 0016 — Signalement de bug dans les deux apps

- Statut : Adoptée
- Date : 23 décembre 2026
- Voir aussi : [D4](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D4-bug-reports.md), [bug-reporting](https://github.com/RandomPic/randompic-spec/blob/main/docs/product/bug-reporting.md), issues #11 (modèle), #38 (relais) et #53 (écrans), ADR 0014 (contrôleur partagé)

## Contexte

D4 garde les bug reports envoyés par internet : le joueur écrit, relit, envoie. Le modèle, le journal
d'événements et le relais existaient déjà ; il manquait l'écran, l'envoi et la reprise hors
connexion. Le prototype les avait sur Android seulement. Le relais n'est pas déployé : l'app doit
pouvoir sortir sans lui.

## Décision

- **Un contrôleur partagé** (`BugReportController`, `shared/`, package `com.randompic.app`), comme
  pour le jeu (ADR 0014) : rédaction, aperçu, envoi, reprise au lancement. Chaque app fournit
  l'écran, le contexte de l'appareil (`DeviceContextProvider`), l'envoi (`ReportSink`) et le fichier
  du rapport en attente (`PendingReportStore`).
- **Le texte affiché est le texte envoyé.** `ReportSink.send` reçoit ce texte, pas un objet à
  sérialiser à nouveau. Le prototype reconstruisait le rapport à l'envoi : le journal avait pu
  changer entre l'aperçu et l'envoi. Le rapport est donc mis en page pour être lu, et c'est cette
  version qui part et qui attend sur le téléphone.
- **Gardé avant d'être envoyé.** Le rapport est écrit dans l'espace privé de l'app, puis envoyé, puis
  effacé une fois la réponse du relais reçue. Une app fermée pendant l'envoi ne le perd pas. En
  contrepartie, un rapport reçu par le relais dont la réponse s'est perdue peut arriver deux fois.
- **Seul le code 201 veut dire « envoyé ».** Une page de connexion Wi-Fi répond 200 ou redirige :
  le rapport est alors gardé, comme sans réseau.
- **L'adresse et la clé du relais arrivent à la compilation**, jamais dans le repo : propriétés Gradle
  sur Android, réglages de compilation Xcode sur iOS. Sans elles, l'app n'a pas de contrôleur et ne
  montre pas le bouton. L'adresse est un simple nom d'hôte : toujours en https, toujours `/report`.
- **Entrée depuis l'accueil**, à côté des licences : il n'y a pas d'écran de réglages, et un joueur
  signale un problème après la partie. Le journal vit autant que l'app, pas que la partie.
- **Android** : envoi par `HttpURLConnection`, sans dépendance de plus ni redirection suivie, avec un
  `User-Agent` neutre (celui d'Android nomme le modèle et la version du téléphone). La permission
  `INTERNET` entre dans la version release.
- **iOS** : envoi par `URLSession` en session éphémère, sans redirection suivie. `User-Agent` et
  `Accept-Language` sont neutres : ceux d'iOS disent sa version et les langues du joueur.
  `PrivacyInfo.xcprivacy` déclare à Apple pourquoi l'app lit l'espace libre (le rapport, raison
  7D9E.1) et ses propres réglages (CA92.1).
- **Contexte de l'appareil pour les deux plateformes** (demandé par D4) : `platform` et `osVersion`
  s'ajoutent ; `apiLevel` et `playServicesAvailable` n'existent que sur Android et sont absents d'un
  rapport iOS. `schemaVersion` reste à 1 : aucun rapport n'a jamais été envoyé.
- **Description limitée à 4 000 caractères.** Le relais l'écrit deux fois dans l'issue, dont GitHub
  limite le texte à 65 536 caractères. Un texte trop long ne passerait jamais, et serait renvoyé à
  chaque lancement.

## Conséquences

- Les règles se testent une fois, sur la JVM, pour Android et sur le simulateur iOS.
- La clé se lit dans l'app installée. Elle freine les robots, elle n'authentifie personne (spec §8) :
  la protection vient des limites du relais et du repo privé de tri.
- Le journal gagne le début et la fin de chaque partie, et `classifier_unavailable`, qui remplace
  `mlkit_unavailable` du prototype (le modèle est embarqué depuis #36). `media_filter_run` et
  `permission_result` restent sans émetteur : l'état des autorisations est déjà dans chaque rapport.
