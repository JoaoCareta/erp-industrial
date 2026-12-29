"""Install the tested web and JVM artifacts on the Mundo Eduk application host."""
import argparse
import hashlib
import hmac
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import tarfile
import tempfile
import time
from http.client import HTTPException
from typing import NamedTuple
from urllib.request import Request, urlopen
from uuid import uuid4

INDEX = "index.html"


class Site(NamedTuple):
    """One installation of the ERP: public address, loopback services, folders and Actions package."""
    origin: str
    api: str
    auth: str
    folder: str
    public: str
    package: str

    @property
    def issuer(self):
        return self.origin + "/auth/realms/industrial"

    @property
    def config(self):
        return Path.home() / ".config" / self.folder

    @property
    def store(self):
        return Path.home() / ".local/share" / self.folder

    @property
    def web(self):
        return Path.home() / self.public


SITES = {
    "production": Site("https://mundoeduk.lufan.com.br", "http://127.0.0.1:38080", "http://127.0.0.1:38081/auth",
                       "erp-industrial", "public_html", "production-directory-v1"),
    "staging": Site("https://staging.mundoeduk.lufan.com.br", "http://127.0.0.1:38180", "http://127.0.0.1:38181/auth",
                    "erp-industrial-staging", "public_html/staging", "staging-directory-v1"),
}
# The host units and the workflow name the site. Without a name it is production, as the installed units expect.
SITE = SITES[os.environ.get("ERP_SITE", "production")]
ORIGIN, ISSUER, CONFIG, STORE = SITE.origin, SITE.issuer, SITE.config, SITE.store
# Written and read by path, so they are fixed here instead of coming from deploy.json.
WEB, PROOF_KEY = SITE.web, SITE.config / "release-proof-key"


def unpack_release(bundle, destination):
    """Unpack only regular files and directories in the two artifact trees."""
    with tarfile.open(bundle, "r:gz") as archive:
        for member in archive:
            path = PurePosixPath(member.name)
            if (not path.parts or path.parts[0] not in ("api", "web")
                    or ".." in path.parts or "\\" in member.name or ":" in member.name):
                raise ValueError("Unexpected release path: " + member.name)
            target = destination / path
            if member.isdir():
                target.mkdir(parents=True, exist_ok=True)
            elif member.isfile():
                target.parent.mkdir(parents=True, exist_ok=True)
                with archive.extractfile(member) as source, target.open("xb") as output:
                    shutil.copyfileobj(source, output)
                target.chmod(0o755 if member.mode & 0o111 else 0o644)
            else:
                raise ValueError("Unexpected release entry: " + member.name)

    for name in ("web/index.html", "api/lib/erp-industrial.jar", "api/bin/erp-industrial"):
        if not (destination / name).is_file():
            raise ValueError("Incomplete release, missing " + name)


def atomic_write(path, data, mode=0o644):
    """Write on the destination filesystem so readers always see a complete file."""
    fd, staged = tempfile.mkstemp(dir=str(path.parent))
    try:
        with os.fdopen(fd, "wb") as stream:
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
        os.chmod(staged, mode)
        os.replace(staged, str(path))
    finally:
        if os.path.exists(staged):
            os.unlink(staged)


def current_lib(path):
    if not path.is_symlink():
        raise ValueError("Initialize the production API lib symlink during the MariaDB cutover.")
    return path.resolve(strict=True)


def switch_lib(link, target):
    with tempfile.TemporaryDirectory(dir=str(link.parent)) as temp:
        staged = Path(temp) / "lib"
        staged.symlink_to(target, target_is_directory=True)
        os.replace(str(staged), str(link))


def publish_assets(source, web):
    """Retain old hashed assets so already-open pages can still load their code."""
    docroot = web.resolve()
    for item in source.rglob("*"):
        relative = item.relative_to(source)
        if relative == Path(INDEX):
            continue
        if relative.parts[0] != "assets":
            raise ValueError("Unexpected web artifact outside assets: " + str(relative))
        target = docroot / relative
        if target.resolve() != target or target.is_symlink():
            raise ValueError("Unexpected symlink in the Apache assets directory: " + str(relative))
        copy_asset(item, target, relative)


