import os
import stat
import tempfile
import unittest
from http.client import BadStatusLine, IncompleteRead, RemoteDisconnected
from pathlib import Path
from unittest.mock import MagicMock, patch

import rotate_secrets
from rotate_secrets import RotationError, rotate


class Completed:
    def __init__(self, code=0):
        self.returncode = code
        self.stderr = b"recusado"


class RotateSecretsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.api, self.app = root / "api.env", root / "db-app.env"
        self.api.write_text("DB_URL=jdbc:mariadb://localhost:3306/erp\nDB_USER=erp_app\n"
                            "DB_PASSWORD='antiga'\nDB_MIGRATE_USER=erp\nDB_MIGRATE_PASSWORD=\"outra\"\n"
                            "SERVER_PORT=8080\n", encoding="utf-8")
        self.app.write_text("DB_APP_USER=erp_app\nDB_APP_PASSWORD='antiga'\n", encoding="utf-8")
        targets = {"app": dict(rotate_secrets.TARGETS["app"], user=(str(self.api), "DB_USER"), url=(str(self.api), "DB_URL"),
                               secrets=[(str(self.api), "DB_PASSWORD"), (str(self.app), "DB_APP_PASSWORD")])}
        self.patch = patch.dict(rotate_secrets.TARGETS, targets)
        self.patch.start()
        self.calls = []

    def tearDown(self):
        self.patch.stop()
        self.tmp.cleanup()

    def run_fake(self, failing=()):
        def run(command, **kwargs):
            self.calls.append((command, kwargs.get("input"), kwargs.get("env", {}).get("MYSQL_PWD")))
            return Completed(1 if command[0] in failing else 0)
        return run

    def test_the_new_password_reaches_the_database_and_every_file_with_its_quotes(self):
        rotate("app", run=self.run_fake(), check=lambda target: None)
        new = rotate_secrets.read_env(str(self.api))["DB_PASSWORD"]
        self.assertEqual(64, len(new))
        self.assertIn("DB_PASSWORD='%s'" % new, self.api.read_text(encoding="utf-8"))
        self.assertIn('DB_MIGRATE_PASSWORD="outra"', self.api.read_text(encoding="utf-8"))
        self.assertEqual(new, rotate_secrets.read_env(str(self.app))["DB_APP_PASSWORD"])
        if os.name != "nt":
            self.assertEqual(0o600, stat.S_IMODE(os.stat(self.api).st_mode))
        sql, restart = self.calls
        # A senha antiga vai pelo ambiente e a nova pela entrada: nenhuma aparece na linha de comando.
        self.assertEqual("antiga", sql[2])
        self.assertIn(new.encode(), sql[1])
        self.assertFalse(any("antiga" in part or new in part for part in sql[0]))
        self.assertEqual(["systemctl", "--user", "restart", "erp-api"], restart[0])

    def test_a_service_that_does_not_come_back_undoes_the_change(self):
        def never(target):
            raise RotationError("não voltou")
        with self.assertRaises(RotationError):
            rotate("app", run=self.run_fake(), check=never)
        self.assertEqual("antiga", rotate_secrets.read_env(str(self.api))["DB_PASSWORD"])
        self.assertEqual("antiga", rotate_secrets.read_env(str(self.app))["DB_APP_PASSWORD"])
        commands = [call[0][0] for call in self.calls]
        self.assertEqual(["mariadb", "systemctl", "mariadb", "systemctl"], commands)
        self.assertIn(b"PASSWORD('antiga')", self.calls[2][1])

    def test_each_service_is_awaited_on_its_own_loopback_address(self):
        kc = Path(self.tmp.name) / "kc.env"
        kc.write_text("KC_HTTP_PORT=8180\nKC_HTTP_RELATIVE_PATH=/auth/\n", encoding="utf-8")
        urls = []

        class Up:
            status = 200

            def __enter__(self):
                return self

            def __exit__(self, *error):
                return False

        def opener(url, timeout):
            urls.append(url)
            return Up()
        with patch.object(rotate_secrets, "API_ENV", str(self.api)), patch.object(rotate_secrets, "KC_ENV", str(kc)):
            rotate_secrets.ready({"service": "erp-api"}, opener=opener)
            rotate_secrets.ready({"service": "erp-keycloak"}, opener=opener)
        self.assertEqual(["http://127.0.0.1:8080/api/ready", "http://127.0.0.1:8180/auth/realms/industrial"], urls)

    def test_a_service_that_hangs_up_while_starting_is_awaited(self):
        failures = [RemoteDisconnected("fechou"), BadStatusLine("lixo"), IncompleteRead(b""), OSError("recusada")]

        def opener(url, timeout):
            if failures:
                raise failures.pop(0)
            up = MagicMock(status=200)
            up.__enter__.return_value = up
            return up
        with patch.object(rotate_secrets, "API_ENV", str(self.api)):
            rotate_secrets.ready({"service": "erp-api"}, sleep=lambda seconds: None, opener=opener)
        self.assertEqual([], failures)

    def test_a_refused_change_touches_no_file(self):
        with self.assertRaises(RotationError):
            rotate("app", run=self.run_fake(failing=("mariadb",)), check=lambda target: None)
        self.assertIn("DB_PASSWORD='antiga'", self.api.read_text(encoding="utf-8"))
        self.assertEqual(1, len(self.calls))


if __name__ == "__main__":
    unittest.main()
