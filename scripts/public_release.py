"""Confirm that clients can reach the ERP and receive the verified frontend assets."""
import json
import os
import time
from html.parser import HTMLParser
from pathlib import Path
from urllib.error import URLError

from deploy_release import ISSUER, ORIGIN, fetch, release_proof, validate_readiness


class AssetLinks(HTMLParser):
    def __init__(self):
        super().__init__()
        self.paths = set()

    def handle_starttag(self, tag, attrs):
        for name, value in attrs:
            if name in ("src", "href") and value and value.startswith("/assets/"):
                self.paths.add(value)


def links(markup):
    parser = AssetLinks()
    parser.feed(markup)
    return parser.paths


def confirmed(proof, seconds):
    """Whether the public receipt reaches this proof within the time; a site mid-restart is only asked again."""
    deadline = time.monotonic() + seconds
    while True:
        try:
            if json.loads(fetch(ORIGIN + "/erp-release.json")) == {"proof": proof}:
                return True
        except (URLError, ValueError, TimeoutError):
            pass
        if time.monotonic() >= deadline:
            return False
        time.sleep(10)


def verify(root):
    validate_readiness(fetch(ORIGIN + "/api/ready"))
    if json.loads(fetch(ISSUER + "/.well-known/openid-configuration"))["issuer"] != ISSUER:
        raise ValueError("Unexpected public issuer.")
    expected = links((root / "index.html").read_text(encoding="utf8"))
    if not expected or links(fetch(ORIGIN + "/").decode("utf8")) != expected:
        raise ValueError("Public index references a different release.")
    for asset in sorted((root / "assets").rglob("*")):
        if asset.is_file() and fetch(ORIGIN + "/" + asset.relative_to(root).as_posix()) != asset.read_bytes():
            raise ValueError("Different public asset: " + asset.name)


if __name__ == "__main__":
    if "ERP_STAGED_PROOF" in os.environ:
        # The approval can come hours after the staging deployment, when another merge is already being tested there.
        if not confirmed(os.environ["ERP_STAGED_PROOF"], 60):
            raise SystemExit("Staging no longer serves this version: approve the most recent run instead.")
        raise SystemExit(0)
    if os.environ.get("ERP_ARTIFACT_ID"):
        receipt = {"sha": os.environ["GITHUB_SHA"], "run": int(os.environ["GITHUB_RUN_NUMBER"]),
                   "attempt": int(os.environ["GITHUB_RUN_ATTEMPT"]), "artifact": int(os.environ["ERP_ARTIFACT_ID"]),
                   "directory_checked": True}
        proof = release_proof(os.environ["ERP_RELEASE_PROOF_KEY"].strip().encode(), receipt)
        if not confirmed(proof, 600):
            raise SystemExit("The site did not confirm this SHA, artifact and identity directory within ten minutes.")
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf8") as output:
            output.write("proof=" + proof + "\n")
    verify(Path("artifacts/web"))
