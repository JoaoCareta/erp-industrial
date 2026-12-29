"""Provision the ERP's confidential directory client using an existing kcadm session."""
import argparse
from contextlib import suppress
import hmac
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import stat
import subprocess
import tempfile
import time
from urllib.parse import urlsplit

from deploy_release import SITE, SITES

CLIENT = "erp-directory"
REPLACE_WAITS = (0.05, 0.2, 1)
# Do Keycloak 26.8.2 em diante, a Admin API recusa com 401 o token de conta de serviço sem este escopo.
ADMIN_SCOPE = "kc-admin-api"
# CVE-2026-18963: antes destas versões, "Esqueceu sua senha?" deixa trocar a senha de outra pessoa sem o link do e-mail.
RESET_LINK_FIXED = (26, 7, 2)
RESET_LINK_FIXED_IN_LINE = {(26, 4): 15, (26, 6): 6}
HOSTED = {site.auth: site for site in SITES.values()}
HEADER = "# Managed by configure_directory.py\n"
SETTINGS = {
    "clientId": CLIENT, "protocol": "openid-connect", "clientAuthenticatorType": "client-secret",
    "publicClient": False, "bearerOnly": False, "enabled": True, "serviceAccountsEnabled": True,
    "standardFlowEnabled": False, "implicitFlowEnabled": False, "directAccessGrantsEnabled": False,
}
# Plano da auditoria, P0.1 e P0.2: 5 senhas erradas bloqueiam a conta de 1 a 15 minutos; senha com 12 ou mais caracteres.
HARDENING = {
    "bruteForceProtected": True, "permanentLockout": False, "failureFactor": 5, "waitIncrementSeconds": 60,
    "minimumQuickLoginWaitSeconds": 60, "maxFailureWaitSeconds": 900,
    "passwordPolicy": "length(12) and notUsername and passwordHistory(3)",
    # P0.4: HTTPS obrigatório fora da rede local.
    "sslRequired": "external",
}
# P0.3: administrador no ERP (o papel abaixo, mantido pela API) entra com OTP, inclusive depois de "Esqueceu sua senha?".
# Quem não é administrador e cadastrou OTP por conta própria continua respondendo a ele.
ADMIN_ROLE = "erp-administrador"
BROWSER_FLOW = "erp-navegador"
RESET_FLOW = "erp-redefinir-senha"


def step(provider, requirement, config=None):
    return {"provider": provider, "requirement": requirement, "config": config}


def subflow(alias, requirement, *steps):
    return {"flow": alias, "requirement": requirement, "steps": list(steps)}


def admin_otp(alias):
    return subflow(alias, "CONDITIONAL", step("conditional-user-role", "REQUIRED", {"condUserRole": ADMIN_ROLE, "negate": "false"}),
                   step("auth-otp-form", "REQUIRED"))


FLOWS = {
    BROWSER_FLOW: [
        step("auth-cookie", "ALTERNATIVE"),
        subflow("erp-navegador-formulario", "ALTERNATIVE",
                step("auth-username-password-form", "REQUIRED"),
                admin_otp("erp-navegador-otp-administrador"),
                subflow("erp-navegador-otp-cadastrado", "CONDITIONAL",
                        step("conditional-user-configured", "REQUIRED"),
                        step("conditional-user-role", "REQUIRED", {"condUserRole": ADMIN_ROLE, "negate": "true"}),
                        step("auth-otp-form", "REQUIRED"))),
    ],
    RESET_FLOW: [
        step("reset-credentials-choose-user", "REQUIRED"),
        step("reset-credential-email", "REQUIRED"),
        step("reset-password", "REQUIRED"),
        admin_otp("erp-redefinir-otp-administrador"),
    ],
}

SMTP_KEYS = ("host", "port", "from", "user", "password")
ATTRIBUTE = {"name": "erpAccountId", "multivalued": False, "permissions": {"view": ["admin"], "edit": ["admin"]}}


class SetupError(Exception):
    pass


def require_reset_link_fix(admin):
    """Para antes de qualquer gravação quando o servidor não tem a correção do link de troca de senha, ou não diz a versão."""
    version = (admin.call("get", "serverinfo").get("systemInfo") or {}).get("version")
    match = re.fullmatch(r"(\d+)\.(\d+)\.(\d+)", version or "")
    number = tuple(int(part) for part in match.groups()) if match else (0, 0, 0)
    if number < RESET_LINK_FIXED and number[2] < RESET_LINK_FIXED_IN_LINE.get(number[:2], number[2] + 1):
        raise SetupError("\"Esqueceu sua senha?\" exige Keycloak 26.7.2 ou mais novo (ou 26.6.6 e 26.4.15 nas linhas deles). "
                         "Atualize o servidor, ou entre pelo realm master, o único que mostra a versão. Nada foi alterado.")


