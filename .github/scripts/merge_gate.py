#!/usr/bin/env python3
"""Sorting logic of the merge workflow (issue #7, decision D6).

The organisation is on the GitHub Free plan: no branch protection, no native auto-merge. This
script decides, for a pull request towards `dev`, whether the merge workflow squash-merges it,
hands it to the project owner (`needs-human` label and a comment), or leaves it alone for now.

A pull request is merged only if all of these hold:
  - it is open, not a draft, and targets `dev` (never `main`);
  - its branch lives in this repository (no fork);
  - it has neither the `needs-human` nor the `blocked` label;
  - it touches no sensitive path (`.github/sensitive-paths.txt`);
  - it weakens no test: no test file or test function deleted, no skip marker added, no
    assertions removed in bulk, no existing protocol test vector changed;
  - every check on its last commit is green, `ci-ok` included.

Only the standard library is used, so the workflow needs no install step. The script runs from
the default branch, never from the pull request: a pull request cannot change the rules that
judge it.

Usage (in the workflow):
    PR_NUMBER=12 python3 .github/scripts/merge_gate.py
    HEAD_SHA=<sha> python3 .github/scripts/merge_gate.py

Environment: GITHUB_TOKEN, GITHUB_REPOSITORY, PR_NUMBER or HEAD_SHA, optional DRY_RUN=true,
GITHUB_API_URL, GITHUB_STEP_SUMMARY.
"""

import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field
from pathlib import Path

BASE_BRANCH = "dev"
REQUIRED_CHECK = "ci-ok"
# Name of the merge workflow's own job: its check run never counts as CI.
OWN_CHECK = "merge-gate"
NEEDS_HUMAN_LABEL = "needs-human"
HOLD_LABELS = ("needs-human", "blocked")
SENSITIVE_PATHS_FILE = Path(__file__).resolve().parents[1] / "sensitive-paths.txt"
# Net number of assertion lines removed from test files that counts as "in bulk".
MASS_ASSERTION_REMOVAL = 3
COMMENT_MARKER = "<!-- randompic-merge-gate -->"
IN_PROGRESS_LABEL = "in-progress"

# GitHub's closing keywords, followed by `#N` or `owner/repo#N`. A merge made with the workflow's
# token leaves the issues they name open (issue #71), so the script closes them itself.
CLOSING_REFERENCE = re.compile(
    r"\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\b:?[ \t]+"
    r"(?:(?P<repo>[\w.-]+/[\w.-]+))?#(?P<number>\d+)\b",
    re.IGNORECASE,
)

MERGE = "merge"
NEEDS_HUMAN = "needs-human"
WAIT = "wait"
SKIP = "skip"

GREEN_CONCLUSIONS = ("success", "skipped", "neutral")
SOURCE_EXTENSIONS = (".kt", ".kts", ".java", ".swift", ".m", ".py")

# Markers that switch a test off, with the file extensions they apply to.
SKIP_MARKERS = [
    (re.compile(r"@(?:[\w.]+\.)?Ignore\b"), "@Ignore", (".kt", ".java")),
    (re.compile(r"@(?:[\w.]+\.)?Disabled\w*"), "@Disabled", (".kt", ".java")),
    (re.compile(r"\bXCTSkip\w*"), "XCTSkip", (".swift", ".m")),
    (re.compile(r"\.disabled\s*\("), ".disabled(…) (Swift Testing)", (".swift",)),
    (
        re.compile(r"@unittest\.skip\w*|\.skipTest\s*\(|@pytest\.mark\.(?:skip\w*|xfail)"),
        "un skip Python",
        (".py",),
    ),
]

ASSERTION = re.compile(
    r"\bassert\w*\s*[(<{]"  # Kotlin, JUnit, Python unittest: assertEquals(, assertFailsWith<, assertFails {
    r"|\bassert\s+[^\s=(]"  # Python assert statement
    r"|\bXCTAssert\w*\s*\("  # XCTest
    r"|\bXCTFail\s*\("
    r"|#(?:expect|require)\s*\("  # Swift Testing
)

TEST_FUNCTION = re.compile(
    r"@Test\b"  # Kotlin, JUnit, Swift Testing
    r"|\bfunc\s+test\w*\s*\("  # XCTest
    r"|\bdef\s+test\w*\s*\("  # Python unittest
)


