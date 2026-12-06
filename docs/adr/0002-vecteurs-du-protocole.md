# ADR 0002 — Vecteurs de test du protocole

**Statut :** Acceptée (6 déc. 2026) · **Décision source :**
[D3 — Partage du code entre Android et iOS](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D3-partage-du-code.md)
· **Issue :** #12

## Contexte

- D3 demande que le protocole soit strictement identique sur Android et iOS, et que des vecteurs de
  test soient rejoués par `shared/` et par chaque appli.
- Le code du protocole est écrit une fois dans `shared/`, mais il tourne compilé pour la JVM,
  Android (avec R8) et iOS (Kotlin/Native). Seuls des octets fixés à l'avance prouvent que ces
  compilations produisent le même format.
- Le prototype testait l'aller-retour encode puis decode, ce qui ne voit pas un changement de
  format qui reste symétrique.

## Décision

- Les vecteurs sont des fichiers JSON dans `protocol/vectors/`, hors de `shared/`, pour que les
  tests des applis les lisent aussi. Le format est décrit dans
  [`protocol/vectors/README.md`](../../protocol/vectors/README.md).
- Chaque vecteur donne le message attendu en JSON lisible, le texte exact envoyé et ses octets en
  base64. La comparaison se fait sur les octets.
- Côté Kotlin, `ProtocolVectorCatalog` (tests de `shared/`) construit chaque message à la main ; le
  test compare les fichiers au catalogue et affiche le contenu attendu quand ils diffèrent.
- Des vecteurs `rejected/` fixent ce que le décodeur doit écarter.
- Le test échoue quand un type de message, ou un sous-type scellé transporté, n'a pas de vecteur.
- Le code commun n'a pas d'accès aux fichiers : chaque cible de test fournit
  `readProtocolVectorFiles` (`expect`/`actual`). Les cibles iOS devront le faire en M2.

Deux durcissements par rapport au prototype, sans changer le format d'un message valide : une
enveloppe sans `protocolVersion` est rejetée (le prototype la lisait comme la version courante), et
l'UTF-8 invalide est rejeté au lieu d'être remplacé par U+FFFD.

## Conséquences

- Tout changement de format casse un test tant que `PROTOCOL_VERSION` et les vecteurs ne sont pas
  mis à jour ensemble.
- Une montée de version change tous les vecteurs, puisque la version est dans chaque enveloppe.
- L'appli iOS (M2) et l'appli Android rejouent les mêmes fichiers dans leurs propres tests.

## Options écartées

- **Vecteurs écrits en Kotlin seulement** : les applis ne pourraient pas les relire.
- **Générer les fichiers pendant le build** : demande une tâche Gradle de plus, et un vecteur
  régénéré automatiquement ne protège plus de rien.
