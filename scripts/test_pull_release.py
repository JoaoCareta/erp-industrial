import json
import re
import tempfile
import unittest
from io import BytesIO
from pathlib import Path
from unittest.mock import patch

from deploy_release import SITES, release_proof
from pull_release import RUNS, api, eligible, poll, select_artifact


class PullReleaseTest(unittest.TestCase):
    def test_only_push_from_master_in_the_production_repository_is_eligible(self):
        run = dict(event="push", head_branch="master", status="in_progress", run_number=15,
                   path=".github/workflows/verify.yml", head_sha="a" * 40,
                   head_repository={"full_name": "JoaoCareta/erp-industrial"})
        self.assertTrue(eligible(run, 14))
        for change in (dict(event="pull_request"), dict(head_branch="feature"), dict(status="completed"),
                       dict(run_number=13), dict(head_repository={"full_name": "fork/erp-industrial"})):
            self.assertFalse(eligible(dict(run, **change), 14))

    def test_every_request_names_the_api_version_and_keeps_the_token_out_of_redirects(self):
        with patch("pull_release.build_opener") as opener:
            api(RUNS, "segredo")
        request = opener.return_value.open.call_args[0][0]
        self.assertEqual("2026-03-10", request.get_header("X-github-api-version"))
        self.assertNotIn("Authorization", request.headers)

    def test_receipt_for_an_active_release_requires_the_directory_check(self):
        release = {"sha": "a" * 40, "run": 15}
        run = dict(event="push", head_branch="master", status="in_progress", run_number=15,
                   path=".github/workflows/verify.yml", head_sha=release["sha"], id=22,
                   head_repository={"full_name": "JoaoCareta/erp-industrial"}, run_attempt=2)
        artifact = dict(name="production-directory-v1-2", expired=False, id=91)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "active.json").write_text(json.dumps(release))
            (root / "actions-token").write_text("test")
            (root / "proof-key").write_text("k" * 64)
            (root / "deploy.json").write_text("{}")
            receipt = root / "erp-release.json"
            def reply(path, token):
                # GitHub's status filter can leave a running deployment out, as it did on 16/12/2026.
                runs = [] if "status=" in path else [run]
                data = {"artifacts": [artifact]} if "/artifacts?" in path else {"workflow_runs": runs}
                return BytesIO(json.dumps(data).encode())
            with patch("pull_release.STORE", root), patch("pull_release.CONFIG", root), \
                    patch("deploy_release.WEB", root), patch("deploy_release.PROOF_KEY", root / "proof-key"), \
                    patch("pull_release.api", side_effect=reply), \
                    patch("pull_release.check_configured_directory", create=True) as check:
                check.side_effect = RuntimeError("directory unavailable")
                with self.assertRaises(RuntimeError):
                    poll()
                self.assertFalse(receipt.exists())
                check.side_effect = None
                poll()
                expected = dict(release, attempt=2, artifact=91, directory_checked=True)
                self.assertEqual(json.loads(receipt.read_text()), {"proof": release_proof(b"k" * 64, expected)})

    def test_workflow_publishes_only_the_versioned_package_for_the_current_attempt(self):
        workflow = (Path(__file__).resolve().parents[1] / ".github/workflows/verify.yml").read_text(encoding="utf8")
        names = re.findall(r"^ +name: (.+)\n +path: package/release\.tar\.gz$", workflow, re.MULTILINE)
        self.assertEqual(names, [SITES[site].package + "-${{ github.run_attempt }}" for site in ("staging", "production")])
        first, retry = [dict(name=names[1].replace("${{ github.run_attempt }}", str(attempt)), expired=False, id=attempt)
                        for attempt in (1, 2)]
        legacy = dict(name="production-2", expired=False, id=81)
        self.assertNotEqual(retry["name"], legacy["name"])  # The installed legacy worker matches this exact name.
        self.assertEqual(select_artifact([legacy, first, retry], 2), retry)
        self.assertIsNone(select_artifact([legacy, first, dict(retry, expired=True)], 2))
        # O pacote do staging existe antes da aprovação: a produção não pode aceitá-lo.
        self.assertIsNone(select_artifact([dict(retry, name=names[0].replace("${{ github.run_attempt }}", "2"))], 2))

    def test_production_waits_for_staging_and_receives_the_same_package(self):
        workflow = (Path(__file__).resolve().parents[1] / ".github/workflows/verify.yml").read_text(encoding="utf8")
        staging, production = re.split(r"^  deploy:$", workflow.split("\n  staging:\n")[1], flags=re.MULTILINE)
        self.assertIn("name: staging\n", staging)
        self.assertIn("ERP_SITE: staging", staging)
        self.assertIn("needs: [merged-release, staging]", production)
        self.assertIn("environment: production", production)
        self.assertIn("artifact-ids: '${{ needs.staging.outputs.artifact }}'", production)
        self.assertNotIn("build_bundle", production)
        # A conferência do staging vem antes de existir um pacote que o servidor de produção aceite.
        self.assertLess(production.index("ERP_STAGED_PROOF"), production.index(SITES["production"].package))


if __name__ == "__main__":
    unittest.main()