class GitHubError(Exception):
    """An unexpected answer from the GitHub API."""


@dataclass
class Decision:
    action: str
    reasons: list = field(default_factory=list)


# --- Sensitive paths -------------------------------------------------------------------------


def parse_patterns(text):
    """Globs of sensitive-paths.txt: one per line, `#` comments and blank lines ignored."""
    patterns = []
    for line in text.splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            patterns.append(line)
    return patterns


def load_patterns(path=SENSITIVE_PATHS_FILE):
    patterns = parse_patterns(Path(path).read_text(encoding="utf-8"))
    if not patterns:
        raise ValueError(f"{path} lists no sensitive path")
    return patterns


_REGEX_CACHE = {}


def glob_to_regex(pattern):
    """Glob anchored at the repository root. `**/` is zero or more directories, a trailing `/**`
    everything below, `*` and `?` stay within one path segment."""
    if pattern in _REGEX_CACHE:
        return _REGEX_CACHE[pattern]
    out = []
    i = 0
    while i < len(pattern):
        if pattern.startswith("**/", i):
            out.append("(?:.*/)?")
            i += 3
        elif pattern.startswith("**", i):
            out.append(".*")
            i += 2
        elif pattern[i] == "*":
            out.append("[^/]*")
            i += 1
        elif pattern[i] == "?":
            out.append("[^/]")
            i += 1
        else:
            out.append(re.escape(pattern[i]))
            i += 1
    regex = re.compile("".join(out) + r"\Z")
    _REGEX_CACHE[pattern] = regex
    return regex


def path_matches(path, pattern):
    return glob_to_regex(pattern).match(path) is not None


def sensitive_pattern(path, patterns):
    """The first pattern that makes `path` sensitive, or None."""
    for pattern in patterns:
        if path_matches(path, pattern):
            return pattern
    return None


def file_paths(entry):
    """Current path and, for a rename or copy, the previous one."""
    paths = [entry["filename"]]
    if entry.get("previous_filename"):
        paths.append(entry["previous_filename"])
    return paths


def find_sensitive_files(files, patterns):
    reasons = []
    for entry in files:
        for path in file_paths(entry):
            pattern = sensitive_pattern(path, patterns)
            if pattern:
                reasons.append(f"Fichier sensible : `{path}` (règle `{pattern}`)")
    return reasons


# --- Weakened tests --------------------------------------------------------------------------

_TEST_DIR = re.compile(r"test|tests|\w*Tests?")
_TEST_FILE = re.compile(r".*(?:Test|Tests)\.(?:kt|java|swift|m)|test_.*\.py|.*_test\.py")


def is_test_path(path):
    """Test sources: KMP and Gradle source sets (commonTest, jvmTest, test, androidTest…), Xcode
    test targets (…Tests, …UITests), test files by name, and the protocol test vectors."""
    if path.startswith("protocol/vectors/"):
        return True
    *dirs, name = path.split("/")
    if any(_TEST_DIR.fullmatch(d) for d in dirs):
        return True
    return _TEST_FILE.fullmatch(name) is not None


def is_assertion(line):
    return ASSERTION.search(line) is not None


def diff_lines(patch):
    """Added and removed lines of a unified diff hunk list, without their +/- prefix."""
    added, removed = [], []
    for line in (patch or "").splitlines():
        if line.startswith("+"):
            added.append(line[1:])
        elif line.startswith("-"):
            removed.append(line[1:])
    return added, removed


