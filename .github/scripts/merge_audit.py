#!/usr/bin/env python3
"""Merge audit (issue #8, decision D6).

The organisation is on the GitHub Free plan: nothing technically prevents a direct push to `dev`
or `main`. This script detects one after the fact. Every commit on the first-parent line of
`dev` must be the merge commit of a pull request towards `dev` merged by the merge workflow
(`github-actions[bot]`) or by the project owner. Every commit on the first-parent line of `main`
must be the merge commit of a pull request towards `main` merged by the project owner. The other
commits are listed in an issue labelled `needs-human`, or added to the audit issue already open.

Only the first-parent line is audited: the commits of a pull request merged with a merge commit
come in on the second parent, covered by that merge commit. Rebase merging is off in the
repository settings, so each merged pull request adds exactly one commit to that line.

Each run audits the commits added since the previous run: it ends by setting the commit status
`merge-audit/<branch>` on the head of the branch, and the next run walks back from the new head
to the last commit that carries that status, set by the workflow token. A run missed for a while
(CI quota spent, outage) therefore leaves no gap.

Only the standard library is used. The GitHub client is the one of merge_gate.py.

Environment: GITHUB_TOKEN, GITHUB_REPOSITORY, optional BRANCHES (comma-separated, default
`dev,main`), DRY_RUN=true, FORCED=true with BEFORE and AFTER (push that rewrote the branch),
GITHUB_API_URL, GITHUB_SERVER_URL, GITHUB_RUN_ID, GITHUB_STEP_SUMMARY.
"""

import os
import re
import sys
from dataclasses import dataclass, field

from merge_gate import GitHub as BaseGitHub
from merge_gate import GitHubError

MERGE_WORKFLOW = "github-actions[bot]"
PROJECT_OWNER = "AntoinePEREDERII"
# Who may merge the pull requests whose merge commits land on each audited branch.
ALLOWED_MERGERS = {
    "dev": (MERGE_WORKFLOW, PROJECT_OWNER),
    "main": (PROJECT_OWNER,),
}
# Commits made before any pull request could exist, checked by hand.
ACCEPTED_COMMITS = {
    "275e0dc1a7566ee7108947cde8488c0dfaf1c262": "commit initial, créé avec le repo (5 déc. 2026)",
}
STATUS_PREFIX = "merge-audit/"
# Beyond this many commits without finding the last audited one, the run stops and says so.
MAX_COMMITS = 200
NEEDS_HUMAN_LABEL = "needs-human"
ISSUE_LABELS = [NEEDS_HUMAN_LABEL, "area:security"]
ISSUE_MARKER = "<!-- randompic-merge-audit -->"
ISSUE_TITLE = "Audit des merges : commits arrivés sur dev ou main hors du circuit des PR"
KEY_MARKER = re.compile(r"<!-- merge-audit-key: (\S+) -->")


@dataclass
class Finding:
    key: str  # Stable identifier, so a finding is never listed twice in the audit issue.
    text: str


@dataclass
class AuditResult:
    findings: list = field(default_factory=list)
    new_findings: list = field(default_factory=list)
    issue: int = None
    audited: dict = field(default_factory=dict)  # branch -> number of commits audited


# --- Rules -----------------------------------------------------------------------------------


def merged_pull(sha, candidates):
    """The merged pull request among `candidates` whose merge commit is `sha`, or None."""
    for pr in candidates:
        if pr.get("merged_at") and pr.get("merge_commit_sha") == sha:
            return pr
    return None


def commit_reasons(sha, pr, branch):
    """Why commit `sha`, on the first-parent line of `branch`, breaks the rule ([] if it does
    not). `pr` is the merged pull request whose merge commit it is, with `merged_by`, or None."""
    if sha in ACCEPTED_COMMITS:
        return []
    if pr is None:
        return ["aucune PR mergée ne produit ce commit (push direct)"]
    reasons = []
    base = pr["base"]["ref"]
    if base != branch:
        reasons.append(f"PR #{pr['number']} mergée vers `{base}`, pas vers `{branch}`")
    merged_by = (pr.get("merged_by") or {}).get("login") or "inconnu"
    if merged_by not in ALLOWED_MERGERS[branch]:
        allowed = " ou ".join(f"`{login}`" for login in ALLOWED_MERGERS[branch])
        reasons.append(f"PR #{pr['number']} mergée par `{merged_by}` (attendu : {allowed})")
    return reasons


def is_audit_mark(statuses, branch):
    """True if one of `statuses` is the mark left by a previous run of the audit on `branch`."""
    return any(
        status.get("context") == STATUS_PREFIX + branch
        and (status.get("creator") or {}).get("login") == MERGE_WORKFLOW
        for status in statuses
    )


