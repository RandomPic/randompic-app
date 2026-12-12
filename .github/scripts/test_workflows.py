"""Every workflow that checks pull requests must wake the merge workflow when it completes.

The merge workflow re-evaluates a pull request when one of the workflows named in its
`workflow_run.workflows` list completes. A checks workflow missing from that list leaves its
pull requests waiting for an unrelated event (see merge.yml). Standard library only: the
workflows are read line by line, not with a YAML parser.
"""

import re
import unittest
from pathlib import Path

WORKFLOWS = Path(__file__).resolve().parent.parent / "workflows"


def workflow_name(text):
    match = re.search(r"^name:\s*(.+?)\s*$", text, re.MULTILINE)
    return match.group(1).strip("'\"") if match else None


def checks_pull_requests(text):
    """True when the workflow starts on `pull_request` (not `pull_request_target`)."""
    return re.search(r"^  pull_request:\s*$", text, re.MULTILINE) is not None


def merge_listens_to(text):
    match = re.search(r"^\s*workflows:\s*\[(.*)\]\s*$", text, re.MULTILINE)
    if not match:
        return set()
    return {name.strip().strip("'\"") for name in match.group(1).split(",")}


class WorkflowsTest(unittest.TestCase):
    def test_the_merge_workflow_listens_to_every_checks_workflow(self):
        listened = merge_listens_to((WORKFLOWS / "merge.yml").read_text(encoding="utf-8"))
        checks = {
            workflow_name(text)
            for text in (path.read_text(encoding="utf-8") for path in WORKFLOWS.glob("*.yml"))
            if checks_pull_requests(text)
        }
        self.assertIn("CI", checks)
        self.assertEqual(set(), checks - listened, "add these workflows to merge.yml workflow_run")

    def test_the_helpers_read_the_workflow_syntax(self):
        text = "name: iOS CI\non:\n  pull_request:\n    branches: [dev]\n"
        self.assertEqual("iOS CI", workflow_name(text))
        self.assertTrue(checks_pull_requests(text))
        self.assertFalse(checks_pull_requests("on:\n  pull_request_target:\n"))
        self.assertEqual({"CI", "iOS CI"}, merge_listens_to("    workflows: [CI, iOS CI]\n"))


if __name__ == "__main__":
    unittest.main()