def copy_asset(item, target, relative):
    """An asset already published must keep its content: the hash in its name promises it."""
    if item.is_dir():
        target.mkdir(parents=True, exist_ok=True)
        return
    data = item.read_bytes()
    if not target.exists():
        target.parent.mkdir(parents=True, exist_ok=True)
        atomic_write(target, data)
    elif target.read_bytes() != data:
        raise ValueError("A published asset already has different content: " + str(relative))


def release_proof(key, receipt):
    """Keyed digest of the receipt: GitHub, holding the same key, confirms the version the site never exposes."""
    canonical = json.dumps(receipt, sort_keys=True, separators=(",", ":")).encode()
    return hmac.new(key, canonical, hashlib.sha256).hexdigest()


def proof_key():
    key = PROOF_KEY.read_bytes().strip()
    if len(key) < 32:
        raise ValueError("The release proof key must hold at least 32 bytes.")
    return key


def publish_receipt(receipt):
    """Replace the public receipt with a proof of the active release, for automatic and manual deployments alike."""
    proof = release_proof(proof_key(), receipt)
    atomic_write(WEB / "erp-release.json", json.dumps({"proof": proof}).encode())


def fetch(url):
    request = Request(url + "?erp_check=" + uuid4().hex, headers={
        "Cache-Control": "no-cache",
        "User-Agent": "ERP-Industrial-Deployment/1.0 (+https://github.com/JoaoCareta/erp-industrial)",
    })
    with urlopen(request, timeout=5) as response:
        return response.read()


def validate_readiness(payload, require_directory=True):
    status = json.loads(payload)
    if "ready" in status:
        if status["ready"] is not True:
            raise ValueError("The API is not ready.")
        return
    # Releases older than the public ready flag, reached by a rollback, still report the detail.
    migrations = status["migrations"]
    if type(migrations) is not int or migrations < 1:
        raise ValueError("The API has not confirmed its migrations.")
    if require_directory and status.get("directoryConfigured") is not True:
        raise ValueError("The running API has not confirmed its directory configuration.")


def wait_ready(web, expected_index=None, require_directory=True):
    deadline = time.monotonic() + 120
    while True:
        try:
            validate_readiness(fetch(SITE.api + "/api/ready"), require_directory)
            discovery = SITE.auth + "/realms/industrial/.well-known/openid-configuration"
            if json.loads(fetch(discovery))["issuer"] != ISSUER:
                raise ValueError("Unexpected public OIDC issuer.")
            if expected_index is not None and (web / INDEX).read_bytes() != expected_index:
                raise ValueError("Apache has a different index.")
            return
        except (OSError, HTTPException, ValueError, KeyError, TypeError) as error:
            if time.monotonic() >= deadline:
                raise RuntimeError("Origin release checks failed: " + str(error)) from error
            time.sleep(2)


def check_configured_directory(config):
    """Require the host's private directory check before activating a new release."""
    command = config.get("directory_check")
    if not isinstance(command, list) or not command or not all(isinstance(arg, str) and arg.strip() for arg in command):
        raise ValueError("directory_check must be a nonempty argument list.")
    subprocess.run(command, cwd=str(Path.home()), check=True, stdin=subprocess.DEVNULL, timeout=30)


