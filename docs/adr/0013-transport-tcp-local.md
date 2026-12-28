# ADR 0013 — Transport TCP + mDNS sur le réseau local (essai, option c de D2)

- Statut : Acceptée avec D2 (option c, adoptée le 12 déc. 2026, à confirmer au checkpoint 2) ; essai de l'issue #44, durci par #172
- Date : 11 décembre 2026
- Voir aussi : [D2](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D2-jeu-croise-ios-android.md), ADR 0003 (contrat des transports), ADR 0012 (transport Nearby partagé)

## Contexte

L'option c de D2 remplace Nearby par un transport maison : TCP sur le Wi-Fi local (ou le partage
de connexion de l'hôte), découverte mDNS (NSD sur Android, Bonjour sur iOS). L'issue #44 demande
un essai sur les deux plateformes, avec chiffrement et code de confirmation, pour que D2 se
tranche sur des faits.

## Décision

- **Un `NearbyClient` de plus, pas un transport de plus.** `TcpNearbyClient` (`shared/`,
  `com.randompic.transport.tcp`) implémente l'interface `NearbyClient` de l'ADR 0012. Le
  `NearbySessionTransport` partagé tourne dessus sans changement : mêmes messages, même liaison
  photo / identifiant, mêmes filtres et limites. Seuls changent la « radio » et la découverte.
- **Ce que fournit chaque plateforme** (`LanPlatform`) : un serveur TCP, les connexions sortantes,
  la publication et la recherche mDNS, la lecture d'une photo locale et l'écriture d'une photo
  reçue. Les primitives cryptographiques viennent aussi de la plateforme (`SessionCrypto`) : le JDK
  sur Android et la JVM (`JdkSessionCrypto`), CryptoKit sur iOS. Aucune n'est écrite à la main,
  sauf HKDF côté JDK, qui n'en a pas : il est assemblé sur le HMAC du JDK (RFC 5869) et vérifié sur
  le vecteur de test de la RFC.
