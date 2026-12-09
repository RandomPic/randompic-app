"""Tests for merge_gate.py, the sorting logic of the merge workflow (issue #7, decision D6).

Run from the repository root:

    python3 -m unittest discover -s .github/scripts -v
"""

import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import merge_gate  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
REPO = "RandomPic/randompic-app"
HEAD_SHA = "a" * 40
PATTERNS = merge_gate.parse_patterns(
    (REPO_ROOT / ".github" / "sensitive-paths.txt").read_text(encoding="utf-8")
)

# One path per family of sensitive files. Every pattern of sensitive-paths.txt must be hit by at
# least one of them (see test_every_pattern_has_a_sample).
SENSITIVE_SAMPLES = [
    ".github/workflows/ci.yml",
    ".github/scripts/merge_gate.py",
    ".github/sensitive-paths.txt",
    "CLAUDE.md",
    "shared/CLAUDE.md",
    "build.gradle.kts",
    "settings.gradle.kts",
    "androidApp/build.gradle.kts",
    "gradle/libs.versions.toml",
    "gradle/wrapper/gradle-wrapper.properties",
    "gradle.properties",
    "gradlew",
    "gradlew.bat",
    "androidApp/proguard-rules.pro",
    "androidApp/src/main/AndroidManifest.xml",
    "iosApp/iosApp/Info.plist",
    "iosApp/iosApp/iosApp.entitlements",
    "iosApp/iosApp.xcodeproj/project.pbxproj",
    "iosApp/iosApp.xcworkspace/contents.xcworkspacedata",
    "iosApp/Configuration/Config.xcconfig",
    "iosApp/Package.swift",
    "iosApp/iosApp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved",
    "tools/report-worker/src/index.ts",
    "shared/src/commonMain/kotlin/app/randompic/diagnostics/ReportSink.kt",
    "androidApp/src/main/kotlin/app/randompic/diagnostics/HttpReportSink.kt",
    "iosApp/iosApp/Diagnostics/URLSessionReportSink.swift",
    ".gitleaks.toml",
    ".gitleaksignore",
]

# Close to a sensitive path, but not one.
SAFE_SAMPLES = [
    "README.md",
    "docs/adr/0002-merge-workflow.md",
    "docs/github.md",
    "shared/src/commonMain/kotlin/app/randompic/model/Player.kt",
    "shared/src/commonMain/kotlin/app/randompic/diagnostics/Report.kt",
    "androidApp/src/main/kotlin/app/randompic/GradleInfo.kt",
    "androidApp/src/main/res/values/strings.xml",
    "protocol/vectors/hello.json",
    "gradle.properties.md",
    "tools/other/index.ts",
    "docs/.gitleaks.toml",
]


def file_entry(filename, status="modified", patch="@@ -1 +1 @@\n-old\n+new", **extra):
    entry = {"filename": filename, "status": status, "changes": 2}
    if patch is not None:
        entry["patch"] = patch
    entry.update(extra)
    return entry


def pull(**overrides):
    pr = {
        "number": 42,
        "state": "open",
        "draft": False,
        "merged": False,
        "title": "feat(shared): something",
        "changed_files": 1,
        "labels": [],
        "base": {"ref": "dev", "repo": {"full_name": REPO}},
        "head": {"ref": "claude/some-branch", "sha": HEAD_SHA, "repo": {"full_name": REPO}},
    }
    pr.update(overrides)
    return pr


def check(name, status="completed", conclusion="success"):
    return {"name": name, "status": status, "conclusion": conclusion}


GREEN_CHECKS = [
    check("Detect changes"),
    check("Tests, lint and build"),
    check("Emulator tests (API 26)", conclusion="skipped"),
    check("ci-ok"),
]

CLEAN_FILES = [
    file_entry("shared/src/commonMain/kotlin/app/randompic/model/Player.kt"),
    file_entry(
        "shared/src/commonTest/kotlin/app/randompic/model/PlayerTest.kt",
        patch="@@ -1,2 +1,3 @@\n fun test() {\n+    assertEquals(1, 1)\n }",
    ),
]


def evaluate(pr=None, files=None, checks=None):
    return merge_gate.evaluate(
        pr if pr is not None else pull(changed_files=len(files if files is not None else CLEAN_FILES)),
        files if files is not None else CLEAN_FILES,
        checks if checks is not None else GREEN_CHECKS,
        PATTERNS,
        REPO,
    )