def deployment_paths(sha, run_number, config, store):
    """The API lib link, the Apache document root and the restart command, checked before anything changes."""
    if not re.fullmatch(r"[0-9a-f]{40}", sha) or run_number < 1:
        raise ValueError("Invalid Git SHA or Actions run number.")
    link, web = Path(config["api_lib"]).expanduser(), WEB
    command = config["restart_api"]
    if not isinstance(command, list) or not command or not all(isinstance(arg, str) and arg for arg in command):
        raise ValueError("restart_api must be a nonempty argument list.")
    if not link.is_absolute() or not web.is_absolute() or not (web / INDEX).is_file() or not (web / "assets").is_dir():
        raise ValueError("Configure absolute API and Apache paths for the existing site.")
    docroot = web.resolve()
    for private in (store.resolve(), link.parent.resolve()):
        if docroot == private or docroot in private.parents:
            raise ValueError("The API and private release storage must be outside the document root.")
    return link, web, command


def stored_release(store, bundle, run_number, sha):
    """Unpack the bundle once per run; a rerun reuses the directory already unpacked."""
    releases = store / "releases"
    releases.mkdir(exist_ok=True)
    directory = releases / ("{}-{}".format(run_number, sha))
    if not directory.exists():
        with tempfile.TemporaryDirectory(dir=str(releases)) as temp:
            staged = Path(temp) / "release"
            unpack_release(bundle, staged)
            if not any((staged / "api/lib").glob("mariadb-java-client*.jar")):
                raise ValueError("Release is missing the MariaDB driver.")
            os.rename(str(staged), str(directory))
    return directory


def promote(sha, run_number, bundle, config, store):
    """Activate under the host lock. A persistent journal recovers interrupted restarts."""
    link, web, command = deployment_paths(sha, run_number, config, store)
    active = store / "active.json"
    pending = store / "pending.json"
    backup = store / "previous-index.html"
    state = json.loads(active.read_text(encoding="utf8")) if active.exists() else {"run": 0}
    proof_key()

    def restart_api():
        subprocess.run(command, cwd=str(Path.home()), check=True, stdin=subprocess.DEVNULL, timeout=120)

    def restore(previous):
        previous_index = backup.read_bytes()
        atomic_write(web / INDEX, previous_index)
        switch_lib(link, Path(previous["previous_lib"]))
        restart_api()
        wait_ready(web, previous_index, require_directory=False)
        pending.unlink()

    if pending.exists():
        attempt = json.loads(pending.read_text(encoding="utf8"))
        if state == attempt["release"]:
            pending.unlink()
        else:
            restore(attempt)
    release = {"sha": sha, "run": run_number}
    if state["run"] >= run_number:
        if state["run"] == run_number and state != release:
            raise ValueError("This workflow run already published a different commit.")
        print("This release is already active or a newer run was deployed.")
        return

    check_configured_directory(config)

    previous_lib = current_lib(link)
    if not any(previous_lib.glob("mariadb-java-client*.jar")):
        raise ValueError("Complete the PostgreSQL to MariaDB cutover before automatic deployment.")
    directory = stored_release(store, bundle, run_number, sha)
    publish_assets(directory / "web", web)
    index = (directory / "web" / INDEX).read_bytes()
    atomic_write(backup, (web / INDEX).read_bytes(), mode=0o600)
    attempt = {"release": release, "previous_lib": str(previous_lib)}
    atomic_write(pending, json.dumps(attempt).encode(), mode=0o600)
    try:
        switch_lib(link, directory / "api/lib")
        restart_api()
        wait_ready(web)
        atomic_write(web / INDEX, index)
        wait_ready(web, index)
        atomic_write(active, json.dumps(release).encode(), mode=0o600)
    except Exception:
        restore(attempt)
        raise
    pending.unlink()
    publish_receipt(release)
    print("Published {}".format(sha))


if __name__ == "__main__":
    import fcntl

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sha")
    parser.add_argument("run_number", type=int)
    args = parser.parse_args()
    STORE.mkdir(mode=0o700, parents=True, exist_ok=True)
    config = json.loads((CONFIG / "deploy.json").read_text(encoding="utf8"))
    with (STORE / "deploy.lock").open("a") as lock:
        fcntl.flock(lock.fileno(), fcntl.LOCK_EX)
        promote(args.sha, args.run_number, Path(__file__).resolve().with_name("release.tar.gz"), config, STORE)