def smtp_settings(text):
    """Read the mailbox the operator wrote by hand (KEY=VALUE per line) into Keycloak's SMTP settings.

    Errors never quote the file: it holds the mailbox password.
    """
    values = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        key, separator, value = line.partition("=")
        if not separator:
            raise SetupError("Linha sem '=' no arquivo de e-mail.")
        values[key.strip()] = value.strip()
    if set(values) - {*SMTP_KEYS, "name"} or not all(values.get(key) for key in SMTP_KEYS):
        raise SetupError("O arquivo de e-mail precisa de host, port, from, user e password (e, opcional, name).")
    port = values["port"]
    if not port.isdigit() or "@" not in values["from"]:
        raise SetupError("Porta ou remetente inválido no arquivo de e-mail.")
    return {"host": values["host"], "port": port, "from": values["from"], "fromDisplayName": values.get("name", "ERP Industrial"),
            "auth": "true", "user": values["user"], "password": values["password"],
            "ssl": "true" if port == "465" else "false", "starttls": "true" if port == "587" else "false"}


def endpoints(server, realm):
    """Use the same loopback Keycloak for the admin session and the service credential."""
    url = urlsplit(server)
    try:
        loopback = ipaddress.ip_address(url.hostname or "").is_loopback
        port = url.port
    except ValueError:
        loopback, port = False, None
    if (not loopback or not port or url.scheme not in ("http", "https") or url.username is not None
            or url.password is not None or url.query or url.fragment or url.path not in ("", "/auth")
            or not re.fullmatch(r"[a-zA-Z0-9_-]+", realm)):
        raise SetupError("Use uma base de loopback com porta explícita e o nome do realm de destino.")
    if realm == "master" or (server in HOSTED and realm != "industrial"):
        raise SetupError("A administração do ERP pertence ao realm industrial da hospedagem.")
    if server in HOSTED:
        return HOSTED[server].issuer
    return server + "/realms/" + realm


class Kcadm:
    def __init__(self, executable, config, server, realm):
        self.executable = executable
        self.options = ["--server", server, "-r", realm]
        if config:
            self.options.extend(["--config", str(config)])

    def call(self, command, path, *, query=None, data=None):
        argv = [self.executable, command, path, *self.options]
        if command == "get" and path.startswith("realms/"):
            argv.extend(["--fields", ",".join(["realm", "registrationEmailAsUsername", "editUsernameAllowed", "browserFlow", "resetCredentialsFlow",
                                                "registrationAllowed", *HARDENING])])
        if command == "update":
            argv.append("--no-merge")
        if query:
            argv.extend(["-q", query])
        if data is not None:
            argv.extend(["-f", "-"])
        result = subprocess.run(argv, input=None if data is None else json.dumps(data), universal_newlines=True,
                                encoding="utf-8", stdout=subprocess.PIPE, stderr=subprocess.PIPE, shell=False, timeout=60)
        if result.returncode:
            raise SetupError(f"kcadm falhou em {command} {path}. Confira a sessão e as permissões.")
        if command == "get":
            return json.loads(result.stdout)


def private_file(path):
    try:
        mode = path.lstat()
    except FileNotFoundError:
        return None
    if not stat.S_ISREG(mode.st_mode) or (os.name == "posix" and
            (mode.st_uid != os.geteuid() or stat.S_IMODE(mode.st_mode) & 0o077)):
        raise SetupError("O arquivo de configuração deve ser regular, privado e pertencer ao operador.")
    return path.read_text(encoding="utf-8")


def replace(source, target):
    """No Windows, o antivírus segura o arquivo recém-criado por milissegundos e a troca é recusada: tenta de novo."""
    for wait in REPLACE_WAITS:
        try:
            return os.replace(source, target)
        except PermissionError:
            time.sleep(wait)
    return os.replace(source, target)


def write_private(path, contents):
    fd, tmp = tempfile.mkstemp(dir=path.parent)
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as handle:
            handle.write(contents)
            handle.flush()
            os.fsync(handle.fileno())
        replace(tmp, path)
    finally:
        with suppress(FileNotFoundError):
            Path(tmp).unlink()


def get_id(record):
    value = record.get("id")
    if not isinstance(value, str) or not re.fullmatch(r"[A-Za-z0-9_-]+", value):
        raise SetupError("O diretório retornou uma identificação inválida.")
    return value