class PatternFileTest(unittest.TestCase):
    def test_comments_and_blank_lines_are_ignored(self):
        text = "# comment\n\n.github/**\n  \n   # indented comment\ngradlew  \n"
        self.assertEqual(merge_gate.parse_patterns(text), [".github/**", "gradlew"])

    def test_claude_md_quotes_the_same_list(self):
        claude_md = (REPO_ROOT / "CLAUDE.md").read_text(encoding="utf-8")
        section = claude_md.split("## Fichiers sensibles", 1)[1]
        block = re.search(r"```\n(.*?)```", section, re.S).group(1)
        quoted = [line.strip() for line in block.splitlines() if line.strip()]
        self.assertEqual(
            quoted,
            PATTERNS,
            "CLAUDE.md and .github/sensitive-paths.txt list different sensitive paths",
        )


class GlobTest(unittest.TestCase):
    def test_double_star_slash_matches_zero_or_more_directories(self):
        self.assertTrue(merge_gate.path_matches("CLAUDE.md", "**/CLAUDE.md"))
        self.assertTrue(merge_gate.path_matches("a/b/CLAUDE.md", "**/CLAUDE.md"))
        self.assertFalse(merge_gate.path_matches("a/NOT_CLAUDE.md", "**/CLAUDE.md"))

    def test_trailing_double_star_matches_everything_below(self):
        self.assertTrue(merge_gate.path_matches(".github/a/b/c.yml", ".github/**"))
        self.assertFalse(merge_gate.path_matches(".githubx/c.yml", ".github/**"))
        self.assertFalse(merge_gate.path_matches("docs/.github/c.yml", ".github/**"))

    def test_single_star_stays_within_one_segment(self):
        self.assertTrue(merge_gate.path_matches("gradle/libs.toml", "gradle/*.toml"))
        self.assertFalse(merge_gate.path_matches("gradle/a/libs.toml", "gradle/*.toml"))

    def test_patterns_are_anchored_at_the_repository_root(self):
        self.assertTrue(merge_gate.path_matches("gradlew", "gradlew"))
        self.assertFalse(merge_gate.path_matches("tools/gradlew", "gradlew"))
        self.assertFalse(merge_gate.path_matches("gradlew.sh", "gradlew"))

    def test_dots_are_literal(self):
        self.assertFalse(merge_gate.path_matches("gradleXproperties", "gradle.properties"))


class SensitiveFilesTest(unittest.TestCase):
    def test_every_sample_is_sensitive(self):
        for path in SENSITIVE_SAMPLES:
            with self.subTest(path=path):
                self.assertIsNotNone(merge_gate.sensitive_pattern(path, PATTERNS))

    def test_every_pattern_has_a_sample(self):
        for pattern in PATTERNS:
            with self.subTest(pattern=pattern):
                self.assertTrue(
                    any(merge_gate.path_matches(path, pattern) for path in SENSITIVE_SAMPLES),
                    f"add a sample path for {pattern} to SENSITIVE_SAMPLES",
                )

    def test_safe_samples_are_not_sensitive(self):
        for path in SAFE_SAMPLES:
            with self.subTest(path=path):
                self.assertIsNone(merge_gate.sensitive_pattern(path, PATTERNS))

    def test_pull_request_touching_each_family_needs_a_human(self):
        for path in SENSITIVE_SAMPLES:
            with self.subTest(path=path):
                files = CLEAN_FILES + [file_entry(path)]
                decision = evaluate(files=files)
                self.assertEqual(decision.action, merge_gate.NEEDS_HUMAN)
                self.assertTrue(any(path in reason for reason in decision.reasons))

    def test_deleting_a_sensitive_file_needs_a_human(self):
        files = [file_entry("androidApp/src/main/AndroidManifest.xml", status="removed")]
        self.assertEqual(evaluate(files=files).action, merge_gate.NEEDS_HUMAN)

    def test_moving_a_sensitive_file_away_needs_a_human(self):
        files = [
            file_entry(
                "docs/old-ci.yml",
                status="renamed",
                previous_filename=".github/workflows/ci.yml",
                patch=None,
                changes=0,
            )
        ]
        decision = evaluate(files=files)
        self.assertEqual(decision.action, merge_gate.NEEDS_HUMAN)
        self.assertTrue(any(".github/workflows/ci.yml" in r for r in decision.reasons))


