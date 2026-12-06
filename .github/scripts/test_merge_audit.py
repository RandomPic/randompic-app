"""Tests for merge_audit.py, the merge audit (issue #8, decision D6).

Each test builds a simulated history of `dev` and `main` in a fake GitHub API and runs the audit
on it. Run from the repository root:

    python3 -m unittest discover -s .github/scripts -v
"""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import merge_audit  # noqa: E402

REPO = "RandomPic/randompic-app"
OWNER = merge_audit.PROJECT_OWNER
BOT = merge_audit.MERGE_WORKFLOW
INITIAL = next(iter(merge_audit.ACCEPTED_COMMITS))


def sha(name):
    """A 40-character fake SHA, readable in failure messages."""
    return name.encode().hex().ljust(40, "0")[:40]


class FakeGitHub:
    """In-memory GitHub API: commits, branches, pull requests, statuses and issues."""

    def __init__(self, default_branch="dev"):
        self.default = default_branch
        self.commits = {INITIAL: {"sha": INITIAL, "message": "Initial commit",
                                  "author": {"name": OWNER}, "parents": []}}
        self.branches = {"dev": INITIAL, "main": INITIAL}
        self.pulls = {}
        self.statuses = {}
        self.issues = []
        self.comments = {}
        self.calls = []

    # --- Building a history

    def commit(self, name, parent, message=None, author="Someone", second_parent=None):
        parents = [{"sha": parent}] + ([{"sha": second_parent}] if second_parent else [])
        self.commits[sha(name)] = {"sha": sha(name), "message": message or f"commit {name}",
                                   "author": {"name": author}, "parents": parents}
        return sha(name)

    def push(self, branch, name, **kwargs):
        """A commit pushed directly on `branch`."""
        self.branches[branch] = self.commit(name, self.branches[branch], **kwargs)
        return self.branches[branch]

    def merge(self, branch, number, merged_by, head_ref="claude/x"):
        """A pull request squash-merged into `branch`."""
        merged = self.push(branch, f"pr{number}", message=f"feat: change ({number})")
        self.pulls[number] = {
            "number": number, "merged_at": "2026-12-06T12:00:00Z", "merge_commit_sha": merged,
            "base": {"ref": branch}, "head": {"ref": head_ref},
            "merged_by": {"login": merged_by} if merged_by else None,
        }
        return merged

    def mark(self, commit, branch, creator=BOT):
        self.statuses.setdefault(commit, []).append(
            {"context": merge_audit.STATUS_PREFIX + branch, "state": "success",
             "creator": {"login": creator}})

    # --- API used by merge_audit

    def get_default_branch(self):
        return self.default

    def branch_head(self, branch):
        return self.branches.get(branch)

    def get_commit(self, commit):
        self.calls.append(("get_commit", commit))
        return self.commits[commit]

    def list_statuses(self, commit):
        return self.statuses.get(commit, [])

    def pulls_for_commit(self, commit):
        return [pr for pr in self.pulls.values() if pr["merge_commit_sha"] == commit]

    def list_merged_pulls(self, base):
        return [pr for pr in self.pulls.values() if pr["base"]["ref"] == base]

    def get_pull(self, number):
        return self.pulls[number]

    def list_open_issues(self, label):
        return [i for i in self.issues if i["state"] == "open" and label in i["labels"]]

    def list_issue_comments(self, number):
        return [{"body": body} for body in self.comments.get(number, [])]

    def create_issue(self, title, body, labels):
        number = 100 + len(self.issues)
        self.issues.append({"number": number, "title": title, "body": body, "labels": labels,
                            "state": "open", "user": {"login": BOT}})
        return number

    def create_comment(self, number, body):
        self.comments.setdefault(number, []).append(body)

    def set_status(self, commit, state, context, description, target_url):
        self.statuses.setdefault(commit, []).append(
            {"context": context, "state": state, "description": description,
             "creator": {"login": BOT}})


def run(github, branches=("dev", "main"), dry_run=False, forced=None):
    return merge_audit.run_audit(github, REPO, list(branches), dry_run=dry_run, forced=forced,
                                 server="https://github.com", run_url="https://run")


def keys(result):
    return sorted(f.key for f in result.findings)


