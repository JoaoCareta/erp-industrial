import React from "react";
import { fireEvent, screen, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { FortnightAreas } from "../packages/planning/src";
import { fortnightItem, fortnightView } from "./support/fortnight";
import { renderWithPlant } from "./support/renderWithPlant";
import { settled } from "./support/settled";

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
  intermediateProducts: [fortnightItem({ id: "preta", name: "Placa preta", unit: "pl", inProduction: "1" })],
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
    .filter((r) => ["Matéria-prima", "Produto intermediário", "Peça", "Produto", "Kit"].includes(r.ariaLabel ?? ""));

test("as cinco áreas vêm do que se compra ao que se monta, com o resumo numa frase e a contagem", async () => {
  const api = vi.fn(async () => view);
  renderWithPlant(<FortnightAreas path="planning/fortnight" refresh={0} />, {
    api,
    actions: ["planning.read", "stock.read"],
  });
  await screen.findByText("07/12 a 21/12");
  expect(screen.getByText("22/12 a 05/01")).toBeTruthy();
  expect(regions().map((r) => r.ariaLabel)).toEqual([
    "Matéria-prima",
    "Produto intermediário",
    "Peça",
    "Produto",
    "Kit",
  ]);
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
  expect(
    screen.getByText("1 matéria-prima a comprar, 1 peça a produzir, 1 produto a produzir e 1 kit a montar.", {
      exact: false,
    }).textContent,
  ).toMatch(/O resto está em dia\.$/);
  // Em cada área a coluna que ela não tem guarda o lugar: as cinco tabelas têm as mesmas oito colunas (item 51).
  for (const region of regions()) expect(region.querySelectorAll("thead th")).toHaveLength(8);
});

test("a área toda em dia fica recolhida e abre com um clique", async () => {
  renderWithPlant(<FortnightAreas path="planning/fortnight" refresh={0} />, {
    api: vi.fn(async () => view),
    actions: ["planning.read", "stock.read"],
  });
  await screen.findByText("07/12 a 21/12");
  const intermediateProduct = regions()[1];
  const summary = within(intermediateProduct).getByText("Ver 1 em dia");
  expect(summary.closest("details")?.open).toBe(false);
  fireEvent.click(summary);
  expect(within(intermediateProduct).getByRole("button", { name: "Placa preta" })).toBeTruthy();
});

test("o saldo negativo da quinzena tem a cor de falta e a queda, não", async () => {
  const short = fortnightItem({ id: "mdf", name: "Placa MDF", unit: "pl", free: "-11", suggestion: "11" });
  renderWithPlant(<FortnightAreas path="planning/fortnight" refresh={0} />, {
    api: vi.fn(async () => fortnightView({ materials: [short] })),
    actions: ["planning.read", "stock.read"],
  });
  expect((await screen.findByText("-11,00 pl")).className).toBe("is-short");
  expect(screen.queryByText("O resto está em dia", { exact: false })).toBeNull();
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
  const { navigate } = renderWithPlant(<FortnightAreas path="dashboard/current/fortnight" refresh={0} compact />, {
    api,
    actions: ["planning.read", "stock.read"],
  });
  await screen.findByText("07/12 a 21/12");
  expect(api).toHaveBeenCalledWith("dashboard/current/fortnight", "GET", undefined, expect.anything());
  // O resumo não tem o próprio "Atualizar": o do Painel vale para a tela inteira. O que está em dia fica recolhido.
  expect(screen.queryByRole("button", { name: "Atualizar" })).toBeNull();
  expect(within(regions()[0]).getByText("Ver 1 em dia").closest("details")?.open).toBe(false);
  const fita = screen.getByRole("button", { name: "Fita" });
  expect(fita.closest("details")).toBeTruthy();
  expect(screen.getByRole("button", { name: "Placa MDF" }).closest("details")).toBeNull();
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
  navigate.mockClear();
  fireEvent.click(screen.getByRole("button", { name: "Abrir o Planejamento" }));
  expect(navigate).toHaveBeenCalledWith({ page: "planning" });
});

test("a falha da leitura oferece nova tentativa, e Atualizar relê sem apagar a tela", async () => {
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
  expect(await screen.findByText("Não foi possível carregar a tendência da quinzena.")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  await screen.findByText("07/12 a 21/12");
  fireEvent.click(screen.getByRole("button", { name: "Atualizar" }));
  expect(screen.getByText("07/12 a 21/12")).toBeTruthy();
  expect(reads).toBe(3);
  await settled();
});