def unaudited_commits(github, branch, head, limit=MAX_COMMITS):
    """First-parent commits from `head` back to the last audited one (excluded), newest first,
    and whether the walk stopped at `limit` before finding it."""
    commits = []
    sha = head
    while sha:
        if is_audit_mark(github.list_statuses(sha), branch):
            return commits, False
        if len(commits) == limit:
            return commits, True
        commit = github.get_commit(sha)
        commits.append(commit)
        parents = commit.get("parents") or []
        sha = parents[0]["sha"] if parents else None
    return commits, False


# --- Text ------------------------------------------------------------------------------------


def inline_code(text, limit=80):
    """Text written by whoever made the commit, shown as inline code: no mention, link or
    markup, and no `<` or `>` that could forge a hidden key."""
    text = " ".join(text.split()).replace("`", "'").replace("<", "‹").replace(">", "›")
    if len(text) > limit:
        text = text[: limit - 1] + "…"
    return f"`{text or '…'}`"


def describe(commit, repo, server):
    sha = commit["sha"]
    title = (commit.get("message") or "").split("\n", 1)[0]
    author = (commit.get("author") or {}).get("name") or "?"
    return f"[`{sha[:7]}`]({server}/{repo}/commit/{sha}) {inline_code(title)} de {inline_code(author)}"


def render_findings(findings):
    return "\n".join(f"- {f.text} <!-- merge-audit-key: {f.key} -->" for f in findings)


def render_issue(findings):
    return "\n".join([
        ISSUE_MARKER,
        "L'audit des merges ([décision D6](https://github.com/RandomPic/randompic-spec/blob/main/"
        "docs/decisions/D6-organisation-github.md)) a trouvé des commits arrivés sur `dev` ou "
        "`main` sans passer par une PR mergée par le workflow de merge ou par le porteur du "
        "projet (`main` : par le porteur du projet seulement).",
        "",
        render_findings(findings),
        "",
        "Pour chaque commit : vérifier d'où il vient. S'il est légitime, le dire ici ; sinon, "
        "l'annuler par une PR. Fermer l'issue une fois tout vérifié. Les écarts trouvés tant "
        "qu'elle est ouverte s'ajoutent en commentaire.",
    ])


def render_comment(findings):
    return "Nouveaux écarts trouvés par l'audit des merges :\n\n" + render_findings(findings)


def known_keys(texts):
    """Keys of the findings already listed in the audit issue (body and comments)."""
    keys = set()
    for text in texts:
        keys.update(KEY_MARKER.findall(text or ""))
    return keys


# --- Audit -----------------------------------------------------------------------------------


def audit_branch(github, branch, head, default_branch, repo, server, forced=None):
    """(number of commits audited, findings) for `branch`, whose last commit is `head`."""
    commits, truncated = unaudited_commits(github, branch, head)
    findings = []
    merged_pulls = None
    for commit in commits:
        sha = commit["sha"]
        pr = None
        if sha not in ACCEPTED_COMMITS:
            # GitHub links a commit to its merged pull request only on the default branch.
            if branch == default_branch:
                candidates = github.pulls_for_commit(sha)
            else:
                if merged_pulls is None:
                    merged_pulls = github.list_merged_pulls(branch)
                candidates = merged_pulls
            pr = merged_pull(sha, candidates)
            if pr is not None:
                pr = github.get_pull(pr["number"])  # The list endpoints omit `merged_by`.
        reasons = commit_reasons(sha, pr, branch)
        if reasons:
            findings.append(Finding(
                f"{branch}:{sha}", f"`{branch}` : {describe(commit, repo, server)} : {' ; '.join(reasons)}"
            ))
    if truncated:
        findings.append(Finding(
            f"{branch}:limit:{head}",
            f"`{branch}` : audit incomplet, aucun commit déjà audité parmi les {MAX_COMMITS} "
            f"derniers avant `{head[:7]}` ; les commits plus anciens n'ont pas été vérifiés",
        ))
    if forced:
        before, after = forced
        findings.append(Finding(
            f"{branch}:forced:{before}..{after}",
            f"`{branch}` : push forcé, l'historique a été réécrit "
            f"([`{before[:7]}` → `{after[:7]}`]({server}/{repo}/compare/{before}...{after}))",
        ))
    return len(commits), findings


def find_open_issue(issues):
    for issue in issues:
        if (
            "pull_request" not in issue
            and ISSUE_MARKER in (issue.get("body") or "")
            and (issue.get("user") or {}).get("login") == MERGE_WORKFLOW
        ):
            return issue
    return None


def report(github, findings, dry_run):
    """Opens the audit issue, or adds the findings it does not list yet to the open one.
    Returns (issue number or None, findings not listed before)."""
    issue = find_open_issue(github.list_open_issues(NEEDS_HUMAN_LABEL))
    number = issue["number"] if issue else None
    seen = set()
    if issue:
        comments = github.list_issue_comments(number)
        seen = known_keys([issue.get("body")] + [c.get("body") for c in comments])
    new = [f for f in findings if f.key not in seen]
    if new and not dry_run:
        if issue:
            github.create_comment(number, render_comment(new))
        else:
            number = github.create_issue(ISSUE_TITLE, render_issue(new), ISSUE_LABELS)
    return number, new