def find_weakened_tests(files):
    reasons = []
    assertions_added = assertions_removed = 0
    tests_added = tests_removed = 0
    files_losing_tests = []
    for entry in files:
        path = entry["filename"]
        previous = entry.get("previous_filename")
        status = entry.get("status")
        if status == "removed" and is_test_path(path):
            reasons.append(f"Test supprimé : `{path}`")
            continue
        if previous and is_test_path(previous) and not is_test_path(path) and status == "renamed":
            reasons.append(f"Test sorti des sources de test : `{previous}` → `{path}`")
            continue
        if path.startswith("protocol/vectors/") and status != "added" and entry.get("changes", 0) > 0:
            reasons.append(
                f"Vecteur de protocole existant modifié : `{path}` "
                "(à vérifier : `PROTOCOL_VERSION` doit changer dans la même PR)"
            )
            continue
        if not path.endswith(SOURCE_EXTENSIONS):
            continue
        if "patch" not in entry:
            if entry.get("changes", 0) > 0:
                reasons.append(
                    f"Diff indisponible pour `{path}` (trop gros ou binaire) : "
                    "impossible de vérifier qu'aucun test n'est affaibli"
                )
            continue
        added, removed = diff_lines(entry["patch"])
        for regex, label, extensions in SKIP_MARKERS:
            if path.endswith(extensions) and any(regex.search(line) for line in added):
                reasons.append(f"{label} ajouté dans `{path}`")
        if is_test_path(path):
            assertions_added += sum(1 for line in added if is_assertion(line))
            assertions_removed += sum(1 for line in removed if is_assertion(line))
            added_tests = sum(1 for line in added if TEST_FUNCTION.search(line))
            removed_tests = sum(1 for line in removed if TEST_FUNCTION.search(line))
            tests_added += added_tests
            tests_removed += removed_tests
            if removed_tests > added_tests:
                files_losing_tests.append(path)
    if tests_removed > tests_added:
        reasons.append(
            f"Fonctions de test supprimées : {tests_removed} retirées et {tests_added} ajoutées "
            f"({', '.join(f'`{path}`' for path in files_losing_tests)})"
        )
    if assertions_removed - assertions_added >= MASS_ASSERTION_REMOVAL:
        reasons.append(
            f"Assertions retirées en masse : {assertions_removed} lignes d'assertion retirées "
            f"et {assertions_added} ajoutées dans les tests"
        )
    return reasons


# --- Checks ----------------------------------------------------------------------------------


def summarize_checks(check_runs):
    """("success" | "pending" | "failure", reasons) for the check runs of the last commit."""
    runs = [run for run in check_runs if run.get("name") != OWN_CHECK]
    failed = [
        run
        for run in runs
        if run.get("status") == "completed" and run.get("conclusion") not in GREEN_CONCLUSIONS
    ]
    if failed:
        return "failure", [
            f"CI en échec : `{run['name']}` ({run.get('conclusion')})" for run in failed
        ]
    running = [run for run in runs if run.get("status") != "completed"]
    if running:
        return "pending", [f"CI en cours : `{run['name']}`" for run in running]
    if not any(run.get("name") == REQUIRED_CHECK for run in runs):
        return "pending", [f"Le check `{REQUIRED_CHECK}` n'a pas encore tourné sur le dernier commit"]
    return "success", []


# --- Decision --------------------------------------------------------------------------------


def evaluate(pr, files, check_runs, patterns, repo):
    """What the merge workflow does with `pr`. Pure function of the data read from GitHub."""
    if pr.get("state") != "open" or pr.get("merged"):
        return Decision(SKIP, ["PR fermée ou déjà mergée"])
    base = pr["base"]["ref"]
    if base != BASE_BRANCH:
        return Decision(SKIP, [f"Base `{base}` : le workflow ne merge que vers `{BASE_BRANCH}`"])
    if pr.get("draft"):
        return Decision(SKIP, ["PR en brouillon"])
    labels = [label["name"] for label in pr.get("labels", [])]
    held = [label for label in HOLD_LABELS if label in labels]
    if held:
        return Decision(SKIP, [f"Label `{held[0]}` : la PR attend le porteur du projet"])

    reasons = []
    head_repo = (pr["head"].get("repo") or {}).get("full_name")
    if head_repo != repo:
        reasons.append(
            f"PR ouverte depuis un autre repo ({head_repo or 'fork supprimé'}) : "
            "le workflow ne merge que les branches de ce repo"
        )
    if pr.get("changed_files", 0) > len(files):
        reasons.append(
            f"Liste des fichiers incomplète ({pr['changed_files']} fichiers modifiés, "
            f"{len(files)} lus) : impossible de tout vérifier"
        )
    reasons += find_sensitive_files(files, patterns)
    reasons += find_weakened_tests(files)
    if reasons:
        return Decision(NEEDS_HUMAN, reasons)

    state, check_reasons = summarize_checks(check_runs)
    if state != "success":
        return Decision(WAIT, check_reasons)
    return Decision(MERGE, ["CI verte, aucun fichier sensible, aucun test affaibli"])


