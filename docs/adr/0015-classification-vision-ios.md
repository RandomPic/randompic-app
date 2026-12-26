# ADR 0015 — Documents et écrans écartés avec Vision sur iOS

- Statut : Adoptée
- Date : 12 décembre 2026
- Voir aussi : [D1](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/D1-import-des-photos.md), issues #36 et #37 (Android), #49 (iOS), ADR 0009 (sélection des photos), ADR 0014 (contrôleur partagé)

## Contexte

D1 écarte à l'import les photos de documents et d'écrans, avec un modèle qui tourne sur le
téléphone et n'envoie rien. Sur Android, c'est un modèle ImageNet ouvert (MobileNet V2) embarqué
dans l'APK, lu par LiteRT (#36), dont les étiquettes deviennent des catégories dans `shared/`
(`ImageNetCategories`). D1 laisse le choix sur iOS : « Vision (Apple, sur l'appareil) ou le même
modèle embarqué ».

## Décision

- **Vision sur iOS** (`VNClassifyImageRequest`). Il est dans iOS : aucune dépendance, aucun modèle
  à embarquer, rien qui quitte l'iPhone. Le même modèle qu'Android demanderait un moteur
  d'inférence en plus (TensorFlow Lite pour iOS) ou une conversion en Core ML à maintenir.
- **Mêmes catégories que sur Android** : documents et écrans. Les réglages des filtres sont donc
  les mêmes sur les deux téléphones. La correspondance des étiquettes de Vision vers ces catégories
  vit dans `shared/` (`VisionCategories`), à côté de celle d'Android, et se teste sur la JVM.
  Vision connaît des étiquettes qu'ImageNet n'a pas : `receipt`, `whiteboard`, `passport`,
  `credit_card`… Elles comptent comme des documents. Sont laissées de côté exprès : `phone` (les
  selfies dans un miroir), `book`, `newspaper`, `magazine`, `map`, `sign` (des photos de gens ou de
  rues), `consumer_electronics` (n'importe quel objet électronique).
- **La meilleure étiquette décide.** Vision note chaque étiquette pour elle-même : une étiquette et
  son parent (`receipt` et `document`) ont toutes deux une note haute. Une catégorie est trouvée
  quand l'une de ses étiquettes atteint 0,5, et non quand leur somme l'atteint, comme sur Android où
  les notes sont des probabilités qui se partagent 1.
- **Révision figée** : la révision 1 de la requête, dont la liste d'étiquettes est connue. Une mise
  à jour d'iOS ne change donc pas ce qui est trouvé sans le savoir. La version du classifieur
  (`PhotoClassifier.version`) nomme la révision, le seuil et chaque étiquette : changer l'un d'eux
  fait analyser la photothèque à nouveau.
- **Le reste est partagé** : le tri dans le lobby, le cache des analyses et sa version, le repli
  quand le classifieur échoue (la photo est gardée, le joueur prévenu une fois) sont ceux du
  contrôleur partagé (ADR 0014). L'app iOS fournit Vision (`VisionPhotoClassifier`, une miniature de
  360 px, jamais téléchargée depuis iCloud) et le fichier du cache (`FileAnalysisStore`, dans
  Application Support, exclu des sauvegardes iCloud et sur ordinateur).

## Conséquences

- Le seuil de 0,5 est un point de départ, mesuré depuis sur un Mac (#228) : sur le corpus dessiné,
  26 documents et écrans sur 31 sont écartés, et aucune autre photo. Ces réponses de Vision sont
  enregistrées dans `testdata/vision/` et rejouées par `VisionCorpusTest`. Les chiffres et l'essai
  sur de vraies photos sont dans [le rapport](../tests/rapport-du-classifieur.md). Le seuil reste à
  vérifier au checkpoint sur iPhone, avec des photos de documents, d'écrans et de soirées.
- **Vision ne trie rien sur le simulateur** (#86, #228) : il répond sans erreur, mais ses notes
  n'ont aucun rapport avec la photo. Des documents apparaissent donc dans la revue sur le
  simulateur, sans message, alors que le filtre est actif. Les tests du simulateur vérifient les
  étiquettes (Vision les connaît toutes), la révision, la miniature, le cache et l'import avec des
  réponses écrites à la main.
- Android et iOS peuvent écarter des photos différentes d'une même scène : deux modèles différents.
  Le joueur ne voit que les siennes, et les catégories proposées sont les mêmes.