def find_client(admin, name):
    rows = admin.call("get", "clients", query="clientId=" + name)
    matches = [row for row in rows if row.get("clientId") == name]
    if len(matches) > 1:
        raise SetupError("O diretório retornou clientes ambíguos.")
    return matches[0] if matches else None


def plan_settings(admin, issuer, enable_login_edit):
    realm_name = issuer.rsplit("/", 1)[1]
    realm_path = "realms/" + realm_name
    realm = admin.call("get", realm_path)
    if realm.get("realm") != realm_name or realm.get("registrationEmailAsUsername") is not False:
        raise SetupError("O ERP requer um realm verificado com login separado do e-mail.")
    enable = not realm.get("editUsernameAllowed")
    if enable and not enable_login_edit:
        raise SetupError("O realm bloqueia a edição de login. Revise e use --enable-admin-login-edit para habilitá-la para o administrador.")
    profile = admin.call("get", "users/profile")
    attrs = profile["attributes"]
    managed = {item["name"]: item for item in attrs}
    if len(managed) != len(attrs):
        raise SetupError("O perfil contém atributos duplicados.")
    username = managed.get("username", {})
    perms = username.get("permissions") or {}
    edit_roles = perms.get("edit", []) if perms else ["admin", "user"]
    if "admin" not in edit_roles or "admin" not in managed.get("firstName", {}).get("permissions", {}).get("edit", []):
        raise SetupError("O administrador do diretório precisa poder editar username e firstName no perfil.")
    # P0.4: só o administrador troca o login; o titular nunca.
    changed = "user" in edit_roles
    if changed:
        restrict_login_edit(admin, realm, enable, username, perms, edit_roles)
    changed = add_account_attribute(managed, attrs) or changed
    return realm_path, enable, profile if changed else None


def restrict_login_edit(admin, realm, enable, username, perms, edit_roles):
    """Tira do titular a edição do login, mantendo quem já podia vê-lo."""
    if enable and (realm.get("registrationAllowed") or any(p.get("enabled") for p in admin.call("get", "identity-provider/instances"))):
        raise SetupError("Há autocadastro ou provedor externo. Revise com o responsável como manter a entrada dessas pessoas ao habilitar a edição administrativa do login.")
    if not username:
        raise SetupError("O atributo username precisa estar declarado no perfil.")
    if not perms.get("view"):
        perms["view"] = list(edit_roles)
    perms["edit"] = [r for r in edit_roles if r != "user"]
    username["permissions"] = perms


def add_account_attribute(managed, attrs):
    """Verdadeiro quando o atributo erpAccountId foi acrescentado ao perfil."""
    attribute = managed.get(ATTRIBUTE["name"])
    if attribute is None:
        attrs.append(ATTRIBUTE)
        return True
    if attribute.get("permissions") != ATTRIBUTE["permissions"] or attribute.get("multivalued", False):
        raise SetupError("O atributo erpAccountId existente precisa ser de valor único e exclusivo de administradores.")
    return False


def executions(flow):
    return "authentication/flows/" + flow + "/executions"


def flow_shape(admin, alias):
    """Each row of the flow tree as (level, provider or subflow, requirement, condition settings)."""
    shape = []
    for row in admin.call("get", executions(alias)):
        config = row.get("authenticationConfig")
        settings = admin.call("get", "authentication/config/" + config).get("config") if config else None
        name = row.get("displayName") if row.get("authenticationFlow") else row.get("providerId")
        shape.append((row.get("level"), name, row.get("requirement"), settings))
    return shape


def expected_shape(steps, level=0):
    shape = []
    for item in steps:
        if "flow" in item:
            shape.append((level, item["flow"], item["requirement"], None))
            shape.extend(expected_shape(item["steps"], level + 1))
        else:
            shape.append((level, item["provider"], item["requirement"], item["config"]))
    return shape


def build_flow(admin, parent, steps):
    for item in steps:
        if "flow" in item:
            admin.call("create", executions(parent) + "/flow",
                       data={"alias": item["flow"], "type": "basic-flow", "description": "ERP"})
        else:
            admin.call("create", executions(parent) + "/execution", data={"provider": item["provider"]})
        added = [row for row in admin.call("get", executions(parent)) if row.get("level") == 0][-1]
        # The update replaces the execution: send the row as read, changing only the requirement.
        admin.call("update", executions(parent), data=dict(added, requirement=item["requirement"]))
        if "flow" in item:
            build_flow(admin, item["flow"], item["steps"])
        elif item["config"]:
            admin.call("create", "authentication/executions/" + get_id(added) + "/config",
                       data={"alias": parent + "-" + item["provider"], "config": item["config"]})


