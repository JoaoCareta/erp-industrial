import gzip
import json
import re
import subprocess
import sys
import tempfile
import unittest
from argparse import Namespace
from io import StringIO
from pathlib import Path
from unittest.mock import patch

import offboard_tenant
import onboard_tenant


class Completed:
    def __init__(self, stdout=b"", code=0):
        self.returncode, self.stdout, self.stderr = code, stdout, b"recusado"


class FakeKeycloak:
    """Realms e usuários em memória, como o kcadm os devolve."""

    def __init__(self):
        self.realms, self.users, self.created = [], {}, []

    def admin(self, realm):
        keycloak = self

        class Admin:
            def call(self, command, path, query=None, data=None):
                keycloak.created.append((realm, command, path))
                users = keycloak.users.setdefault(realm, [])
                if (command, path) == ("get", "realms"):
                    return [{"realm": r["realm"]} for r in keycloak.realms]
                if (command, path) == ("create", "realms"):
                    keycloak.realms.append(data)
                if (command, path) == ("get", "users"):
                    return [u for u in users if "username=" + u["username"] == query]
                if (command, path) == ("create", "users"):
                    users.append(dict(data, id="u%d" % (len(users) + 1)))
        return Admin()


class TenantScriptsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        env = self.root / "api.env"
        env.write_text("DB_URL=jdbc:mariadb://localhost:3306/erp\nDB_MIGRATE_USER=erp\nDB_MIGRATE_PASSWORD='mig'\n", encoding="utf-8")
        self.patches = [patch.object(onboard_tenant, "API_ENV", str(env)), patch.object(offboard_tenant, "API_ENV", str(env))]
        for p in self.patches:
            p.start()
        self.calls = []

    def tearDown(self):
        for p in self.patches:
            p.stop()
        self.tmp.cleanup()

    def run_fake(self, outputs=()):
        outputs = list(outputs)

        def run(command, **kwargs):
            self.calls.append((command, kwargs.get("input"), kwargs.get("env", {}).get("MYSQL_PWD")))
            return Completed(outputs.pop(0) if outputs else b"")
        return run

    def onboard(self, keycloak, checks, run=None, finance_url=None):
        args = Namespace(group="acme", name="Acme O'Brien", plant="acme-sp", plant_name="São Paulo", host="acme.example.com",
                         admin_login="ana", admin_name="Ana Souza", admin_email="ana@acme.example.com",
                         issuer_base=None, server="http://127.0.0.1:38081/auth", finance_url=finance_url)
        return onboard_tenant.onboard(args, keycloak.admin("master"), keycloak.admin, lambda *a: checks.append(a),
                                      run=run or self.run_fake(), secrets_dir=self.root / "tenants")

    def test_onboarding_twice_creates_the_realm_and_the_first_administrator_once(self):
        keycloak, checks = FakeKeycloak(), []
        issuer = self.onboard(keycloak, checks)
        self.onboard(keycloak, checks)
        self.assertEqual("https://acme.example.com/auth/realms/acme", issuer)
        realm = keycloak.realms[0]
        self.assertEqual(1, len(keycloak.realms))
        self.assertEqual(("acme", "Acme O'Brien"), (realm["realm"], realm["displayName"]))
        self.assertEqual(["https://acme.example.com/"], realm["clients"][0]["redirectUris"])
        self.assertIn("kc-admin-api", realm["clients"][1]["defaultClientScopes"])
        secret = (self.root / "tenants" / "acme.secret").read_text(encoding="utf-8").strip()
        self.assertEqual(secret, realm["clients"][1]["secret"])
        self.assertNotIn("roles", realm)
        self.assertEqual(["service-account-erp-directory"], [u["username"] for u in realm["users"]])
        self.assertEqual(1, len(keycloak.users["acme"]))
        self.assertEqual(["UPDATE_PASSWORD"], keycloak.users["acme"][0]["requiredActions"])
        self.assertIn("senha provisória=", (self.root / "tenants" / "acme.first-login").read_text(encoding="utf-8"))
        self.assertEqual((issuer, "http://127.0.0.1:38081/auth", "erp-directory", secret), checks[0])
        command, sql, password = self.calls[0]
        self.assertEqual("mig", password)
        self.assertNotIn("mig", " ".join(command))
        self.assertIn(b"'Acme O\\'Brien'", sql)
        self.assertIn(b"insert ignore into tenant(group_id,issuer,jwks_uri,realm,web_host) values('acme',"
                      b"'https://acme.example.com/auth/realms/acme','http://127.0.0.1:38081/auth/realms/acme/protocol/"
                      b"openid-connect/certs','acme','acme.example.com')", sql)
        self.assertIn(b"values('acme-sp',", sql.split(b"user_policy")[1])
        self.assertEqual(self.calls[0][1], self.calls[1][1])
        # As cinco linhas são conferidas entre a gravação e o commit; a diferença interrompe com o nome da tabela.
        written, checked = sql.split(b"delimiter //")
        for table in (b"business_group", b"plant", b"tenant", b"account", b"user_policy"):
            self.assertIn(b"insert ignore into " + table + b"(", written)
            self.assertIn(b"from " + table + b" where ", checked)
        self.assertNotIn(b"commit;", written)
        self.assertLess(checked.index(b"signal sqlstate '45000'"), checked.index(b"commit;"))

    def test_the_finance_address_enters_only_when_it_is_given(self):
        self.onboard(FakeKeycloak(), [], finance_url="https://financeiro.acme.example.com")
        self.assertIn(b"insert ignore into tenant(group_id,issuer,jwks_uri,realm,web_host,finance_url) values(", self.calls[0][1])
        self.assertIn(b"finance_url<=>'https://financeiro.acme.example.com'", self.calls[0][1])

    def test_a_finance_address_that_is_not_https_stops_before_anything_is_created(self):
        required = ["--kcadm", "kcadm", "--group", "acme", "--name", "Acme", "--plant", "acme-sp", "--plant-name", "SP", "--host",
                    "acme.example.com", "--admin-login", "ana", "--admin-name", "Ana", "--admin-email", "ana@acme.example.com"]
        for address in ("http://financeiro.acme.example.com", "https://", "financeiro.acme.example.com", "https://ana@acme.example.com"):
            stderr = StringIO()
            with patch.object(sys, "argv", ["onboard_tenant.py"] + required + ["--finance-url", address]), \
                    patch.object(onboard_tenant, "onboard") as onboard, patch("sys.stderr", stderr), self.assertRaises(SystemExit):
                onboard_tenant.main()
            onboard.assert_not_called()
            self.assertIn("Endereço do Financeiro inválido", stderr.getvalue())

    def test_the_first_administrator_follows_the_limits_of_the_contract(self):
        contract = json.loads((Path(__file__).parent.parent / "docs" / "openapi.json").read_text(encoding="utf-8"))
        fields = contract["components"]["schemas"]["CreateDirectoryPerson"]["properties"]
        login, name = (fields[field]["maxLength"] for field in ("login", "name"))
        required = ["onboard_tenant.py", "--kcadm", "kcadm", "--group", "acme", "--name", "Acme", "--plant", "acme-sp", "--plant-name",
                    "SP", "--host", "acme.example.com", "--admin-email", "ana@acme.example.com"]
        cases = [("ana", "Ana", None), ("a" * login, "A" * name, None), ("an", "Ana", "Login"), ("a" * (login + 1), "Ana", "Login"),
                 ("Ana", "Ana", "Login"), ("ana souza", "Ana", "Login"), ("ana", "A" * (name + 1), "Nome"), ("ana", " ", "Nome"),
                 ("ana", "Ana ", "Nome"), ("ana", "Ana\u200b", "Nome")]
        for admin, person, refusal in cases:
            stderr = StringIO()
            given = required + ["--admin-login", admin, "--admin-name", person]
            with self.subTest(login=admin, name=person), patch.object(sys, "argv", given), \
                    patch.object(onboard_tenant, "onboard", side_effect=onboard_tenant.SetupError("chegou")) as onboard, \
                    patch("sys.stderr", stderr), self.assertRaises(SystemExit):
                onboard_tenant.main()
            self.assertEqual(refusal is None, onboard.called)
            self.assertIn((refusal or "Entrada interrompida: chegou"), stderr.getvalue())

    def test_a_refused_onboarding_says_the_realm_stays_in_keycloak(self):
        refused = Namespace(returncode=1, stdout=b"", stderr=b"ERROR 1644 (45000): dados diferentes")
        with self.assertRaisesRegex(onboard_tenant.SetupError, "dados diferentes.*O realm acme continua no Keycloak"):
            self.onboard(FakeKeycloak(), [], run=lambda *a, **k: refused)

    def test_suspending_changes_only_an_active_client_and_reports_an_unknown_one(self):
        self.assertTrue(offboard_tenant.set_active("acme", False, self.run_fake([b"1\t1\n"])))
        self.assertIn(b"active=false, suspended_at=utc_timestamp(6) where group_id='acme' and active=true", self.calls[0][1])
        self.assertFalse(offboard_tenant.set_active("acme", True, self.run_fake([b"0\t1\n"])))
        with self.assertRaises(offboard_tenant.OffboardError):
            offboard_tenant.set_active("ninguem", False, self.run_fake([b"0\t0\n"]))

    def export(self, *programs, plants=b"acme-sp\n"):
        """Exporta o grupo acme; cada programa Python faz o papel de um mariadb-dump, num processo de verdade."""
        programs = list(programs) + ["pass"] * len(offboard_tenant.LINKED)
        run = self.run_fake([plants, b"account\tgroup_id\nplant\tgroup_id\nuser_policy\tplant_id\n"])

        def popen(command, **kwargs):
            self.calls.append((command, None, kwargs["env"]["MYSQL_PWD"]))
            return subprocess.Popen([sys.executable, "-c", "import sys\n" + programs.pop(0)], **kwargs)
        return offboard_tenant.export("acme", run, self.root / "exports", lambda fmt: "20261203", popen)

    def test_a_failed_export_leaves_no_file_and_a_long_complaint_does_not_block_it(self):
        complaint = "sys.stderr.write('x' * 500000 + ' acesso negado')\n"
        with self.assertRaisesRegex(offboard_tenant.OffboardError, "acesso negado"):
            self.export("print('-- grupo')", complaint + "print('y' * 500000)\nsys.exit(2)")
        self.assertEqual([], list((self.root / "exports").iterdir()))
        with gzip.open(str(self.export("print('-- grupo')", complaint + "print('y' * 500000)"))) as exported:
            self.assertIn(b"y" * 500000, exported.read())

    def test_the_export_takes_the_rows_of_the_group_and_of_its_plants(self):
        target = self.export("sys.stdout.buffer.write(b'-- grupo\\n')", "sys.stdout.buffer.write(b'-- fabrica\\n')")
        dumps = [call[0] for call in self.calls[2:]]
        self.assertEqual(["--where=group_id='acme'", "erp", "account", "plant"], dumps[0][-4:])
        self.assertEqual(["--where=plant_id in ('acme-sp')", "erp", "user_policy"], dumps[1][-3:])
        # Sem as fichas publicadas, a OS do cliente ficaria sem a versão que ela usa.
        self.assertEqual([["--where=id='acme'", "erp", "business_group"],
                          ["--where=product_id in (select id from item where group_id='acme')", "erp",
                           "draft", "publication", "removed_publication"],
                          ["--where=team_id in (select t.id from access_team t join plant p on p.id=t.plant_id "
                           "where p.group_id='acme')", "erp", "access_team_right"]],
                         [dump[dump.index("--skip-triggers") + 1:] for dump in dumps[2:]])
        with gzip.open(str(target)) as exported:
            content = exported.read()
        # Com gatilhos, a carga somaria de novo o que já vem somado: a recusa vem antes de qualquer linha (ADR 0045).
        self.assertTrue(content.startswith(offboard_tenant.REFUSES_TRIGGERS))
        lines = content[len(offboard_tenant.REFUSES_TRIGGERS):].decode().split("\n", 2)
        self.assertEqual(["-- grupo", "-- fabrica"], lines[:2])
        # O arquivo termina refazendo o físico pelo razão (ADR 0046).
        self.assertEqual("update stock_account a set a.physical=(select coalesce(sum(m.quantity),0) from stock_movement m "
                         "where m.plant_id=a.plant_id and m.material_id=a.material_id) where a.plant_id in ('acme-sp');",
                         lines[2].strip())

    def test_every_table_is_of_the_client_or_of_the_installation(self):
        """Tabela nova sem group_id nem plant_id entra em LINKED ou nesta lista: fora das duas, o arquivo sairia incompleto."""
        migrations = sorted(Path(__file__).resolve().parents[1].glob("*/*/src/main/resources/db/*/V*.sql"))
        sql = "".join(path.read_text("utf-8") for path in migrations)
        tables = dict(re.findall(r"create table (?:if not exists )?`?(\w+)`? *\((.*?)\n\)", sql, re.S | re.I))
        self.assertEqual(len(re.findall(r"create table ", sql, re.I)), len(tables))
        without_key = {name for name, body in tables.items() if not re.search(r"^\s*`?(?:group_id|plant_id)`? ", body, re.M)}
        linked = {table for _, names in offboard_tenant.LINKED for table in names}
        self.assertEqual(linked | {"job_role", "operational_action", "role_action"}, without_key)

    def test_a_group_without_plants_has_no_balance_to_rebuild(self):
        target = self.export("sys.stdout.buffer.write(b'-- grupo\\n')", plants=b"")
        with gzip.open(str(target)) as exported:
            self.assertEqual(offboard_tenant.REFUSES_TRIGGERS + b"-- grupo\n", exported.read())


if __name__ == "__main__":
    unittest.main()