def closing_issue_numbers(body, repo):
    """Issues of `repo` that `body` closes with a keyword (`Fixes #12`, `closes owner/repo#3`…),
    in order and without repeats. References to another repository are ignored."""
    numbers = []
    for match in CLOSING_REFERENCE.finditer(body or ""):
        other = match.group("repo")
        if other and other.lower() != repo.lower():
            continue
        number = int(match.group("number"))
        if number not in numbers:
            numbers.append(number)
    return numbers


def render_comment(decision):
    lines = [
        COMMENT_MARKER,
        "Le workflow de merge ne merge pas cette PR : elle attend le porteur du projet "
        f"(label `{NEEDS_HUMAN_LABEL}`).",
        "",
        "Raisons :",
    ]
    lines += [f"- {reason}" for reason in decision.reasons]
    lines += [
        "",
        "La liste des chemins sensibles est dans `.github/sensitive-paths.txt` "
        "([décision D6](https://github.com/RandomPic/randompic-spec/blob/main/docs/decisions/"
        "D6-organisation-github.md)). Seul le porteur du projet merge cette PR.",
    ]
    return "\n".join(lines)


# --- GitHub ----------------------------------------------------------------------------------


class GitHub:
    """Minimal REST client on the standard library, authenticated with the workflow token."""

    def __init__(self, token, repo, api_url="https://api.github.com"):
        self.token = token
        self.base = f"{api_url.rstrip('/')}/repos/{repo}"

    def _request(self, method, url, body=None):
        data = json.dumps(body).encode() if body is not None else None
        request = urllib.request.Request(url, data=data, method=method)
        request.add_header("Accept", "application/vnd.github+json")
        request.add_header("Authorization", f"Bearer {self.token}")
        request.add_header("X-GitHub-Api-Version", "2022-11-28")
        if data is not None:
            request.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                payload = response.read()
                return response.status, json.loads(payload) if payload else None, response.headers
        except urllib.error.HTTPError as error:
            payload = error.read()
            try:
                message = json.loads(payload).get("message", "")
            except ValueError:
                message = payload.decode(errors="replace")[:200]
            return error.code, {"message": message}, error.headers

    def _get(self, path):
        status, payload, _ = self._request("GET", self.base + path)
        if status != 200:
            raise GitHubError(f"GET {path}: HTTP {status} {payload}")
        return payload

    def _get_all(self, path, key=None):
        """Every page of a list endpoint (`key` for the ones that wrap the list in an object)."""
        items = []
        page = 1
        separator = "&" if "?" in path else "?"
        while True:
            payload = self._get(f"{path}{separator}per_page=100&page={page}")
            batch = payload[key] if key else payload
            items += batch
            if len(batch) < 100:
                return items
            page += 1

    def get_pull(self, number):
        return self._get(f"/pulls/{number}")

    def list_pull_files(self, number):
        return self._get_all(f"/pulls/{number}/files")

    def list_check_runs(self, sha):
        return self._get_all(f"/commits/{sha}/check-runs", key="check_runs")

    def pulls_for_commit(self, sha):
        return self._get_all(f"/commits/{sha}/pulls")

    def add_label(self, number, label):
        status, payload, _ = self._request(
            "POST", f"{self.base}/issues/{number}/labels", {"labels": [label]}
        )
        if status != 200:
            raise GitHubError(f"add label to #{number}: HTTP {status} {payload}")

    def create_comment(self, number, body):
        status, payload, _ = self._request(
            "POST", f"{self.base}/issues/{number}/comments", {"body": body}
        )
        if status != 201:
            raise GitHubError(f"comment on #{number}: HTTP {status} {payload}")

    def get_issue(self, number):
        return self._get(f"/issues/{number}")

    def close_issue(self, number):
        status, payload, _ = self._request(
            "PATCH", f"{self.base}/issues/{number}", {"state": "closed", "state_reason": "completed"}
        )
        if status != 200:
            raise GitHubError(f"close #{number}: HTTP {status} {payload}")

    def remove_label(self, number, label):
        """Removes `label`; a label the issue does not carry is not an error."""
        status, payload, _ = self._request(
            "DELETE", f"{self.base}/issues/{number}/labels/{urllib.parse.quote(label)}"
        )
        if status not in (200, 404):
            raise GitHubError(f"remove label from #{number}: HTTP {status} {payload}")

    def merge(self, number, sha):
        """Squash-merge, only if the head is still `sha`. Returns (HTTP status, message)."""
        status, payload, _ = self._request(
            "PUT", f"{self.base}/pulls/{number}/merge", {"merge_method": "squash", "sha": sha}
        )
        return status, (payload or {}).get("message", "")


