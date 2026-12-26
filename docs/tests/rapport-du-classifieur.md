# Rapport du classifieur sur le corpus de test

Issue #79. Le modèle embarqué (décision D1, issue #36) écarte les documents et les écrans quand le
joueur le demande. Ce rapport mesure ce qu'il trouve sur le corpus de `testdata/photos` (issue #77),
pour choisir les seuils sur des chiffres et vérifier que le modèle ne plante pas (constat B1 de
l'audit).

## Ce que contient le rapport

- Pour chaque photo : la catégorie du corpus, ce qu'on attend (`document`, `screen` ou rien), le
  score de chaque catégorie (somme des scores de ses étiquettes ImageNet), les trois premières
  étiquettes, la durée, et l'erreur s'il y en a une.
- Pour chaque catégorie et chaque seuil de 0,1 à 0,9 : photos trouvées, justes, attendues,
  précision et rappel.

« Documents » couvre les catégories `document`, `receipt` et `whiteboard` du corpus ; « écrans »
couvre `screenshot`. Une photo qui n'a pas pu être classée compte comme « rien trouvé », comme à
l'import, qui la garde.

Aucune étiquette n'entre dans les diagnostics : le code du classifieur n'a pas accès au journal de
diagnostics, et le paquet `diagnostics` ne connaît ni les catégories ni les analyses.

## Sur un émulateur ou un téléphone : la référence

Le test instrumenté `ClassifierCorpusReportTest` passe tout le corpus dans le vrai code de l'appli.
Il échoue si une photo que le téléphone sait décoder n'est pas classée. Le HEIC ne se décode qu'à
partir d'Android 9 : avant, ces photos sont gardées sans tri, et le test l'accepte. Un plantage
natif du modèle arrête le test, et c'est la réponse à la question B1. Le rapport passe par logcat.
Après le test, la tâche Gradle `printClassifierReport` l'écrit dans
`androidApp/build/reports/classifier/<appareil>.md` et `.json`, et l'imprime dans le journal entre
`BEGIN-CLASSIFIER-REPORT` et `END-CLASSIFIER-REPORT`.

- **CI, émulateurs x86_64 (API 26 et 35)** : le test tourne avec les autres tests instrumentés,
  chaque nuit après un merge sur `dev`, ou à la demande en lançant le workflow `CI` à la main sur
  une branche. Le rapport est dans le journal du job « Emulator tests ».
- **Émulateur ARM64 sur un Mac Apple Silicon** : démarrer un émulateur Android 14 ou plus, puis :

  ```
  ./gradlew :androidApp:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class=com.randompic.android.media.ClassifierCorpusReportTest
  ```

  Le rapport arrive dans `androidApp/build/reports/classifier/`.
- **Firebase Test Lab** (crée un projet Firebase : c'est au porteur du projet de le décider) :

  ```
  ./gradlew :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest
  gcloud firebase test android run --type instrumentation \
    --app androidApp/build/outputs/apk/debug/androidApp-debug.apk \
    --test androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk \
    --test-targets "class com.randompic.android.media.ClassifierCorpusReportTest" \
    --device model=<modèle ARM64>,version=<API>
  ```

  Le rapport est dans le logcat des résultats : les lignes `ClassifierReport: md …` forment le
  Markdown.

## Sur un ordinateur : pour essayer d'autres photos

`scripts/classifier-report-desktop.py` passe le même modèle sur un dossier de photos, en quelques
secondes, sans téléphone et sans aucun appel réseau. Il redimensionne avec Pillow, pas avec
Android : ses chiffres sont proches de ceux de l'appli, pas identiques. Il sert surtout à essayer
de vraies photos, rangées dans des sous-dossiers `document/`, `screen/` et `keep/`.

## Premiers chiffres (ordinateur, 10 déc. 2026)

Obtenus avec le script sur ordinateur (Linux x86_64, LiteRT pour Python). **Le corpus est dessiné par un script** : les paysages y sont des aplats de couleur, que
le modèle prend parfois pour des écrans. Sur de vraies photos, les erreurs ne seront pas les mêmes.

| Seuil | Documents : précision | Documents : rappel | Écrans : précision | Écrans : rappel |
|---|---|---|---|---|
| 0,2 | 90 % | 95 % | 55 % | 100 % |
| 0,3 (actuel) | 95 % | 90 % | 61 % | 100 % |
| 0,4 | 93 % | 70 % | 69 % | 100 % |
| 0,5 | 100 % | 35 % | 79 % | 100 % |
| 0,7 | 100 % | 20 % | 100 % | 100 % |

- Les 11 captures d'écran ont toutes un score d'écran d'au moins 0,9.
- À 0,3, 7 photos qui ne sont pas des écrans sont prises pour des écrans : 3 paysages dessinés
  (0,49 à 0,63), 1 peinture, 2 documents et 1 tableau blanc.
- 18 des 20 documents, tickets et tableaux blancs passent 0,3. Les deux manqués : un document à
  0,27, et un tableau blanc que le modèle prend pour une horloge.
- Environ 7 ms par photo sur ce processeur.

## Sur les émulateurs x86_64 de la CI (10 déc. 2026)

Le test instrumenté passe sur les émulateurs API 26 et 35, et le modèle n'a planté sur aucun des
deux (question B1). Sur API 26, les 2 photos HEIC ne se décodent pas et sont gardées, comme prévu.
Les chiffres sont très proches de ceux de l'ordinateur :

| Seuil | Documents : précision | Documents : rappel | Écrans : précision | Écrans : rappel |
|---|---|---|---|---|
| 0,2 | 90 % | 95 % | 50 à 52 % | 100 % |
| 0,3 (actuel) | 94 % | 85 % | 58 % | 100 % |
| 0,4 | 100 % | 60 à 65 % | 65 % | 100 % |
| 0,5 | 100 % | 35 % | 73 % | 100 % |
| 0,7 | 100 % | 10 % | 100 % | 100 % |

Durée par photo : médiane 21 ms sur API 26, 258 ms sur API 35 (jusqu'à 5 s pour la première, qui
charge le modèle). Reste à mesurer sur ARM64 (Mac ou Firebase Test Lab) et sur de vrais téléphones.

**Seuils proposés**, à confirmer sur de vraies photos :

- **Écrans : 0,7 au lieu de 0,3.** Aucune capture n'est perdue, et les fausses détections
  disparaissent du corpus. Une photo écartée à tort coûte plus cher qu'une capture gardée, qui ne
  coûte qu'une manche.
- **Documents : garder 0,3.** Au-dessus, le rappel s'effondre.

Le seuil n'est pas changé dans cette PR. Changer un seuil change la `version` du classifieur, donc
la galerie sera réanalysée une fois.

## Sur iOS : Vision (26 déc. 2026)

Issue #228. Sur une capture de la CI, des documents du corpus apparaissaient dans la revue des photos
alors que le filtre « documents » était actif. Mesuré sur une machine macOS 26.7 de la CI, avec la
même requête que l'app (révision 1, miniature de 360 px, seuil de 0,5) sur les 83 images du corpus :

| Où tourne Vision | Documents et écrans écartés (sur 31) | Autres photos écartées à tort (sur 52) |
|---|---|---|
| Mac | 26 | 0 |
| Simulateur d'iPhone, sur le même Mac | 0 | 0 |

**La cause est le simulateur, pas l'app.** Vision y répond sans erreur, mais une lettre et un chat y
reçoivent les mêmes notes faibles. Forcer le calcul sur le processeur, agrandir la miniature ou
prendre la révision 2 n'y change rien. Le tri d'iOS se vérifie donc sur un Mac ou sur un iPhone,
jamais sur le simulateur.

Le seuil, sur le corpus et sur 40 vraies photos de Wikimedia Commons (10 de documents, 30 autres :
portraits, foules, gâteaux, chiens, plages, enseignes, t-shirts) :

| Seuil | Corpus : écartés (sur 31) | Corpus : à tort (sur 52) | Vraies photos : documents écartés (sur 10) | Vraies photos : à tort (sur 30) |
|---|---|---|---|---|
| 0,5 (actuel) | 26 | 0 | 7 | 0 |
| 0,3 | 30 | 1 (un selfie dessiné) | 8 | 2 (un verre décoré de texte, un t-shirt imprimé) |

**Seuil gardé à 0,5** : l'échantillon est petit, et baisser le seuil échange quelques documents de
moins contre des photos de soirée écartées à tort. Le joueur peut de toute façon retirer un document
pendant la revue. À reprendre avec les erreurs notées sur un vrai iPhone (#46, étape 10).

Les réponses de Vision sur le corpus sont enregistrées dans `testdata/vision/mac-answers.json` et
rejouées par `VisionCorpusTest`. Pour les refaire, sur un Mac :

```
swift scripts/vision-report.swift testdata/photos > testdata/vision/mac-answers.json
```
