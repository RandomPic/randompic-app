# Scripts du repo

Scripts appelés par les workflows de `.github/workflows/`. La logique vit ici, testée, et non dans
le YAML.

| Script | Workflow | Rôle |
|---|---|---|
| `merge_gate.py` | `merge.yml` | Trie les PR vers `dev` : squash-merge, `needs-human` avec un commentaire, ou attente (issue #7, décision D6) |
| `merge_audit.py` | `audit.yml` | Signale dans une issue `needs-human` les commits arrivés sur `dev` ou `main` hors du circuit des PR (issue #8, décision D6) |

## Tests

Depuis la racine du repo :

```
python3 -m unittest discover -s .github/scripts -v
```

Le workflow `Script tests` (`scripts.yml`) les lance sur chaque PR qui touche ce dossier,
`.github/sensitive-paths.txt` ou `CLAUDE.md`. Un test vérifie que la liste des chemins sensibles de
`CLAUDE.md` est identique à `.github/sensitive-paths.txt`.

## Conventions

- Python 3, bibliothèque standard seulement : aucun `pip install` dans les workflows, aucune
  dépendance à suivre.
- Un fichier `test_<script>.py` à côté de chaque script, avec `unittest`. Les appels à l'API GitHub
  passent par un objet qu'on remplace par un faux dans les tests.
- Un workflow qui a des droits d'écriture lance le script de la branche par défaut et ne lance
  jamais de code venu d'une PR.

## Règles de `merge_gate.py`

Une PR vers `dev` est mergée en squash seulement si elle est ouverte, pas en brouillon, ouverte
depuis une branche de ce repo, sans label `needs-human` ni `blocked`, sans fichier sensible, sans
test affaibli, et si tous les checks de son dernier commit sont verts, `ci-ok` compris. Le merge
est fait au commit vérifié : si un commit arrive entre-temps, GitHub refuse le merge.

| Situation | Action |
|---|---|
| Fermée, en brouillon, base autre que `dev`, label `needs-human` ou `blocked` | Rien |
| Fichier sensible, test affaibli, fork, liste de fichiers incomplète | Label `needs-human` et un commentaire qui liste les raisons |
| CI en cours ou rouge | Rien : la correction se fait dans la PR, et la fin de la CI suivante relance le tri |
| Tout est vert | Squash-merge, puis fermeture des issues citées par `Fixes`, `Closes` ou `Resolves #N` dans la description, et retrait de leur label `in-progress` |

Test affaibli : fichier de test supprimé ou sorti des sources de test, fonction de test supprimée,
`@Ignore`, `@Disabled`, `XCTSkip`, `.disabled(…)` ou skip Python ajouté, au moins 3 lignes
d'assertion retirées de plus qu'ajoutées dans les tests, vecteur de protocole existant modifié, ou
diff d'un fichier source trop gros pour être lu.

Un merge fait avec le jeton du workflow ne ferme pas les issues citées par un mot-clé de fermeture
(constaté sur les PR 66 et 95, issue #71) : le script les ferme lui-même, une fois le merge réussi.
Les références à un autre repo sont ignorées. Si la fermeture échoue, le merge reste fait et le
résumé du job le signale.

Le workflow de merge ne se déclenche qu'à la fin des workflows listés sous `workflow_run` dans
`merge.yml` (aujourd'hui `CI`, `Script tests` et `Secret scan`). Un nouveau workflow de checks doit
y être ajouté, sinon sa fin ne relance pas le tri.

## Règles de `merge_audit.py`

L'audit lit la ligne des premiers parents de `dev` et de `main` : chaque PR mergée y ajoute un seul
commit, son commit de merge (le merge par rebase est désactivé). Les commits d'une PR mergée avec un
commit de merge arrivent par le second parent et sont couverts par ce commit.

| Branche | Chaque commit doit être le commit de merge d'une PR vers cette branche, mergée par |
|---|---|
| `dev` | le workflow de merge (`github-actions[bot]`) ou `AntoinePEREDERII` |
| `main` | `AntoinePEREDERII` seulement |

Sont aussi signalés : un push forcé sur l'une des deux branches, et un audit incomplet (plus de
200 commits sans trouver le dernier commit audité). Le commit initial du repo est accepté
(`ACCEPTED_COMMITS`).

Le workflow `Merge audit` (`audit.yml`) tourne à chaque push sur `dev` ou `main` et chaque jour à
05:23 UTC ; les merges du workflow de merge, poussés avec le token du workflow, ne déclenchent pas
`push` et sont audités par le passage quotidien. Chaque passage reprend où le précédent s'est
arrêté : il pose le statut de commit `merge-audit/<branche>` sur la tête de la branche (vert sans
écart, rouge sinon), et le suivant remonte jusqu'au dernier commit qui le porte.

Les écarts vont dans une seule issue ouverte (label `needs-human`) : un nouvel écart s'y ajoute en
commentaire, un écart déjà listé n'est pas répété. Une fois l'issue fermée, le prochain écart en
ouvre une nouvelle.

Essai à blanc sur le vrai repo, sans rien modifier :

```
GITHUB_TOKEN=<token> GITHUB_REPOSITORY=RandomPic/randompic-app DRY_RUN=true python3 .github/scripts/merge_audit.py
```

Limite (D6) : qui peut pousser sur `dev` peut aussi modifier ou supprimer ce workflow. L'audit
signale un écart, il ne l'empêche pas.
