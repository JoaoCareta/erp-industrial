"""Retrato de esquema e de dados de um banco MariaDB do ERP, e a comparação de dois retratos (ADR 0011).

O retrato de esquema cobre tabelas e suas opções, colunas na ordem (tipo, nulo, padrão, collation, expressão gerada),
índices, FKs, checks, visões e gatilhos. Ele ignora o que muda de um ambiente para outro sem mudar o comportamento: o
DEFINER, a collation do banco no momento em que cada gatilho foi criado, o nome do banco dentro das visões e os
históricos do Flyway. O retrato de dados traz contagem e SHA-256 de cada tabela, os contadores `auto_increment` e as
linhas órfãs de cada FK.
"""
import argparse
from datetime import date, datetime, time, timedelta
from decimal import Decimal
import hashlib
import json
import os
import re
import sys

NAME = re.compile(r"[\w.-]{1,64}", re.ASCII)
HISTORY = re.compile(r"^flyway_(schema_history|history_\w+)$")


def is_history(table):
    return HISTORY.match(table) is not None


def rows(cursor, sql, *args):
    cursor.execute(sql, args)
    return cursor.fetchall()


def base_tables(cursor):
    return [t for (t,) in rows(cursor, "select table_name from information_schema.tables where table_schema=database() "
                                       "and table_type='BASE TABLE' order by table_name") if not is_history(t)]


def normalize(text, database):
    """Tira o nome do banco e o espaço que o servidor guarda como o texto foi escrito."""
    text = text.replace(f"`{database}`.", "")
    return re.sub(r"\s+", " ", text).strip()


def constraints(cursor, tables, database):
    """FKs (colunas, referência e regras) e checks das tabelas do retrato."""
    for name, table, column, ref_table, ref_column in rows(
            cursor, "select constraint_name, table_name, column_name, referenced_table_name, referenced_column_name "
                    "from information_schema.key_column_usage where table_schema=database() and referenced_table_name is not null "
                    "order by table_name, constraint_name, ordinal_position"):
        if table in tables:
            fk = tables[table]["foreign_keys"].setdefault(name, {"columns": [], "references": ref_table, "referenced": []})
            fk["columns"].append(column)
            fk["referenced"].append(ref_column)
    for name, table, update_rule, delete_rule in rows(
            cursor, "select constraint_name, table_name, update_rule, delete_rule from information_schema.referential_constraints "
                    "where constraint_schema=database()"):
        if table in tables:
            tables[table]["foreign_keys"][name].update(on_update=update_rule, on_delete=delete_rule)
    for table, name, clause in rows(
            cursor, "select table_name, constraint_name, check_clause from information_schema.check_constraints "
                    "where constraint_schema=database()"):
        if table in tables:
            tables[table]["checks"][name] = normalize(clause, database)


def schema_snapshot(cursor):
    (database,) = rows(cursor, "select database()")[0]
    snapshot = {"tables": {}, "views": {}, "triggers": {}}
    for table, engine, collation, row_format, comment in rows(
            cursor, "select table_name, engine, table_collation, row_format, table_comment from information_schema.tables "
                    "where table_schema=database() and table_type='BASE TABLE'"):
        if not is_history(table):
            snapshot["tables"][table] = {"engine": engine, "collation": collation, "row_format": row_format,
                                         "comment": comment, "columns": [], "indexes": {}, "foreign_keys": {}, "checks": {}}
    tables = snapshot["tables"]
    for table, *column in rows(
            cursor, "select table_name, column_name, column_type, is_nullable, column_default, collation_name, extra, "
                    "generation_expression, column_comment from information_schema.columns where table_schema=database() "
                    "order by table_name, ordinal_position"):
        if table in tables:
            tables[table]["columns"].append(column)
    for table, index, seq, column, non_unique, sub_part, kind in rows(
            cursor, "select table_name, index_name, seq_in_index, column_name, non_unique, sub_part, index_type "
                    "from information_schema.statistics where table_schema=database() order by table_name, index_name, seq_in_index"):
        if table in tables:
            tables[table]["indexes"].setdefault(index, []).append([seq, column, non_unique, sub_part, kind])
    constraints(cursor, tables, database)
    for name, definition, security, check_option in rows(
            cursor, "select table_name, view_definition, security_type, check_option from information_schema.views "
                    "where table_schema=database()"):
        snapshot["views"][name] = {"definition": normalize(definition, database), "security": security,
                                   "check_option": check_option}
    for name, table, timing, event, order, statement in rows(
            cursor, "select trigger_name, event_object_table, action_timing, event_manipulation, action_order, action_statement "
                    "from information_schema.triggers where trigger_schema=database()"):
        snapshot["triggers"][name] = {"table": table, "timing": timing, "event": event, "order": order,
                                      "statement": normalize(statement, database)}
    snapshot["routines"] = rows(cursor, "select count(*) from information_schema.routines where routine_schema=database()")[0][0]
    snapshot["events"] = rows(cursor, "select count(*) from information_schema.events where event_schema=database()")[0][0]
    return snapshot


def value(item):
    """O mesmo texto para o mesmo valor, sem arredondar número nem interpretar JSON."""
    if isinstance(item, (bytes, bytearray)):
        return "0x" + bytes(item).hex()
    if isinstance(item, (datetime, date, time, timedelta, Decimal)):
        return str(item)
    return item


