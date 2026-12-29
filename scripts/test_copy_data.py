"""A cópia da produção para o staging, infra/staging/copy-data.sh, com os programas do servidor de mentira no PATH."""
import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "infra/staging/copy-data.sh"
# O servidor de banco é um arquivo JSON: de cada banco, o endereço do Financeiro por cliente, ou nulo sem a coluna.
MARIADB = r"""#!/usr/bin/env python3
import json, os, re, sys
path = os.path.join(os.environ["HOME"], "bancos.json")
with open(path) as file:
    banks = json.load(file)
args = sys.argv[1:]
bank = next((a for a in args if a in banks), None)
sql = args[args.index("-e") + 1] if "-e" in args else sys.stdin.read()
# O ponto e vírgula dentro de aspas é texto, como no cliente de verdade.
for statement in filter(None, (s.strip() for s in re.findall(r"(?:'[^']*'|[^';])+", sql))):
    if statement.startswith("-- Dump completed"):
        banks[bank] = banks["fabrica"]
    elif statement.startswith("drop database"):
        banks["mundoluf_stg"] = None
    elif "information_schema.schemata" in statement:
        print("utf8mb4 utf8mb4_nopad_bin")
    elif "information_schema.columns" in statement:
        print(int(banks[bank] is not None))
    elif "information_schema.tables" in statement:
        print("tenant")
    elif statement.startswith("select count(*)"):
        print(1)
    elif "finance_url" in statement:
        if banks[bank] is None:
            sys.exit("Unknown column 'finance_url'")
        if statement.startswith("select"):
            for group, url in banks[bank].items():
                if url:
                    print("update tenant set finance_url='%s' where group_id='%s';" % (url, group))
        else:
            url, group = re.fullmatch(r"update tenant set finance_url=(?:null|'(.+?)')(?: where group_id='(.+)')?", statement).groups()
            banks[bank].update({g: url for g in banks[bank] if group in (None, g)})
with open(path, "w") as file:
    json.dump(banks, file)
"""
# A API do staging migra o banco ao iniciar: a coluna que a cópia não trouxe passa a existir, vazia.
CURL = """#!/usr/bin/env python3
import json, os
path = os.path.join(os.environ["HOME"], "bancos.json")
with open(path) as file:
    banks = json.load(file)
if banks["mundoluf_stg"] is None:
    banks["mundoluf_stg"] = {"acme": None, "outra": None}
with open(path, "w") as file:
    json.dump(banks, file)
"""
PROGRAMS = {"mariadb": MARIADB, "curl": CURL, "systemctl": "#!/bin/sh\n", "mariadb-dump": "#!/bin/sh\necho '-- Dump completed on hoje'\n"}
LIVE = {"acme": "https://financeiro.exemplo.com.br", "outra": "https://financeiro.outra.com.br"}


@unittest.skipIf(os.name == "nt", "o script roda no Linux da hospedagem")
class CopyDataTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        for name, program in PROGRAMS.items():
            self.write("bin/" + name, program).chmod(0o755)
        self.write("erp-runtime/config/api.env", "DB_URL=jdbc:mariadb://127.0.0.1:3306/fabrica?a=b\nDB_MIGRATE_USER=u\n"
                   "DB_MIGRATE_PASSWORD=p\nOIDC_ISSUER=https://erp.exemplo.com.br/auth/realms/industrial\n")
        self.write(".config/erp-industrial-staging/api.env", "DB_URL=jdbc:mariadb://127.0.0.1:3306/mundoluf_stg\nSERVER_PORT=1\n"
                   "OIDC_ISSUER=https://staging.exemplo.com.br/auth/realms/industrial\nOIDC_JWKS=http://127.0.0.1/certs\n")
        self.write(".config/erp-industrial-staging/db.env", "DB_MIGRATE_USER=s\nDB_MIGRATE_PASSWORD=p\n")

    def write(self, name, text):
        path = self.home / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    def copied(self, live, staging):
        """Os endereços do staging depois da cópia; a produção sai como entrou."""
        banks = self.write("bancos.json", json.dumps({"fabrica": live, "mundoluf_stg": staging}))
        env = {"HOME": str(self.home), "PATH": str(self.home / "bin") + os.pathsep + os.environ["PATH"]}
        result = subprocess.run(["bash", str(SCRIPT)], env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        self.assertEqual(0, result.returncode, result.stdout.decode())
        after = json.loads(banks.read_text())
        self.assertEqual(live, after["fabrica"])
        return after["mundoluf_stg"]

    def test_the_copy_keeps_the_finance_address_staging_had_and_never_the_one_from_production(self):
        own = {"acme": "https://staging.financeiro.exemplo.com.br", "outra": None}
        self.assertEqual(own, self.copied(LIVE, own))

    def test_without_an_address_in_staging_the_copy_leaves_it_empty(self):
        nothing = {"acme": None, "outra": None}
        self.assertEqual(nothing, self.copied(LIVE, nothing))
        self.assertEqual(nothing, self.copied(LIVE, None))

    def test_the_address_comes_back_when_production_does_not_have_the_column_yet(self):
        own = {"acme": "https://staging.financeiro.exemplo.com.br", "outra": None}
        self.assertEqual(own, self.copied(None, own))


if __name__ == "__main__":
    unittest.main()
