# Politique de sécurité

*English summary below.*

## Signaler une faille

Si tu penses avoir trouvé une faille de sécurité dans RandomPic, **n'ouvre pas d'issue publique**.
Signale-la en privé avec le formulaire de GitHub :

**[Signaler une vulnérabilité](https://github.com/RandomPic/randompic-app/security/advisories/new)**

(onglet *Security* du repo, puis *Report a vulnerability*). Seul le porteur du projet voit le
signalement. Décris si possible :

- ce qui est touché (fichier, écran, message réseau) et la version ou le commit ;
- comment reproduire le problème, pas à pas ;
- ce qu'un attaquant pourrait obtenir.

Le projet est maintenu par une seule personne : chaque signalement est lu, mais sans délai de
réponse garanti.

## Périmètre

Dans le périmètre :

- les applications Android et iOS (`androidApp/`, `iosApp/`) ;
- le code partagé (`shared/`), en particulier le protocole entre téléphones : un joueur ou un
  appareil de la pièce qui lit les photos des autres, triche sur les votes ou fait planter la
  partie ;
- le relais des bug reports (`tools/report-worker/`) ;
- toute donnée qui quitterait le téléphone sans que le joueur l'ait envoyée lui-même.

Hors périmètre :

- les bugs sans impact de sécurité : passe par une issue ou par le bouton de bug report de l'app ;
- les failles des services de GitHub, Google, Apple ou Cloudflare eux-mêmes : signale-les à
  l'éditeur concerné.

## English summary

Please do not open a public issue for a security problem. Report it privately through GitHub's
[private vulnerability reporting](https://github.com/RandomPic/randompic-app/security/advisories/new)
form. In scope: the Android and iOS apps, the shared code and the phone-to-phone protocol, the bug
report relay, and any data leaving the phone without the player's own action. This is a one-person
project: every report is read, with no guaranteed response time.
