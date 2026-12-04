"""Copia os dados do banco antigo do ERP para o banco novo das baselines (corte do ADR 0011) e confere a cópia.

O banco novo precisa ter as baselines aplicadas até as visões (V2 de cada módulo), sem gatilhos e sem dado além dos
catálogos semeados: os gatilhos de inclusão recalculam a numeração e o grupo, então eles entram depois da carga. A
cópia leva todas as tabelas menos os históricos do Flyway, com as colunas por nome e sem as geradas (o banco as
recalcula), substitui os catálogos semeados pelos da origem (o cliente pode ter papéis próprios), preserva os
contadores `auto_increment` e só termina se contagem, SHA-256, contadores e FKs (zero órfã) baterem tabela a tabela.
"""
import argparse
import os
import sys

from database_compare import base_tables, data_snapshot, differences, rows

CATALOGS = ("job_role", "role_action", "operational_action")
HISTORIES = ("flyway_history_platform", "flyway_history_erp")
BATCH = 500


def stored_columns(cursor, table):
    """As colunas que a carga grava: as geradas ficam de fora, o banco as calcula."""
    return [c for c, extra in rows(cursor, "select column_name, extra from information_schema.columns "
                                           "where table_schema=database() and table_name=%s order by ordinal_position", table)
            if "GENERATED" not in extra.upper()]


def require_fresh_target(target, source_tables):
    """Alvo novo: baselines até as visões, sem gatilho, sem dado fora dos catálogos, com as mesmas tabelas da origem."""
    tables = set(rows(target, "select table_name from information_schema.tables where table_schema=database()"))
    names = {t for (t,) in tables}
    if "flyway_schema_history" in names or not set(HISTORIES) <= names:
        raise ValueError("O destino precisa das baselines novas (históricos platform e erp), não do histórico antigo.")
    for history in HISTORIES:
        (top,) = rows(target, f"select coalesce(max(cast(version as unsigned)), 0) from `{history}` where success")[0]
        if top != 2:
            raise ValueError(f"{history}: aplique as baselines até a V2 (visões) antes da carga; encontrada V{top}.")
    if rows(target, "select count(*) from information_schema.triggers where trigger_schema=database()")[0][0]:
        raise ValueError("O destino já tem gatilhos: a carga vem antes da V3.")
    target_tables = base_tables(target)
    if sorted(target_tables) != sorted(source_tables):
        raise ValueError("Origem e destino têm tabelas diferentes: " + ", ".join(sorted(set(target_tables) ^ set(source_tables))))
    for table in target_tables:
        if table not in CATALOGS and rows(target, f"select exists(select 1 from `{table}`)")[0][0]:
            raise ValueError(f"O destino já tem dados em {table}. Use um banco novo para o corte.")


def copy(source, target, out=sys.stdout):
    """Carrega o destino a partir da origem, numa transação, e devolve o retrato de dados conferido."""
    source.execute("set session transaction isolation level repeatable read")
    source.execute("start transaction read only")
    target.execute("select get_lock(concat('erp-cutover-', database()), 0)")
    if target.fetchone()[0] != 1:
        raise RuntimeError("Outro corte está rodando neste destino.")
    target.execute("set session time_zone = '+00:00'")
    target.execute("set session sql_mode = 'STRICT_ALL_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION'")
    target.execute("set session foreign_key_checks = 0")
    tables = base_tables(source)
    require_fresh_target(target, tables)
    target.execute("start transaction")
    for table in CATALOGS:
        target.execute(f"delete from `{table}`")
    for table in tables:
        names = stored_columns(source, table)
        if names != stored_columns(target, table):
            raise ValueError(f"{table}: colunas diferentes entre origem e destino.")
        listed = ", ".join(f"`{n}`" for n in names)
        insert = f"insert into `{table}` ({listed}) values ({', '.join(['%s'] * len(names))})"
        source.execute(f"select {listed} from `{table}`")
        while batch := source.fetchmany(BATCH):
            target.executemany(insert, batch)
    target.execute("commit")
    # ALTER confirma sozinho: os contadores vêm depois da carga confirmada.
    for table, counter in rows(source, "select table_name, auto_increment from information_schema.tables "
                                       "where table_schema=database() and auto_increment is not null"):
        if table in tables:
            target.execute(f"alter table `{table}` auto_increment = {int(counter)}")
    target.execute("set session foreign_key_checks = 1")
    expected, actual = data_snapshot(source), data_snapshot(target)
    source.execute("rollback")
    found = differences(expected, actual)
    orphans = [f"{t}/{fk}: {n}" for t, item in actual.items() for fk, n in item["orphans"].items() if n]
    if found or orphans:
        raise ValueError("A cópia não confere:\n" + "\n".join(found + orphans))
    for table, item in sorted(actual.items()):
        print(f"{table}\t{item['rows']}\t{item['sha256']}\t{item['auto_increment']}", file=out)
    return actual


def connect(prefix, args):
    import pymysql
    return pymysql.connect(host=getattr(args, f"{prefix}_host"), port=getattr(args, f"{prefix}_port"),
                           user=getattr(args, f"{prefix}_user"), database=getattr(args, f"{prefix}_database"),
                           password=os.environ[f"ERP_{prefix.upper()}_PASSWORD"], charset="utf8mb4", autocommit=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    for prefix in ("source", "target"):
        parser.add_argument(f"--{prefix}-host", default="127.0.0.1")
        parser.add_argument(f"--{prefix}-port", type=int, default=3306)
        parser.add_argument(f"--{prefix}-user", required=True)
        parser.add_argument(f"--{prefix}-database", required=True)
    args = parser.parse_args(argv)
    from pymysql.cursors import SSCursor
    with connect("source", args) as source_connection, connect("target", args) as target_connection, \
            source_connection.cursor(SSCursor) as source, target_connection.cursor() as target:
        copy(source, target)
    return 0


if __name__ == "__main__":
    sys.exit(main())