class WeakenedTestsTest(unittest.TestCase):
    def test_deleted_test_file_needs_a_human(self):
        files = CLEAN_FILES + [
            file_entry(
                "shared/src/commonTest/kotlin/app/randompic/game/EngineTest.kt",
                status="removed",
                patch="@@ -1,3 +0,0 @@\n-class EngineTest {\n-    @Test fun a() {}\n-}",
            )
        ]
        decision = evaluate(files=files)
        self.assertEqual(decision.action, merge_gate.NEEDS_HUMAN)
        self.assertTrue(any("EngineTest.kt" in r for r in decision.reasons))

    def test_test_files_are_recognised_on_both_platforms(self):
        for path in [
            "shared/src/commonTest/kotlin/app/randompic/game/Engine.kt",
            "shared/src/jvmTest/kotlin/Foo.kt",
            "shared/src/androidHostTest/kotlin/Foo.kt",
            "androidApp/src/test/kotlin/Foo.kt",
            "androidApp/src/androidTest/kotlin/Foo.kt",
            "androidApp/src/main/kotlin/FooTest.kt",
            "iosApp/iosAppTests/GameTests.swift",
            "iosApp/iosAppUITests/Launch.swift",
            ".github/scripts/test_merge_gate.py",
            "protocol/vectors/v1/hello.json",
        ]:
            with self.subTest(path=path):
                self.assertTrue(merge_gate.is_test_path(path))
        for path in [
            "shared/src/commonMain/kotlin/app/randompic/game/Engine.kt",
            "androidApp/src/main/kotlin/app/randompic/ui/Contest.kt",
            "docs/testing.md",
        ]:
            with self.subTest(path=path):
                self.assertFalse(merge_gate.is_test_path(path))

    def test_test_file_moved_out_of_the_test_sources_needs_a_human(self):
        files = [
            file_entry(
                "docs/EngineTest.txt",
                status="renamed",
                previous_filename="shared/src/commonTest/kotlin/EngineTest.kt",
                patch=None,
                changes=0,
            )
        ]
        self.assertEqual(evaluate(files=files).action, merge_gate.NEEDS_HUMAN)

    def test_test_file_moved_between_test_sources_is_fine(self):
        files = [
            file_entry(
                "shared/src/commonTest/kotlin/app/randompic/game/EngineTest.kt",
                status="renamed",
                previous_filename="shared/src/commonTest/kotlin/EngineTest.kt",
                patch=None,
                changes=0,
            )
        ]
        self.assertEqual(evaluate(files=files).action, merge_gate.MERGE)

    def test_added_skip_markers_need_a_human(self):
        cases = [
            ("shared/src/commonTest/kotlin/FooTest.kt", "+    @Ignore"),
            ("shared/src/commonTest/kotlin/FooTest.kt", "+    @kotlin.test.Ignore @Test fun a() {}"),
            ("androidApp/src/test/kotlin/FooTest.kt", "+    @Ignore(\"flaky\")"),
            ("androidApp/src/test/java/FooTest.java", "+    @Disabled"),
            ("androidApp/src/test/kotlin/FooTest.kt", "+    @DisabledOnOs(OS.LINUX)"),
            ("iosApp/iosAppTests/GameTests.swift", "+        throw XCTSkip(\"later\")"),
            ("iosApp/iosAppTests/GameTests.swift", "+        try XCTSkipIf(true)"),
            ("iosApp/iosAppTests/GameTests.swift", "+    @Test(.disabled(\"later\")) func a() {}"),
            (".github/scripts/test_x.py", "+    @unittest.skip(\"later\")"),
            ("shared/src/commonMain/kotlin/Odd.kt", "+    @Ignore"),
        ]
        for path, line in cases:
            with self.subTest(path=path, line=line):
                files = [file_entry(path, patch=f"@@ -1 +1,2 @@\n context\n{line}")]
                decision = merge_gate.find_weakened_tests(files)
                self.assertEqual(len(decision), 1, decision)
                self.assertIn(path, decision[0])

    def test_removed_or_unrelated_lines_are_not_skip_markers(self):
        cases = [
            ("shared/src/commonTest/kotlin/FooTest.kt", "-    @Ignore"),
            ("shared/src/commonTest/kotlin/FooTest.kt", " @Ignore"),
            ("androidApp/src/main/kotlin/Parcel.kt", "+    @IgnoredOnParcel val x: Int = 0"),
            ("androidApp/src/main/kotlin/Ui.kt", "+    Modifier.semantics { disabled() }"),
            ("androidApp/src/main/kotlin/Ui.kt", "+    val m = Modifier.disabled(true)"),
            ("iosApp/iosApp/Views/Vote.swift", "+    @Ignore var cache: Int"),
            ("docs/testing.md", "+Never use @Ignore."),
        ]
        for path, line in cases:
            with self.subTest(path=path, line=line):
                files = [file_entry(path, patch=f"@@ -1 +1,2 @@\n context\n{line}")]
                self.assertEqual(merge_gate.find_weakened_tests(files), [])

    def test_mass_removal_of_assertions_needs_a_human(self):
        patch = "\n".join(
            [
                "@@ -1,6 +1,2 @@",
                " fun scores() {",
                "-    assertEquals(3, score)",
                "-    assertTrue(game.isOver)",
                "-    assertFailsWith<IllegalStateException> { game.vote() }",
                "+    assertEquals(3, score)",
                "-    assertContentEquals(expected, actual)",
                " }",
            ]
        )
        files = [file_entry("shared/src/commonTest/kotlin/ScoreTest.kt", patch=patch)]
        reasons = merge_gate.find_weakened_tests(files)
        self.assertEqual(len(reasons), 1, reasons)
        self.assertIn("4", reasons[0])

    def test_assertions_moved_between_test_files_are_fine(self):
        removed = "@@ -1,4 +1 @@\n-assertEquals(1, a)\n-assertEquals(2, b)\n-assertEquals(3, c)\n x"
        added = "@@ -1 +1,4 @@\n+assertEquals(1, a)\n+assertEquals(2, b)\n+assertEquals(3, c)\n x"
        files = [
            file_entry("shared/src/commonTest/kotlin/ATest.kt", patch=removed),
            file_entry("shared/src/commonTest/kotlin/BTest.kt", patch=added),
        ]
        self.assertEqual(merge_gate.find_weakened_tests(files), [])

    def test_assertions_outside_the_tests_are_not_counted(self):
        patch = "@@ -1,3 +1 @@\n-assert(a > 0)\n-assert(b > 0)\n-assert(c > 0)\n x"
        files = [file_entry("shared/src/commonMain/kotlin/app/randompic/game/Engine.kt", patch=patch)]
        self.assertEqual(merge_gate.find_weakened_tests(files), [])

    def test_a_couple_of_removed_assertions_are_tolerated(self):
        patch = "@@ -1,3 +1 @@\n-assertEquals(1, a)\n-XCTAssertTrue(b)\n x"
        files = [file_entry("iosApp/iosAppTests/ATests.swift", patch=patch)]
        self.assertEqual(merge_gate.find_weakened_tests(files), [])

    def test_assertions_in_each_language_are_counted(self):
        for line in [
            "assertEquals(1, a)",
            "assertFails { boom() }",
            "assertFailsWith<IllegalStateException> { boom() }",
            "XCTAssertEqual(a, 1)",
            "XCTFail(\"no\")",
            "#expect(a == 1)",
            "try #require(a)",
            "self.assertEqual(a, 1)",
            "assert a == 1",
        ]:
            with self.subTest(line=line):
                self.assertTrue(merge_gate.is_assertion(line))
        for line in ["val asserted = true", "// see the assertion above", "doesNotAssert(x)"]:
            with self.subTest(line=line):
                self.assertFalse(merge_gate.is_assertion(line))

    def test_removed_test_functions_need_a_human(self):
        cases = [
            ("shared/src/commonTest/kotlin/ScoreTest.kt", "-    @Test", "-    fun scoresTwice() {"),
            ("iosApp/iosAppTests/GameTests.swift", "-    func testScoresTwice() {", "-        game.vote()"),
            ("iosApp/iosAppTests/GameTests.swift", "-    @Test(\"scores twice\") func scoresTwice() {", "-    }"),
            (".github/scripts/test_x.py", "-    def test_scores_twice(self):", "-        pass"),
        ]
        for path, *lines in cases:
            with self.subTest(path=path, line=lines[0]):
                patch = "\n".join(["@@ -1,3 +1 @@", " class A {", *lines])
                reasons = merge_gate.find_weakened_tests([file_entry(path, patch=patch)])
                self.assertEqual(len(reasons), 1, reasons)
                self.assertIn(path, reasons[0])

    def test_renamed_or_moved_test_functions_are_fine(self):
        patch = "@@ -1,2 +1,2 @@\n-    @Test fun oldName() {\n+    @Test fun newName() {"
        files = [file_entry("shared/src/commonTest/kotlin/ScoreTest.kt", patch=patch)]
        self.assertEqual(merge_gate.find_weakened_tests(files), [])
        files = [
            file_entry("shared/src/commonTest/kotlin/ATest.kt", patch="@@ -1 +0,0 @@\n-    @Test"),
            file_entry("shared/src/commonTest/kotlin/BTest.kt", patch="@@ -0,0 +1 @@\n+    @Test"),
        ]
        self.assertEqual(merge_gate.find_weakened_tests(files), [])

    def test_changed_protocol_vector_needs_a_human(self):
        for status in ["modified", "renamed"]:
            with self.subTest(status=status):
                files = [
                    file_entry(
                        "protocol/vectors/v1/vote.json",
                        status=status,
                        previous_filename="protocol/vectors/v1/vote-old.json" if status == "renamed" else None,
                        patch='@@ -1 +1 @@\n-{"v": 1}\n+{"v": 2}',
                    )
                ]
                reasons = merge_gate.find_weakened_tests(files)
                self.assertEqual(len(reasons), 1, reasons)
                self.assertIn("PROTOCOL_VERSION", reasons[0])

    def test_new_protocol_vector_is_fine(self):
        files = [file_entry("protocol/vectors/v2/vote.json", status="added", patch='@@ -0,0 +1 @@\n+{"v": 2}')]
        self.assertEqual(merge_gate.find_weakened_tests(files), [])

    def test_source_file_without_a_patch_cannot_be_verified(self):
        files = [file_entry("shared/src/commonMain/kotlin/Huge.kt", patch=None, changes=5000)]
        decision = evaluate(files=files)
        self.assertEqual(decision.action, merge_gate.NEEDS_HUMAN)
        self.assertTrue(any("Huge.kt" in r for r in decision.reasons))

    def test_binary_file_without_a_patch_is_fine(self):
        files = [file_entry("androidApp/src/main/res/drawable/logo.png", status="added", patch=None)]
        self.assertEqual(evaluate(files=files).action, merge_gate.MERGE)


