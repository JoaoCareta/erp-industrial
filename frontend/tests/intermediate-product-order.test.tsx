import React from "react";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { materialAccount, orderListPath, receiptTotals } from "./support/production";
import { settled } from "./support/settled";

/** Composição, 6.3: a falta de um produto intermediário com ficha publicada abre a OS dele, já preenchida com o que falta. */
const kit = { productId: "vila", code: "VN2", name: "Vila Natalina 2", version: 1 };
const painted = (version: number) => ({
  productId: "pintada",
  code: "PBP",
  name: "Placa branca pintada",
  version,
  outputUnitCode: "PL",
});
const order = {
  id: "kits",
  number: 21,
  productId: "vila",
  productCode: "VN2",
  productName: kit.name,
  quantity: 100,
  version: 1,
  status: "released",
  createdAt: "2026-12-08T12:30:00Z",
  releasedAt: "2026-12-08T13:00:00Z",
  materials: [
    { materialId: "pintada", name: "Placa branca pintada", unitCode: "PL", perKit: "0.071119", required: "10" },
    { materialId: "caixa", name: "Caixa", unitCode: "CX", perKit: "1", required: "100" },
  ],
  pieces: [{ name: "Chalé", perKit: 1, steps: [{ name: "Corte" }] }],
  shortages: [
    { materialId: "caixa", name: "Caixa", unitCode: "CX", quantity: "50" },
    { materialId: "pintada", name: "Placa branca pintada", unitCode: "PL", quantity: "3.5" },
  ],
};
const availability = [
  {
    materialId: "pintada",
    name: "Placa branca pintada",
    unitCode: "PL",
    required: "10",
    available: "6",
    shortage: "4",
  },
];

/** As OS abertas da placa pintada que o servidor devolve para a faixa de falta (dia na fábrica, A2-14). */
let opened: object[] = [];

afterEach(() => {
  opened = [];
  cleanup();
  sessionStorage.clear();
  vi.unstubAllGlobals();
  window.history.replaceState(null, "", "/");
});

function portal(
  shown: object,
  actions = ["production.read", "production.create", "production.release"],
  rows: object[] = availability,
) {
  const units = [{ id: "eduk", groupName: "Grupo", name: "Fábrica", sectors: [], actions, managed: false }];
  const replies: Record<string, unknown> = {
    "production-orders": { items: [shown], next: null },
    "production-orders/products": [kit, painted(1), painted(2)],
    "production-orders/kits": shown,
    "production-orders/kits/materials": rows,
    "production-orders/open?productId=pintada": opened,
    "production-orders/kits/execution": { reports: [], materials: [] },
    "production-orders/kits/consumption": { saving: null, excess: null, net: null, materials: [] },
    "production-orders/kits/finished-receipts": receiptTotals({ received: 0, remaining: 100, stock: 0 }),
  };
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string) => {
      if (url === "/api/me/context") return new Response(JSON.stringify({ accountId: "operator", units }));
      return new Response(JSON.stringify(replies[orderListPath(url.replace("/api/units/eduk/", ""))] ?? []));
    }),
  );
  render(<Workspace token={async () => "token"} logout={() => {}} />);
}

async function openOrder() {
  fireEvent.click(await screen.findByRole("button", { name: "Ordens de produção" }));
  fireEvent.click(await screen.findByRole("button", { name: /OS-0021/ }));
  return screen.findByRole("region", { name: "Materiais da ordem" });
}

/** O aviso único de falta, no alto da OS, fora do quadro dos materiais. */
async function openShortage() {
  const materials = await openOrder();
  const notice = await screen.findByRole("region", { name: "Faltam materiais" });
  expect(materials.contains(notice)).toBe(false);
  return notice;
}

test("a OS liberada com falta da placa pintada cria a OS de produto intermediário com a falta arredondada para cima", async () => {
  portal(order);
  const shortage = await openShortage();
  fireEvent.click(await within(shortage).findByRole("button", { name: "Criar OS de produto intermediário (4 PL)" }));
  expect(within(shortage).queryAllByRole("button")).toHaveLength(1);
  expect(await screen.findByRole("heading", { name: "Nova ordem de produção" })).toBeTruthy();
  expect(await screen.findByRole("combobox", { name: "Produto" })).toHaveProperty("value", "pintada");
  expect(screen.getByRole("combobox", { name: "Versão da ficha" })).toHaveProperty("value", "2");
  expect(screen.getByLabelText("Quantidade a produzir (PL)")).toHaveProperty("value", "4");
  expect(window.location.search).toBe("?page=newOrder&productId=pintada&quantity=4");
  await settled();
});

/**
 * Com o estoque da placa em -2 PL, a entrada cobre primeiro o negativo: a falta continua a da OS (10 PL, nunca acima do
 * necessário), o aviso diz que o estoque está negativo e o atalho pede 12 PL. A OS liberada lê o disponível de agora (T2-10).
 */
test("a OS em rascunho com o estoque negativo soma o negativo no atalho da OS de produto intermediário", async () => {
  const negative = [{ ...availability[0], available: "-2", shortage: "10" }];
  portal({ ...order, status: "draft", releasedAt: null, shortages: undefined }, undefined, negative);
  const notice = await openShortage();
  expect(within(notice).getByText("10 PL de Placa branca pintada")).toBeTruthy();
  expect(
    within(notice).getByText(/Estoque negativo de Placa branca pintada \(-2 PL\): a entrada cobre primeiro/),
  ).toBeTruthy();
  expect(await within(notice).findByRole("button", { name: "Criar OS de produto intermediário (12 PL)" })).toBeTruthy();
  await settled();
});

