#!/usr/bin/env python3
"""Troca a senha de uma conta de banco da instalação (P6.7 da auditoria). Roda no servidor, como o dono dos serviços.

    python3 rotate_secrets.py app|migrate|identity

A conta troca a própria senha (`SET PASSWORD`), a senha nova vai para os arquivos de configuração, o serviço reinicia
e o script espera ele voltar. Se qualquer passo falhar, a senha antiga volta ao banco e aos arquivos. Nenhuma senha
aparece na tela, na linha de comando ou no log: o cliente do banco recebe a antiga pelo ambiente e o SQL pela entrada.
O procedimento completo, com o segredo do diretório, está em docs/rotacao-de-segredos.md.
"""
import os
import re
import secrets
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from http.client import HTTPException

HOME = os.path.expanduser("~")
API_ENV = os.path.join(HOME, "erp-runtime/config/api.env")
KC_ENV = os.path.join(HOME, "erp-runtime/config/kc.env")
APP_ENV = os.path.join(HOME, ".config/erp-industrial/db-app.env")

# Conta: arquivo e chave do usuário, arquivos e chaves da senha, serviço e endereço que provam a volta.
TARGETS = {
    "app": {"user": (API_ENV, "DB_USER"), "url": (API_ENV, "DB_URL"),
            "secrets": [(API_ENV, "DB_PASSWORD"), (APP_ENV, "DB_APP_PASSWORD")], "service": "erp-api"},
    "migrate": {"user": (API_ENV, "DB_MIGRATE_USER"), "url": (API_ENV, "DB_URL"),
                "secrets": [(API_ENV, "DB_MIGRATE_PASSWORD")], "service": "erp-api"},
    "identity": {"user": (KC_ENV, "KC_DB_USERNAME"), "url": (KC_ENV, "KC_DB_URL"),
                 "secrets": [(KC_ENV, "KC_DB_PASSWORD")], "service": "erp-keycloak"},
}


class RotationError(Exception):
    pass


def read_env(path):
    values = {}
    with open(path, encoding="utf-8") as source:
        for line in source:
            match = re.match(r"^([A-Z_][A-Z0-9_]*)=(.*)$", line.rstrip("\n"))
            if match:
                values[match.group(1)] = unquote(match.group(2))
    return values


def unquote(value):
    if len(value) >= 2 and value[0] == value[-1] and value[0] in "'\"":
        return value[1:-1]
    return value


def write_env(path, key, value):
    """Troca só a linha da chave, mantendo as aspas e o modo 600; a troca do arquivo é atômica."""
    with open(path, encoding="utf-8") as source:
        lines = source.read().split("\n")
    found = False
    for index, line in enumerate(lines):
        if line.startswith(key + "="):
            old = line[len(key) + 1:]
            quote = old[0] if old[:1] in ("'", '"') and old[-1:] == old[:1] and len(old) >= 2 else ""
            lines[index] = key + "=" + quote + value + quote
            found = True
    if not found:
        raise RotationError("%s sem a chave %s" % (path, key))
    temporary = path + ".rotating"
    descriptor = os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(descriptor, "w", encoding="utf-8") as target:
        target.write("\n".join(lines))
    os.replace(temporary, path)


def database(url):
    match = re.match(r"^jdbc:(?:mariadb|mysql)://([^:/]+)(?::(\d+))?/([^?]+)", url)
    if not match:
        raise RotationError("URL do banco sem host e nome reconhecíveis")
    return match.group(1), match.group(2) or "3306", match.group(3)


def set_password(url, user, current, new, run=subprocess.run):
    host, port, name = database(url)
    escaped = new.replace("\\", "\\\\").replace("'", "\\'")
    result = run(
        ["mariadb", "-h", host, "-P", port, "-u", user, name, "--batch"],
        input=("SET PASSWORD = PASSWORD('%s');\n" % escaped).encode(),
        env=dict(os.environ, MYSQL_PWD=current), stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
    )
    if result.returncode != 0:
        raise RotationError("o banco recusou a troca: " + result.stderr.decode(errors="replace").strip())


def ready(target, wait=120, sleep=time.sleep, now=time.monotonic, opener=urllib.request.urlopen):
    # O serviço responde só no loopback do próprio servidor: HTTP sem TLS não sai da máquina.
    if target["service"] == "erp-api":
        api = read_env(API_ENV)
        host, port, path = api.get("SERVER_ADDRESS", "127.0.0.1"), api["SERVER_PORT"], "/api/ready"
    else:
        kc = read_env(KC_ENV)
        host, port = kc.get("KC_HTTP_HOST", "127.0.0.1"), kc["KC_HTTP_PORT"]
        path = kc.get("KC_HTTP_RELATIVE_PATH", "").rstrip("/") + "/realms/industrial"
    url = urllib.parse.urlunsplit(("http", "%s:%s" % (host, port), path, "", ""))
    deadline = now() + wait
    while now() < deadline:
        try:
            with opener(url, timeout=5) as response:
                if response.status == 200:
                    return
        except (OSError, HTTPException):  # recusa de conexão ou resposta cortada: o serviço ainda está subindo
            pass
        sleep(3)
    raise RotationError("%s não voltou em %d s" % (target["service"], wait))


def restart(service, run=subprocess.run):
    if run(["systemctl", "--user", "restart", service]).returncode != 0:
        raise RotationError("falha ao reiniciar " + service)


def rotate(name, run=subprocess.run, check=ready):
    target = TARGETS[name]
    user = read_env(target["user"][0])[target["user"][1]]
    url = read_env(target["url"][0])[target["url"][1]]
    files = [(path, key) for path, key in target["secrets"] if os.path.exists(path) and key in read_env(path)]
    current = read_env(files[0][0])[files[0][1]]
    new = secrets.token_hex(32)
    set_password(url, user, current, new, run)
    try:
        for path, key in files:
            write_env(path, key, new)
        restart(target["service"], run)
        check(target)
    except Exception:
        set_password(url, user, new, current, run)
        for path, key in files:
            write_env(path, key, current)
        restart(target["service"], run)
        raise
    print("Senha de %s trocada; %s voltou com a senha nova." % (name, target["service"]))


if __name__ == "__main__":
    if len(sys.argv) != 2 or sys.argv[1] not in TARGETS:
        sys.exit("uso: rotate_secrets.py " + "|".join(TARGETS))
    try:
        rotate(sys.argv[1])
    except RotationError as error:
        sys.exit("Troca desfeita: %s" % error)