def configure_second_factor(admin, realm_path):
    """Create the administrator role and the login flows that demand OTP from it, then bind them to the realm."""
    if not any(r.get("name") == ADMIN_ROLE for r in admin.call("get", "roles")):
        admin.call("create", "roles", data={"name": ADMIN_ROLE, "description": "Administrador no ERP: o login exige OTP"})
    existing = {flow.get("alias") for flow in admin.call("get", "authentication/flows")}
    for alias, steps in FLOWS.items():
        if alias not in existing:
            admin.call("create", "authentication/flows", data={"alias": alias, "providerId": "basic-flow", "topLevel": True,
                                                               "builtIn": False, "description": "ERP: OTP para administradores"})
            build_flow(admin, alias, steps)
        if flow_shape(admin, alias) != expected_shape(steps):
            raise SetupError(f"O fluxo {alias} existe com outra estrutura. Revise-o no Keycloak antes de configurar.")
    realm = admin.call("get", realm_path)
    bindings = {"browserFlow": BROWSER_FLOW, "resetCredentialsFlow": RESET_FLOW}
    if any(realm.get(key) != value for key, value in bindings.items()):
        admin.call("update", realm_path, data=bindings)


def local_credentials(prefix, *contents):
    """A credencial dos arquivos locais deste destino; os dois arquivos, se existirem, guardam a mesma."""
    credentials = []
    for content in contents:
        if content is not None:
            match = re.fullmatch(re.escape(prefix) + r"([A-Za-z0-9_-]{32,256})\n", content)
            if not match:
                raise SetupError("Arquivo de ambiente desconhecido ou pertencente a outro destino.")
            credentials.append(match[1])
    if len(set(credentials)) > 1:
        raise SetupError("Arquivos locais do diretório têm credenciais divergentes.")
    return credentials


def manage_users_role(admin):
    management = find_client(admin, "realm-management")
    if not management:
        raise SetupError("O realm não contém o cliente realm-management.")
    management_id = get_id(management)
    role = admin.call("get", "clients/" + management_id + "/roles/manage-users")
    if role.get("name") != "manage-users" or role.get("containerId") != management_id or not role.get("clientRole"):
        raise SetupError("Papel manage-users incompatível.")
    return management_id, role


def service_client(admin, credentials, pending, prefix):
    """Cria o cliente de serviço quando falta; o segredo novo fica em [pending] antes de chegar ao diretório."""
    client = find_client(admin, CLIENT)
    if client is None:
        if not credentials:
            credentials.append(secrets.token_urlsafe(32))
            write_private(pending, prefix + credentials[0] + "\n")
        admin.call("create", "clients", data={**SETTINGS, "secret": credentials[0]})
        client = find_client(admin, CLIENT)
    if not client:
        raise SetupError("Não foi possível reler o cliente depois da criação.")
    return client


def ensure_admin_scope(admin, client_path):
    """Dá ao cliente de serviço o escopo da Admin API, quando o servidor já o tem e o cliente não."""
    scope = next((s for s in admin.call("get", "client-scopes") if s.get("name") == ADMIN_SCOPE), None)
    path = client_path + "/default-client-scopes"
    if scope and not any(s.get("name") == ADMIN_SCOPE for s in admin.call("get", path)):
        admin.call("update", path + "/" + get_id(scope), data={})


def service_account_roles(admin, client_path, management_id, role_id):
    """Os papéis do realm-management já dados à conta de serviço: nenhum ou só o manage-users."""
    registered = admin.call("get", client_path)
    if any(registered.get(key) != value for key, value in SETTINGS.items()):
        raise SetupError("O cliente existente é incompatível com uma conta de serviço dedicada.")
    account = admin.call("get", client_path + "/service-account-user")
    if account.get("username") != "service-account-" + CLIENT or account.get("serviceAccountClientId", CLIENT) != CLIENT:
        raise SetupError("Conta de serviço incompatível com o cliente.")
    mappings = "users/" + get_id(account) + "/role-mappings/clients/" + management_id
    roles = admin.call("get", mappings)
    if any(get_id(r) != role_id for r in roles):
        raise SetupError("A conta de serviço já possui outros papéis de administração do realm.")
    return mappings, roles


def apply_profile(admin, issuer, enable_login_edit):
    # Profile updates replace the full representation. Re-read it immediately before writing.
    realm_path, enable, profile = plan_settings(admin, issuer, enable_login_edit)
    if profile is not None:
        admin.call("update", "users/profile", data=profile)
    if enable:
        admin.call("update", realm_path, data={"editUsernameAllowed": True})
    if plan_settings(admin, issuer, False)[2] is not None:
        raise SetupError("O diretório não confirmou o perfil configurado.")
    return realm_path


