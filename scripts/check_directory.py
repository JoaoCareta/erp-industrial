"""Check the Keycloak service account used by the ERP on the application host."""
import base64
import ipaddress
import json
import os
import sys
from http.client import HTTPException
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener


class DirectoryCheckError(Exception):
    """An operational failure safe to display to the host administrator."""


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def _service_url(value):
    try:
        url = urlsplit(value)
        host = url.hostname
        if host and url.username is None and url.password is None and not (url.query or url.fragment):
            if url.scheme == "https":
                return url
            if url.scheme == "http" and (host in {"localhost", "identity"} or ipaddress.ip_address(host).is_loopback):
                return url
    except ValueError:
        pass
    raise DirectoryCheckError("Confira a URL configurada para o diretório.")


def check_directory(issuer, base, client_id, secret):
    """Use the same realm, client and private credentials as the running ERP API."""
    if not all((issuer, base, client_id, secret)):
        raise DirectoryCheckError("Configuração do cliente do diretório incompleta.")
    _service_url(base)
    path = _service_url(issuer).path
    _, separator, realm = path.rpartition("/realms/")
    if not separator or not realm or "/" in realm:
        raise DirectoryCheckError("O emissor configurado deve identificar um realm.")
    url = base.rstrip("/") + "/realms/" + quote(realm, safe="") + "/protocol/openid-connect/token"
    data = urlencode({"grant_type": "client_credentials", "client_id": client_id, "client_secret": secret})
    request = Request(url, data=data.encode("ascii"), headers={"Accept": "application/json"})
    try:
        with build_opener(ProxyHandler({}), NoRedirect()).open(request, timeout=8) as response:
            if response.status != 200:
                raise DirectoryCheckError("O diretório recusou as credenciais de serviço.")
            token = json.load(response)["access_token"]
        # Inspect only the token just obtained directly from the configured token endpoint.
        _, payload, _ = token.split(".")
        claims = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
        if claims["iss"] != issuer or claims["azp"] != client_id:
            raise DirectoryCheckError("O token de serviço pertence a outro emissor ou cliente.")
        roles = claims.get("resource_access", {}).get("realm-management", {}).get("roles", [])
        if not isinstance(roles, list) or "manage-users" not in roles:
            raise DirectoryCheckError("Falta o papel realm-management/manage-users no token de serviço.")
    except HTTPError as error:
        error.close()
        raise DirectoryCheckError("O diretório recusou a solicitação do cliente de serviço.") from None
    except (URLError, OSError, HTTPException):
        raise DirectoryCheckError("O serviço de identidade está indisponível.") from None
    except (ValueError, KeyError, TypeError, AttributeError):
        raise DirectoryCheckError("O diretório devolveu um token de serviço inválido.") from None


if __name__ == "__main__":
    try:
        check_directory(os.getenv("OIDC_ISSUER"), os.getenv("ERP_DIRECTORY_BASE"),
                        os.getenv("ERP_DIRECTORY_CLIENT", "erp-directory"), os.getenv("ERP_DIRECTORY_SECRET"))
    except DirectoryCheckError as failure:
        sys.exit(str(failure))
    print("Cliente do diretório habilitado para administrar usuários.")