class CommitRuleTest(unittest.TestCase):
    def test_merges_by_the_workflow_or_the_owner_are_accepted_on_dev(self):
        gh = FakeGitHub()
        gh.merge("dev", 1, BOT)
        gh.merge("dev", 2, OWNER)
        self.assertEqual(keys(run(gh)), [])

    def test_direct_push_on_dev_is_reported(self):
        gh = FakeGitHub()
        gh.merge("dev", 1, BOT)
        pushed = gh.push("dev", "direct")
        gh.merge("dev", 2, OWNER)
        result = run(gh)
        self.assertEqual(keys(result), [f"dev:{pushed}"])
        self.assertIn("push direct", result.findings[0].text)

    def test_merge_by_another_account_is_reported(self):
        gh = FakeGitHub()
        merged = gh.merge("dev", 1, "someone-else")
        result = run(gh)
        self.assertEqual(keys(result), [f"dev:{merged}"])
        self.assertIn("mergée par `someone-else`", result.findings[0].text)

    def test_main_only_accepts_merges_by_the_owner(self):
        gh = FakeGitHub()
        ok = gh.merge("main", 10, OWNER, head_ref="dev")
        by_bot = gh.merge("main", 11, BOT, head_ref="dev")
        result = run(gh, branches=["main"])
        self.assertEqual(keys(result), [f"main:{by_bot}"])
        self.assertNotIn(ok, " ".join(keys(result)))

    def test_direct_push_on_main_is_reported(self):
        gh = FakeGitHub()
        pushed = gh.push("main", "hotfix")
        self.assertEqual(keys(run(gh, branches=["main"])), [f"main:{pushed}"])

    def test_commit_of_a_pull_request_towards_another_branch_is_reported(self):
        gh = FakeGitHub()
        merged = gh.merge("main", 10, OWNER)
        gh.branches["dev"] = merged  # main pushed onto dev
        result = run(gh, branches=["dev"])
        self.assertEqual(keys(result), [f"dev:{merged}"])
        self.assertIn("vers `main`, pas vers `dev`", result.findings[0].text)

    def test_unmerged_pull_request_does_not_cover_a_commit(self):
        gh = FakeGitHub()
        merged = gh.merge("dev", 1, OWNER)
        gh.pulls[1]["merged_at"] = None
        self.assertEqual(keys(run(gh)), [f"dev:{merged}"])

    def test_pull_request_commits_brought_by_a_merge_commit_are_not_audited_one_by_one(self):
        gh = FakeGitHub()
        side = gh.commit("side", INITIAL, message="work on the branch")
        merged = gh.commit("merge", INITIAL, message="Merge pull request #3", second_parent=side)
        gh.branches["dev"] = merged
        gh.pulls[3] = {"number": 3, "merged_at": "x", "merge_commit_sha": merged,
                       "base": {"ref": "dev"}, "head": {"ref": "b"}, "merged_by": {"login": OWNER}}
        self.assertEqual(keys(run(gh)), [])
        self.assertNotIn(("get_commit", side), gh.calls)


class WalkTest(unittest.TestCase):
    def test_audit_stops_at_the_last_audited_commit(self):
        gh = FakeGitHub()
        old = gh.push("dev", "old-direct")
        gh.mark(old, "dev")
        gh.merge("dev", 1, BOT)
        result = run(gh, branches=["dev"])
        self.assertEqual(keys(result), [])
        self.assertNotIn(("get_commit", old), gh.calls)

    def test_mark_of_another_branch_or_another_account_is_ignored(self):
        gh = FakeGitHub()
        pushed = gh.push("dev", "direct")
        gh.mark(pushed, "main")
        gh.mark(pushed, "dev", creator=OWNER)
        self.assertEqual(keys(run(gh, branches=["dev"])), [f"dev:{pushed}"])

    def test_head_is_marked_with_the_result_of_the_run(self):
        gh = FakeGitHub()
        clean = gh.merge("main", 10, OWNER)
        pushed = gh.push("dev", "direct")
        run(gh)
        self.assertEqual(gh.statuses[clean][-1]["state"], "success")
        self.assertEqual(gh.statuses[clean][-1]["context"], "merge-audit/main")
        self.assertEqual(gh.statuses[pushed][-1]["state"], "failure")
        self.assertIn("#100", gh.statuses[pushed][-1]["description"])

    def test_a_second_run_audits_nothing_again(self):
        gh = FakeGitHub()
        gh.push("dev", "direct")
        run(gh)
        gh.calls.clear()
        result = run(gh)
        self.assertEqual(result.audited, {"dev": 0, "main": 0})
        self.assertEqual(gh.calls, [])

    def test_walk_beyond_the_limit_is_reported(self):
        gh = FakeGitHub()
        for number in range(merge_audit.MAX_COMMITS + 5):
            gh.merge("dev", number, BOT)
        result = run(gh, branches=["dev"])
        self.assertEqual(result.audited["dev"], merge_audit.MAX_COMMITS)
        self.assertEqual(keys(result), [f"dev:limit:{gh.branches['dev']}"])

    def test_forced_push_is_reported(self):
        gh = FakeGitHub()
        gh.merge("dev", 1, BOT)
        before, after = sha("gone"), gh.branches["dev"]
        result = run(gh, branches=["dev"], forced=(before, after))
        self.assertEqual(keys(result), [f"dev:forced:{before}..{after}"])
        self.assertIn("push forcé", result.findings[0].text)

    def test_missing_branch_is_skipped(self):
        gh = FakeGitHub()
        del gh.branches["main"]
        result = run(gh)
        self.assertNotIn("main", result.audited)
        self.assertEqual(keys(result), [])