- **Liaison chiffrée** (`SecureLink`) : échange ECDH éphémère sur P-384, avec engagement (l'initiateur
  envoie d'abord le hash de sa clé, la révèle en dernier), comme la comparaison numérique du
  Bluetooth. Un intermédiaire n'a donc qu'une chance sur 10 000 de faire afficher le même code des
  deux côtés, pour une tentative (voir « Relecture de sécurité » : sans limite, un intermédiaire
  pourrait multiplier les tentatives contre l'hôte). Du secret et du hash de tout l'échange sortent une clé AES-256-GCM par sens (HKDF-SHA-256)
  et le code à 4 chiffres. Chaque trame est numérotée dans son sens : une trame modifiée, rejouée,
  réordonnée ou venue d'une autre connexion ferme la liaison. Trames de 64 Kio au plus.
  - P-384 plutôt que X25519 : X25519 n'existe sur Android qu'à partir de l'API 33 (minimum de
    l'app : 26). ML-KEM n'existe pas sur Android.
- **Messages dans la liaison** : un octet de type, puis accepter, refuser, des octets, ou une photo
  en morceaux (début avec sa taille, morceaux, fin, confirmation du destinataire, annulation par
  l'un ou l'autre). Un seul écrivain par pair garde l'ordre des envois : l'en-tête d'une photo
  précède toujours la photo. Une photo ne réussit chez l'expéditeur qu'une fois confirmée : des
  octets écrits dans une socket peuvent ne jamais être lus.
- **Un pair muet est parti.** Un téléphone hors de portée ou qui perd le Wi-Fi ne ferme rien : sans
  trafic, TCP laisse l'autre côté attendre indéfiniment. Une fois connecté, chaque côté envoie un
  « ping » toutes les 5 s et coupe le pair après 3 pings sans rien recevoir, soit 20 s au plus. Tout
  message reçu compte, y compris un morceau de photo.
- **Quitter** : l'écrivain envoie ce qui est en file, annule les photos en cours plutôt que de les
  finir, puis ferme ; un pair qui ne lit plus est coupé après 2 s.
- **Tests** : la suite de contrat de l'ADR 0003 tourne sur ce client, avec la vraie cryptographie du
  JDK et un réseau local en mémoire (`TcpContractTest`, `InMemoryLan`). La suite a gagné un
  `close()` de la salle, pour arrêter les boucles de lecture des connexions encore ouvertes.

## Conséquences

- Les adaptateurs restent minces : NSD et sockets sur Android, Network.framework et CryptoKit
  sur iOS (`LanNetwork`, `CryptoKitSessionCrypto`, branchés par `iosTcpSessionTransport`). Swift ne
  peut pas implémenter les fonctions `suspend` de Kotlin : l'interface vue de Swift passe par des
  rappels, et les octets par `Data` (copie en bloc, pas octet par octet).
- **Test croisé** : `scripts/test-ios.sh` lance un pair JVM (`LanPeer`, sockets Java et
  cryptographie du JDK, celle d'Android) ; un XCTest du simulateur le rejoint en TCP, compare le
  code des deux côtés, échange un message et une photo dans chaque sens. Les runners macOS Apple
  Silicon de GitHub n'ont pas de virtualisation imbriquée, donc pas d'émulateur Android : le pair
  JVM tient le rôle d'Android, et l'adaptateur Android se teste à part sur émulateur Linux.
- **Android** : `AndroidLanPlatform` (NSD, `ServerSocket`/`Socket`), branché par
  `lanSessionTransport`. Le code JDK commun à la JVM et à Android (`JdkSessionCrypto`,
  `SocketByteLink`) vit dans le source set intermédiaire `jvmAndAndroidMain` de `shared/`. Les
  sockets demandent la permission `INTERNET`, même vers le réseau local : elle n'était déclarée que
  dans le manifeste debug ; l'issue #53 la déclare aussi en release, pour le bug report (ADR 0016).
  Le test instrumenté `AndroidLanTransportTest` fait jouer deux transports du même
  émulateur (sockets, cryptographie d'Android, découverte NSD).
- **Essais** (#231) : dans les builds debug, un interrupteur de l'écran d'accueil fait passer les
  vraies parties par ce transport (`SwitchingSessionFactory`, choix lu au début de chaque partie). Les
  builds release restent sur Nearby jusqu'à #51.
- Une photo reçue est gardée en mémoire jusqu'à sa fin (15 Mo au plus, `MAX_MEDIA_BYTES`) : assez
  pour l'essai, à revoir si l'option c est retenue.
- Une photo en cours retarde les messages suivants vers le même pair (une seule connexion par pair).
- Le Wi-Fi ou un partage de connexion est obligatoire : c'est la limite connue de l'option c.
- Google Play encadre la permission « réseau local » (`ACCESS_LOCAL_NETWORK`) au 25 août 2027 : à
  revérifier si l'option c est retenue (voir D2). Android 17 l'impose aux apps qui ciblent l'API
  37 ; une adresse obtenue par la résolution NSD en reste dispensée, c'est pourquoi la connexion à
  un téléphone trouvé passe toujours par cette résolution.

## Options écartées

- **TLS** avec certificats auto-signés : il faudrait quand même un code comparé par les joueurs pour
  authentifier le pair, et TLS ne s'expose pas de la même façon sur les trois plateformes.
- **Noise ou une bibliothèque de protocole** : une dépendance de plus à justifier pour quelques
  dizaines de lignes qui ne font qu'enchaîner les primitives de la plateforme.
- **Un `SessionTransport` TCP séparé** : il aurait fallu réécrire et retester la liaison des photos,
  les filtres et les limites déjà dans `NearbySessionTransport`.

## Relecture de sécurité (13 déc. 2026, issue #172)

D2 demandait de relire la poignée de main avant la beta. Cette relecture a été faite par le même
outil que celui qui a écrit le protocole : elle n'est pas indépendante, et une relecture externe
reste souhaitable avant une publication large.

**Ce qui tient** : les primitives (P-384, HKDF-SHA-256, AES-256-GCM) viennent des plateformes ; une
clé et un compteur de nonce par sens, et des clés neuves à chaque poignée de main ; l'engagement est
vérifié ; la transcription, avec ses longueurs, lie l'engagement, les deux clés, les deux noms et la
version ; aucune donnée de jeu ne passe avant que les deux joueurs acceptent.

**Corrigé par #172** :
- **Codes tirés à répétition.** L'engagement ne protège qu'une tentative. L'hôte répondait à autant
  de poignées de main qu'on voulait, sans action d'un joueur. Un intermédiaire qui connaît le code
  du joueur trompé pouvait donc couper chaque tentative au code différent, jusqu'à ce que l'hôte
  affiche le bon (environ 10 000 tentatives, quelques minutes). Il n'avait même pas besoin d'aller
  au bout : il connaît le code dès qu'il a la clé de l'hôte, et pouvait aussi « refuser » lui-même
  la demande au lieu de partir.
  Désormais, les connexions entrantes partagent un **budget de 8 tentatives** :
  - une connexion prend une tentative en arrivant ;
  - elle la rend si elle se termine avant que l'hôte envoie sa clé (autre protocole, connexion
    muette), ou quand l'hôte répond à sa demande ;
  - elle la garde si elle se termine sans réponse de l'hôte une fois sa clé partie, qu'elle soit
    retirée, refusée par son auteur ou perdue ;
  - les tentatives gardées reviennent une par minute, ou toutes à la fois quand l'hôte répond à une
    demande ;
  - sans tentative libre, une nouvelle connexion est fermée tout de suite.

  Le budget plafonne aussi les connexions non acceptées à 8 à la fois.
- **Délai** : une poignée de main dispose de 10 s, des deux côtés. Passé ce délai, la connexion est
  fermée, ce qui débloque aussi une lecture de socket en cours. Avant elle, la connexion TCP a son
  propre délai de 10 s sur chaque plateforme (sur Android, plus 10 s pour la résolution NSD).
  Seul le test croisé iPhone/JVM de la CI macOS donne 120 s : sur ces runners chargés, sa poignée
  de main a pris de 14 à 64 s (six runs verts du 13 déc. 2026), alors que le test entre deux
  transports du même simulateur se fait en 1 à 2 s, photo comprise. Les 10 s restent à confirmer
  sur de vrais téléphones : l'écran « Network test » du checkpoint 2 affiche le temps de connexion.
- Le joueur ferme sa connexion quand sa poignée de main échoue.
- iOS vide au lancement du transport le dossier des photos en cours de réception, comme Android.

**Le prix du budget** : un appareil du réseau qui l'épuise sans cesse empêche les joueurs de
rejoindre (ils voient une connexion qui échoue), comme pourrait le faire quiconque brouille le
Wi-Fi. Héberger une nouvelle partie repart d'un budget plein. Quand #51 branchera ce transport dans
le jeu, l'hôte devra voir que des connexions sont refusées.

**Longueur du code** : 4 chiffres, avec le budget (choix du porteur du projet, 13 déc. 2026). Un
attaquant patient garde environ 2 % de chances sur une soirée de 3 heures, contre environ 0,02 % à 6
chiffres.

**Reste ouvert** :
- **Prénoms en clair** dans les deux premières trames, comme dans l'annonce mDNS de l'hôte. C'est à
  dire dans PRIVACY.md avec #51.
