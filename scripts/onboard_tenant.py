#!/usr/bin/env python3
"""Entrada de um cliente novo. Roda no servidor, como o dono dos serviços, com uma sessão kcadm.

    python3 onboard_tenant.py --kcadm ~/keycloak/bin/kcadm.sh --group ID --name "Empresa" --plant ID \
        --plant-name "Fábrica" --host empresa.exemplo.com.br --admin-login LOGIN --admin-name "Nome" --admin-email EMAIL \
        [--finance-url https://financeiro.empresa.exemplo.com.br]

Cria, só o que ainda não existe (repetir é seguro):
1. o realm do cliente, a partir de infra/realm-template.json, com o segredo do `erp-directory` gerado aqui e gravado em
   `~/.config/erp-industrial/tenants/<grupo>.secret` (modo 600), o arquivo que a API lê;
2. o primeiro administrador no realm, com senha provisória em `<grupo>.first-login` (modo 600), trocada no primeiro login;
3. grupo, fábrica, cliente (`tenant`), conta e administração no banco, pela conta das migrações.

Nenhum segredo aparece na tela. O DNS e o virtual host do Apache ficam à mão: o script mostra os passos no fim.
"""
import argparse
import json
import os
import re
import secrets
import subprocess
import sys
import uuid
from pathlib import Path

from configure_directory import Kcadm, SetupError, get_id, write_private
from deploy_release import SITES
from rotate_secrets import API_ENV, database, read_env

HERE = Path(__file__).resolve().parent
# Instalado ao lado do script no servidor; no repositório, em infra/.
TEMPLATE = next(p for p in (HERE / "realm-template.json", HERE.parent / "infra" / "realm-template.json") if p.exists())
SECRETS = Path.home() / ".config" / "erp-industrial" / "tenants"
IDENTIFIER = re.compile(r"[a-z0-9][a-z0-9-]{1,62}")
HTTPS = "https://"
HOST = re.compile(r"(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}")
# Os limites da ficha de usuário: fora deles, a tela recusaria salvar a conta. `test_tenants.py` os compara com o contrato.
LOGIN = re.compile(r"[a-z0-9._-]{3,64}")
ADMIN_NAME_MAX = 128
ACCOUNTS = uuid.UUID("6f1c3f4e-6d55-4a8f-9a53-2f0f6d7c9b10")


def realm_json(realm, name, origin, secret):
    """O modelo com os quatro valores trocados; cada valor entra escapado como texto JSON."""
    text = TEMPLATE.read_text(encoding="utf-8")
    for key, value in (("REALM", realm), ("DISPLAY_NAME", name), ("WEB_ORIGIN", origin), ("ERP_DIRECTORY_SECRET", secret)):
        text = text.replace("${%s}" % key, json.dumps(value)[1:-1])
    return json.loads(text)


def private_secret(path):
    """Segredo já gravado numa execução anterior, ou um novo, gravado antes de chegar ao Keycloak."""
    if path.exists():
        return path.read_text(encoding="utf-8").strip()
    value = secrets.token_urlsafe(32)
    write_private(path, value + "\n")
    return value


def ensure_realm(root, realm, name, origin, secret_file):
    secret = private_secret(secret_file)
    if not any(r.get("realm") == realm for r in root.call("get", "realms")):
        root.call("create", "realms", data=realm_json(realm, name, origin, secret))
    return secret


def ensure_admin(admin, login, name, email, first_login, account):
    """Usuário do primeiro administrador; a senha provisória fica num arquivo privado e expira no primeiro login."""
    found = [u for u in admin.call("get", "users", query="username=" + login) if u.get("username") == login]
    if found:
        return get_id(found[0])
    password = secrets.token_urlsafe(18)
    first, _, last = name.partition(" ")
    admin.call("create", "users", data={
        "username": login, "email": email, "firstName": first, "lastName": last, "enabled": True, "emailVerified": False,
        "requiredActions": ["UPDATE_PASSWORD"], "attributes": {"erpAccountId": [str(account)]},
        "credentials": [{"type": "password", "value": password, "temporary": True}],
    })
    write_private(first_login, "login=%s\nsenha provisória=%s\n" % (login, password))
    return get_id([u for u in admin.call("get", "users", query="username=" + login) if u.get("username") == login][0])


def sql_text(value):
    return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"


def database_rows(args, issuer, jwks, subject, account):
    """Grava as cinco linhas e as confere antes do commit.

    O `insert ignore` torna a repetição segura, mas também cala o conflito com outro cliente. Por isso a linha que não
    ficou com os valores pedidos gera um erro: o cliente do banco sai nele e a transação aberta se desfaz.
    """
    group, plant = sql_text(args.group), sql_text(args.plant)
    owner, issued = sql_text(str(account)), sql_text(issuer)
    # Só quem tem o Financeiro ganha o item no menu (ADR 0038).
    finance = [("finance_url", sql_text(args.finance_url))] if args.finance_url else []
    rows = [
        ("business_group", [("id", group), ("name", sql_text(args.name))]),
        ("plant", [("id", plant), ("group_id", group), ("name", sql_text(args.plant_name))]),
        ("tenant", [("group_id", group), ("issuer", issued), ("jwks_uri", sql_text(jwks)), ("realm", group),
                    ("web_host", sql_text(args.host))] + finance),
        ("account", [("id", owner), ("group_id", group), ("issuer", issued), ("subject", sql_text(subject)),
                     ("name", sql_text(args.admin_name)), ("directory_login", sql_text(args.admin_login)),
                     ("email", sql_text(args.admin_email))]),
        ("user_policy", [("plant_id", plant), ("account_id", owner), ("administrator", "true")]),
    ]
    inserts = ["insert ignore into %s(%s) values(%s);" % (table, ",".join(c for c, _ in row), ",".join(v for _, v in row))
               for table, row in rows]
    checks = ["if not exists(select 1 from %s where %s) then set conflict=concat(conflict,' %s'); end if;"
              % (table, " and ".join("%s<=>%s" % pair for pair in row), table) for table, row in rows]
    return "\n".join(["start transaction;"] + inserts + ["delimiter //", "begin not atomic", "declare conflict text default '';"]
                     + checks + ["if conflict<>'' then", "set conflict=concat('dados diferentes dos já gravados em:',conflict);",
                                 "signal sqlstate '45000' set message_text=conflict;", "end if;", "end//", "delimiter ;", "commit;"]) + "\n"