def run_audit(github, repo, branches, dry_run=False, forced=None, server="https://github.com",
              run_url=None):
    result = AuditResult()
    default_branch = github.get_default_branch()
    heads, per_branch = {}, {}
    for branch in branches:
        head = github.branch_head(branch)
        if head is None:
            print(f"::warning::Branch {branch} not found: not audited")
            continue
        count, findings = audit_branch(github, branch, head, default_branch, repo, server, forced)
        heads[branch] = head
        result.audited[branch] = count
        per_branch[branch] = findings
        result.findings += findings

    result.issue, result.new_findings = report(github, result.findings, dry_run)

    if not dry_run:
        # Marked last, so that a run that fails before reporting is done again by the next one.
        for branch, head in heads.items():
            if result.audited[branch] == 0 and not per_branch[branch]:
                continue
            if per_branch[branch]:
                state = "failure"
                description = f"{len(per_branch[branch])} écart(s), voir l'issue #{result.issue}"
            else:
                state, description = "success", "Aucun écart jusqu'à ce commit"
            github.set_status(head, state, STATUS_PREFIX + branch, description, run_url)
    return result


# --- GitHub ----------------------------------------------------------------------------------


class GitHub(BaseGitHub):
    def get_default_branch(self):
        return self._get("")["default_branch"]

    def branch_head(self, branch):
        status, payload, _ = self._request("GET", f"{self.base}/branches/{branch}")
        if status == 404:
            return None
        if status != 200:
            raise GitHubError(f"GET branch {branch}: HTTP {status} {payload}")
        return payload["commit"]["sha"]

    def get_commit(self, sha):
        return self._get(f"/git/commits/{sha}")

    def list_statuses(self, sha):
        return self._get(f"/commits/{sha}/statuses?per_page=100")

    def list_merged_pulls(self, base):
        pulls = self._get_all(f"/pulls?state=closed&base={base}")
        return [pr for pr in pulls if pr.get("merged_at")]

    def list_open_issues(self, label):
        return self._get_all(f"/issues?state=open&labels={label}")

    def list_issue_comments(self, number):
        return self._get_all(f"/issues/{number}/comments")

    def create_issue(self, title, body, labels):
        status, payload, _ = self._request(
            "POST", f"{self.base}/issues", {"title": title, "body": body, "labels": labels}
        )
        if status != 201:
            raise GitHubError(f"create issue: HTTP {status} {payload}")
        return payload["number"]

    def set_status(self, sha, state, context, description, target_url):
        body = {"state": state, "context": context, "description": description[:140]}
        if target_url:
            body["target_url"] = target_url
        status, payload, _ = self._request("POST", f"{self.base}/statuses/{sha}", body)
        if status != 201:
            raise GitHubError(f"status on {sha}: HTTP {status} {payload}")


def write_summary(result, dry_run):
    lines = ["## Audit des merges" + (" (essai à blanc)" if dry_run else ""), ""]
    for branch, count in result.audited.items():
        lines.append(f"- `{branch}` : {count} commit(s) audité(s)")
    lines.append("")
    if not result.findings:
        lines.append("Aucun écart.")
    else:
        lines.append(f"{len(result.findings)} écart(s), dont {len(result.new_findings)} nouveau(x)"
                     + (f", issue #{result.issue}" if result.issue else "") + " :")
        lines += [f"- {f.text}" for f in result.findings]
    text = "\n".join(lines) + "\n"
    print(text)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as handle:
            handle.write(text)


def main():
    repo = os.environ["GITHUB_REPOSITORY"]
    server = os.environ.get("GITHUB_SERVER_URL", "https://github.com")
    github = GitHub(
        os.environ["GITHUB_TOKEN"], repo, os.environ.get("GITHUB_API_URL", "https://api.github.com")
    )
    branches = [b.strip() for b in os.environ.get("BRANCHES", "dev,main").split(",") if b.strip()]
    unknown = [b for b in branches if b not in ALLOWED_MERGERS]
    if unknown:
        raise SystemExit(f"No audit rule for branch(es): {', '.join(unknown)}")
    forced = None
    if os.environ.get("FORCED", "").lower() == "true":
        forced = (os.environ["BEFORE"], os.environ["AFTER"])
    run_url = None
    if os.environ.get("GITHUB_RUN_ID"):
        run_url = f"{server}/{repo}/actions/runs/{os.environ['GITHUB_RUN_ID']}"
    dry_run = os.environ.get("DRY_RUN", "").lower() == "true"

    result = run_audit(github, repo, branches, dry_run, forced, server, run_url)
    write_summary(result, dry_run)
    if result.new_findings:
        print(f"::warning::{len(result.new_findings)} new finding(s), issue #{result.issue}")


if __name__ == "__main__":
    sys.exit(main())