class ChecksTest(unittest.TestCase):
    def test_green_ci_on_the_last_commit(self):
        self.assertEqual(merge_gate.summarize_checks(GREEN_CHECKS)[0], "success")

    def test_missing_ci_ok_means_wait(self):
        state, reasons = merge_gate.summarize_checks([check("Detect changes")])
        self.assertEqual(state, "pending")
        self.assertTrue(any("ci-ok" in r for r in reasons))

    def test_running_check_means_wait(self):
        checks = GREEN_CHECKS + [check("gitleaks", status="in_progress", conclusion=None)]
        self.assertEqual(merge_gate.summarize_checks(checks)[0], "pending")

    def test_failed_or_cancelled_check_means_failure(self):
        for conclusion in ["failure", "cancelled", "timed_out", "action_required", "stale"]:
            with self.subTest(conclusion=conclusion):
                checks = GREEN_CHECKS + [check("gitleaks", conclusion=conclusion)]
                self.assertEqual(merge_gate.summarize_checks(checks)[0], "failure")

    def test_red_ci_ok_means_failure(self):
        checks = [check("Tests, lint and build", conclusion="failure"), check("ci-ok", conclusion="failure")]
        self.assertEqual(merge_gate.summarize_checks(checks)[0], "failure")

    def test_the_merge_workflow_ignores_its_own_check(self):
        checks = GREEN_CHECKS + [check(merge_gate.OWN_CHECK, status="in_progress", conclusion=None)]
        self.assertEqual(merge_gate.summarize_checks(checks)[0], "success")


