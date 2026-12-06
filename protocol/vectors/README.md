# Vecteurs de test du protocole

Ces fichiers fixent, octet pour octet, ce que les téléphones s'envoient. Les tests de `shared/` les
rejouent, et chaque appli les rejouera aussi (décision D3, [ADR 0002](../../docs/adr/0002-vecteurs-du-protocole.md)).
Si un vecteur ne passe plus, c'est que le format réseau a changé : Android et iOS ne se
comprendraient plus.

## Messages acceptés : `protocol/vectors/*.json`

Un fichier par message, au moins un par type de `NetMessage`. Le nom du fichier est celui de
l'entrée de `ProtocolVectorCatalog` (`shared/src/commonTest/kotlin/com/randompic/protocol/`).

| Champ | Contenu |
|---|---|
| `description` | Ce que le vecteur fixe. |
| `expected` | Le message attendu, en objet JSON lisible (la clé `t` donne son type). |
| `wire` | Le texte exact envoyé : l'enveloppe `{"protocolVersion":…,"message":…}`. Les octets sont son encodage UTF-8. |
| `wireBase64` | Les mêmes octets en base64 : c'est la référence pour comparer octet pour octet, sans dépendre de la façon dont un langage compare les chaînes Unicode. |

Ce que vérifie `ProtocolVectorsTest` :

- chaque fichier se décode en l'objet du catalogue, puis se réencode en exactement les mêmes octets ;
- `expected`, `wire` et `wireBase64` disent la même chose ;
- le catalogue et les fichiers correspondent un pour un ;
- chaque type de `NetMessage` a un vecteur, et chaque sous-type scellé transporté (score, contrainte
  d'import, structure, révélation) apparaît dans au moins un vecteur.

## Messages rejetés : `protocol/vectors/rejected/*.json`

Des entrées que le décodeur doit écarter (`decode` renvoie `null`) : autre version, version absente,
type inconnu, champ manquant ou mal typé, UTF-8 invalide, message tronqué, etc. Champs :
`description`, `wireBase64`, et `wire` quand les octets sont du texte valide.

Sauf ceux dont le nom commence par `version_`, ils portent la version courante : chacun doit être
rejeté pour la raison que dit son nom, pas pour sa version.

## Faire évoluer le protocole

1. Tout changement de `NetMessage`, d'`Envelope` ou d'un type qu'ils transportent incrémente
   `PROTOCOL_VERSION`, dans la même PR que la mise à jour des vecteurs.
2. Ne modifie jamais un vecteur existant pour faire passer un test sans changer `PROTOCOL_VERSION`.
3. Pour régénérer un vecteur, lance `./gradlew :shared:jvmTest` : quand un fichier diffère du
   catalogue, le message d'échec de `theCatalogAndTheFilesMatchOneToOne` donne son contenu attendu.
4. Après une montée de version, mets aussi à jour la version écrite dans `rejected/`.
5. Un nouveau type de message ou un nouveau sous-type ajoute une entrée au catalogue et son fichier.
