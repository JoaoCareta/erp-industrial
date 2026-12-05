import React from "react";
import { createRoot } from "react-dom/client";
import Keycloak from "keycloak-js";
import { AppShell } from "./AppShell";
import { loadTenant, type Tenant } from "@erp/shared/api/http";
import { forgetAllCommands } from "@erp/shared/commands/useIdempotentCommand";
import "@erp/shared/ui/base.css";
import "@erp/shared/ui/motion.css";

const element = document.getElementById("root");
if (!element) throw new Error("Elemento #root ausente");
const root = createRoot(element);
const origin = window.location.origin;
const unavailable = () => root.render(<p role="alert">Login indisponível. Recarregue para tentar novamente.</p>);

/** O login fica no endereço de cada cliente, no realm que a API informa para ele. */
function start(tenant: Tenant) {
  const identity = new Keycloak({
    url: import.meta.env.VITE_OIDC_URL ?? origin + "/auth",
    realm: import.meta.env.VITE_OIDC_REALM ?? tenant.realm,
    clientId: import.meta.env.VITE_OIDC_CLIENT ?? tenant.clientId,
  });
  async function token(): Promise<string> {
    await identity.updateToken(15);
    if (!identity.token) throw new Error("Sessão sem token");
    return identity.token;
  }
  identity
    .init({ onLoad: "login-required", pkceMethod: "S256", checkLoginIframe: false })
    .then(() => {
      const logout = () => {
        forgetAllCommands();
        void identity.logout({ redirectUri: origin });
      };
      root.render(<AppShell token={token} logout={logout} />);
    })
    .catch(unavailable);
}

try {
  const tenant = await loadTenant();
  if (tenant) start(tenant);
  else root.render(<p role="alert">Empresa não encontrada.</p>);
} catch {
  unavailable();
}
