import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { beforeEach, expect, test, vi } from "vitest";
import { settled } from "./support/settled";

/** O login de mentira: [identity] muda entre os testes; `init` faz o papel da volta do Keycloak, sempre na raiz. */
const identity = {
  authenticated: true,
  init: vi.fn(),
  updateToken: vi.fn(),
  logout: vi.fn(),
};
vi.mock("keycloak-js", () => ({
  default: class {
    token = "ok";
    init = identity.init;
    updateToken = identity.updateToken;
    logout = identity.logout;
    get authenticated() {
      return identity.authenticated;
    }
  },
}));

const plant = {
  id: "eduk",
  name: "Fábrica",
  groupName: "Mundo Eduk",
  actions: ["production.read", "team.read"],
  sectors: [
    { id: "corte", name: "Corte" },
    { id: "pintura", name: "Pintura" },
  ],
};

async function open() {
  document.body.innerHTML = '<div id="root"></div>';
  vi.resetModules();
  await act(async () => {
    await import("../packages/app/src/main");
  });
}
/** Abre o endereço [search] sem login: a página vai ao Keycloak ([init] não resolve) e volta na raiz. */
async function loginFrom(search: string) {
  window.history.replaceState(null, "", "/" + search);
  identity.init.mockReturnValueOnce(new Promise(() => {}));
  await open();
  window.history.replaceState(null, "", "/");
  identity.init.mockResolvedValueOnce(true);
  await open();
}

beforeEach(() => {
  identity.authenticated = true;
  identity.init.mockReset();
  identity.updateToken.mockReset().mockResolvedValue(false);
  identity.logout.mockReset();
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string) => {
      if (path.includes("os-1")) return new Response("", { status: 404 });
      return Response.json(path === "/api/me/context" ? { accountId: "a", units: [plant] } : []);
    }),
  );
});

test("o login e o Sair voltam sempre à raiz, e o link direto retoma a tela pedida depois de entrar", async () => {
  await loginFrom("?page=order&orderId=os-1");
  const root = window.location.origin + "/";
  expect(identity.init).toHaveBeenCalledWith(expect.objectContaining({ redirectUri: root }));
  await waitFor(() => expect(window.location.search).toBe("?page=order&orderId=os-1"));
  await waitFor(() => expect(fetch).toHaveBeenCalledWith(expect.stringContaining("os-1"), expect.anything()));
  fireEvent.click(await screen.findByRole("button", { name: "Sair" }));
  expect(identity.logout).toHaveBeenCalledWith({ redirectUri: root });
  // Já retomada, a tela não volta para a próxima pessoa que entrar nesta aba.
  window.history.replaceState(null, "", "/");
  identity.init.mockResolvedValueOnce(true);
  await open();
  expect(window.location.search).not.toContain("os-1");
  await settled();
});

test.each(["https://outro.exemplo/?page=order&orderId=1", "//outro.exemplo/?page=order", "javascript:alert(1)"])(
  "o destino guardado que não é da aplicação é ignorado: %s",
  async (stored) => {
    sessionStorage.setItem("erp.login-route", stored);
    identity.init.mockResolvedValueOnce(true);
    await open();
    await screen.findByRole("button", { name: "Sair" });
    expect(window.location.origin + window.location.pathname).toBe(window.location.origin + "/");
    expect(window.location.search).not.toContain("order");
    await settled();
  },
);

test("a renovação que cai com a rede mantém a tela; a que o servidor recusa pede login e guarda a tela", async () => {
  await loginFrom("?page=team");
  await screen.findByLabelText("Setor");
  identity.updateToken.mockRejectedValue("Failed to refresh token");
  await act(async () => window.dispatchEvent(new Event("focus")));
  expect(screen.getByLabelText("Setor")).toBeTruthy();
  expect(sessionStorage.getItem("erp.login-route")).toBeNull();
  identity.authenticated = false;
  await act(async () => window.dispatchEvent(new Event("focus")));
  expect(await screen.findByRole("heading", { name: "Entre novamente." })).toBeTruthy();
  // Codificada, como todo texto que a aplicação guarda na aba.
  expect(sessionStorage.getItem("erp.login-route")).toBe(encodeURIComponent("?page=team"));
});
