# Scripts du repo

Scripts appelés par les workflows de `.github/workflows/`. La logique vit ici, testée, et non dans
le YAML.

| Script | Workflow | Rôle |
|---|---|---|
| `merge_gate.py` | `merge.yml` | Trie les PR vers `dev` : squash-merge, `needs-human` avec un commentaire, ou attente (issue #7, décision D6) |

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
| Tout est vert | Squash-merge |

Test affaibli : fichier de test supprimé ou sorti des sources de test, fonction de test supprimée,
`@Ignore`, `@Disabled`, `XCTSkip`, `.disabled(…)` ou skip Python ajouté, au moins 3 lignes
d'assertion retirées de plus qu'ajoutées dans les tests, vecteur de protocole existant modifié, ou
diff d'un fichier source trop gros pour être lu.

Le workflow de merge ne se déclenche qu'à la fin des workflows listés sous `workflow_run` dans
`merge.yml` (aujourd'hui `CI`, `Script tests` et `Secret scan`). Un nouveau workflow de checks doit
y être ajouté, sinon sa fin ne relance pas le tri.
