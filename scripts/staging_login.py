"""Libera uma pessoa no login do staging, depois de infra/staging/copy-data.sh. Só mexe no staging.

A cópia traz as contas do ERP, e não as senhas. Este script cria no Keycloak do staging o usuário com o mesmo sujeito da
conta copiada e grava uma senha que só vale ali:

    python3 staging_login.py eder.araujo                       # pede a senha, sem mostrar
    python3 staging_login.py teste.staging --test-admin        # a senha sai do arquivo privado test-login

`--test-admin` cria a conta no ERP do staging, com administração em todas as fábricas, quando ela não existe.
"""
import argparse
import json
import os
import re
import subprocess
import sys
import uuid
from getpass import getpass
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from deploy_release import SITES
from rotate_secrets import database, read_env

STAGING = SITES["staging"]
LOGIN = re.compile(r"[a-z0-9][a-z0-9._-]{2,62}")
PASSWORD_MIN = 12


def new_account(login):
    """A conta de teste do ERP, administradora das fábricas. `login` já passou por LOGIN.

    O identificador sai do login: depois de outra cópia dos dados, a conta volta com o mesmo sujeito que o Keycloak conhece.
    """
    account = str(uuid.uuid5(uuid.NAMESPACE_URL, STAGING.issuer + "|" + login))
    return ("start transaction;"
            "insert into account(id,group_id,issuer,subject,name,directory_login)"
            " select '{0}',group_id,issuer,'{0}','{1}','{1}' from tenant where issuer='{2}';"
            "insert into user_policy(plant_id,account_id,administrator)"
            " select p.id,'{0}',true from plant p join account a on a.group_id=p.group_id where a.id='{0}';"
            "commit;").format(account, login, STAGING.issuer)


def query(sql, run=subprocess.run):
    name = database(read_env(str(STAGING.config / "api.env"))["DB_URL"])[2]
    if name != "mundoluf_stg":
        raise SystemExit("O banco configurado não é o do staging; nada foi feito.")
    account = read_env(str(STAGING.config / "db.env"))
    result = run(["mariadb", "-h", "127.0.0.1", "-u", account["DB_MIGRATE_USER"], "-N", name], input=sql.encode(),
                 env=dict(os.environ, MYSQL_PWD=account["DB_MIGRATE_PASSWORD"]), stdout=subprocess.PIPE, check=True)
    return result.stdout.decode().split()


def subject_of(login, create):
    find = "select subject from account where directory_login='{}' and removed_at is null;".format(login)
    found = query(find)
    if not found and create:
        query(new_account(login))
        found = query(find)
    if len(found) != 1:
        raise SystemExit("Nenhuma conta ativa do staging tem o login {}.".format(login))
    return found[0]


class Directory:
    """A API administrativa do Keycloak do staging, pela porta interna."""

    def __init__(self):
        admin = read_env(str(STAGING.config / "kc-admin.env"))
        form = {"grant_type": "password", "client_id": "admin-cli", "username": admin["KC_BOOTSTRAP_ADMIN_USERNAME"],
                "password": admin["KC_BOOTSTRAP_ADMIN_PASSWORD"]}
        with urlopen(STAGING.auth + "/realms/master/protocol/openid-connect/token", urlencode(form).encode(), timeout=15) as reply:
            self.token = json.load(reply)["access_token"]

    def send(self, method, path, data):
        request = Request(STAGING.auth + "/admin/realms/industrial/" + path, json.dumps(data).encode(), method=method,
                          headers={"Authorization": "Bearer " + self.token, "Content-Type": "application/json"})
        urlopen(request, timeout=15).close()


def grant(directory, login, subject, password):
    # A importação parcial é o único caminho da API que aceita o `id` do usuário, e o ERP reconhece a pessoa por ele.
    # OVERWRITE refaz o usuário sem o histórico de senhas: repetir a senha do teste depois de uma cópia não é recusado.
    directory.send("POST", "partialImport", {"ifResourceExists": "OVERWRITE", "users": [
        {"id": subject, "username": login, "firstName": login, "enabled": True}]})
    directory.send("PUT", "users/" + subject + "/reset-password", {"type": "password", "value": password, "temporary": False})


def typed_password(login):
    password = getpass("Senha de %s no staging: " % login)
    if password != getpass("Repita a senha: "):
        raise SystemExit("As senhas são diferentes. Nada foi feito.")
    return password


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("login")
    parser.add_argument("--test-admin", action="store_true")
    args = parser.parse_args()
    if not LOGIN.fullmatch(args.login):
        parser.exit(1, "Login inválido.\n")
    password = (STAGING.config / "test-login").read_text().strip() if args.test_admin else typed_password(args.login)
    if len(password) < PASSWORD_MIN:
        parser.exit(1, "A senha precisa de %d ou mais caracteres. Nada foi feito.\n" % PASSWORD_MIN)
    try:
        grant(Directory(), args.login, subject_of(args.login, args.test_admin), password)
    except HTTPError as error:
        parser.exit(1, "O Keycloak do staging recusou: %s. Confira a senha: ela não pode ser igual ao login.\n" % error.code)
    print("%s já entra em %s com essa senha." % (args.login, STAGING.origin))


if __name__ == "__main__":
    sys.exit(main())
