# Rapport : le SDK Nearby Connections sur iOS (issue #43)

Vérifié le 11 décembre 2026 dans le code source du SDK, sans appareil. Tout ce qui touche à la radio
reste à confirmer au checkpoint 2, sur un iPhone et un téléphone Android.

Ce rapport alimente l'option a de la décision D2 (jeu croisé iOS / Android), qui reste **Ouverte** :
il ne la tranche pas.

## Version du SDK

- Dépôt : [google/nearby](https://github.com/google/nearby), produit Swift Package Manager
  `NearbyConnections`.
- **Aucune version publiée.** Le seul tag est `v0.0.1-ios`, ancien. L'app fixe donc un commit de
  `main` : `ab274aefceba1e9b35253ad9edeeb07ec46e9554` (11 décembre 2026), dans
  `iosApp/iosApp.xcodeproj/project.pbxproj` et `Package.resolved`. `scripts/test-ios.sh` construit
  avec `-onlyUsePackageVersionsFromResolvedFile` : rien ne change sans une PR.
- Dépendances du paquet ([`Package.swift`](https://github.com/google/nearby/blob/ab274aefceba1e9b35253ad9edeeb07ec46e9554/Package.swift#L41-L50)) :
  - `bourdakos1/abseil-cpp-SwiftPM`, branche `jan-lts` (commit `ecabd65`). **Ce dépôt appartient à
    un compte personnel, pas à Google** : c'est un risque de chaîne d'approvisionnement. Le commit est
    fixé dans `Package.resolved`, mais une mise à jour du SDK devra relire ce dépôt.
  - `firebase/boringssl-SwiftPM`, de 0.7.1 à 0.8 (0.7.2 fixé).
  - Sous-modules de Nearby compilés dans l'app : UKEY2, Protocol Buffers, JSON for Modern C++,
    MurmurHash3. Licences : [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md).
- Le paquet se compile avec `NO_WEBRTC` et `GITHUB_BUILD`
  ([`Package.swift` L550-L584](https://github.com/google/nearby/blob/ab274aefceba1e9b35253ad9edeeb07ec46e9554/Package.swift#L550-L584)).

## Supports radio disponibles

La source ancienne citée dans l'issue (« Wi-Fi LAN seulement ») n'est plus exacte. D'après
[`internal/platform/implementation/apple/platform.mm`](https://github.com/google/nearby/blob/ab274aefceba1e9b35253ad9edeeb07ec46e9554/internal/platform/implementation/apple/platform.mm#L151-L201)
et l'énumération Swift
[`Medium.swift`](https://github.com/google/nearby/blob/ab274aefceba1e9b35253ad9edeeb07ec46e9554/connections/swift/NearbyConnections/Sources/Medium.swift) :

| Support | Sur iOS | Utile entre iPhone et Android ? |
|---|---|---|
| BLE | Oui | Oui : découverte, et petit débit |
| Wi-Fi LAN (Bonjour sur le même réseau Wi-Fi) | Oui | Oui : le seul chemin rapide pour les photos |
| AWDL | Oui | Non : propre à Apple, entre iPhone seulement |
| Point d'accès Wi-Fi | Oui, avec une autorisation (entitlement) que l'app n'a pas | Pas utilisé |
| Bluetooth classique | Non (`nullptr`) | — |
| Wi-Fi Direct | Non (`nullptr`) | — |
| Wi-Fi Aware | Non dans la version GitHub (`GITHUB_BUILD`) | — |
| WebRTC | Non compilé (`NO_WEBRTC`) | — |

L'app demande BLE et Wi-Fi LAN (`NearbyConnectionsClient.mediums`, vérifié par un XCTest). WebRTC
est exclu exprès : il passe par des serveurs de Google, et seul le bug report peut quitter le
téléphone (`PRIVACY.md`).

**Conséquence pour une partie mixte** : sans Wi-Fi Direct ni Bluetooth classique côté iPhone, un
Android et un iPhone se parlent en BLE, puis passent en Wi-Fi LAN s'ils sont sur le même réseau
Wi-Fi. Sans Wi-Fi commun, les photos passeraient en BLE, très lentement. À mesurer au checkpoint 2.

## Limites connues

1. **Le code de vérification n'a pas le même format.** Le SDK iOS donne `authentication_token` :
   5 caractères tirés du jeton UKEY2 en base64 majuscule
   ([`encryption_runner.cc` L45-L52](https://github.com/google/nearby/blob/ab274aefceba1e9b35253ad9edeeb07ec46e9554/connections/implementation/encryption_runner.cc#L45-L52),
   repris tel quel par
   [`GNCCoreAdapter.mm`](https://github.com/google/nearby/blob/ab274aefceba1e9b35253ad9edeeb07ec46e9554/connections/swift/NearbyCoreAdapter/Sources/GNCCoreAdapter.mm#L150)).
   L'app Android affiche `ConnectionInfo.getAuthenticationDigits()` : 4 chiffres. Les deux
   téléphones d'une partie mixte afficheraient donc **deux codes différents** pour la même
   connexion. Piste : côté Android, afficher le jeton court (`getAuthenticationToken()`, déprécié
   mais présent) pour une partie mixte. Non corrigé ici : à décider avec D2 et à vérifier au
   checkpoint 2.
2. **Pas d'équivalent de `stopAllEndpoints`.** L'adaptateur arrête la publicité et la découverte,
   refuse les poignées de main en attente, puis se déconnecte de chaque pair connu.
3. **Les fichiers reçus arrivent dans un dossier choisi par le SDK.** L'adaptateur les donne au
   transport partagé, qui les copie dans le dossier de l'app (`FileManagerMediaFiles`).
4. **Le nom du service Bonjour est dérivé du `serviceId`** : `_` + les 6 premiers octets du SHA-256
   de `com.randompic.session` en hexadécimal majuscule, soit `_7DD5D6E00316._tcp`. iOS exige de le
   déclarer dans `NSBonjourServices` (`iosApp/iosApp/Info.plist`) ; changer `NEARBY_SERVICE_ID`
   oblige à le recalculer.
5. **Autorisations iOS** : Bluetooth (`NSBluetoothAlwaysUsageDescription`) et réseau local
   (`NSLocalNetworkUsageDescription`). Le premier lancement affiche les deux demandes.
6. **Données envoyées** : aucun appel `NSURLSession` ni HTTP dans l'implémentation Apple du SDK
   (recherche dans `internal/platform/implementation/apple/` et `connections/swift/`). À confirmer
   au checkpoint 2 avec un proxy ou le rapport de confidentialité de l'app.

## Ce qui est testé sans appareil

- La logique du transport (`NearbySessionTransport`, `MediaPayloadAssembler`) est commune et testée
  dans `shared/` sur la JVM, Android et le simulateur iOS.
- `FileManagerMediaFilesTest` (simulateur iOS) : copie, renommage, suppression, détection des images.
- `NearbyConnectionsClientTests` (XCTest) : stratégie, supports radio, noms en UTF-8, états des
  transferts, noms des erreurs, ouverture des photos, création du transport partagé.

## Ce qui attend le checkpoint 2

- Une partie entre deux iPhone, puis entre un iPhone et un Android, en Wi-Fi commun puis sans.
- Le code affiché sur chaque téléphone (limite 1).
- Le débit des photos en Wi-Fi LAN et en BLE.
- Les deux demandes d'autorisation au premier lancement, et un refus.
