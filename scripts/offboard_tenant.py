#!/usr/bin/env python3
"""Saída de um cliente (auditoria P6.6). Roda no servidor, como o dono dos serviços.

    python3 offboard_tenant.py GRUPO              # suspende e exporta
    python3 offboard_tenant.py GRUPO --reactivate # devolve o acesso

A suspensão vale na hora: a API deixa de aceitar os tokens do realm do cliente e as contas dele na requisição seguinte,
sem reiniciar. Os dados ficam no banco; a exportação vai para `~/erp-exports/<grupo>-<data>.sql.gz` (modo 600), com as
linhas das tabelas do cliente: as que têm `group_id` ou `plant_id` e as de `LINKED`. O arquivo só se carrega em banco sem
gatilhos, como o do corte (scripts/cutover.py): eles somariam de novo os totais que já vêm somados (ADR 0045), dariam número
novo às OS e às remessas e recusariam parte da história. O próprio arquivo recusa o banco que os tenha; os gatilhos se criam depois da carga (docs/deploy.md,
"Saída"). No fim, ele refaz o físico das contas de material pela soma do razão (ADR 0046). Apagar os dados é outro passo, decidido
com o cliente.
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
# As tabelas do cliente sem group_id nem plant_id e como achar as linhas dele. Os papéis (job_role, role_action) são da instalação.
LINKED = (("id='%s'", ("business_group",)),
          ("product_id in (select id from item where group_id='%s')", ("draft", "publication", "removed_publication")),
          ("team_id in (select t.id from access_team t join plant p on p.id=t.plant_id where p.group_id='%s')", ("access_team_right",)))
IDENTIFIER = re.compile(r"[a-z0-9][a-z0-9-]{1,62}")
# A primeira instrução do arquivo; o cliente mariadb para nela, antes de gravar qualquer linha.
REFUSES_TRIGGERS = b"""delimiter $$
begin not atomic
  if exists(select 1 from information_schema.triggers where trigger_schema=database()) then
    signal sqlstate '45000' set message_text='Banco com gatilhos: carregue a sa\xc3\xadda sem eles e crie-os depois (docs/deploy.md).';
  end if;
end$$
delimiter ;
"""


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
    """Uma passada do mariadb-dump por chave: as tabelas com group_id, as com plant_id das fábricas do grupo e as de [LINKED]."""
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
            out.write(REFUSES_TRIGGERS)
            linked = [(tables, where % group) for where, tables in LINKED]
            for tables, where in ((by_group, "group_id='%s'" % group), (by_plant, in_plants), *linked):
                if not tables or (tables is by_plant and not plants):
                    continue
                dump(["mariadb-dump", *options, "--single-transaction", "--no-create-info", "--skip-triggers",
                      "--where=" + where, name, *tables], env, out, popen)
            if plants:
                # A conta já vem somada; refazê-la pelo razão deixa a carga certa mesmo que a origem tivesse diferença.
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