class EvaluateTest(unittest.TestCase):
    def test_clean_pull_request_is_merged(self):
        decision = evaluate()
        self.assertEqual(decision.action, merge_gate.MERGE, decision.reasons)

    def test_documentation_only_pull_request_is_merged(self):
        files = [file_entry("docs/adr/0002-merge-workflow.md", status="added")]
        self.assertEqual(evaluate(files=files).action, merge_gate.MERGE)

    def test_pending_ci_means_wait(self):
        checks = [check("Detect changes"), check("ci-ok", status="queued", conclusion=None)]
        self.assertEqual(evaluate(checks=checks).action, merge_gate.WAIT)

    def test_red_ci_means_wait_without_a_label(self):
        checks = [check("Tests, lint and build", conclusion="failure"), check("ci-ok", conclusion="failure")]
        decision = evaluate(checks=checks)
        self.assertEqual(decision.action, merge_gate.WAIT)

    def test_hold_labels_are_respected(self):
        for label in ["needs-human", "blocked"]:
            with self.subTest(label=label):
                pr = pull(labels=[{"name": "in-progress"}, {"name": label}], changed_files=2)
                self.assertEqual(evaluate(pr=pr).action, merge_gate.SKIP)

    def test_never_merges_into_another_base(self):
        for base in ["main", "release", "feature/x"]:
            with self.subTest(base=base):
                pr = pull(base={"ref": base, "repo": {"full_name": REPO}}, changed_files=2)
                self.assertEqual(evaluate(pr=pr).action, merge_gate.SKIP)

    def test_draft_closed_and_merged_pull_requests_are_skipped(self):
        for pr in [
            pull(draft=True, changed_files=2),
            pull(state="closed", changed_files=2),
            pull(state="closed", merged=True, changed_files=2),
        ]:
            with self.subTest(pr={k: pr[k] for k in ("draft", "state", "merged")}):
                self.assertEqual(evaluate(pr=pr).action, merge_gate.SKIP)

    def test_pull_request_from_a_fork_needs_a_human(self):
        for head_repo in [{"full_name": "someone/randompic-app"}, None]:
            with self.subTest(head_repo=head_repo):
                pr = pull(
                    head={"ref": "patch-1", "sha": HEAD_SHA, "repo": head_repo},
                    changed_files=2,
                )
                self.assertEqual(evaluate(pr=pr).action, merge_gate.NEEDS_HUMAN)

    def test_truncated_file_list_needs_a_human(self):
        pr = pull(changed_files=3500)
        decision = evaluate(pr=pr)
        self.assertEqual(decision.action, merge_gate.NEEDS_HUMAN)

    def test_needs_human_wins_over_red_ci(self):
        files = [file_entry(".github/workflows/ci.yml")]
        checks = [check("ci-ok", conclusion="failure")]
        self.assertEqual(evaluate(files=files, checks=checks).action, merge_gate.NEEDS_HUMAN)

    def test_all_reasons_are_reported(self):
        files = [
            file_entry("gradle/libs.versions.toml"),
            file_entry("shared/src/commonTest/kotlin/FooTest.kt", status="removed"),
        ]
        decision = evaluate(files=files)
        self.assertEqual(decision.action, merge_gate.NEEDS_HUMAN)
        self.assertEqual(len(decision.reasons), 2, decision.reasons)


