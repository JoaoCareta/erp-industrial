import json
import unittest
from types import SimpleNamespace
from unittest.mock import patch

import staging_login


class StagingLoginTest(unittest.TestCase):
    def test_the_test_account_keeps_its_subject_after_another_copy(self):
        first, second = staging_login.new_account("teste.staging"), staging_login.new_account("teste.staging")
        self.assertEqual(first, second)
        self.assertNotEqual(first, staging_login.new_account("outra.pessoa"))
        self.assertIn("where issuer='https://staging.mundoeduk.lufan.com.br/auth/realms/industrial'", first)

    def test_refuses_any_database_other_than_the_staging_one(self):
        env = {"DB_URL": "jdbc:mariadb://127.0.0.1:3306/mundoluf_bd01"}
        with patch.object(staging_login, "read_env", return_value=env), self.assertRaises(SystemExit):
            staging_login.query("select 1", lambda *args, **kwargs: self.fail("não pode consultar o banco"))

    def test_the_password_goes_to_the_client_environment_and_not_to_the_command(self):
        env = {"DB_URL": "jdbc:mariadb://127.0.0.1:3306/mundoluf_stg", "DB_MIGRATE_USER": "conta", "DB_MIGRATE_PASSWORD": "segredo"}
        calls = []

        def run(argv, **kwargs):
            calls.append((argv, kwargs))
            return SimpleNamespace(stdout=b"a\n")

        with patch.object(staging_login, "read_env", return_value=env):
            self.assertEqual(["a"], staging_login.query("select 1", run))
        self.assertNotIn("segredo", " ".join(calls[0][0]))
        self.assertEqual("segredo", calls[0][1]["env"]["MYSQL_PWD"])

    def test_creates_the_account_only_when_asked(self):
        with patch.object(staging_login, "query", return_value=[]) as query, self.assertRaises(SystemExit):
            staging_login.subject_of("ninguem", create=False)
        self.assertEqual(1, query.call_count)
        with patch.object(staging_login, "query", side_effect=[[], [], ["s1"]]):
            self.assertEqual("s1", staging_login.subject_of("teste.staging", create=True))

    def test_the_keycloak_user_receives_the_subject_of_the_account(self):
        sent = []
        directory = SimpleNamespace(send=lambda *args: sent.append(args))
        staging_login.grant(directory, "eder.araujo", "s1", "uma senha longa")
        self.assertEqual("s1", sent[0][2]["users"][0]["id"])
        self.assertEqual("OVERWRITE", sent[0][2]["ifResourceExists"])
        self.assertEqual("users/s1/reset-password", sent[1][1])
        self.assertNotIn("uma senha longa", json.dumps(sent[0][2]))


if __name__ == "__main__":
    unittest.main()