def configure(admin, folder, server, issuer, check_directory, enable_login_edit=False, smtp=None):
    """With `smtp`, the realm sends e-mail and the login page offers "Esqueceu sua senha?"."""
    output, pending = folder / "directory.env", folder / "directory.pending"
    prefix = HEADER + f"# Realm: {issuer}\nERP_DIRECTORY_BASE={server}\nERP_DIRECTORY_CLIENT={CLIENT}\nERP_DIRECTORY_SECRET="
    existing = private_file(output)
    credentials = local_credentials(prefix, existing, private_file(pending))
    if smtp is not None:
        require_reset_link_fix(admin)
    realm_path, enable, profile = plan_settings(admin, issuer, enable_login_edit)
    management_id, role = manage_users_role(admin)
    role_id = get_id(role)
    client_path = "clients/" + get_id(service_client(admin, credentials, pending, prefix))
    mappings, roles = service_account_roles(admin, client_path, management_id, role_id)
    secret = admin.call("get", client_path + "/client-secret").get("value")
    if not isinstance(secret, str) or not re.fullmatch(r"[A-Za-z0-9_-]{32,256}", secret):
        raise SetupError("O cliente não possui um segredo de serviço compatível.")
    if credentials and not hmac.compare_digest(credentials[0], secret):
        raise SetupError("A credencial local não pertence ao cliente existente.")
    if not roles and not credentials:
        raise SetupError("Confirme a titularidade do cliente existente antes de atribuir manage-users.")
    if profile is not None or enable:
        realm_path = apply_profile(admin, issuer, enable_login_edit)
    realm = admin.call("get", realm_path)
    missing = {key: value for key, value in HARDENING.items() if realm.get(key) != value}
    if missing:
        admin.call("update", realm_path, data=missing)
    if smtp is not None:
        admin.call("update", realm_path, data={"smtpServer": smtp, "resetPasswordAllowed": True})
    if not roles:
        admin.call("create", mappings, data=[role])
    ensure_admin_scope(admin, client_path)
    configure_second_factor(admin, realm_path)
    check_directory(issuer, server, CLIENT, secret)
    contents = prefix + secret + "\n"
    if existing != contents:
        write_private(output, contents)
    if pending.exists():
        pending.unlink()


def main():
    import fcntl  # The ERP host uses Linux/systemd.
    from check_directory import check_directory, DirectoryCheckError
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--kcadm", required=True, help="Executável kcadm.sh do Keycloak")
    parser.add_argument("--config", type=Path, help="Configuração de uma sessão kcadm já autenticada")
    parser.add_argument("--server", default=SITE.auth, help="Base de loopback do Keycloak vista pela API e pelo kcadm")
    parser.add_argument("--realm", default="industrial")
    parser.add_argument("--smtp", action="store_true", help="Ligar o \"Esqueceu sua senha?\" com a caixa do smtp.env, ao lado do directory.env")
    parser.add_argument("--enable-admin-login-edit", action="store_true", help="Habilitar a edição administrativa no realm preservando a restrição do titular")
    args = parser.parse_args()
    try:
        server = args.server.rstrip("/")
        issuer = endpoints(server, args.realm)
        folder = HOSTED.get(server, SITE).config  # The server decides: a staging secret never lands in the production folder.
        folder.mkdir(mode=0o700, parents=True, exist_ok=True)
        mode = folder.lstat()
        if not stat.S_ISDIR(mode.st_mode) or mode.st_uid != os.geteuid() or mode.st_mode & 0o022:
            raise SetupError("Diretório de configuração público para escrita ou de outro usuário.")
        smtp = None
        if args.smtp:
            text = private_file(folder / "smtp.env")
            if text is None:
                raise SetupError("Arquivo de e-mail não encontrado.")
            smtp = smtp_settings(text)
        with (folder / "directory.lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            configure(Kcadm(args.kcadm, args.config, server, args.realm), folder, server, issuer, check_directory,
                      enable_login_edit=args.enable_admin_login_edit, smtp=smtp)
        print(f"Cliente de diretório verificado. Ambiente da API em {folder / 'directory.env'}.")
    except (SetupError, DirectoryCheckError) as error:
        parser.exit(1, f"{error}\n")
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError):
        parser.exit(1, "Não foi possível confirmar o provisionamento pela sessão kcadm e pelo serviço local.\n")


if __name__ == "__main__":
    main()
