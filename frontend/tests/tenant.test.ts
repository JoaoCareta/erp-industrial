import { expect, test, vi } from "vitest";
import { loadTenant } from "../packages/shared/src/api/http";

const reply = (status: number, body?: unknown) =>
  vi.fn(async () => new Response(body === undefined ? null : JSON.stringify(body), { status }));

test("o endereço leva à empresa e ao realm do seu login", async () => {
  const get = reply(200, { name: "Mundo Eduk", realm: "industrial", clientId: "erp-web" });
  await expect(loadTenant(get)).resolves.toEqual({ name: "Mundo Eduk", realm: "industrial", clientId: "erp-web" });
  expect(get).toHaveBeenCalledWith("/api/tenant", { headers: { Accept: "application/json" } });
});

test("endereço sem empresa não inicia login, e falha da API não vira empresa", async () => {
  await expect(loadTenant(reply(404))).resolves.toBeNull();
  await expect(loadTenant(reply(503))).rejects.toThrow("Empresa indisponível.");
});
