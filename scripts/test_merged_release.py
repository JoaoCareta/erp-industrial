"""Verify the pull request that made a commit eligible for deployment."""
import json
import subprocess
import unittest
from unittest.mock import patch

from merged_release import is_merged_release


class MergedReleaseTest(unittest.TestCase):
    repository = "example/erp"
    branch = "master"
    sha = "a" * 40

    def pull(self, *, branch="master", sha=None, merged=True, repository=None):
        return {
            "baseRefName": branch, "baseRepository": {"nameWithOwner": repository or self.repository}, "merged": merged,
            "mergeCommit": {"oid": sha or self.sha} if merged else None,
        }

    def page(self, *pulls):
        return {"data": {"repository": {"object": {"associatedPullRequests": {"nodes": list(pulls)}}}}}

    @patch("subprocess.check_output")
    def test_recognizes_exact_merge_on_a_later_page(self, api):
        api.return_value = json.dumps([self.page(self.pull(merged=False)), self.page(self.pull())])
        self.assertTrue(is_merged_release(self.repository, self.branch, self.sha))
        command = api.call_args.args[0]
        self.assertEqual(["gh", "api", "graphql", "--paginate", "--slurp"], command[:5])
        for variable in ("owner=example", "name=erp", "oid=" + self.sha):
            self.assertIn(variable, command)

    @patch("subprocess.check_output")
    def test_direct_push_or_unrelated_merges_do_not_deploy(self, api):
        for pulls in ([], [self.pull(merged=False)], [self.pull(branch="develop")], [self.pull(sha="b" * 40)],
                      [self.pull(repository="example/another-erp")]):
            with self.subTest(pulls=pulls):
                api.return_value = json.dumps([self.page(*pulls)])
                self.assertFalse(is_merged_release(self.repository, self.branch, self.sha))

    @patch("subprocess.check_output")
    def test_an_unknown_commit_fails_the_job(self, api):
        api.return_value = json.dumps([{"data": {"repository": {"object": None}}}])
        with self.assertRaises(TypeError):
            is_merged_release(self.repository, self.branch, self.sha)

    @patch("subprocess.check_output")
    def test_api_error_fails_the_job(self, api):
        api.side_effect = subprocess.CalledProcessError(1, "gh api")
        with self.assertRaises(subprocess.CalledProcessError):
            is_merged_release(self.repository, self.branch, self.sha)


if __name__ == "__main__":
    unittest.main()
