import React from "react";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { TeamRoster } from "../packages/access/src/components/TeamRoster";
import type { ApiClient } from "../packages/shared/src/api/http";
import { PlantSessionContext, type Action } from "../packages/shared/src/session/PlantSession";

afterEach(cleanup);

const sectors = [
  { id: "corte", name: "Corte", productionStep: true },
  { id: "pintura", name: "Pintura", productionStep: true },
  { id: "solda", name: "Solda", productionStep: true },
];
const teams: Record<string, unknown[]> = {
  corte: [
    { id: "1", name: "Ana Souza", role: "Operador" },
    { id: "2", name: "João", role: null },
  ],
  pintura: [{ id: "1", name: "Ana Souza", role: "Operador" }],
  solda: [],
};
/** A equipe de cada setor; a de [broken] falha. */
const server = (broken: { sector: string }) =>
  vi.fn(async (path: string) => {
    const sector = sectors.find(({ id }) => path.includes(id));
    if (!sector || sector.id === broken.sector) throw Error();
    return teams[sector.id];
  });
/** A Equipe de uma unidade com os três setores. */
function open(api: ReturnType<typeof server>, actions: Action[] = []) {
  const navigate = vi.fn();
  const place = { id: "plant", name: "Fábrica", groupName: "Grupo", managed: false, accessRevision: "1" };
  const plant = { ...place, actions, sectors };
  render(
    <PlantSessionContext value={{ plant, accountId: "account", api: api as ApiClient, navigate }}>
      <TeamRoster />
    </PlantSessionContext>,
  );
  return navigate;
}
const names = () =>
  screen
    .getAllByRole("row")
    .slice(1)
    .map((row) => within(row).getAllByRole("cell")[0].querySelector("strong")?.textContent);

/** Auditoria de UI, item 35: uma tabela só para a unidade, com busca, e os setores sem ninguém numa linha. */
test("a Equipe junta os setores numa tabela, busca sem acento e resume os setores sem pessoas", async () => {
  open(server({ sector: "" }));
  expect(await screen.findByText("2 pessoas")).toBeDefined();
  expect(names()).toEqual(["Ana Souza", "João", "Ana Souza"]);
  expect(screen.getByText("Sem pessoas (1): Solda")).toBeDefined();
  fireEvent.change(screen.getByLabelText("Pessoa"), { target: { value: " joao " } });
  expect(names()).toEqual(["João"]);
  expect(screen.getByText("1 pessoa")).toBeDefined();
  fireEvent.change(screen.getByLabelText("Pessoa"), { target: { value: "Zeca" } });
  expect(screen.getByText("Nenhuma pessoa encontrada.")).toBeDefined();
  expect(screen.queryByRole("button", { name: "Gerenciar equipes" })).toBeNull();
});

test("a equipe que falha é citada pelo nome, sem esconder as outras, e a nova tentativa a traz", async () => {
  const broken = { sector: "pintura" };
  open(server(broken));
  expect((await screen.findByRole("alert")).textContent).toContain("Não foi possível carregar as pessoas de Pintura.");
  expect(names()).toEqual(["Ana Souza", "João"]);
  broken.sector = "";
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByText("Pintura", { selector: "td, td *" })).toBeDefined();
  expect(screen.queryByRole("alert")).toBeNull();
});

test("quem administra os acessos vai da Equipe a Permissões", async () => {
  const navigate = open(server({ sector: "" }), ["access.operations"]);
  fireEvent.click(await screen.findByRole("button", { name: "Gerenciar equipes" }));
  expect(navigate).toHaveBeenCalledWith({ page: "access", tab: "teams" });
});