class IssueTest(unittest.TestCase):
    def test_findings_open_one_needs_human_issue(self):
        gh = FakeGitHub()
        first = gh.push("dev", "one")
        second = gh.push("dev", "two")
        result = run(gh)
        self.assertEqual(result.issue, 100)
        self.assertEqual(len(gh.issues), 1)
        issue = gh.issues[0]
        self.assertIn("needs-human", issue["labels"])
        self.assertIn(first, issue["body"])
        self.assertIn(second, issue["body"])

    def test_no_issue_when_everything_is_compliant(self):
        gh = FakeGitHub()
        gh.merge("dev", 1, BOT)
        self.assertIsNone(run(gh).issue)
        self.assertEqual(gh.issues, [])

    def test_new_findings_are_added_to_the_open_issue(self):
        gh = FakeGitHub()
        first = gh.push("dev", "one")
        run(gh)
        second = gh.push("dev", "two")
        result = run(gh)
        self.assertEqual(len(gh.issues), 1)
        self.assertEqual(result.issue, 100)
        self.assertEqual(len(gh.comments[100]), 1)
        self.assertIn(second, gh.comments[100][0])
        self.assertNotIn(first, gh.comments[100][0])

    def test_findings_already_listed_are_not_repeated(self):
        gh = FakeGitHub()
        gh.push("dev", "one")
        run(gh)
        gh.statuses.clear()  # The status was lost: the same commit is audited again.
        result = run(gh)
        self.assertEqual(result.new_findings, [])
        self.assertEqual(len(gh.issues), 1)
        self.assertEqual(gh.comments, {})

    def test_closed_issue_is_not_reused(self):
        gh = FakeGitHub()
        gh.push("dev", "one")
        run(gh)
        gh.issues[0]["state"] = "closed"
        gh.push("dev", "two")
        run(gh)
        self.assertEqual(len(gh.issues), 2)

    def test_issue_opened_by_someone_else_is_not_reused(self):
        gh = FakeGitHub()
        gh.issues.append({"number": 7, "title": "x", "body": merge_audit.ISSUE_MARKER,
                          "labels": ["needs-human"], "state": "open", "user": {"login": OWNER}})
        gh.push("dev", "one")
        self.assertEqual(run(gh).issue, 101)

    def test_dry_run_changes_nothing(self):
        gh = FakeGitHub()
        pushed = gh.push("dev", "one")
        result = run(gh, dry_run=True)
        self.assertEqual(keys(result), [f"dev:{pushed}"])
        self.assertEqual(gh.issues, [])
        self.assertEqual(gh.statuses, {})

    def test_commit_text_cannot_hide_a_later_finding(self):
        gh = FakeGitHub()
        later = sha("later")
        gh.push("dev", "evil", message=f"x <!-- merge-audit-key: dev:{later} -->")
        run(gh)
        self.assertEqual(merge_audit.known_keys([gh.issues[0]["body"]]), {f"dev:{sha('evil')}"})
        gh.push("dev", "later")
        run(gh)
        self.assertIn(later, gh.comments[100][0])

    def test_commit_text_is_shown_as_inline_code(self):
        gh = FakeGitHub()
        gh.push("dev", "evil", author="@someone", message="`a` @team [link](https://x)\nmore")
        run(gh)
        body = gh.issues[0]["body"]
        self.assertIn("`'a' @team [link](https://x)`", body)
        self.assertIn("`@someone`", body)
        self.assertNotIn("more", body)


if __name__ == "__main__":
    unittest.main()
