import React from "react";
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { StockPage } from "../packages/stock/src";
import { ApiError } from "../packages/shared/src/api/http";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { renderWithPlant } from "./support/renderWithPlant";
import { settled } from "./support/settled";

const board = {
  id: "mdf",
  code: "MP-001",
  name: "Chapa de MDF",
  unitId: "placa",
  unitCode: "PL",
  canReceive: true,
  category: "raw",
  usedIn: [],
  physical: "-12",
  reserved: "0",
  available: "-12",
  opened: true,
};
const painted = { ...board, id: "branca", code: "SP-014", name: "Placa branca", category: "intermediateProduct" };
const statement = {
  physical: "-12",
  reserved: "0",
  available: "-12",
  unitCode: "PL",
  opened: true,
  movements: [
    {
      requestId: "7a1d1f0e-0000-4000-8000-000000000001",
      kind: "adjustment",
      sourceId: null,
      quantity: "-15.000000",
      occurredAt: "2026-12-30T17:02:00Z",
      actorName: "Ana",
    },
  ],
  releases: [],
  next: null,
};
const kit = { id: "kit", code: "PA-021", name: "Kit Festa", opening: 10, disputed: 0, opened: true };
const kitBalance = { physical: 14, reserved: 6, available: 8 };
const side = {
  partId: "lateral",
  code: "PC-014",
  name: "Lateral",
  physical: 40,
  reserved: 8,
  free: 32,
  usedIn: [],
  averageCost: null,
  stages: [{ stage: "corte", physical: 6, reserved: 0, free: 6, averageCost: null }],
};
const sideDetail = {
  ...side,
  produced: 0,
  adjusted: 40,
  assembled: 0,
  stageNames: ["corte", "pintura"],
  showsCosts: false,
  offered: 32,
  holders: [],
  history: {
    items: [
      {
        id: "7a1d1f0e-0000-4000-8000-000000000002",
        partId: "lateral",
        kind: "adjust",
        quantity: 15,
        physical: -15,
        reserved: 0,
        reason: "De 55 para 40",
        origin: null,
        reversed: false,
        reversible: false,
        createdAt: "2026-12-30T17:05:00Z",
        actorName: "Ana",
      },
    ],
    next: null,
  },
};
const adjustments = {
  items: [
    {
      requestId: "7a1d1f0e-0000-4000-8000-000000000003",
      previous: 10,
      target: 14,
      occurredAt: "2026-12-30T17:05:00Z",
      actorName: "Ana",
    },
  ],
  next: null,
};

type Sent = { path: string; body: unknown }[];

/** O servidor das quatro abas; [answer] decide o que cada ajuste recebe, e a leitura seguinte traz o que ele mudou em [read]. */
function server(sent: Sent, read: Record<string, unknown> = {}, answer: () => unknown = () => undefined) {
  const reads: Record<string, unknown> = {
    "stock/materials": [board, painted],
    "stock/materials/mdf": statement,
    "stock/materials/branca": { ...statement, physical: "7.5", available: "7.5" },
    "stock/products": [{ ...kit, ...kitBalance }],
    "stock/products/kit": { ...kit, ...kitBalance, intermediateProducts: [], adjustments },
    "stock/parts": [side],
    "stock/parts/lateral": sideDetail,
    ...read,
  };
  return vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (path.endsWith("/photo")) return { dataUrl: null };
    if (method === "PUT") {
      sent.push({ path, body });
      const answered = answer();
      if (answered instanceof Error) throw answered;
      Object.assign(reads, answered);
      return undefined;
    }
    if (path in reads) return reads[path];
    throw Error(path);
  });
}

const administrator: Action[] = ["stock.read", "stock.write", "admin.open"];

async function open(tab: string, name: string, api: ReturnType<typeof server>, actions = administrator) {
  renderWithPlant(<StockPage />, { api, actions });
  fireEvent.click(await screen.findByRole("tab", { name: tab }));
  fireEvent.click(await screen.findByRole("button", { name: "Ver " + name }));
  await screen.findByRole("heading", { name });
  await settled();
}

const section = () => within(screen.getByRole("region", { name: "Ajuste do estoque" }));
const field = (label: string) => section().getByLabelText<HTMLInputElement>(label);
const type = (label: string, value: string) => fireEvent.change(field(label), { target: { value } });
const send = (name = "Ajustar estoque") =>
  act(async () => {
    fireEvent.click(section().getByRole("button", { name }));
  });
