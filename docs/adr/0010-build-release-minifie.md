# ADR 0010 — Build release minifié et vérifications à chaque build

**Statut :** Proposée (10 déc. 2026) · **Issue :** #82

## Contexte

L'audit (§2) demande une CI qui teste le build release avec R8. Jusqu'ici, le build release n'était
pas minifié. Deux conséquences :

- le faux transport de `shared/` (`com.randompic.transport.fake`) était dans l'APK release, alors
  que seul le build debug s'en sert (ADR 0003) ;
- rien ne remarquait une permission ajoutée par une bibliothèque au manifeste fusionné. C'est arrivé
  avec LiteRT, qui ajoute `FOREGROUND_SERVICE` (PR 129).

## Décision

- Le build release est minifié par R8 (`isMinifyEnabled`, `isShrinkResources`, règles
  `proguard-android-optimize.txt`). `proguard-rules.pro` reste vide tant qu'aucun échec ne demande
  de règle : les bibliothèques apportent les leurs (kotlinx.serialization, Nearby, LiteRT).
- La tâche `verifyReleaseBuild` tourne avec chaque `assembleRelease`, donc dans la CI de chaque PR,
  sans émulateur ni étape de CI de plus. Elle vérifie deux choses :
  - les permissions du manifeste fusionné sont exactement celles de
    `androidApp/release-permissions.txt` (nom et `maxSdkVersion`) ;
  - la table de correspondance de R8 (`mapping.txt`, qui liste chaque classe de l'APK sous son nom
    d'origine) ne contient aucune classe du faux transport ni des parties simulées.
- Un écart fait échouer le build avec la liste des problèmes. Le rapport est écrit dans
  `androidApp/build/reports/release-checks.txt`.

## Conséquences

- Ajouter une permission, ou une bibliothèque qui en ajoute une, oblige à modifier
  `release-permissions.txt` dans la même PR. Le manifeste est sensible : la PR attend le porteur du
  projet.
- Le code de release est désormais obfusqué. Un plantage remonté par un bug report donnera des noms
  de classes raccourcis : il faudra garder `mapping.txt` de chaque version publiée (à prévoir avec la
  release, M5).
- R8 peut casser à l'exécution ce que la compilation ne voit pas (réflexion, sérialisation). Le type
  de build `minified` est le build release (même code, mêmes règles R8) signé avec la clé de debug,
  pour que les émulateurs de la CI puissent l'installer. Chaque nuit, après les tests instrumentés,
  `scripts/smoke-test-minified.sh` l'installe, le lance et échoue si l'appli plante, s'arrête ou
  n'est pas au premier plan au bout de 10 s. Il n'est jamais publié.
- Les tests instrumentés restent sur le build debug par défaut. `-PandroidTestBuildType=minified`
  les compile contre le build `minified`, et chaque nuit `ProtocolVectorsOnDeviceTest` y rejoue les
  vecteurs du protocole : décodage et réencodage à l'octet près, refus des vecteurs rejetés. Le test
  des parties simulées, qui dépend du code de debug, est rangé dans `src/androidTestDebug/`.
- Le test APK est lié au mapping R8 de l'appli. R8 avait intégré et supprimé `encode`/`decode` de
  `ProtocolCodec`, que le test appelle. `proguard-minified-tests.pro`, propre au type `minified`
  et absent du release, garde ces deux points d'entrée. Les sérialiseurs qu'ils atteignent restent
  traités comme en release. Les autres tests instrumentés ne tournent pas sur le build minifié :
  le code qu'ils appellent peut avoir disparu de l'appli.
- Le test APK n'embarque pas les bibliothèques que l'appli contient déjà (androidx.tracing,
  bibliothèque standard de Kotlin) : il appelle la copie de l'appli, d'où R8 a retiré ce qu'elle
  n'utilise pas. Le lanceur de tests (androidx.test) y plantait au démarrage, sans trace dans le
  journal de CI. `proguard-minified-tests.pro` garde aussi les quelques méthodes qu'appellent le
  lanceur et `ProtocolVectorsOnDeviceTest`, et `scripts/check-minified-test-references.py` les
  vérifie avant l'émulateur, en lisant le bytecode des deux APK.
