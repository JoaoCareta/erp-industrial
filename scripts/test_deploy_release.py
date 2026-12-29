"""Local regression checks for installing the workflow's two build artifacts."""
import base64
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread
from urllib.parse import parse_qs
from unittest.mock import patch

from deploy_release import ISSUER, SITES, promote, publish_assets, release_proof, unpack_release, wait_ready


class ReleaseBundleTest(unittest.TestCase):
    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.root = Path(workspace.name)
        self.bundle = self.root / "release.tar.gz"
        self.destination = self.root / "release"
        self.destination.mkdir()

    def archive(self, files):
        with tarfile.open(self.bundle, "w:gz") as tar:
            for name, content in files.items():
                entry = tarfile.TarInfo(name)
                entry.size = len(content)
                tar.addfile(entry, io.BytesIO(content))

    def test_installs_web_and_jvm_distribution(self):
        self.archive({"web/index.html": b"ERP", "api/lib/erp-industrial.jar": b"jar",
                      "api/bin/erp-industrial": b"launcher"})
        unpack_release(self.bundle, self.destination)
        self.assertEqual((self.destination / "web/index.html").read_bytes(), b"ERP")
        self.assertEqual((self.destination / "api/lib/erp-industrial.jar").read_bytes(), b"jar")

    def test_incomplete_bundle_is_rejected_before_activation(self):
        self.archive({"web/index.html": b"ERP"})
        with self.assertRaises(ValueError):
            unpack_release(self.bundle, self.destination)

    def test_archive_cannot_write_outside_its_release(self):
        self.archive({"../unexpected": b"wrong destination"})
        with self.assertRaises(ValueError):
            unpack_release(self.bundle, self.destination)
        self.assertFalse((self.root / "unexpected").exists())

    def deployment(self):
        web, previous = self.root / "www", self.root / "original-lib"
        (web / "assets").mkdir(parents=True)
        (web / "index.html").write_bytes(b"previous index")
        (web / ".htaccess").write_bytes(b"Apache configuration")
        (web / "assets/previous.js").write_bytes(b"old bundle")
        previous.mkdir()
        (previous / "mariadb-java-client-3.jar").touch()
        self.link = self.root / "lib"
        if os.name == "nt":
            # Windows test sessions can lack permission to create directory symlinks.
            self.link.write_text(str(previous))
            for method, fake in (("current_lib", lambda p: Path(p.read_text())),
                                 ("switch_lib", lambda p, t: p.write_text(str(t)))):
                replacement = patch("deploy_release." + method, side_effect=fake)
                replacement.start()
                self.addCleanup(replacement.stop)
            self.active = lambda: Path(self.link.read_text())
        else:
            self.link.symlink_to(previous, target_is_directory=True)
            self.active = self.link.resolve
        self.key = self.root / "release-proof-key"
        self.key.write_text("k" * 64 + "\n")
        for name, path in (("WEB", web), ("PROOF_KEY", self.key)):
            replacement = patch("deploy_release." + name, path)
            replacement.start()
            self.addCleanup(replacement.stop)
        self.config = {"api_lib": str(self.link), "restart_api": ["restart-api-only"], "directory_check": ["directory-check"]}
        self.store = self.root / "state"
        self.store.mkdir()
        self.archive({"web/index.html": b"new index", "web/assets/current-abcd.js": b"new bundle",
                      "api/lib/erp-industrial.jar": b"jar", "api/lib/mariadb-java-client-3.jar": b"driver",
                      "api/bin/erp-industrial": b"launcher"})
        return web, previous

    @patch("deploy_release.wait_ready")
    @patch("subprocess.run")
    def test_publishes_and_skips_duplicate_and_older_workflows(self, restart, health):
        web, _ = self.deployment()
        def observe(root, expected=None):
            self.assertEqual(root, web)
            self.assertEqual((web / "index.html").read_bytes(), expected or b"previous index")
        health.side_effect = observe
        sha = "a" * 40
        promote(sha, 23, self.bundle, self.config, self.store)
        self.assertEqual(self.active(), self.store / "releases" / ("23-" + sha) / "api/lib")
        self.assertEqual((web / "assets/previous.js").read_bytes(), b"old bundle")
        self.assertEqual((web / "assets/current-abcd.js").read_bytes(), b"new bundle")
        self.assertEqual((web / ".htaccess").read_bytes(), b"Apache configuration")
        self.assertEqual(json.loads((self.store / "active.json").read_text()), {"sha": sha, "run": 23})
        # The manual deployment also replaces the public receipt, which only proves the release to the key holder.
        receipt = (web / "erp-release.json").read_text()
        self.assertEqual(json.loads(receipt), {"proof": release_proof(b"k" * 64, {"sha": sha, "run": 23})})
        self.assertNotIn(sha, receipt)
        del self.config["directory_check"]
        promote(sha, 23, self.bundle, self.config, self.store)
        promote("b" * 40, 22, self.bundle, self.config, self.store)
        self.assertEqual([call.args[0] for call in restart.call_args_list], [["directory-check"], ["restart-api-only"]])

    @patch("deploy_release.wait_ready")
    @patch("subprocess.run")
    def test_unhealthy_api_or_public_page_restores_previous_release(self, restart, health):
        web, previous = self.deployment()
        for results in ([RuntimeError("API unavailable"), None], [None, RuntimeError("stale HTML"), None]):
            with self.subTest(results=results):
                health.side_effect = results
                with self.assertRaises(RuntimeError):
                    promote("b" * 40, 24, self.bundle, self.config, self.store)
                self.assertEqual(self.active(), previous)
                self.assertEqual((web / "index.html").read_bytes(), b"previous index")
                self.assertFalse((self.store / "active.json").exists())
                self.assertFalse((self.store / "pending.json").exists())
        self.assertEqual([call.args[0] for call in restart.call_args_list],
                         [["directory-check"], ["restart-api-only"], ["restart-api-only"]] * 2)
        self.assertTrue(all(call.kwargs["cwd"] == str(Path.home()) for call in restart.call_args_list))

    def module_release(self, modules):
        """Pacote como o installDist dos módulos: erp-industrial.jar, um erp-<nome>.jar por módulo e terceiros."""
        lib = {"erp-industrial.jar": b"app", "mariadb-java-client-3.jar": b"driver"}
        lib.update({"erp-" + name + ".jar": name.encode() for name in modules})
        self.archive({"web/index.html": b"new index", "web/assets/current-abcd.js": b"new bundle",
                      "api/bin/erp-industrial": b"launcher", **{"api/lib/" + jar: data for jar, data in lib.items()}})
        return lib

    @patch("deploy_release.wait_ready")
    @patch("subprocess.run")
    def test_release_with_module_jars_installs_and_reverts_the_whole_lib(self, run, health):
        _, previous = self.deployment()
        def contents(lib):
            return {jar.name: jar.read_bytes() for jar in lib.iterdir()}

        original = contents(previous)
        modules = self.module_release(("kernel", "stock", "stock-api"))
        # A primeira release com módulos que falha volta ao lib de jar único, sem sobrar jar de módulo.
        health.side_effect = [RuntimeError("API unavailable"), None]
        with self.assertRaises(RuntimeError):
            promote("a" * 40, 23, self.bundle, self.config, self.store)
        self.assertEqual(self.active(), previous)
        self.assertEqual(contents(previous), original)
        health.side_effect = None
        promote("a" * 40, 23, self.bundle, self.config, self.store)
        self.assertEqual(contents(self.active()), modules)
        # Uma release com um módulo a menos não herda o jar velho no lib.
        fewer = self.module_release(("kernel", "stock"))
        promote("b" * 40, 24, self.bundle, self.config, self.store)
        installed = self.active()
        self.assertEqual(contents(installed), fewer)
        # A reversão de uma release com mais módulos restaura o lib anterior inteiro.
        self.module_release(("kernel", "stock", "stock-api", "purchasing"))
        health.side_effect = [None, RuntimeError("stale HTML"), None]
        with self.assertRaises(RuntimeError):
            promote("c" * 40, 25, self.bundle, self.config, self.store)
        self.assertEqual(self.active(), installed)
        self.assertEqual(contents(installed), fewer)
        self.assertEqual(json.loads((self.store / "active.json").read_text()), {"sha": "b" * 40, "run": 24})

    def test_asset_below_a_linked_directory_cannot_escape_the_document_root(self):
        source, web, outside = (self.root / name for name in ("build", "www", "outside"))
        relative = Path("assets/images/logo.svg")
        asset = source / relative
        asset.parent.mkdir(parents=True)
        asset.write_bytes(b"logo")
        (web / "assets").mkdir(parents=True)
        outside.mkdir()
        alias = web / relative.parent
        if os.name == "nt":
            # Model the resolved path when the Windows session lacks symlink privileges.
            alias.mkdir()
            resolve = Path.resolve
            replacement = patch.object(Path, "resolve", lambda p: outside / asset.name
                                       if p == web / relative else resolve(p))
            replacement.start()
            self.addCleanup(replacement.stop)
        else:
            alias.symlink_to(outside, target_is_directory=True)
        # Revalidate the individual file even if its parent was visited before it became a link.
        with patch.object(Path, "rglob", return_value=[asset]), self.assertRaises(ValueError):
            publish_assets(source, web)
        self.assertFalse((outside / asset.name).exists())

    @patch("deploy_release.wait_ready")
    @patch("subprocess.run")
    def test_interrupted_activation_recovers_before_retry(self, restart, health):
        web, previous = self.deployment()
        sha = "b" * 40
        # BaseException simulates the worker being killed midway through activation.
        health.side_effect = KeyboardInterrupt()
        with self.assertRaises(KeyboardInterrupt):
            promote(sha, 24, self.bundle, self.config, self.store)
        self.assertTrue((self.store / "pending.json").exists())
        restored = []
        health.side_effect = lambda root, expected=None, require_directory=True: restored.append((self.active(), expected, require_directory))
        del self.config["directory_check"]
        with self.assertRaisesRegex(ValueError, "directory_check"):
            promote(sha, 24, self.bundle, self.config, self.store)
        self.assertEqual(self.active(), previous)
        self.config["directory_check"] = ["directory-check"]
        promote(sha, 24, self.bundle, self.config, self.store)
        self.assertEqual(restored[0], (previous, b"previous index", False))
        self.assertEqual((web / "index.html").read_bytes(), b"new index")
        self.assertFalse((self.store / "pending.json").exists())

    @patch("subprocess.run")
    def test_conflicting_hashed_asset_preserves_healthy_site(self, restart):
        web, previous = self.deployment()
        collision = web / "assets/current-abcd.js"
        collision.write_bytes(b"existing immutable content")
        with self.assertRaisesRegex(ValueError, "different content"):
            promote("c" * 40, 25, self.bundle, self.config, self.store)
        self.assertEqual(collision.read_bytes(), b"existing immutable content")
        self.assertEqual((web / "index.html").read_bytes(), b"previous index")
        self.assertEqual(self.active(), previous)
        self.assertEqual([call.args[0] for call in restart.call_args_list], [["directory-check"]])

    @patch("deploy_release.wait_ready")
    @patch("subprocess.run")
    def test_directory_check_gates_activation_without_restarting_the_live_api(self, run, health):
        web, previous = self.deployment()
        del self.config["directory_check"]
        with self.assertRaisesRegex(ValueError, "directory_check"):
            promote("c" * 40, 25, self.bundle, self.config, self.store)
        for invalid in ([], "", [""], [None]):
            self.config["directory_check"] = invalid
            with self.subTest(invalid=invalid), self.assertRaisesRegex(ValueError, "directory_check"):
                promote("c" * 40, 25, self.bundle, self.config, self.store)
        run.assert_not_called()
        self.config["directory_check"] = ["directory-check"]
        run.side_effect = RuntimeError("Directory check failed")
        with self.assertRaisesRegex(RuntimeError, "Directory check failed"):
            promote("c" * 40, 25, self.bundle, self.config, self.store)
        self.assertEqual([call.args[0] for call in run.call_args_list], [["directory-check"]])
        self.assertEqual(self.active(), previous)
        self.assertEqual((web / "index.html").read_bytes(), b"previous index")
        self.assertFalse((self.store / "pending.json").exists())
        health.assert_not_called()

    @patch("deploy_release.fetch")
    def test_origin_checks_use_local_services_and_apache_index(self, fetch):
        web = self.destination
        (web / "index.html").write_bytes(b"published")
        migrations = b'{"ready":true}'
        discovery = json.dumps({"issuer": ISSUER}).encode()
        fetch.side_effect = [migrations, discovery]
        wait_ready(web, b"published")
        self.assertEqual([call.args[0] for call in fetch.call_args_list], [
            "http://127.0.0.1:38080/api/ready",
            "http://127.0.0.1:38081/auth/realms/industrial/.well-known/openid-configuration",
        ])
        fetch.side_effect = [b'{"migrations":3}', discovery]
        wait_ready(web, b"published", require_directory=False)
        fetch.side_effect = [b'{"migrations":3,"directoryConfigured":true}', discovery]
        wait_ready(web, b"published")
        for responses in ([b'{"ready":false}'], [b'{"migrations":0}'], [b'{"migrations":3}'],
                            [b'{"migrations":3,"directoryConfigured":false}'], [migrations, b'{"issuer":"wrong"}'],
                            [migrations, discovery]):
            with self.subTest(responses=responses), patch("time.monotonic", side_effect=[0, 121]):
                fetch.side_effect = responses
                with self.assertRaisesRegex(RuntimeError, "Origin release checks failed"):
                    wait_ready(web, b"different")

    @patch("deploy_release.wait_ready")
    @patch("subprocess.run")
    def test_refuses_to_activate_without_the_receipt_key(self, restart, health):
        web, previous = self.deployment()
        for key in ("short", None):
            if key is None:
                self.key.unlink()
            else:
                self.key.write_text(key)
            with self.subTest(key=key), self.assertRaises((ValueError, OSError)):
                promote("d" * 40, 30, self.bundle, self.config, self.store)
        restart.assert_not_called()
        self.assertEqual(self.active(), previous)
        self.assertFalse((web / "erp-release.json").exists())