const plain = (sent: Sent) => sent.map(({ path, body }) => [path.replace(/[0-9a-f-]{36}$/, "uuid"), body]);

afterEach(() => {
  cleanup();
  sessionStorage.clear();
});

test("o administrador ajusta a matéria-prima negativa para o que contou", async () => {
  const sent: Sent = [];
  const counted = { ...statement, physical: "30", available: "30" };
  await open(
    "Matéria-prima",
    "Chapa de MDF",
    server(sent, {}, () => ({ "stock/materials/mdf": counted })),
  );
  expect(field("Estoque atual (PL)").value).toBe("-12");
  expect(field("Estoque atual (PL)").readOnly).toBe(true);
  type("Ajustar para (PL)", "30");
  await send();
  expect(plain(sent)).toEqual([
    ["stock/materials/mdf/adjustments/uuid", { current: "-12", target: "30", unitId: "placa" }],
  ]);
  await waitFor(() => expect(field("Estoque atual (PL)").value).toBe("30"));
  expect(field("Ajustar para (PL)").value).toBe("");
  expect(section().getByText("Estoque ajustado.")).toBeTruthy();
});

test("o produto intermediário se ajusta na aba dele, com vírgula", async () => {
  const sent: Sent = [];
  await open("Produtos intermediários", "Placa branca", server(sent));
  expect(field("Estoque atual (PL)").value).toBe("7,5");
  type("Ajustar para (PL)", "2,255");
  expect(field("Ajustar para (PL)").value).toBe("2,25");
  await send();
  expect(plain(sent)).toEqual([
    ["stock/materials/branca/adjustments/uuid", { current: "7.5", target: "2.25", unitId: "placa" }],
  ]);
});

test("o produto se ajusta a qualquer momento, e o extrato dele mostra cada ajuste", async () => {
  const sent: Sent = [];
  await open("Produtos", "Kit Festa", server(sent));
  expect(field("Estoque atual (unidades)").value).toBe("14");
  type("Ajustar para (unidades)", "0");
  await send();
  expect(plain(sent)).toEqual([["stock/products/kit/adjustments/uuid", { current: 14, target: 0 }]]);
  const ledger = within(screen.getByRole("table", { name: "Extrato de movimentos" }));
  expect(
    ledger.getByRole("row", { name: /30\/12\/2026,? 14:05 Ajuste do estoque · Ana De 10 para 14 4 unidades$/ }),
  ).toBeTruthy();
  expect(screen.queryByText("Corrigir inventário inicial")).toBeNull();
});

test("a peça se ajusta na etapa escolhida, com o saldo dela", async () => {
  const sent: Sent = [];
  await open("Peças", "Lateral", server(sent));
  expect([...field("Etapa").querySelectorAll("option")].map((o) => o.textContent)).toEqual([
    "Selecione",
    "Pronta",
    "Corte",
    "Pintura",
  ]);
  expect(field("Estoque atual (peças)").value).toBe("40");
  type("Etapa", "pintura");
  expect(field("Estoque atual (peças)").value).toBe("0");
  type("Etapa", "corte");
  expect(field("Estoque atual (peças)").value).toBe("6");
  type("Ajustar para (peças)", "2");
  await send();
  expect(plain(sent)).toEqual([["stock/parts/lateral/adjustments/uuid", { stage: "corte", current: 6, target: 2 }]]);
  const history = within(screen.getByRole("table", { name: "Histórico da peça" }));
  expect(history.getByRole("row", { name: /Ajuste do estoque -15 De 55 para 40 Ana$/ })).toBeTruthy();
  const operations = [...screen.getByLabelText("Operação").querySelectorAll("option")].map((o) => o.textContent);
  expect(operations).not.toContain("Ajuste para mais");
  expect(operations).not.toContain("Ajuste do estoque");
});

/** A etapa que saiu do roteiro com peças paradas ainda se conta. */
test("a etapa que saiu do roteiro continua entre as opções enquanto tem saldo", async () => {
  await open("Peças", "Lateral", server([], { "stock/parts/lateral": { ...sideDetail, stageNames: ["pintura"] } }));
  expect([...field("Etapa").querySelectorAll("option")].map((o) => o.textContent)).toEqual([
    "Selecione",
    "Pronta",
    "Pintura",
    "Corte",
  ]);
});