class FakeGitHub:
    def __init__(self, pr, files, checks, merge_status=200, issues=None):
        self.pr = pr
        # number -> issue as the API returns it; a missing number answers 404.
        self.issues = issues or {}
        self.closed = []
        self.labels_removed = []
        self.files = files
        self.checks = checks
        self.merge_status = merge_status
        self.labels_added = []
        self.comments = []
        self.merges = []

    def get_pull(self, number):
        assert number == self.pr["number"]
        return self.pr

    def list_pull_files(self, number):
        return self.files

    def list_check_runs(self, sha):
        assert sha == self.pr["head"]["sha"]
        return self.checks

    def pulls_for_commit(self, sha):
        # GitHub lists the pull request for any of its commits, not only its last one.
        return [self.pr]

    def add_label(self, number, label):
        self.labels_added.append((number, label))

    def create_comment(self, number, body):
        self.comments.append((number, body))

    def merge(self, number, sha):
        self.merges.append((number, sha))
        return self.merge_status, "message from GitHub"

    def get_issue(self, number):
        if number not in self.issues:
            raise merge_gate.GitHubError(f"GET /issues/{number}: HTTP 404")
        return self.issues[number]

    def close_issue(self, number):
        self.closed.append(number)

    def remove_label(self, number, label):
        self.labels_removed.append((number, label))


def issue(number, state="open", labels=("in-progress",), pull_request=False):
    item = {"number": number, "state": state, "labels": [{"name": name} for name in labels]}
    if pull_request:
        item["pull_request"] = {"url": "…"}
    return item


class ProcessTest(unittest.TestCase):
    def process(self, gh, dry_run=False):
        return merge_gate.process_pull(gh, 42, PATTERNS, REPO, dry_run=dry_run)

    def test_clean_pull_request_is_squash_merged_at_the_checked_commit(self):
        gh = FakeGitHub(pull(changed_files=2), CLEAN_FILES, GREEN_CHECKS)
        decision = self.process(gh)
        self.assertEqual(decision.action, merge_gate.MERGE)
        self.assertEqual(gh.merges, [(42, HEAD_SHA)])
        self.assertEqual(gh.labels_added, [])
        self.assertEqual(gh.comments, [])

    def test_sensitive_pull_request_gets_the_label_and_a_comment(self):
        gh = FakeGitHub(pull(changed_files=1), [file_entry("gradle/libs.versions.toml")], GREEN_CHECKS)
        decision = self.process(gh)
        self.assertEqual(decision.action, merge_gate.NEEDS_HUMAN)
        self.assertEqual(gh.merges, [])
        self.assertEqual(gh.labels_added, [(42, "needs-human")])
        self.assertEqual(len(gh.comments), 1)
        body = gh.comments[0][1]
        self.assertIn("needs-human", body)
        self.assertIn("gradle/libs.versions.toml", body)
        self.assertIn("gradle/**", body)

    def test_waiting_pull_request_is_left_alone(self):
        checks = [check("ci-ok", status="in_progress", conclusion=None)]
        gh = FakeGitHub(pull(changed_files=2), CLEAN_FILES, checks)
        self.assertEqual(self.process(gh).action, merge_gate.WAIT)
        self.assertEqual((gh.merges, gh.labels_added, gh.comments), ([], [], []))

    def test_dry_run_writes_nothing(self):
        gh = FakeGitHub(pull(changed_files=1), [file_entry("gradlew")], GREEN_CHECKS)
        self.assertEqual(self.process(gh, dry_run=True).action, merge_gate.NEEDS_HUMAN)
        gh = FakeGitHub(pull(changed_files=2), CLEAN_FILES, GREEN_CHECKS)
        self.assertEqual(self.process(gh, dry_run=True).action, merge_gate.MERGE)
        self.assertEqual((gh.merges, gh.labels_added, gh.comments), ([], [], []))

    def test_merge_refused_by_github_is_reported_not_retried(self):
        for status in (405, 409):
            with self.subTest(status=status):
                gh = FakeGitHub(pull(changed_files=2), CLEAN_FILES, GREEN_CHECKS, merge_status=status)
                decision = self.process(gh)
                self.assertEqual(decision.action, merge_gate.WAIT)
                self.assertEqual(len(gh.merges), 1)
                self.assertTrue(any("message from GitHub" in r for r in decision.reasons))

    def test_unexpected_merge_error_is_raised(self):
        gh = FakeGitHub(pull(changed_files=2), CLEAN_FILES, GREEN_CHECKS, merge_status=500)
        with self.assertRaises(merge_gate.GitHubError):
            self.process(gh)

    def test_pull_requests_are_found_from_a_commit(self):
        gh = FakeGitHub(pull(changed_files=2), CLEAN_FILES, GREEN_CHECKS)
        self.assertEqual(merge_gate.pull_numbers_for_commit(gh, HEAD_SHA), [42])
        # An older commit of the branch: the run for the last commit decides.
        self.assertEqual(merge_gate.pull_numbers_for_commit(gh, "b" * 40), [])
        gh.pr = pull(state="closed")
        self.assertEqual(merge_gate.pull_numbers_for_commit(gh, HEAD_SHA), [])


