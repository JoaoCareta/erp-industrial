import React from "react";
import { createRoot } from "react-dom/client";
import Keycloak from "keycloak-js";
import { AppShell } from "./AppShell";
import "../shared/ui/base.css";
import "../shared/ui/motion.css";

const element = document.getElementById("root");
if (!element) throw new Error("Elemento #root ausente");
const root = createRoot(element);
const origin = window.location.origin;
const identity = new Keycloak({
  url: import.meta.env.VITE_OIDC_URL ?? origin + "/auth",
  realm: import.meta.env.VITE_OIDC_REALM ?? "industrial",
  clientId: import.meta.env.VITE_OIDC_CLIENT ?? "erp-web",
});

async function token(): Promise<string> {
  await identity.updateToken(15);
  if (!identity.token) throw new Error("Sessão sem token");
  return identity.token;
}

identity
  .init({ onLoad: "login-required", pkceMethod: "S256", checkLoginIframe: false })
  .then(() => {
    root.render(<AppShell token={token} logout={() => identity.logout({ redirectUri: origin })} />);
  })
  .catch(() => root.render(<p role="alert">Login indisponível. Recarregue para tentar novamente.</p>));