def signature(records):
    """Contagem e SHA-256 independentes da ordem das linhas; linhas repetidas contam cada uma."""
    hashes = sorted(hashlib.sha256(json.dumps([value(i) for i in record], ensure_ascii=False, separators=(",", ":"))
                                   .encode("utf8")).digest() for record in records)
    combined = hashlib.sha256()
    for item in hashes:
        combined.update(item)
    return len(hashes), combined.hexdigest()


def columns(cursor, table):
    """Todas as colunas, inclusive as geradas: a conferência prova que o recálculo dá o mesmo valor."""
    return [c for (c,) in rows(cursor, "select column_name from information_schema.columns where table_schema=database() "
                                       "and table_name=%s order by ordinal_position", table)]


def data_snapshot(cursor):
    snapshot = {}
    counters = dict(rows(cursor, "select table_name, auto_increment from information_schema.tables "
                                 "where table_schema=database() and auto_increment is not null"))
    foreign_keys = {}
    for name, table, column, ref_table, ref_column in rows(
            cursor, "select constraint_name, table_name, column_name, referenced_table_name, referenced_column_name "
                    "from information_schema.key_column_usage where table_schema=database() and referenced_table_name is not null "
                    "order by constraint_name, ordinal_position"):
        foreign_keys.setdefault((table, name, ref_table), []).append((column, ref_column))
    for table in base_tables(cursor):
        listed = ", ".join(f"`{c}`" for c in columns(cursor, table))
        count, digest = signature(rows(cursor, f"select {listed} from `{table}`"))
        snapshot[table] = {"rows": count, "sha256": digest, "auto_increment": counters.get(table), "orphans": {}}
    for (table, name, ref_table), pairs in foreign_keys.items():
        if table not in snapshot:
            continue
        present = " and ".join(f"c.`{c}` is not null" for c, _ in pairs)
        joined = " and ".join(f"p.`{r}` = c.`{c}`" for c, r in pairs)
        (orphans,) = rows(cursor, f"select count(*) from `{table}` c where {present} "
                                  f"and not exists (select 1 from `{ref_table}` p where {joined})")[0]
        snapshot[table]["orphans"][name] = orphans
    return snapshot


def differences(left, right, path=""):
    """Cada caminho em que os dois retratos divergem, com os dois valores."""
    if isinstance(left, dict) and isinstance(right, dict):
        found = []
        for key in sorted(set(left) | set(right), key=str):
            if key not in left or key not in right:
                found.append(f"{path}/{key}: {'só no segundo' if key not in left else 'só no primeiro'}")
            else:
                found += differences(left[key], right[key], f"{path}/{key}")
        return found
    return [] if left == right else [f"{path}: {json.dumps(left, ensure_ascii=False, default=str)} "
                                     f"!= {json.dumps(right, ensure_ascii=False, default=str)}"]


def local_path(value):
    """Os retratos ficam dentro do repositório (build/, .erp-local/)."""
    base = os.path.realpath(os.getcwd())
    path = os.path.realpath(value)
    if os.path.commonpath([base, path]) != base:
        raise ValueError(f"fora do repositório: {value}")
    return path


def connect(args):
    host, user, database = args.host, args.user, args.database
    if not (NAME.fullmatch(host) and NAME.fullmatch(user) and NAME.fullmatch(database)):
        raise ValueError("host, conta e banco aceitam só letras, dígitos, ponto, hífen e sublinhado")
    import pymysql
    return pymysql.connect(host=host, port=args.port, user=user, password=os.environ["ERP_COMPARE_PASSWORD"],
                           database=database, charset="utf8mb4", autocommit=False)


def snapshot(connection, kind):
    with connection.cursor() as cursor:
        cursor.execute("set session transaction isolation level repeatable read")
        cursor.execute("start transaction read only")
        try:
            return {"schema": schema_snapshot(cursor)} if kind == "schema" else {"data": data_snapshot(cursor)}
        finally:
            connection.rollback()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    take = commands.add_parser("snapshot", help="grava o retrato de um banco (senha em ERP_COMPARE_PASSWORD)")
    take.add_argument("kind", choices=["schema", "data"])
    take.add_argument("--host", default="127.0.0.1")
    take.add_argument("--port", type=int, default=3306)
    take.add_argument("--user", required=True)
    take.add_argument("--database", required=True)
    take.add_argument("--out", required=True)
    compare = commands.add_parser("diff", help="compara dois retratos; sai com 1 se divergirem")
    compare.add_argument("left")
    compare.add_argument("right")
    args = parser.parse_args(argv)
    if args.command == "snapshot":
        out = local_path(args.out)
        with connect(args) as connection:
            result = snapshot(connection, args.kind)
        with open(out, "w", encoding="utf8") as output:
            json.dump(result, output, ensure_ascii=False, indent=1, sort_keys=True, default=str)
        return 0
    with open(local_path(args.left), encoding="utf8") as left, open(local_path(args.right), encoding="utf8") as right:
        found = differences(json.load(left), json.load(right))
    for line in found:
        print(line)
    print(f"{len(found)} diferença(s)")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