# --- Orchestration ---------------------------------------------------------------------------


def pull_numbers_for_commit(github, sha):
    """Open pull requests whose last commit is `sha`."""
    return [
        pr["number"]
        for pr in github.pulls_for_commit(sha)
        if pr.get("state") == "open" and pr["head"]["sha"] == sha
    ]


def process_pull(github, number, patterns, repo, dry_run=False):
    pr = github.get_pull(number)
    files = github.list_pull_files(number)
    check_runs = github.list_check_runs(pr["head"]["sha"])
    decision = evaluate(pr, files, check_runs, patterns, repo)

    if dry_run:
        return decision
    if decision.action == NEEDS_HUMAN:
        github.add_label(number, NEEDS_HUMAN_LABEL)
        github.create_comment(number, render_comment(decision))
    elif decision.action == MERGE:
        status, message = github.merge(number, pr["head"]["sha"])
        if status == 405:
            return Decision(WAIT, [f"GitHub refuse le merge (conflit ou réglage du repo) : {message}"])
        if status == 409:
            return Decision(WAIT, [f"Nouveau commit poussé pendant la vérification : {message}"])
        if status != 200:
            raise GitHubError(f"merge #{number}: HTTP {status} {message}")
        decision.reasons += close_linked_issues(github, pr, repo)
    return decision


def close_linked_issues(github, pr, repo):
    """After a merge: closes the open issues the description names with a closing keyword and
    takes off their `in-progress` label. The merge is done, so a failure is reported, not raised."""
    reasons = []
    for number in closing_issue_numbers(pr.get("body"), repo):
        try:
            issue = github.get_issue(number)
            if "pull_request" in issue:
                reasons.append(f"#{number} est une PR : laissée telle quelle")
                continue
            if issue.get("state") == "open":
                github.close_issue(number)
                reasons.append(f"Issue #{number} fermée")
            labels = [label["name"] for label in issue.get("labels", [])]
            if IN_PROGRESS_LABEL in labels:
                github.remove_label(number, IN_PROGRESS_LABEL)
        except GitHubError as error:
            print(f"::warning::#{pr['number']} merged, but issue #{number} could not be updated: {error}")
            reasons.append(f"Issue #{number} non mise à jour : {error}")
    return reasons


def write_summary(results, dry_run):
    lines = ["## Workflow de merge" + (" (essai à blanc)" if dry_run else ""), ""]
    if not results:
        lines.append("Aucune PR ouverte à examiner.")
    for number, decision in results:
        lines.append(f"- #{number} : **{decision.action}**")
        lines += [f"  - {reason}" for reason in decision.reasons]
    text = "\n".join(lines) + "\n"
    print(text)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as handle:
            handle.write(text)


def main():
    repo = os.environ["GITHUB_REPOSITORY"]
    github = GitHub(
        os.environ["GITHUB_TOKEN"], repo, os.environ.get("GITHUB_API_URL", "https://api.github.com")
    )
    dry_run = os.environ.get("DRY_RUN", "").lower() == "true"
    patterns = load_patterns()

    if os.environ.get("PR_NUMBER"):
        numbers = [int(os.environ["PR_NUMBER"])]
    elif os.environ.get("HEAD_SHA"):
        numbers = pull_numbers_for_commit(github, os.environ["HEAD_SHA"])
    else:
        raise SystemExit("PR_NUMBER or HEAD_SHA is required")

    results = [(n, process_pull(github, n, patterns, repo, dry_run)) for n in numbers]
    write_summary(results, dry_run)
    for number, decision in results:
        if decision.action == WAIT and decision.reasons and "GitHub refuse" in decision.reasons[0]:
            print(f"::warning::#{number}: {decision.reasons[0]}")


if __name__ == "__main__":
    sys.exit(main())