class SiteTest(unittest.TestCase):
    def chosen(self, **variables):
        """O ambiente é lido na carga do módulo: cada caso roda num processo próprio, como no servidor e no Actions."""
        code = "import deploy_release as d; print(d.ORIGIN, d.ISSUER, d.STORE.name, d.CONFIG.name)"
        environment = {name: value for name, value in os.environ.items() if name != "ERP_SITE"}
        return subprocess.run([sys.executable, "-c", code], cwd=str(Path(__file__).parent), env=dict(environment, **variables),
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True)

    def test_staging_shares_no_address_folder_or_package_with_production(self):
        production, staging = SITES["production"], SITES["staging"]
        self.assertEqual([], [name for name in production._fields if getattr(production, name) == getattr(staging, name)])

    def test_each_site_publishes_in_its_own_public_folder(self):
        self.assertEqual({"production": Path.home() / "public_html", "staging": Path.home() / "public_html/staging"},
                         {name: site.web for name, site in SITES.items()})

    def test_the_environment_variable_picks_the_site_and_production_is_the_default(self):
        self.assertEqual(self.chosen().stdout.split(), [
            "https://mundoeduk.lufan.com.br", "https://mundoeduk.lufan.com.br/auth/realms/industrial",
            "erp-industrial", "erp-industrial"])
        self.assertEqual(self.chosen(ERP_SITE="staging").stdout.split(), [
            "https://staging.mundoeduk.lufan.com.br", "https://staging.mundoeduk.lufan.com.br/auth/realms/industrial",
            "erp-industrial-staging", "erp-industrial-staging"])
        self.assertNotEqual(self.chosen(ERP_SITE="stagin").returncode, 0)