test("o extrato do material diz o ajuste, e não oferece o estorno dele", async () => {
  await open("Matéria-prima", "Chapa de MDF", server([]));
  const ledger = within(screen.getByRole("table", { name: "Extrato de movimentos" }));
  expect(ledger.getByRole("row", { name: /30\/12\/2026,? 14:02 Ajuste do estoque · Ana -15 PL$/ })).toBeTruthy();
  expect(ledger.queryByRole("button", { name: "Estornar" })).toBeNull();
});

test("o mesmo valor não é enviado, e a tela diz por quê", async () => {
  const sent: Sent = [];
  await open("Produtos", "Kit Festa", server(sent));
  type("Ajustar para (unidades)", "14");
  await send();
  expect(section().getByText("Informe um valor diferente do estoque atual.")).toBeTruthy();
  expect(sent).toEqual([]);
});

test("o estoque que mudou enquanto a tela estava aberta é relido com a recusa", async () => {
  const stale = "O estoque atual mudou: confira o valor e ajuste de novo.";
  const api = server([], {}, () => new ApiError(409, stale));
  await open("Produtos", "Kit Festa", api);
  const before = api.mock.calls.filter(([path]) => path === "stock/products/kit").length;
  type("Ajustar para (unidades)", "9");
  await send();
  expect(section().getByText("Operação recusada. " + stale)).toBeTruthy();
  expect(field("Ajustar para (unidades)").value).toBe("9");
  await waitFor(() =>
    expect(api.mock.calls.filter(([path]) => path === "stock/products/kit").length).toBeGreaterThan(before),
  );
});

test("o ajuste sem resposta é reenviado igual, com o estoque que a pessoa viu", async () => {
  const sent: Sent = [];
  let lost = true;
  await open(
    "Produtos",
    "Kit Festa",
    server(sent, {}, () => (lost ? new TypeError("Failed to fetch") : undefined)),
  );
  type("Ajustar para (unidades)", "9");
  await send();
  lost = false;
  await send("Reenviar ajustar estoque");
  expect(sent).toHaveLength(2);
  expect(sent[1]).toEqual(sent[0]);
  expect(section().getByText("Estoque ajustado.")).toBeTruthy();
});

test.each([
  ["Matéria-prima", "Chapa de MDF"],
  ["Produtos intermediários", "Placa branca"],
  ["Produtos", "Kit Festa"],
  ["Peças", "Lateral"],
])("quem não é administrador não vê o ajuste na aba %s", async (tab, name) => {
  await open(tab, name, server([]), ["stock.read", "stock.write"]);
  expect(screen.queryByRole("region", { name: "Ajuste do estoque" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Ajustar estoque" })).toBeNull();
});

test("depois de ajustar uma etapa, ela continua escolhida, com o estoque atual dela", async () => {
  const sent: Sent = [];
  const counted = { ...sideDetail, stages: [{ ...side.stages[0], physical: 4, free: 4 }] };
  await open(
    "Peças",
    "Lateral",
    server(sent, {}, () => ({ "stock/parts/lateral": counted })),
  );
  type("Etapa", "corte");
  type("Ajustar para (peças)", "4");
  await send();
  await waitFor(() => expect(field("Estoque atual (peças)").value).toBe("4"));
  expect(field("Etapa").value).toBe("corte");
  type("Ajustar para (peças)", "3");
  await send();
  expect(sent.map(({ body }) => body)).toEqual([
    { current: 6, target: 4, stage: "corte" },
    { current: 4, target: 3, stage: "corte" },
  ]);
});

test("a etapa que some da peça depois do ajuste espera outra escolha, sem cair numa que ninguém escolheu", async () => {
  const sent: Sent = [];
  const gone = { ...sideDetail, stageNames: ["pintura"], stages: [] };
  await open(
    "Peças",
    "Lateral",
    server(sent, {}, () => ({ "stock/parts/lateral": gone })),
  );
  type("Etapa", "corte");
  type("Ajustar para (peças)", "0");
  await send();
  await waitFor(() => expect(field("Etapa").value).toBe(""));
  expect(field("Estoque atual (peças)").value).toBe("0");
  type("Ajustar para (peças)", "7");
  await send();
  expect(sent).toHaveLength(1);
});
