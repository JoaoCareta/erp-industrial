"""O backup diário de infra/backup/backup.sh, com um mariadb-dump de mentira no PATH."""
import gzip
import os
import subprocess
import tempfile
import unittest
from datetime import date
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "infra/backup/backup.sh"
# O nome do banco é o último argumento; o banco `quebrado` falha no meio, como o dump sem o privilégio TRIGGER.
DUMP = """#!/bin/bash
echo "conteudo de ${@: -1} por $MYSQL_PWD"
[[ ${@: -1} == quebrado ]] && exit 2
echo '-- Dump completed on hoje'
"""


@unittest.skipIf(os.name == "nt", "o script roda no Linux da hospedagem")
class BackupTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        self.folder = self.home / "erp-runtime/backup"
        self.folder.mkdir(parents=True)
        (self.home / "bin").mkdir()
        dump = self.home / "bin/mariadb-dump"
        dump.write_text(DUMP)
        dump.chmod(0o755)

    def run_backup(self, erp):
        env = {"HOME": str(self.home), "PATH": str(self.home / "bin") + os.pathsep + os.environ["PATH"],
               "DB_URL": "jdbc:mariadb://127.0.0.1:3306/" + erp + "?a=b", "DB_MIGRATE_USER": "u", "DB_MIGRATE_PASSWORD": "senha-erp",
               "KC_DB_URL": "jdbc:mariadb://127.0.0.1:3306/entrada", "KC_DB_USERNAME": "k", "KC_DB_PASSWORD": "senha-login"}
        return subprocess.run(["bash", str(SCRIPT)], env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE)

    def content(self, name):
        with gzip.open(str(self.folder / name)) as stream:
            return stream.read().decode()

    def test_copies_both_databases_named_by_the_services_and_drops_only_old_copies(self):
        old, recent = self.folder / "erp-2026-01-01.sql.gz", self.folder / "erp-2026-01-02.sql.gz"
        for path in (old, recent):
            path.write_bytes(b"")
        os.utime(str(old), (0, 0))
        self.assertEqual(0, self.run_backup("fabrica").returncode)
        self.assertIn("fabrica por senha-erp", self.content("erp-%s.sql.gz" % date.today()))
        self.assertIn("entrada por senha-login", self.content("login-%s.sql.gz" % date.today()))
        self.assertEqual((False, True), (old.exists(), recent.exists()))
        self.assertEqual("", (self.folder / "ultimo-erro.log").read_text())

    def test_a_failed_copy_is_reported_keeps_the_previous_one_and_does_not_stop_the_other(self):
        previous = self.folder / "erp-2026-01-01.sql.gz"
        previous.write_bytes(b"")
        os.utime(str(previous), (0, 0))
        result = self.run_backup("quebrado")
        self.assertEqual(1, result.returncode)
        self.assertIn("Backup de erp falhou", (self.folder / "ultimo-erro.log").read_text())
        self.assertEqual({"ultimo-erro.log", "erp-2026-01-01.sql.gz", "login-%s.sql.gz" % date.today()}, {p.name for p in self.folder.iterdir()})


if __name__ == "__main__":
    unittest.main()