class ClosingReferencesTest(unittest.TestCase):
    def refs(self, body):
        return merge_gate.closing_issue_numbers(body, REPO)

    def test_every_closing_keyword_in_any_case(self):
        for keyword in ("close", "closes", "closed", "fix", "fixes", "fixed", "resolve", "resolves", "resolved"):
            for variant in (keyword, keyword.upper(), keyword.capitalize()):
                with self.subTest(variant=variant):
                    self.assertEqual(self.refs(f"{variant} #12"), [12])

    def test_several_issues_in_order_without_repeats(self):
        body = "Fixes #12\n\nAlso closes #3, resolves: #12 and Fixes #40."
        self.assertEqual(self.refs(body), [12, 3, 40])

    def test_same_repository_named_in_full_counts(self):
        self.assertEqual(self.refs(f"Fixes {REPO}#7"), [7])
        self.assertEqual(self.refs(f"Fixes {REPO.upper()}#7"), [7])

    def test_references_to_another_repository_are_ignored(self):
        self.assertEqual(self.refs("Fixes RandomPic/randompic-spec#7 and fixes #8"), [8])

    def test_mentions_without_a_keyword_are_ignored(self):
        body = "Depends on #5, see #6. Prefixes #7 and unfixed #8 are not keywords. Fixes # 9. Fixes #10a"
        self.assertEqual(self.refs(body), [])

    def test_empty_or_missing_body(self):
        self.assertEqual(self.refs(""), [])
        self.assertEqual(self.refs(None), [])


class CloseLinkedIssuesTest(unittest.TestCase):
    def process(self, gh):
        return merge_gate.process_pull(gh, 42, PATTERNS, REPO)

    def test_a_merge_closes_the_fixed_issues_and_takes_off_in_progress(self):
        pr = pull(changed_files=2, body="Fixes #19\nCloses #20")
        gh = FakeGitHub(pr, CLEAN_FILES, GREEN_CHECKS, issues={19: issue(19), 20: issue(20, labels=())})
        decision = self.process(gh)
        self.assertEqual(decision.action, merge_gate.MERGE)
        self.assertEqual(gh.closed, [19, 20])
        self.assertEqual(gh.labels_removed, [(19, "in-progress")])
        self.assertIn("Issue #19 fermée", decision.reasons)

    def test_an_issue_already_closed_only_loses_in_progress(self):
        pr = pull(changed_files=2, body="Fixes #19")
        gh = FakeGitHub(pr, CLEAN_FILES, GREEN_CHECKS, issues={19: issue(19, state="closed")})
        self.process(gh)
        self.assertEqual(gh.closed, [])
        self.assertEqual(gh.labels_removed, [(19, "in-progress")])

    def test_a_pull_request_named_by_a_keyword_is_left_alone(self):
        pr = pull(changed_files=2, body="Fixes #41")
        gh = FakeGitHub(pr, CLEAN_FILES, GREEN_CHECKS, issues={41: issue(41, pull_request=True)})
        self.process(gh)
        self.assertEqual((gh.closed, gh.labels_removed), ([], []))

    def test_nothing_is_closed_unless_the_merge_succeeds(self):
        cases = [
            ("refused", {"merge_status": 405}, GREEN_CHECKS, CLEAN_FILES),
            ("moved", {"merge_status": 409}, GREEN_CHECKS, CLEAN_FILES),
            ("waiting", {}, [check("ci-ok", status="in_progress", conclusion=None)], CLEAN_FILES),
            ("needs a human", {}, GREEN_CHECKS, [file_entry("gradlew")]),
        ]
        for name, options, checks, files in cases:
            with self.subTest(name):
                pr = pull(changed_files=len(files), body="Fixes #19")
                gh = FakeGitHub(pr, files, checks, issues={19: issue(19)}, **options)
                self.process(gh)
                self.assertEqual((gh.closed, gh.labels_removed), ([], []))

    def test_nothing_is_closed_on_a_dry_run(self):
        pr = pull(changed_files=2, body="Fixes #19")
        gh = FakeGitHub(pr, CLEAN_FILES, GREEN_CHECKS, issues={19: issue(19)})
        merge_gate.process_pull(gh, 42, PATTERNS, REPO, dry_run=True)
        self.assertEqual((gh.merges, gh.closed), ([], []))

    def test_an_unreadable_issue_is_reported_and_the_others_still_closed(self):
        pr = pull(changed_files=2, body="Fixes #404 and fixes #19")
        gh = FakeGitHub(pr, CLEAN_FILES, GREEN_CHECKS, issues={19: issue(19)})
        decision = self.process(gh)
        self.assertEqual(decision.action, merge_gate.MERGE)
        self.assertEqual(gh.closed, [19])
        self.assertTrue(any("#404 non mise à jour" in reason for reason in decision.reasons))

    def test_a_merge_without_closing_keyword_touches_no_issue(self):
        pr = pull(changed_files=2, body="Refs #19")
        gh = FakeGitHub(pr, CLEAN_FILES, GREEN_CHECKS, issues={19: issue(19)})
        self.process(gh)
        self.assertEqual((gh.closed, gh.labels_removed), ([], []))


