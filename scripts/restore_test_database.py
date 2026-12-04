"""Restore the verification database into a second MariaDB and print its API origin."""
import json
import os
import re
import ssl
import subprocess
import sys
import tempfile
import time
from urllib.request import HTTPSHandler, ProxyHandler, build_opener


def restore():
    project = os.environ.get("ERP_VERIFY_PROJECT", "")
    if not re.fullmatch(r"erp-check-[0-9a-f]{32}", project):
        raise ValueError("Run this rehearsal through verify.ps1 in its disposable Compose project.")
    compose = ["docker", "compose", "-p", project, "-f", "compose.yaml", "-f", "infra/compose.verify.yaml",
               "--profile", "recovery"]

    def run(*args, stdout=sys.stderr, stdin=None):
        return subprocess.run([*compose, *args], check=True, timeout=240, stdin=stdin, stdout=stdout)

    def sql(service, client, *args, stdout=sys.stderr, stdin=None):
        # Both clients connect through the local socket. The container supplies its own password.
        return run("exec", "-T", service, "sh", "-c", 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec "$@"',
                   "restore-test", client, "--user=root", "--default-character-set=utf8mb4", *args, "erp",
                   stdout=stdout, stdin=stdin)

    def count(service, query):
        return int(sql(service, "mariadb", "--batch", "--skip-column-names", "--execute", query,
                       stdout=subprocess.PIPE).stdout)

    migration_count = ("select (select count(*) from flyway_history_platform where success)"
                       " + (select count(*) from flyway_history_erp where success)")
    expected_migrations = count("db", migration_count)
    if expected_migrations < 1:
        raise RuntimeError("The source has no applied ERP migrations.")
    # Keep SQL as bytes all the way through: binary columns and UTF-8 text survive Windows shell encoding.
    with tempfile.TemporaryFile() as backup:
        sql("db", "mariadb-dump", "--single-transaction", "--quick", "--hex-blob", "--triggers", "--routines",
            "--events", stdout=backup)
        if not backup.tell():
            raise RuntimeError("mariadb-dump wrote an empty backup.")
        backup.seek(0)

        # A retry resets only the restored services. The source remains available throughout the test.
        run("stop", "restored-api")
        run("up", "-d", "--wait", "--wait-timeout", "120", "--no-deps", "--force-recreate", "restore-db")
        if count("restore-db", "select count(*) from information_schema.tables where table_schema=database()"):
            raise RuntimeError("The target database must be empty before restoring.")
        sql("restore-db", "mariadb", "--binary-mode", stdin=backup)

    if count("restore-db", migration_count) != expected_migrations:
        raise RuntimeError("Restored migration history differs from the source.")
    run("up", "-d", "--no-deps", "--force-recreate", "restored-api")
    address = run("port", "restored-api", "8080", stdout=subprocess.PIPE).stdout.decode().strip()
    if not re.fullmatch(r"127\.0\.0\.1:[1-9]\d{0,4}", address, re.ASCII):
        raise RuntimeError(f"Expected one loopback port for the restored API, got {address!r}.")
    origin = "https://" + address
    deadline = time.monotonic() + 120
    trust = ssl.create_default_context(cafile=os.path.join(os.environ["ERP_RECOVERY_TLS_DIR"], "loopback.pem"))
    client = build_opener(ProxyHandler({}), HTTPSHandler(context=trust))
    last_error = None
    while time.monotonic() < deadline:
        try:
            with client.open(origin + "/api/ready", timeout=3) as response:
                if json.load(response).get("ready") is True:
                    return origin
        except (OSError, ValueError) as error:
            last_error = error
        time.sleep(1)
    run("logs", "--tail", "60", "restored-api")
    raise RuntimeError("The restored API did not become ready within 120 seconds.") from last_error


if __name__ == "__main__":
    print(restore())