class DirectoryCheckTest(unittest.TestCase):
    def setUp(self):
        self.requests = []
        self.status = 200
        self.issuer = "https://erp.example/auth/realms/industrial"
        self.claims = {"iss": self.issuer, "azp": "directory", "resource_access": {"realm-management": {"roles": ["manage-users"]}}}

        def handle(request):
            path = request.path
            fields = parse_qs(request.rfile.read(int(request.headers.get("Content-Length", 0))).decode())
            self.requests.append((path, fields))
            request.send_response(self.status)
            if self.status in (302, 307):
                request.send_header("Location", self.base + "/unexpected")
            request.end_headers()
            encoded = base64.urlsafe_b64encode(json.dumps(self.claims).encode()).decode().rstrip("=")
            request.wfile.write(json.dumps({"access_token": "header." + encoded + ".signature"}).encode())

        class Handler(BaseHTTPRequestHandler):
            do_POST = handle
            do_GET = handle
            def log_message(self, *args):
                pass

        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(server.server_close)
        self.addCleanup(thread.join)
        self.addCleanup(server.shutdown)
        self.base = "http://127.0.0.1:" + str(server.server_port) + "/auth"

    def check(self):
        from check_directory import check_directory
        check_directory(self.issuer, self.base, "directory", "example+secret")

    def test_checks_grants_of_issued_token_without_accessing_accounts(self):
        self.check()
        self.assertEqual(self.requests, [("/auth/realms/industrial/protocol/openid-connect/token", {
            "grant_type": ["client_credentials"], "client_id": ["directory"], "client_secret": ["example+secret"],
        })])

    def test_token_requires_expected_issuer_client_and_manage_users_role(self):
        from check_directory import DirectoryCheckError
        for key, value in (("iss", "https://elsewhere.invalid"), ("azp", "another"),
                           ("resource_access", {"realm-management": {"roles": ["view-users"]}}),
                           ("resource_access", {"realm-management": {"roles": "manage-users"}})):
            with self.subTest(key=key), patch.dict(self.claims, {key: value}), self.assertRaises(DirectoryCheckError):
                self.check()

    def test_unavailable_client_and_redirects_are_rejected_without_disclosing_secrets(self):
        from check_directory import DirectoryCheckError
        for status in (400, 401, 403, 302, 307):
            self.status = status
            with self.subTest(status=status), self.assertRaises(DirectoryCheckError) as failure:
                self.check()
            self.assertNotIn("example+secret", str(failure.exception))
        self.assertEqual(len(self.requests), 5)
        self.assertTrue(all(path.endswith("/token") for path, _ in self.requests))

    def test_rejects_unsafe_base_before_sending_credentials(self):
        from check_directory import DirectoryCheckError
        for base in ("http://external.example", self.base + "?bounce=1", "https://user:pass@external.example"):
            self.base = base
            with self.subTest(base=base), self.assertRaises(DirectoryCheckError):
                self.check()
        self.assertEqual(self.requests, [])


if __name__ == "__main__":
    unittest.main()