class RecordingGitHub(merge_gate.GitHub):
    """The real client, with the HTTP layer replaced by canned answers."""

    def __init__(self, answers):
        super().__init__("token", REPO, "https://api.example.test/")
        self.answers = list(answers)
        self.requests = []

    def _request(self, method, url, body=None):
        self.requests.append((method, url, body))
        status, payload = self.answers.pop(0)
        return status, payload, {}


class GitHubClientTest(unittest.TestCase):
    def test_merge_is_a_squash_pinned_to_the_checked_commit(self):
        gh = RecordingGitHub([(200, {"merged": True, "message": "merged"})])
        self.assertEqual(gh.merge(42, HEAD_SHA), (200, "merged"))
        self.assertEqual(
            gh.requests,
            [
                (
                    "PUT",
                    f"https://api.example.test/repos/{REPO}/pulls/42/merge",
                    {"merge_method": "squash", "sha": HEAD_SHA},
                )
            ],
        )

    def test_lists_are_read_page_by_page(self):
        first = [{"filename": f"f{i}"} for i in range(100)]
        gh = RecordingGitHub([(200, first), (200, [{"filename": "last"}])])
        self.assertEqual(len(gh.list_pull_files(42)), 101)
        self.assertEqual(
            [url for _, url, _ in gh.requests],
            [
                f"https://api.example.test/repos/{REPO}/pulls/42/files?per_page=100&page=1",
                f"https://api.example.test/repos/{REPO}/pulls/42/files?per_page=100&page=2",
            ],
        )

    def test_check_runs_are_unwrapped(self):
        gh = RecordingGitHub([(200, {"total_count": 1, "check_runs": [check("ci-ok")]})])
        self.assertEqual(gh.list_check_runs(HEAD_SHA), [check("ci-ok")])
        self.assertIn(f"/commits/{HEAD_SHA}/check-runs?", gh.requests[0][1])

    def test_label_and_comment_go_to_the_issue_endpoints(self):
        gh = RecordingGitHub([(200, []), (201, {})])
        gh.add_label(42, "needs-human")
        gh.create_comment(42, "body")
        self.assertEqual(
            gh.requests,
            [
                ("POST", f"https://api.example.test/repos/{REPO}/issues/42/labels", {"labels": ["needs-human"]}),
                ("POST", f"https://api.example.test/repos/{REPO}/issues/42/comments", {"body": "body"}),
            ],
        )

    def test_closing_an_issue_and_removing_its_label(self):
        gh = RecordingGitHub([(200, {}), (200, []), (404, {"message": "Label does not exist"})])
        gh.close_issue(19)
        gh.remove_label(19, "in-progress")
        gh.remove_label(20, "in-progress")
        self.assertEqual(
            gh.requests,
            [
                ("PATCH", f"https://api.example.test/repos/{REPO}/issues/19", {"state": "closed", "state_reason": "completed"}),
                ("DELETE", f"https://api.example.test/repos/{REPO}/issues/19/labels/in-progress", None),
                ("DELETE", f"https://api.example.test/repos/{REPO}/issues/20/labels/in-progress", None),
            ],
        )

    def test_a_refused_close_raises(self):
        gh = RecordingGitHub([(403, {"message": "Resource not accessible by integration"})])
        with self.assertRaises(merge_gate.GitHubError):
            gh.close_issue(19)

    def test_failed_read_raises(self):
        gh = RecordingGitHub([(404, {"message": "Not Found"})])
        with self.assertRaises(merge_gate.GitHubError):
            gh.get_pull(42)


if __name__ == "__main__":
    unittest.main()