def apply_sql(sql, run=subprocess.run):
    api = read_env(API_ENV)
    host, port, name = database(api["DB_URL"])
    result = run(["mariadb", "-h", host, "-P", port, "-u", api["DB_MIGRATE_USER"], name, "--batch"], input=sql.encode(),
                 env=dict(os.environ, MYSQL_PWD=api["DB_MIGRATE_PASSWORD"]), stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
    if result.returncode != 0:
        message = result.stderr.decode(errors="replace").strip()
        # O cliente do banco repete o comando inteiro antes do erro; ao operador interessa o erro.
        raise SetupError("o banco recusou o cadastro: " + message[max(message.find("ERROR "), 0):])


def onboard(args, root, admin_for, check, run=subprocess.run, secrets_dir=SECRETS):
    secrets_dir.mkdir(mode=0o700, parents=True, exist_ok=True)
    issuer = "%s/realms/%s" % (args.issuer_base or "https://%s/auth" % args.host, args.group)
    jwks = "%s/realms/%s/protocol/openid-connect/certs" % (args.server, args.group)
    secret = ensure_realm(root, args.group, args.name, HTTPS + args.host, secrets_dir / (args.group + ".secret"))
    account = uuid.uuid5(ACCOUNTS, issuer + "|" + args.admin_login)
    subject = ensure_admin(admin_for(args.group), args.admin_login, args.admin_name, args.admin_email,
                           secrets_dir / (args.group + ".first-login"), account)
    check(issuer, args.server, "erp-directory", secret)
    try:
        apply_sql(database_rows(args, issuer, jwks, subject, account), run)
    except SetupError as error:
        # O nome pode ser o de um cliente que já existe: a mensagem não manda apagar.
        raise SetupError("%s. O realm %s continua no Keycloak; confira de quem ele é antes de repetir ou apagar"
                         % (error, args.group)) from error
    return issuer


def main():
    from check_directory import DirectoryCheckError, check_directory
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--kcadm", required=True)
    parser.add_argument("--config", type=Path, help="Sessão kcadm já autenticada no realm master")
    parser.add_argument("--server", default=SITES["production"].auth, help="Base de loopback do Keycloak")
    parser.add_argument("--issuer-base", help="Base pública do Keycloak; padrão https://<host>/auth")
    for name in ("group", "name", "plant", "plant-name", "host", "admin-login", "admin-name", "admin-email"):
        parser.add_argument("--" + name, required=True)
    parser.add_argument("--finance-url", help="Endereço do Financeiro do cliente, que põe o item no menu; sem ele, o menu não o mostra")
    args = parser.parse_args()
    args.server = args.server.rstrip("/")
    if not IDENTIFIER.fullmatch(args.group) or not IDENTIFIER.fullmatch(args.plant) or args.group in ("master", "industrial"):
        parser.exit(1, "Grupo e fábrica: letras minúsculas, números e hífen; master e industrial são reservados.\n")
    if not HOST.fullmatch(args.host):
        parser.exit(1, "Endereço inválido: use só o nome, como empresa.exemplo.com.br.\n")
    if not LOGIN.fullmatch(args.admin_login):
        parser.exit(1, "Login inválido: use de 3 a 64 letras minúsculas sem acento, números, ponto, hífen ou sublinhado.\n")
    name = args.admin_name
    if not name or len(name) > ADMIN_NAME_MAX or name != name.strip() or not name.isprintable():
        parser.exit(1, "Nome do administrador inválido: use até %d caracteres, sem espaço nas pontas.\n" % ADMIN_NAME_MAX)
    if args.finance_url and not (args.finance_url.startswith(HTTPS) and HOST.fullmatch(args.finance_url[len(HTTPS):])):
        parser.exit(1, "Endereço do Financeiro inválido: use https:// e só o nome, como https://financeiro.exemplo.com.br.\n")
    try:
        issuer = onboard(args, Kcadm(args.kcadm, args.config, args.server, "master"),
                         lambda realm: Kcadm(args.kcadm, args.config, args.server, realm), check_directory)
    except (SetupError, DirectoryCheckError) as error:
        parser.exit(1, "Entrada interrompida: %s\n" % error)
    print("Cliente %s cadastrado; emissor %s." % (args.group, issuer))
    print("Senha provisória do primeiro administrador em %s (entregue em mãos e apague)." % (SECRETS / (args.group + ".first-login")))
    print("Falta, à mão:")
    print("  1. DNS: %s apontando para este servidor." % args.host)
    print("  2. Apache: virtual host de %s com HTTPS, levando /, /api e /auth aos mesmos destinos do endereço atual." % args.host)
    print("  3. api.env com ERP_DIRECTORY_SECRETS=%s (uma vez só; reinicie o erp-api depois)." % SECRETS)
    print("  4. Abra https://%s e entre com o primeiro administrador." % args.host)


if __name__ == "__main__":
    sys.exit(main())
