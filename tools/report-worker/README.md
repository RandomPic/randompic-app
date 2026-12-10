# Relais des bug reports (Cloudflare Worker)

Ce Worker reçoit les bug reports que les joueurs envoient depuis l'app et les publie comme issues
dans le repo privé de tri `randompic-triage` (décision D4, `docs/product/bug-reporting.md` de la
spec). Porté du prototype (`randompic-spec`, tag `legacy-v0`) par l'issue #38, avec deux
corrections :

- **Audit S7** : sans `APP_KEY` ou sans `GITHUB_TOKEN`, le Worker répond 500 à toute requête,
  avant toute comparaison. Le prototype comparait l'en-tête à `undefined` et laissait passer les
  requêtes sans clé.
- **Catégorie** : `category` doit être l'une des catégories du sélecteur de l'app (`HOSTING`,
  `JOINING`, `IMPORTING`, `VOTING`, `REVEAL`, `OTHER`), sinon 400. Elle sert au titre et au label de
  l'issue.

Le Worker ne lit que `schemaVersion` et `category` ; le reste du rapport est recopié tel quel dans
l'issue, re-sérialisé pour éviter toute injection Markdown. L'IP du client sert à la limite de débit
et n'est jamais écrite ni journalisée.

## Tests

```
cd tools/report-worker && node --test
```

Node 20 ou plus, sans dépendance. Le workflow `Report worker` les joue sur chaque PR qui touche ce
dossier.

## Déploiement (porteur du projet, au plus tôt en M4)

Rien ici ne contient de secret ni d'identifiant Cloudflare : `wrangler.toml` garde des valeurs à
remplacer au moment du déploiement, hors du repo.

1. Créer le repo privé `randompic-triage`.
2. Créer un token GitHub à grain fin limité à ce repo, avec le seul droit **Issues : lecture et
   écriture**.
3. Créer l'espace KV de limite de débit : `wrangler kv namespace create RATE_LIMIT`, puis reporter
   son `id` et `GITHUB_REPO` dans une copie locale de `wrangler.toml`.
4. Poser les secrets : `wrangler secret put GITHUB_TOKEN` et `wrangler secret put APP_KEY`. Aucun des
   deux ne doit jamais être committé.
5. Déployer : `wrangler deploy`.

## Coupure d'urgence

`INTAKE_ENABLED` différent de `"true"` (dans `wrangler.toml` ou le tableau de bord Cloudflare) : le
Worker répond 503 à tout rapport, sans rien traiter ni transmettre.
