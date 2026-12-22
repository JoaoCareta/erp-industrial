import React from "react";
import { fireEvent, screen, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { FortnightAreas } from "../packages/planning/src";
import { fortnightItem, fortnightView } from "./support/fortnight";
import { renderWithPlant } from "./support/renderWithPlant";

const view = fortnightView({
  materials: [
    fortnightItem({
      id: "mdf",
      name: "Placa MDF",
      unit: "pl",
      total: "39",
      demand: "8.5",
      free: "6",
      suggestion: "2.5",
    }),
    fortnightItem({ id: "fita", name: "Fita", unit: "m", total: "4", free: "9" }),
  ],
  subproducts: [fortnightItem({ id: "preta", name: "Placa preta", unit: "pl", inProduction: "1" })],
  parts: [fortnightItem({ id: "lamina", name: "Lâmina", demand: "69", suggestion: "49" })],
  products: [
    fortnightItem({ id: "kunai", name: "Kunai", total: "84", forecast: "107", inProduction: "30", suggestion: "69" }),
  ],
  bundles: [
    fortnightItem({
      id: "ninja",
      name: "Kit Ninja",
      forecast: "23",
      inProduction: "0",
      suggestion: "15",
      lines: [
        { id: "kunai", name: "Kunai", quantity: "2" },
        { id: "bandana", name: "Bandana", quantity: "1" },
      ],
    }),
  ],
});

const regions = () =>
  screen
    .getAllByRole("region")
    .filter((r) => ["Matéria-prima", "Subproduto", "Peça", "Produto", "Kit"].includes(r.ariaLabel ?? ""));

test("as cinco áreas vêm do que se compra ao que se monta, com os quadros e a contagem", async () => {
  const api = vi.fn(async () => view);
  renderWithPlant(<FortnightAreas path="planning/fortnight" refresh={0} />, {
    api,
    actions: ["planning.read", "stock.read"],
  });
  await screen.findByText("07/12 a 21/12");
  expect(screen.getByText("22/12 a 05/01")).toBeTruthy();
  expect(regions().map((r) => r.ariaLabel)).toEqual(["Matéria-prima", "Subproduto", "Peça", "Produto", "Kit"]);
  const materials = within(regions()[0]);
  expect(materials.getByText("1 a comprar")).toBeTruthy();
  expect(materials.getByText("Comprar 2,50 pl")).toBeTruthy();
  expect(materials.getByText("Em dia")).toBeTruthy();
  expect(materials.getAllByRole("columnheader").map((h) => h.textContent)).toEqual([
    "Material",
    "Usado em 15 dias",
    "Tendência",
    "Pedido pelas fichas",
    "Livre",
    "Sugestão",
  ]);
  expect(
    within(regions()[3])
      .getAllByRole("columnheader")
      .map((h) => h.textContent),
  ).toContain("Para kits");
  expect(within(regions()[4]).getByText("2 Kunai + 1 Bandana")).toBeTruthy();
  expect(screen.getByText("Comprar · Matéria-prima").nextSibling?.textContent).toBe("1 de 2");
  expect(screen.getByText("Produzir · Subproduto").nextSibling?.textContent).toBe("0 de 1");
});

test("o nome abre e fecha a explicação; a do material leva ao extrato", async () => {
  const api = vi.fn(async () => view);
  const { navigate } = renderWithPlant(<FortnightAreas path="planning/fortnight" refresh={0} />, {
    api,
    actions: ["planning.read", "stock.read"],
  });
  const kunai = await screen.findByRole("button", { name: "Kunai" });
  fireEvent.click(kunai);
  expect(screen.getByRole("heading", { name: "Por que produzir 69 Kunai?" })).toBeTruthy();
  expect(kunai.getAttribute("aria-expanded")).toBe("true");
  fireEvent.click(kunai);
  expect(screen.queryByRole("article", { name: "Explicação de Kunai" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Placa MDF" }));
  fireEvent.click(screen.getByRole("button", { name: "Abrir o extrato de Placa MDF" }));
  expect(navigate).toHaveBeenCalledWith({ page: "stock", materialId: "mdf" });
});

test("no painel, as tabelas são curtas e o nome leva ao extrato ou ao Planejamento", async () => {
  const api = vi.fn(async () => view);
  const { navigate } = renderWithPlant(
    <FortnightAreas
      path="dashboard/current/fortnight"
      refresh={0}
      compact
      action={<button>Atualizar painel</button>}
    />,
    { api, actions: ["planning.read", "stock.read"] },
  );
  await screen.findByText("07/12 a 21/12");
  expect(api).toHaveBeenCalledWith("dashboard/current/fortnight", "GET", undefined, expect.anything());
  expect(screen.queryByText("Comprar · Matéria-prima")).toBeNull();
  expect(screen.queryByRole("button", { name: "Atualizar análise" })).toBeNull();
  expect(
    within(regions()[2])
      .getAllByRole("columnheader")
      .map((h) => h.textContent),
  ).toEqual(["Peça", "Livre", "Tendência", "Sugestão"]);
  fireEvent.click(screen.getByRole("button", { name: "Placa MDF" }));
  expect(navigate).toHaveBeenCalledWith({ page: "stock", materialId: "mdf" });
  fireEvent.click(screen.getByRole("button", { name: "Lâmina" }));
  expect(navigate).toHaveBeenCalledWith({ page: "planning" });
  expect(screen.queryByRole("article")).toBeNull();
});

test("a falha da leitura oferece nova tentativa, e Atualizar análise relê sem apagar a tela", async () => {
  let reads = 0;
  const api = vi.fn(async () => {
    reads++;
    if (reads === 1) throw Error("indisponível");
    return view;
  });
  renderWithPlant(<FortnightAreas path="planning/fortnight" refresh={0} />, {
    api,
    actions: ["planning.read", "stock.read"],
  });
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  await screen.findByText("07/12 a 21/12");
  fireEvent.click(screen.getByRole("button", { name: "Atualizar análise" }));
  expect(screen.getByText("07/12 a 21/12")).toBeTruthy();
  expect(reads).toBe(3);
});
