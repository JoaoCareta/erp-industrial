#!/usr/bin/env python3
"""Saída de um cliente (auditoria P6.6). Roda no servidor, como o dono dos serviços.

    python3 offboard_tenant.py GRUPO              # suspende e exporta
    python3 offboard_tenant.py GRUPO --reactivate # devolve o acesso

A suspensão vale na hora: a API deixa de aceitar os tokens do realm do cliente e as contas dele na requisição seguinte,
sem reiniciar. Os dados ficam no banco; a exportação vai para `~/erp-exports/<grupo>-<data>.sql.gz` (modo 600), com as
linhas das tabelas que têm `group_id` ou `plant_id` do cliente. O arquivo termina refazendo o físico das contas de material pela
soma do razão, para a carga dar o saldo certo com ou sem os gatilhos (ADR 0046). Apagar os dados é outro passo, decidido com o cliente.
"""
import argparse
import gzip
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

from rotate_secrets import API_ENV, database, read_env

EXPORTS = Path.home() / "erp-exports"
IDENTIFIER = re.compile(r"[a-z0-9][a-z0-9-]{1,62}")


class OffboardError(Exception):
    pass


def connection():
    api = read_env(API_ENV)
    host, port, name = database(api["DB_URL"])
    return ["-h", host, "-P", port, "-u", api["DB_MIGRATE_USER"]], name, dict(os.environ, MYSQL_PWD=api["DB_MIGRATE_PASSWORD"])


def query(sql, run=subprocess.run):
    options, name, env = connection()
    result = run(["mariadb", *options, name, "--batch", "--skip-column-names"], input=sql.encode(), env=env,
                 stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if result.returncode != 0:
        raise OffboardError("o banco recusou: " + result.stderr.decode(errors="replace").strip())
    return [line.split("\t") for line in result.stdout.decode().splitlines() if line]


def set_active(group, active, run=subprocess.run):
    change = "active=true, suspended_at=null" if active else "active=false, suspended_at=utc_timestamp(6)"
    rows = query("update tenant set %s where group_id='%s' and active=%s;\nselect row_count(), "
                 "(select count(*) from tenant where group_id='%s');\n" % (change, group, "false" if active else "true", group), run)
    if rows[0][1] == "0":
        raise OffboardError("cliente %s não encontrado" % group)
    return rows[0][0] != "0"


def dump(command, env, out, popen):
    """Copia a saída aos poucos; o erro vai para um arquivo, porque um cano cheio que ninguém lê pararia o mariadb-dump."""
    with tempfile.TemporaryFile() as errors:
        with popen(command, env=env, stdout=subprocess.PIPE, stderr=errors) as process:
            shutil.copyfileobj(process.stdout, out)
        if process.returncode != 0:
            errors.seek(0)
            raise OffboardError("a exportação falhou: " + errors.read().decode(errors="replace").strip())


def export(group, run=subprocess.run, folder=EXPORTS, now=time.strftime, popen=subprocess.Popen):
    """Uma passada do mariadb-dump por chave: as tabelas com group_id e as com plant_id das fábricas do grupo."""
    # ponytail: tabelas ligadas ao cliente só por outra chave (ex.: access_team_right, pela equipe) ficam de fora.
    plants = [row[0] for row in query("select id from plant where group_id='%s';" % group, run)]
    columns = query("select c.table_name, c.column_name from information_schema.columns c join information_schema.tables t "
                    "on t.table_schema=c.table_schema and t.table_name=c.table_name where c.table_schema=database() "
                    "and t.table_type='BASE TABLE' and c.column_name in ('group_id','plant_id') order by 1;", run)
    by_group = sorted({table for table, column in columns if column == "group_id"})
    by_plant = sorted({table for table, column in columns if column == "plant_id"} - set(by_group))
    in_plants = "plant_id in (%s)" % ",".join("'%s'" % p for p in plants)
    options, name, env = connection()
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    target = folder / ("%s-%s.sql.gz" % (group, now("%Y%m%d-%H%M%S")))
    descriptor = os.open(str(target), os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        with os.fdopen(descriptor, "wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb") as out:
            for tables, where in ((by_group, "group_id='%s'" % group), (by_plant, in_plants)):
                if not tables or (tables is by_plant and not plants):
                    continue
                dump(["mariadb-dump", *options, "--single-transaction", "--no-create-info", "--skip-triggers",
                      "--where=" + where, name, *tables], env, out, popen)
            if plants:
                # Na carga, o gatilho soma cada lançamento numa conta que já vem somada.
                out.write(("\nupdate stock_account a set a.physical=(select coalesce(sum(m.quantity),0) from stock_movement m "
                           "where m.plant_id=a.plant_id and m.material_id=a.material_id) where a.%s;\n" % in_plants).encode())
    except BaseException:
        target.unlink()  # exportação pela metade passaria por completa
        raise
    return target


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("group")
    parser.add_argument("--reactivate", action="store_true")
    args = parser.parse_args()
    if not IDENTIFIER.fullmatch(args.group):
        parser.exit(1, "Grupo: letras minúsculas, números e hífen.\n")
    try:
        if args.reactivate:
            changed = set_active(args.group, True)
            print("Cliente %s %s." % (args.group, "reativado" if changed else "já estava ativo"))
            return
        changed = set_active(args.group, False)
        print("Cliente %s %s." % (args.group, "suspenso" if changed else "já estava suspenso"))
        print("Dados exportados em %s." % export(args.group))
    except OffboardError as error:
        parser.exit(1, "Saída interrompida: %s\n" % error)


if __name__ == "__main__":
    sys.exit(main())