/**
 * Terceiro dia, T2-10: liberada com falta, a OS segue lendo o disponível de agora. Com a placa em -2 PL e a OS-0003 que ainda
 * entrega 2 PL, a faixa diz o mesmo que dizia em rascunho: o aviso do negativo e o atalho pela falta inteira, 3,5 + 2 − 2 = 4 PL.
 */
test("a OS liberada com falta segue somando o estoque negativo no atalho, como no rascunho", async () => {
  opened = [{ id: "pintura-1", number: 3, quantity: 2, status: "released", remaining: 2 }];
  portal(order, undefined, [{ ...availability[0], available: "-2", shortage: "10" }]);
  const shortage = await openShortage();
  expect(
    await within(shortage).findByText(/Estoque negativo de Placa branca pintada \(-2 PL\): a entrada cobre primeiro/),
  ).toBeTruthy();
  expect(
    await within(shortage).findByRole("button", { name: "Criar outra OS de produto intermediário (4 PL)" }),
  ).toBeTruthy();
  await settled();
});

test("a OS em rascunho oferece a OS de produto intermediário pela falta; sem criar OS, o atalho não aparece", async () => {
  portal({ ...order, status: "draft", releasedAt: null, shortages: undefined });
  expect(
    await within(await openShortage()).findByRole("button", { name: "Criar OS de produto intermediário (4 PL)" }),
  ).toBeTruthy();
  cleanup();
  portal({ ...order, status: "draft", releasedAt: null, shortages: undefined }, ["production.read"]);
  expect(within(await openShortage()).queryByRole("button")).toBeNull();
  await settled();
});

/** Varredura V16: a OS de produto intermediário anda na unidade do produto intermediário, e não em kits: "Por PL" e "1 por PL". */
test("a OS de produto intermediário mostra o por unidade na unidade do produto intermediário, e não por kit", async () => {
  const output = {
    materialId: "pintada",
    materialCode: "PBP",
    materialName: "Placa branca pintada",
    unitId: "pl",
    unitCode: "PL",
  };
  const intermediateProduct = {
    ...order,
    productId: "pintada",
    productCode: "PBP",
    productName: "Placa branca pintada",
    quantity: 2,
    output,
    status: "draft",
    releasedAt: null,
    shortages: undefined,
    materials: [{ materialId: "mdf", name: "Placa crua", unitCode: "PL", perKit: "1", required: "2" }],
    pieces: [{ name: "Placa", perKit: 1, steps: [{ name: "Pintura" }] }],
  };
  portal(intermediateProduct);
  const materials = await openOrder();
  expect((await materialAccount("Placa crua", materials)).values).toEqual({ "Por PL": "1 PL" });
  const pieces = screen.getByRole("region", { name: "Peças e roteiro" });
  expect(within(pieces).getByText(/1 por PL/)).toBeTruthy();
  expect(screen.queryByText(/por kit/i)).toBeNull();
  await settled();
});

/**
 * Dia na fábrica, A2-14 e R2-05: com OS da placa pintada que ainda entrega, a faixa avisa de cada uma, com o link e quanto ela
 * ainda entrega, antes de oferecer outra; "Criar outra" sugere o que falta depois delas (4 − 1 − 2 = 1 PL). Coberta a falta
 * pelas OS abertas, o atalho some. A OS com tudo conferido o servidor já não lista.
 */
test("a faixa de falta avisa das OS abertas do produto intermediário, com link, antes de oferecer outra", async () => {
  opened = [
    { id: "pintura-2", number: 4, quantity: 2, status: "draft", remaining: 2 },
    { id: "pintura-1", number: 3, quantity: 6, status: "released", remaining: 1 },
  ];
  portal(order);
  const shortage = await openShortage();
  const running = "Já há OS-0003 em andamento, que ainda entrega 1 PL";
  expect(await within(shortage).findByRole("button", { name: running })).toBeTruthy();
  expect(within(shortage).getByRole("button", { name: "Já há OS-0004 de 2 PL em rascunho" })).toBeTruthy();
  expect(within(shortage).getByText(/3,5 PL de Placa branca pintada/)).toBeTruthy();
  expect(within(shortage).getByRole("button", { name: "Criar outra OS de produto intermediário (1 PL)" })).toBeTruthy();
  fireEvent.click(within(shortage).getByRole("button", { name: running }));
  expect(window.location.search).toBe("?page=order&orderId=pintura-1");
  cleanup();
  window.history.replaceState(null, "", "/");
  opened = [{ id: "pintura-1", number: 3, quantity: 6, status: "released", remaining: 4 }];
  portal(order);
  const covered = await openShortage();
  expect(
    await within(covered).findByRole("button", { name: "Já há OS-0003 em andamento, que ainda entrega 4 PL" }),
  ).toBeTruthy();
  expect(within(covered).queryByRole("button", { name: /Criar/ })).toBeNull();
  await settled();
});

/** Kit de produtos (ADR 0028): a OS de kit não tem peças; lista os produtos do kit e o roteiro do kit. */
test("a OS de kit lista os produtos do kit e o roteiro do kit", async () => {
  portal({
    ...order,
    pieces: [],
    shortages: [],
    productSteps: [{ name: "Embalagem" }],
    bundleLines: [{ productId: "shuriken", code: "SHU", name: "Shuriken", perBundle: 2 }],
  });
  await openOrder();
  expect(screen.getByText("Acompanhe os saldos de material e as etapas do kit desta OS.")).toBeTruthy();
  const products = screen.getByRole("region", { name: "Produtos e roteiro" });
  expect(within(products).getByText("Shuriken")).toBeTruthy();
  expect(within(products).getByText("200 no lote")).toBeTruthy();
  expect(within(products).getByRole("list", { name: "Roteiro de " + kit.name }).textContent).toBe("Embalagem");
  await settled();
});
