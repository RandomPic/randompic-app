# ADR 0001 — Kotlin Multiplatform avec interfaces natives

**Statut :** Acceptée (6 déc. 2026) · **Décision source :**
[D3 — Partage du code entre Android et iOS](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D3-partage-du-code.md)

Cette ADR traduit D3 dans le code de ce repo. D3 fait foi : en cas d'écart, c'est elle qui
l'emporte, et l'écart se signale.

## Contexte

- RandomPic sort sur Android et iOS, avec des parties où les deux se mélangent.
- Le moteur de jeu et le protocole réseau doivent être strictement identiques des deux côtés, sinon
  le jeu croisé casse sans qu'aucun test ne le voie.
- Dans le prototype, le modèle (`core-model`) et le moteur (`core-game`) sont déjà en Kotlin pur.

## Décision

Un module Kotlin Multiplatform `shared/` porte toute la logique, écrite une fois. Chaque appli garde
une interface native.

| Partie | Où | Langage |
|---|---|---|
| Modèle, moteur, modes, protocole, contrôleurs de session hôte et client, diagnostics, faux transport | `shared/` | Kotlin |
| Écrans, accès aux photos, classification d'images, transport radio | `androidApp/` | Kotlin, Compose |
| Écrans, accès aux photos, classification d'images, transport radio | `iosApp/` | Swift, SwiftUI |

- Les services de plateforme (transport, source de médias, filtres, envoi de bug reports) sont des
  interfaces déclarées dans `shared/` et implémentées par chaque appli. `shared/` n'appelle aucune
  API de plateforme.
- Les vecteurs de `protocol/vectors/` sont rejoués par les tests de `shared/` et par ceux de chaque
  appli : c'est ce qui vérifie la compatibilité croisée.
- Cibles de `shared/` : JVM et Android dès M0 ; iOS en M2, car elles ne compilent que sur macOS.

## Conséquences

- Les tests de la logique et les simulations de parties tournent sur la JVM, donc dans le conteneur
  d'un agent et en CI Linux, sans émulateur.
- L'outillage KMP côté iOS (framework `shared`, intégration Xcode) est à mettre en place en M2.
- Un changement de protocole se fait en une seule PR, dans un seul repo.

## Options écartées

- **Deux applis natives** (Kotlin et Swift) : moteur et protocole écrits deux fois, risque de
  divergence.
- **Compose Multiplatform** pour l'interface : moins de code, mais interface iOS moins native.
