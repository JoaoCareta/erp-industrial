import React, { StrictMode, type ReactNode } from "react";
import { createRoot } from "react-dom/client";
import Keycloak from "keycloak-js";
import { AppShell } from "./AppShell";
import { EntryStopped } from "./EntryStopped";
import { rememberRoute, resumeRoute } from "./loginReturn";
import { ApiError, loadTenant, Status, type Tenant } from "@erp/shared/api/http";
import { forgetAllCommands } from "@erp/shared/commands/useIdempotentCommand";

/** Validade mínima, em segundos, que o token precisa ter antes de cada chamada; abaixo dela, é renovado. */
const TOKEN_MIN_VALIDITY_S = 15;

import "@erp/shared/ui/base.css";
import "@erp/shared/ui/motion.css";

const element = document.getElementById("root");
if (!element) throw new Error("Elemento #root ausente");
const root = createRoot(element);
const show = (content: ReactNode) => root.render(<StrictMode>{content}</StrictMode>);
const origin = window.location.origin;
/** A queda antes do login, na mesma moldura da estação, com a saída à mão. */
const stopped = (title: string) => show(<EntryStopped title={title} retry={() => window.location.reload()} />);
const unavailable = () => stopped("Login indisponível");

/** O login fica no endereço de cada cliente, no realm que a API informa para ele. */
function start(tenant: Tenant) {
  const identity = new Keycloak({
    url: import.meta.env.VITE_OIDC_URL ?? origin + "/auth",
    realm: import.meta.env.VITE_OIDC_REALM ?? tenant.realm,
    clientId: import.meta.env.VITE_OIDC_CLIENT ?? tenant.clientId,
  });
  async function token(): Promise<string> {
    try {
      await identity.updateToken(TOKEN_MIN_VALIDITY_S);
    } catch (error) {
      // A renovação recusada pelo servidor encerra a sessão; a que não chegou nele deixa a pessoa autenticada.
      if (!identity.authenticated) {
        rememberRoute();
        throw new ApiError(Status.UNAUTHORIZED);
      }
      throw error;
    }
    if (!identity.token) throw new Error("Sessão sem token");
    return identity.token;
  }
  // Um endereço fixo de volta, na entrada, no login repetido e no Sair: é o único que o cliente do Keycloak precisa aceitar.
  const redirectUri = origin + "/";
  rememberRoute();
  identity
    .init({ onLoad: "login-required", pkceMethod: "S256", checkLoginIframe: false, redirectUri })
    .then(() => {
      resumeRoute();
      const logout = () => {
        forgetAllCommands();
        void identity.logout({ redirectUri });
      };
      show(<AppShell token={token} logout={logout} user={identity.tokenParsed?.preferred_username} />);
    })
    .catch(unavailable);
}

try {
  const tenant = await loadTenant();
  if (tenant) start(tenant);
  else stopped("Empresa não encontrada");
} catch {
  unavailable();
}
