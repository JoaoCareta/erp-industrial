import React from "react";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { StockPage } from "../packages/stock/src";
import { registeredTab } from "../packages/stock/src/components/StockPage";
import { renderWithPlant } from "./support/renderWithPlant";
import { ApiError } from "../packages/shared/src/api/http";
import { checkNotNull } from "./support/checkNotNull";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { settled } from "./support/settled";

const material = {
  id: "mdf",
  code: "MDF",
  name: "Placa MDF",
  unitId: "placa",
  unitCode: "PL",
  canReceive: true,
  category: "raw",
  usedIn: [],
  physical: "100",
  reserved: "0",
  available: "100",
  opened: true,
};
const empty = {
  physical: "0",
  reserved: "0",
  available: "0",
  unitCode: "PL",
  movements: [],
  opened: false,
  next: null,
};
const balance = {
  ...empty,
  physical: "100.000000",
  available: "100.000000",
  movements: [
    {
      requestId: "request",
      kind: "opening",
      sourceId: null,
      quantity: "100.000000",
      occurredAt: "2026-11-27T14:00:00Z",
    },
  ],
  opened: true,
};

afterEach(() => {
  cleanup();
  sessionStorage.clear();
  vi.unstubAllGlobals();
});

function enter(label: string, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}
function click(name: string) {
  fireEvent.click(screen.getByRole("button", { name }));
}

/** Abre o item pela tabela de saldos. */
const see = async (name: string) => {
  fireEvent.click(await screen.findByRole("button", { name: "Ver " + name }));
  await settled();
};

const counted = { opening: 18, physical: 18, reserved: 1, disputed: 2, available: 15, opened: true };
const parents = [
  { id: "quadro", code: "PA-021", name: "Quadro de rotina", ...counted },
  { id: "prancha", code: "PA-037", name: "Prancha do alfabeto", ...counted },
];
const chalet = { id: "chale", code: "PC-001", name: "Chalé A Branca", kind: "part" };
const painted = {
  ...material,
  id: "branca",
  code: "SP-014",
  name: "Placa 2,5 mm branca UF",
  category: "intermediateProduct",
  usedIn: [chalet, ...parents.map(({ id, code, name }) => ({ id, code, name, kind: "product" }))],
};
const photo = "data:image/png;base64,iVBORw0KGgo=";

test("atalho para produto intermediário abre a aba correta, sua foto, um saldo e onde ele é usado", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials")
      return [{ ...material, usedIn: [{ ...painted, kind: "intermediateProduct" }] }, painted];
    if (path === "stock/items/branca/photo") return { dataUrl: photo };
    if (path === "stock/materials/branca") return { ...empty, physical: "48", reserved: "12", available: "36" };
    if (path === "stock/products") return parents;
    if (path === "stock/items/quadro/photo") return { dataUrl: null };
    if (path === "stock/products/quadro")
      return { physical: 18, reserved: 1, disputed: 2, available: 15, intermediateProducts: [painted] };
    if (path === "stock/materials/mdf") return empty;
    if (path === "stock/items/mdf/photo") return { dataUrl: null };
    throw Error(path);
  });
  renderWithPlant(<StockPage materialId="branca" />, { api, actions: ["stock.read", "stock.write"] });
  await screen.findByRole("heading", { name: painted.name });
  const subTab = screen.getByRole("tab", { name: "Produtos intermediários", selected: true });
  // O item aberto fica no lugar da tabela, com o foco no nome dele.
  expect(document.activeElement).toBe(screen.getByRole("heading", { name: painted.name }));
  expect(screen.queryByRole("table", { name: "Saldos" })).toBeNull();
  expect((await screen.findByRole("img", { name: "Foto de " + painted.name })).getAttribute("src")).toBe(photo);
  const usage = screen.getByRole("region", { name: "Usado em" });
  expect(
    within(usage)
      .getAllByRole("listitem")
      .map((li) => li.textContent),
  ).toEqual(["Peça · PC-001 · Chalé A Branca", ...parents.map((p) => "Produto · " + p.code + " · " + p.name)]);
  expect(screen.getAllByText("36 PL")).toHaveLength(1);
  fireEvent.keyDown(subTab, { key: "ArrowRight" });
  expect(document.activeElement).toBe(screen.getByRole("tab", { name: "Produtos", selected: true }));
  await see("Quadro de rotina");
  await screen.findByText(/2 unidades em disputa/);
  expect(balances()).toEqual(["Físico 18 unidades", "Reservado 1 unidade", "Disponível 15 unidades"]);
  expect(screen.queryByRole("img")).toBeNull();
  expect(screen.queryByText("Registrar entrada")).toBeNull();
  expect(screen.queryByRole("region", { name: "Usado em" })).toBeNull();
  const inputs = screen.getByRole("region", { name: "Produtos intermediários utilizados" });
  expect(within(inputs).getByRole("listitem").textContent).toBe(painted.code + " · " + painted.name);
  fireEvent.keyDown(screen.getByRole("tab", { name: "Produtos" }), { key: "Home" });
  const list = await screen.findByRole("table", { name: "Saldos" });
  expect(within(list).queryByText(/branca UF/)).toBeNull();
  await see("Placa MDF");
  const outputs = await screen.findByRole("region", { name: "Usado em" });
  expect(within(outputs).getByRole("listitem").textContent).toBe(
    "Produto intermediário · " + painted.code + " · " + painted.name,
  );
  await settled();
});

/** Kit de produtos (ADR 0028): os separados para OS de kit saem do disponível e os usados nas conferências, do físico. */
test("o produto do kit mostra os separados para kit e os usados em kits", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "stock/products") return parents;
    if (path === "stock/products/quadro")
      return {
        physical: 30,
        reserved: 0,
        available: 10,
        disputed: 0,
        bundleSeparated: 20,
        bundleUsed: 1,
        intermediateProducts: [],
      };
    if (path === "stock/items/quadro/photo") return { dataUrl: null };
    return [];
  });
  renderWithPlant(<StockPage />, { api, actions: ["stock.read"] });
  fireEvent.click(screen.getByRole("tab", { name: "Produtos" }));
  await see("Quadro de rotina");
  expect(await screen.findByText("Separados para kit: 20 unidades.")).toBeTruthy();
  expect(screen.getByText("Usados em kits: 1 unidade.")).toBeTruthy();
  await settled();
});

test("a matéria-prima da ficha de um kit diz Kit em Usado em", async () => {
  const ninja = { id: "ninja", code: "KN-01", name: "Kit Ninja", kind: "bundle" };
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [{ ...material, usedIn: [ninja] }];
    if (path === "stock/items/mdf/photo") return { dataUrl: null };
    return path === "stock/materials/mdf" ? balance : [];
  });
  renderWithPlant(<StockPage materialId="mdf" />, { api, actions: ["stock.read"] });
  const usage = await screen.findByRole("region", { name: "Usado em" });
  expect(within(usage).getByRole("listitem").textContent).toBe("Kit · KN-01 · Kit Ninja");
});

test("as quatro abas funcionam mesmo quando uma categoria está vazia ou indisponível", async () => {
  let productCalls = 0;
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [];
    if (path === "stock/products" && ++productCalls === 1) throw Error("Falha");
    return [];
  });
  renderWithPlant(<StockPage />, { api, actions: ["stock.read"] });
  await screen.findByText(/Nenhum material disponível/);
  const raw = screen.getByRole("tab", { name: "Matéria-prima" });
  fireEvent.keyDown(raw, { key: "ArrowLeft" });
  await screen.findByText(/Nenhuma peça disponível/);
  fireEvent.click(screen.getByRole("tab", { name: "Produtos" }));
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  await screen.findByText(/Nenhum produto disponível/);
  fireEvent.click(screen.getByRole("tab", { name: "Produtos intermediários" }));
  expect(await screen.findByText(/Nenhum produto intermediário disponível/)).toBeTruthy();
});

test("permite reler separadamente o saldo do produto e sua foto", async () => {
  let balanceReads = 0;
  let photos = 0;
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [];
    if (path === "stock/parts") return [];
    if (path === "stock/products") return parents;
    if (path === "stock/products/quadro") {
      if (++balanceReads === 1) throw Error("Saldo indisponível");
      return { physical: 4, reserved: 0, available: 4, disputed: 0, intermediateProducts: [] };
    }
    if (++photos === 1) throw Error("Foto indisponível");
    return { dataUrl: photo };
  });
  renderWithPlant(<StockPage />, { api, actions: ["stock.read"] });
  fireEvent.keyDown(screen.getByRole("tab", { name: "Matéria-prima" }), { key: "End" });
  expect(screen.getByRole("tab", { name: "Peças", selected: true })).toBeTruthy();
  fireEvent.click(screen.getByRole("tab", { name: "Produtos" }));
  const products = screen.getByRole("tab", { name: "Produtos", selected: true });
  fireEvent.keyDown(products, { key: "Tab" });
  fireEvent.click(products);
  await see("Quadro de rotina");
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  fireEvent.click(await screen.findByRole("button", { name: "Recarregar foto" }));
  await screen.findByRole("img", { name: "Foto de Quadro de rotina" });
  expect(balances()).toEqual(["Físico 4 unidades", "Reservado 0 unidades", "Disponível 4 unidades"]);
  expect(screen.queryByText(/em disputa/)).toBeNull();
  expect(screen.getByText("Nenhum produto intermediário vinculado a este produto nas fichas vigentes.")).toBeTruthy();
  expect(balanceReads).toBe(2);
  expect(photos).toBe(2);
  await settled();
});

test("mostra a OS pelo número e o responsável pela entrada de produção interna, sem identificador interno", async () => {
  portal((path) =>
    path === "stock/materials"
      ? [material]
      : {
          ...empty,
          physical: "58",
          available: "58",
          movements: [
            {
              requestId: "movimento",
              kind: "internal",
              orderId: "os-10",
              orderNumber: 5,
              receiptId: "lote-60",
              actorName: "Líder de corte",
              occurredAt: "2026-11-28T12:00:00Z",
              quantity: "58",
              sourceId: null,
            },
          ],
        },
  );
  await openStock();
  const row = checkNotNull((await screen.findByText(/^Produção interna/)).closest("tr"), "linha do extrato");
  expect(screen.getByText("Nenhuma ficha vigente usa esta matéria-prima.")).toBeTruthy();
  // Dia na fábrica, A1-45: a OS pelo número, como a fábrica a conhece; nem a OS nem a conferência pelo identificador.
  expect(within(row).getAllByRole("cell")[1].textContent).toBe("Produção interna · OS-0005 · Líder de corte");
  expect(row.textContent).not.toMatch(/os-10|lote-60/);
  expect(within(row).queryByRole("button")).toBeNull();
  await settled();
});

/** Achado 18 do manual: todo movimento lançado por alguém diz quem foi, não só a produção interna. */
test("a entrada de material diz quem a lançou", async () => {
  portal((path) =>
    path === "stock/materials"
      ? [material]
      : {
          ...empty,
          movements: [
            {
              requestId: "entrada",
              kind: "receipt",
              actorName: "Compradora",
              occurredAt: "2026-11-28T12:00:00Z",
              quantity: "10",
              sourceId: null,
            },
          ],
        },
  );
  await openStock();
  expect(await screen.findByText(/· Compradora$/)).toBeTruthy();
  await settled();
});

test("consumo no corte mostra a baixa e protege o vínculo com a OS", async () => {
  const consumption = {
    requestId: "consumption-id",
    kind: "consumption",
    sourceId: null,
    orderId: "order-id",
    orderNumber: 1,
    reportId: "report-id",
    quantity: "-12",
    occurredAt: "2026-11-27T14:05:00Z",
  };
  portal((path) =>
    path === "stock/materials"
      ? [material]
      : {
          ...balance,
          physical: "88",
          reserved: "18",
          available: "70",
          movements: [...balance.movements, consumption],
        },
  );
  await openStock();
  const row = checkNotNull((await screen.findByRole("cell", { name: "-12 PL" })).closest("tr"), "linha do extrato");
  // Dia na fábrica, A1-29: a baixa diz qual OS consumiu.
  expect(within(row).getAllByRole("cell")[1].textContent).toBe("Consumo da produção · OS-0001");
  expect(within(row).queryByRole("button", { name: "Estornar" })).toBeNull();
  expect(screen.getByText("88 PL")).toBeTruthy();
  expect(screen.getByText("18 PL")).toBeTruthy();
  expect(screen.getByText("70 PL")).toBeTruthy();
  await settled();
});

test("a entrada que veio de compra diz a compra e abre Compras no lugar do Estornar; a manual continua estornável", async () => {
  const bought = {
    requestId: "bought",
    kind: "receipt",
    sourceId: null,
    quantity: "20",
    occurredAt: "2026-12-11T17:33:00Z",
    purchase: { id: "p1", supplier: "Ferragens Silva", date: "2026-12-09" },
  };
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [material];
    if (path.endsWith("/photo")) return { dataUrl: null };
    return { ...balance, movements: [...balance.movements, bought], opened: true };
  });
  const { navigate } = renderWithPlant(<StockPage materialId={material.id} />, {
    api,
    actions: ["stock.write", "purchases.read", "admin.open"],
  });
  // Dia na fábrica, A1-23: a data da compra (09/12), não a hora do lançamento (11/12).
  const row = checkNotNull(
    (await screen.findByText("Compra · Ferragens Silva · 09/12/2026")).closest("tr"),
    "linha da compra",
  );
  expect(within(row).queryByRole("button", { name: "Estornar" })).toBeNull();
  fireEvent.click(within(row).getByRole("button", { name: "Abrir compra" }));
  expect(navigate).toHaveBeenCalledWith({ page: "purchases", purchaseId: "p1" });
  const opening = checkNotNull(screen.getByText("Inventário inicial").closest("tr"), "linha da abertura");
  expect(within(opening).getByRole("button", { name: "Estornar" })).toBeTruthy();
});

test("sem acesso a Compras, a entrada da compra diz a compra, sem Estornar e sem abrir Compras", async () => {
  const bought = { ...balance.movements[0], requestId: "bought", kind: "receipt" };
  const purchase = { id: "p1", supplier: "Ferragens Silva", date: "2026-12-09" };
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [material];
    if (path.endsWith("/photo")) return { dataUrl: null };
    return { ...balance, movements: [{ ...bought, purchase }] };
  });
  renderWithPlant(<StockPage materialId={material.id} />, { api, actions: ["stock.write"] });
  const row = checkNotNull((await screen.findByText(/^Compra · Ferragens Silva/)).closest("tr"), "linha da compra");
  expect(within(row).queryByRole("button")).toBeNull();
});

test("material com disponível negativo mostra Estoque negativo em destaque", async () => {
  portal((path) => (path === "stock/materials" ? [material] : { ...balance, physical: "-3", available: "-3" }));
  await openStock();
  expect((await screen.findByRole("alert")).textContent).toBe("Estoque negativo");
  expect(screen.getAllByText("-3 PL").length).toBeGreaterThan(0);
  await settled();
});

test("material com saldo positivo não mostra o alerta de estoque negativo", async () => {
  portal((path) => (path === "stock/materials" ? [material] : balance));
  await openStock();
  await screen.findByText("Inventário inicial");
  expect(screen.queryByText("Estoque negativo")).toBeNull();
  await settled();
});

test("o extrato nomeia a devolução de apontamento", async () => {
  const returned = {
    requestId: "return-id",
    kind: "return",
    sourceId: "consumption-id",
    orderId: "order-id",
    orderNumber: 12,
    reportId: "report-id",
    quantity: "12",
    occurredAt: "2026-11-27T14:10:00Z",
  };
  portal((path) =>
    path === "stock/materials" ? [material] : { ...balance, movements: [...balance.movements, returned] },
  );
  await openStock();
  const row = checkNotNull((await screen.findByText(/^Devolução de apontamento/)).closest("tr"), "linha do extrato");
  expect(within(row).queryByRole("button", { name: "Estornar" })).toBeNull();
  expect(within(row).getByText(/^Devolução de apontamento · OS-0012/)).toBeTruthy();
  await settled();
});

test("encerramento identifica a OS e a quantidade liberada no extrato", async () => {
  portal((path) =>
    path === "stock/materials"
      ? [material]
      : {
          ...balance,
          releases: [
            { orderId: "os-vila", quantity: "18", number: 12 },
            { orderId: "os-sem-numero", quantity: "2", number: null },
            { orderId: "os-um", quantity: "1", number: 13 },
          ],
        },
  );
  await openStock();
  const releases = within(await screen.findByRole("table", { name: "Reservas liberadas" }));
  expect(releases.getByRole("row", { name: "OS-0012 18 PL" })).toBeTruthy();
  expect(releases.getByRole("row", { name: "OS 2 PL" })).toBeTruthy();
  expect(releases.getByRole("row", { name: "OS-0013 1 PL" })).toBeTruthy();
  // A OS aberta que recebeu peças do estoque também libera material: o título não promete só o encerramento.
  expect(screen.getByRole("heading", { name: "Reservas liberadas" })).toBeTruthy();
  expect(screen.getByText(/sobra devolvida no encerramento/).textContent).toMatch(
    /peças do estoque poupam da reserva da OS/,
  );
  expect(screen.queryByText(/os-vila/)).toBeNull();
  await settled();
});

test("as reservas liberadas andam por páginas próprias, sem mover o extrato, e um lançamento volta à primeira", async () => {
  const page = (number: number, releasesNext: string | null) => ({
    ...balance,
    next: "9",
    releases: [{ orderId: "os-" + number, quantity: "1", number }],
    releasesNext,
  });
  const read: string[] = [];
  portal((path, init) => {
    if (path === "stock/materials") return [material];
    if (init.method === "PUT") return page(1, "os-1");
    read.push(path);
    return path.includes("releasesAfter=os-1") ? page(2, null) : page(1, "os-1");
  });
  await openStock();
  expect(await screen.findByRole("row", { name: "OS-0001 1 PL" })).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Mais antigos" }));
  await vi.waitFor(() => expect(read.at(-1)).toMatch(/\?after=9$/));
  fireEvent.click(await screen.findByRole("button", { name: "Próximos" }));
  expect(await screen.findByRole("row", { name: "OS-0002 1 PL" })).toBeTruthy();
  expect(read.at(-1)).toMatch(/\?after=9&releasesAfter=os-1$/);
  expect(screen.queryByRole("button", { name: "Próximos" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Anteriores" }));
  expect(await screen.findByRole("row", { name: "OS-0001 1 PL" })).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Próximos" }));
  await screen.findByRole("row", { name: "OS-0002 1 PL" });
  enter("Quantidade de entrada", "1");
  click("Registrar entrada");
  expect(await screen.findByRole("row", { name: "OS-0001 1 PL" })).toBeTruthy();
  expect(read.at(-1)).not.toContain("?");
  await settled();
});

test("entrada decimal e estorno confirmado conservam valor e origem", async () => {
  const addition = {
    requestId: "addition",
    kind: "receipt",
    sourceId: null,
    quantity: "0.12",
    occurredAt: "2026-11-27T14:01:00Z",
  };
  const after = {
    ...balance,
    physical: "100.12",
    available: "100.12",
    movements: [...balance.movements, addition],
    opened: true,
  };
  portal((path, init) => {
    if (path === "stock/materials") return [material];
    if (init.method !== "PUT") return balance;
    const data = JSON.parse(String(init.body));
    if (path.includes("/receipts/")) {
      expect(data).toEqual({ quantity: "0.12", unitId: "placa" });
      return after;
    }
    expect(path).toContain("/reversals/");
    expect(data).toEqual({ sourceId: "addition" });
    // O servidor marca a entrada estornada e devolve a origem do estorno.
    return {
      ...balance,
      opened: true,
      movements: [
        balance.movements[0],
        { ...addition, reversed: true },
        {
          ...addition,
          requestId: "reversed",
          quantity: "-0.12",
          kind: "reversal",
          sourceId: "addition",
          sourceKind: "receipt",
          sourceAt: addition.occurredAt,
        },
      ],
    };
  });
  await openStock();
  await screen.findByLabelText("Quantidade de entrada");
  for (const invalid of ["0", "1000000000000"]) {
    enter("Quantidade de entrada", invalid);
    click("Registrar entrada");
    expect(screen.getByRole("alert").textContent).toMatch(/quantidade positiva|a partir de 0,01/);
  }
  // ADR 0016: a quantidade digitada tem no máximo duas casas; o campo corta a 3ª enquanto se digita, sem sinal.
  for (const [typed, kept] of [
    ["0,125", "0,12"],
    ["0.1234567", "0,12"],
    ["-1", "1"],
    ["abc", ""],
  ]) {
    enter("Quantidade de entrada", typed);
    expect(screen.getByLabelText<HTMLInputElement>("Quantidade de entrada").value).toBe(kept);
  }
  enter("Quantidade de entrada", "0,12");
  click("Registrar entrada");
  const entry = checkNotNull((await screen.findByRole("cell", { name: "Entrada" })).closest("tr"), "linha da entrada");
  fireEvent.click(within(entry).getByRole("button", { name: "Estornar" }));
  expect(screen.getByRole("dialog", { name: "Estornar 0,12 PL?" }).textContent).toContain(
    "Esta quantidade sai do saldo físico e do disponível.",
  );
  click("Manter lançamento");
  fireEvent.click(within(entry).getByRole("button", { name: "Estornar" }));
  click("Confirmar estorno");
  expect(await screen.findByText("-0,12 PL")).toBeTruthy();
  expect(screen.getByRole("link", { name: /Origem: Entrada/ }).getAttribute("href")).toBe("#movement-addition");
  expect(within(entry).queryByRole("button")).toBeNull();
  await settled();
});

test("uma resposta perdida conserva a intenção após recarregar, incluindo o estorno", async () => {
  const attempts: string[] = [];
  let count = 0;
  function handler(path: string, init: RequestInit) {
    if (path === "stock/materials") return [material];
    if (init.method !== "PUT") return balance;
    attempts.push(path);
    if (++count === 1) throw new Error("rede");
    return {
      ...empty,
      movements: [
        ...balance.movements,
        {
          ...balance.movements[0],
          kind: "reversal",
          quantity: "-100",
          sourceId: "request",
          requestId: path.split("/").pop(),
        },
      ],
    };
  }
  const app = portal(handler);
  await openStock();
  fireEvent.click(await screen.findByRole("button", { name: "Estornar" }));
  click("Confirmar estorno");
  await screen.findByText(/Não foi possível confirmar/);
  app.unmount();
  portal(handler);
  await openStock();
  fireEvent.click(await screen.findByRole("button", { name: "Reenviar lançamento" }));
  await screen.findByText("-100 PL");
  expect(attempts).toHaveLength(2);
  expect(attempts[1]).toBe(attempts[0]);
  await waitFor(() => expect(sessionStorage).toHaveLength(0));
  await settled();
});

test("recuperação por extrato reconhece entrada já registrada pelo servidor", async () => {
  let applied = "";
  function handler(path: string, init: RequestInit) {
    if (path === "stock/materials") return [material];
    if (init.method === "PUT") {
      applied = checkNotNull(path.split("/").pop(), "pedido na rota");
      throw new Error("rede");
    }
    return applied
      ? { ...balance, movements: [{ ...balance.movements[0], requestId: applied, kind: "receipt" }] }
      : empty;
  }
  const app = portal(handler);
  await openStock();
  await screen.findByText("Começar por uma entrada");
  fireEvent.click(screen.getByText("Começar por uma entrada"));
  enter("Quantidade de entrada", "100");
  click("Registrar entrada");
  await screen.findByText(/Não foi possível confirmar/);
  expect(screen.getByRole("button", { name: "Reenviar lançamento" })).toBeTruthy();
  app.unmount();
  portal(handler);
  await openStock();
  await screen.findByText("Entrada", { exact: true });
  expect(screen.queryByText("Reenviar lançamento")).toBeNull();
  await waitFor(() => expect(sessionStorage).toHaveLength(0));
  await settled();
});

test("conflito descarta a tentativa recusada e consulta o saldo atualizado", async () => {
  let reads = 0;
  portal((path, init) => {
    if (path === "stock/materials") return [material];
    if (init.method === "PUT") return new Response("", { status: 409 });
    return ++reads === 1 ? empty : balance;
  });
  await openStock();
  await screen.findByLabelText("Quantidade inicial");
  enter("Quantidade inicial", "40");
  click("Registrar inventário");
  await screen.findByText(/estoque mudou/);
  // A mensagem aparece antes de a releitura do saldo terminar: espera a releitura. A tela pode reler mais de uma vez (o
  // "100 PL" nos saldos já prova que releu), então a conta não é exata.
  await waitFor(() => expect(reads).toBeGreaterThanOrEqual(2));
  await waitFor(() => expect(balances()).toEqual(["Físico 100 PL", "Reservado 0 PL", "Disponível 100 PL"]));
  await settled();
});

test("o estorno recusado pela reserva mostra a frase do servidor, com ponto, sem outra frase colada", async () => {
  const refusal = "Não dá para estornar 100 PL: 20 PL estão reservadas para a OS-0001 (disponível: 80 PL)";
  portal((path, init) => {
    if (path === "stock/materials") return [material];
    if (init.method === "PUT") return Response.json({ error: refusal }, { status: 409 });
    return balance;
  });
  await openStock();
  const opening = checkNotNull(
    (await screen.findByRole("cell", { name: "Inventário inicial" })).closest("tr"),
    "linha da abertura",
  );
  fireEvent.click(within(opening).getByRole("button", { name: "Estornar" }));
  click("Confirmar estorno");
  // Dia na fábrica, A1-25: antes, "O estoque mudou ou o lançamento foi recusado. Saldo disponível insuficiente".
  expect(await screen.findByText(refusal + ".")).toBeTruthy();
  expect(screen.queryByText(/estoque mudou/)).toBeNull();
  await settled();
});

test("consulta sem concessão de escrita preserva casas decimais e ignora leitura atrasada", async () => {
  let release!: (value: unknown) => void;
  const previous = new Promise((resolve) => {
    release = resolve;
  });
  portal(
    (path) => {
      if (path === "stock/materials") return [material, { ...material, id: "outro", code: "ABC", name: "Outro" }];
      if (path.endsWith("mdf")) return previous;
      return { ...balance, physical: "999999999999.999999", available: "1000000000000.000001" };
    },
    ["stock.read"],
  );
  await openStock();
  click("Voltar à lista");
  await see("Outro");
  await screen.findByText("999.999.999.999,999999 PL");
  await act(async () => release(empty));
  expect(screen.getByText("999.999.999.999,999999 PL")).toBeTruthy();
  expect(screen.getByText("1.000.000.000.000,000001 PL")).toBeTruthy();
  expect(screen.queryByText("Registrar inventário")).toBeNull();
  expect(screen.queryByRole("button", { name: "Estornar" })).toBeNull();
  await settled();
});

test("uma resposta antiga de abertura preserva o reenvio pendente de uma entrada posterior", async () => {
  let finish!: (result: unknown) => void;
  let failRead!: () => void;
  let applied = "";
  const opening = new Promise((resolve) => {
    finish = resolve;
  });
  const lateRead = new Promise((_, reject) => {
    failRead = () => reject(Error("rede"));
  });
  const readOtherMaterial = vi.fn(() => lateRead);
  const receiptKeys: string[] = [];
  let openingCalls = 0;
  portal((path, init) => {
    if (path === "stock/materials") return [material, { ...material, id: "outro", name: "Outro" }];
    if (path.endsWith("outro")) return readOtherMaterial();
    const saved = { ...balance, movements: [{ ...balance.movements[0], requestId: applied }] };
    if (init.method !== "PUT") return applied ? saved : empty;
    if (path.includes("/opening/")) {
      applied = checkNotNull(path.split("/").pop(), "pedido na rota");
      openingCalls++;
      return opening;
    }
    receiptKeys.push(path);
    if (receiptKeys.length === 1) throw Error("rede");
    return {
      ...saved,
      physical: "112",
      available: "112",
      movements: [
        ...saved.movements,
        {
          ...saved.movements[0],
          kind: "receipt",
          quantity: "12",
          requestId: checkNotNull(path.split("/").pop(), "pedido na rota"),
        },
      ],
    };
  });
  await openStock();
  const field = await screen.findByLabelText("Quantidade inicial");
  enter("Quantidade inicial", "100");
  const form = checkNotNull(field.closest("form"), "formulário");
  await act(async () => {
    fireEvent.submit(form);
    fireEvent.submit(form);
  });
  expect(openingCalls).toBe(1);
  click("Voltar à lista");
  await see("Outro");
  await waitFor(() => expect(readOtherMaterial).toHaveBeenCalledOnce());
  click("Voltar à lista");
  await see(material.name);
  await screen.findByLabelText("Quantidade de entrada");
  await act(async () => failRead());
  enter("Quantidade de entrada", "12");
  click("Registrar entrada");
  await screen.findByText(/Não foi possível confirmar/);
  await act(async () => finish(balance));
  expect(sessionStorage).toHaveLength(1);
  click("Reenviar lançamento");
  await screen.findByText("12 PL");
  expect(receiptKeys).toHaveLength(2);
  expect(receiptKeys[1]).toBe(receiptKeys[0]);
  await waitFor(() => expect(sessionStorage).toHaveLength(0));
  await settled();
});

test("erro de consulta permite nova tentativa e trata lista vazia ou material inativo", async () => {
  let catalogReads = 0;
  let balanceReads = 0;
  const app = portal((path) => {
    if (path === "stock/materials")
      return ++catalogReads === 1 ? new Response("", { status: 500 }) : [{ ...material, canReceive: false }];
    return ++balanceReads === 1 ? new Response("", { status: 500 }) : balance;
  });
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  await see(material.name);
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  await screen.findByText("Novas entradas indisponíveis para este material.");
  expect(screen.getByRole("button", { name: "Estornar" })).toBeTruthy();
  app.unmount();
  portal(() => []);
  fireEvent.click(await screen.findByRole("button", { name: "Estoque" }));
  await waitFor(() => expect(screen.getByText(/Nenhum material disponível/)).toBeTruthy());
  await settled();
});

function portal(
  handler: (path: string, init: RequestInit) => unknown,
  actions = ["stock.read", "stock.write", "admin.open"],
) {
  const units = [
    { id: "eduk", groupName: "Grupo", name: "Fábrica", sectors: [{ id: "corte", name: "Corte" }], actions },
  ];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string, init: RequestInit) => {
      const result =
        path === "/api/me/context"
          ? { accountId: "test", units }
          : path.endsWith("/team")
            ? []
            : path.endsWith("/photo")
              ? { dataUrl: null }
              : await handler(path.replace("/api/units/eduk/", ""), init);
      return result instanceof Response ? result : new Response(JSON.stringify(result));
    }),
  );
  return render(<Workspace token={async () => "jwt"} logout={() => {}} />);
}

async function openStock() {
  fireEvent.click(await screen.findByRole("button", { name: "Estoque" }));
  await see(material.name);
}

test("UI-EST abrir 100 placas atualiza os saldos e o extrato do material", async () => {
  const put = vi.fn(() => balance);
  portal((path, init) => {
    if (path === "stock/materials") return [material];
    if (init.method === "PUT") {
      expect(path).toMatch(/^stock\/materials\/mdf\/opening\/[\da-f-]{36}$/i);
      expect(JSON.parse(String(init.body))).toEqual({ quantity: "100", unitId: "placa" });
      return put();
    }
    return empty;
  });
  await openStock();
  fireEvent.change(await screen.findByLabelText("Quantidade inicial"), { target: { value: "100" } });
  fireEvent.click(screen.getByRole("button", { name: "Registrar inventário" }));
  const ledger = await screen.findByRole("table", { name: "Extrato de movimentos" });
  expect(within(ledger).getAllByRole("row")).toHaveLength(2);
  expect(within(ledger).getByText("100 PL")).toBeTruthy();
  expect(balances()).toEqual(["Físico 100 PL", "Reservado 0 PL", "Disponível 100 PL"]);
  expect(screen.queryByRole("button", { name: "Registrar inventário" })).toBeNull();
  expect(put).toHaveBeenCalledTimes(1);
  await settled();
});

test("quem lança no estoque sem ser administrador começa por uma entrada e não estorna o inventário inicial", async () => {
  const actions = ["stock.read", "stock.write"];
  const app = portal((path) => (path === "stock/materials" ? [material] : empty), actions);
  await openStock();
  expect(await screen.findByText("Sem inventário inicial: só o administrador lança.")).toBeTruthy();
  expect(screen.getByLabelText("Quantidade de entrada")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Registrar inventário" })).toBeNull();
  app.unmount();
  const received = { ...balance.movements[0], requestId: "received", kind: "receipt" };
  portal(
    (path) => (path === "stock/materials" ? [material] : { ...balance, movements: [...balance.movements, received] }),
    actions,
  );
  await openStock();
  const row = async (name: string) =>
    within(checkNotNull((await screen.findByRole("cell", { name })).closest("tr"), "linha do extrato"));
  expect((await row("Inventário inicial")).queryByRole("button")).toBeNull();
  expect((await row("Entrada")).getByRole("button", { name: "Estornar" })).toBeTruthy();
  expect(screen.queryByText(/Sem inventário inicial/)).toBeNull();
  await settled();
});

test("a entrada recusada na tela tira a confirmação anterior e diz o mínimo como Compras", async () => {
  portal((path, init) => {
    if (path === "stock/materials") return [material];
    if (init.method === "PUT") return { ...balance, opened: true };
    return balance;
  });
  await openStock();
  await screen.findByLabelText("Quantidade de entrada");
  enter("Quantidade de entrada", "5");
  click("Registrar entrada");
  expect(await screen.findByText("Movimento registrado.")).toBeTruthy();
  // Dia na fábrica, A1-28: a recusa seguinte fica sozinha, com o texto do mínimo de Compras e o campo marcado.
  enter("Quantidade de entrada", "0");
  click("Registrar entrada");
  expect(screen.getByRole("alert").textContent).toBe("Quantidade de entrada: informe uma quantidade a partir de 0,01.");
  expect(screen.getByLabelText("Quantidade de entrada").getAttribute("aria-invalid")).toBe("true");
  expect(screen.queryByText("Movimento registrado.")).toBeNull();
  await settled();
});

test("extrato anda pelas páginas antigas e um lançamento volta para a mais recente", async () => {
  const older = { ...balance.movements[0], requestId: "old", quantity: "7.000000", kind: "receipt" };
  portal((path, init) => {
    if (path === "stock/materials") return [material];
    if (init.method === "PUT") return { ...balance, opened: true };
    return path.endsWith("?after=9")
      ? { ...balance, movements: [older], opened: true }
      : { ...balance, opened: true, next: "9" };
  });
  await openStock();
  fireEvent.click(await screen.findByRole("button", { name: "Mais antigos" }));
  expect(await screen.findByText("7 PL")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Mais antigos" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Mais recentes" }));
  expect(await screen.findByRole("button", { name: "Mais antigos" })).toBeTruthy();
  fireEvent.click(await screen.findByRole("button", { name: "Mais antigos" }));
  await screen.findByText("7 PL");
  enter("Quantidade de entrada", "1");
  click("Registrar entrada");
  expect(await screen.findByRole("button", { name: "Mais antigos" })).toBeTruthy();
  expect(screen.queryByText("7 PL")).toBeNull();
  await settled();
});

test("o item recém-cadastrado abre na aba da sua categoria", () => {
  const item = (kind: string, isIntermediateProduct?: boolean) => ({ id: "x", kind, value: { isIntermediateProduct } });
  expect(registeredTab(item("product"))).toBe("product");
  expect(registeredTab(item("material", true))).toBe("intermediateProduct");
  expect(registeredTab(item("material"))).toBe("raw");
  expect(registeredTab(item("part"))).toBe("part");
  expect(registeredTab(item("category"))).toBeNull();
});

/** Cada saldo do card como `rótulo valor`, na ordem da tela. */
const balances = (list = "Saldos do item") =>
  [...screen.getByLabelText(list).querySelectorAll("dt")].map(
    (term) => term.textContent + " " + term.nextElementSibling?.textContent,
  );

test("o preço em uso de Compras aparece só para leitura a quem vê os custos do Estoque", async () => {
  let shown: object = { ...balance, showsCosts: false, priceInUse: null };
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [material];
    if (path === "stock/items/mdf/photo") return { dataUrl: null };
    if (path === "stock/materials/mdf") return shown;
    throw Error(path);
  });
  const open = () =>
    renderWithPlant(<StockPage materialId="mdf" />, { api, actions: ["stock.read", "stock.write", "admin.open"] });
  let view = open();
  await screen.findByText("Inventário inicial");
  expect(screen.queryByText(/Preço em uso/)).toBeNull();
  expect(balances()).toEqual(["Físico 100 PL", "Reservado 0 PL", "Disponível 100 PL"]);
  view.unmount();
  shown = { ...balance, showsCosts: true, priceInUse: null, stockValue: null };
  view = open();
  await screen.findByText("Preço em uso: sem preço. O preço muda em Compras.");
  expect(balances().slice(3)).toEqual(["Preço por PL —", "Valor em estoque —"]);
  view.unmount();
  shown = {
    ...balance,
    showsCosts: true,
    priceInUse: { unitPrice: "35.90", source: "typed", date: "2026-12-07" },
    stockValue: "3590.00",
  };
  open();
  await screen.findByText("Preço em uso: R$ 35,90 por PL · digitado em 07/12/2026. O preço muda em Compras.");
  expect(balances().slice(3)).toEqual(["Preço por PL R$\u00a035,90", "Valor em estoque R$\u00a03.590,00"]);
  expect(screen.queryByLabelText(/Preço por unidade|Custo unitário/)).toBeNull();
  expect(screen.queryByRole("button", { name: /Salvar (custo|preço)/ })).toBeNull();
});

test("o produto intermediário com ficha publicada não mostra o preço de Compras: o custo é calculado pela ficha", async () => {
  const calculated = {
    ...balance,
    showsCosts: true,
    priceInUse: { unitPrice: null, source: "calculated", date: null },
  };
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [material];
    if (path === "stock/items/mdf/photo") return { dataUrl: null };
    if (path === "stock/materials/mdf") return calculated;
    throw Error(path);
  });
  renderWithPlant(<StockPage materialId="mdf" />, { api, actions: ["stock.read", "stock.write", "admin.open"] });
  await screen.findByText(
    "Custo calculado pela ficha publicada do produto intermediário; o custo por unidade aparece na ficha, na Engenharia.",
  );
  expect(screen.queryByText(/Preço em uso/)).toBeNull();
  expect(balances()).toHaveLength(3);
});

const chale = { partId: "chale", code: "P-1", name: "Chalé A Branca", physical: 120, reserved: 20, free: 100 };
const casinha = { partId: "casinha", code: "P-2", name: "Casinha Branca", physical: 250, reserved: 40, free: 210 };
const roda = { partId: "roda", code: "P-3", name: "Roda", physical: 8, reserved: 0, free: 8 };
const vila = { productId: "vila2", productName: "Vila Natalina 2", perKit: 1 };
const carrinho = { productId: "carro", productName: "Carrinho", perKit: 4 };
const unstaged = { averageCost: null, stages: [] };
const partRows = [
  { ...chale, ...unstaged, usedIn: [vila] },
  { ...casinha, ...unstaged, usedIn: [vila] },
  { ...roda, ...unstaged, usedIn: [carrinho] },
];
const chaleEntry = {
  id: "7a1d1f0e-0000-4000-8000-000000000001",
  partId: "chale",
  kind: "opening",
  quantity: 20,
  physical: 20,
  reserved: 0,
  reason: "Contagem de 05/12",
  reversed: false,
  reversible: true,
};
const chaleLoss = {
  ...chaleEntry,
  id: "7a1d1f0e-0000-4000-8000-000000000003",
  kind: "loss",
  quantity: 5,
  reason: "Quebra no corte",
};
const chaleDetail = {
  ...chale,
  produced: 300,
  adjusted: 20,
  assembled: 200,
  usedIn: [vila, { productId: "vila1", productName: "Vila Natalina 1", perKit: 2 }],
  history: { items: [chaleEntry, chaleLoss], next: null },
  ...unstaged,
  stageNames: [],
  showsCosts: false,
  offered: 100,
  holders: [],
};

type Sent = { path: string; method?: string; body?: unknown }[];
function partsApi(sent: Sent = [], rows: unknown[] = partRows, detail: object = chaleDetail) {
  return vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") {
      sent.push({ path, method, body });
      return detail;
    }
    if (path === "stock/materials") return [];
    if (path === "stock/parts") return rows;
    if (path === "stock/parts/chale") return detail;
    throw Error(path);
  });
}

async function openChale(api: ReturnType<typeof partsApi>, actions: Action[]) {
  renderWithPlant(<StockPage />, { api, actions });
  fireEvent.click(screen.getByRole("tab", { name: "Peças" }));
  fireEvent.click(await screen.findByRole("button", { name: "Ver Chalé A Branca" }));
  await screen.findByText("300 peças");
  await settled();
}

/** Estorna o lançamento da [line] do histórico, com o motivo na janela. */
async function reverse(line: HTMLElement, reason: string) {
  fireEvent.click(within(line).getByRole("button", { name: "Estornar" }));
  enter("Motivo do estorno", reason);
  await act(async () => click("Confirmar estorno"));
}
const move = (name: RegExp) =>
  within(screen.getByRole("table", { name: "Histórico da peça" })).getByRole("row", { name });

const cellsOf = (label: string) =>
  within(checkNotNull(screen.getByRole("button", { name: "Ver " + label }).closest("tr"), "linha de " + label))
    .getAllByRole("cell")
    .map((cell) => cell.textContent);

/** Gravada em minúscula: a tela mostra "Corte", e o servidor recebe "corte". */
const corte = { stage: "corte", physical: 10, reserved: 0, free: 10, averageCost: "2.50" };
const corteOpening = {
  ...chaleEntry,
  id: "7a1d1f0e-0000-4000-8000-000000000004",
  quantity: 10,
  reason: "Contagem do corte",
  stage: "corte",
  unitCost: "2.50",
};
const corteExcess = {
  ...chaleEntry,
  id: "7a1d1f0e-0000-4000-8000-000000000005",
  kind: "excess",
  quantity: 3,
  reason: "Excedente do apontamento",
  stage: "corte",
  orderId: "7a1d1f0e-0000-4000-8000-000000000019",
  orderNumber: 19,
  // O de sistema se desfaz pela OS: o servidor diz que a tela não o estorna.
  reversible: false,
};
const stagedDetail = {
  ...chaleDetail,
  averageCost: "4.00",
  stages: [corte],
  stageNames: ["corte", "Pintura"],
  history: { items: [corteExcess, corteOpening, chaleLoss], next: null },
  showsCosts: true,
};
const costedRows = [{ ...partRows[0], averageCost: "4.00", stages: [corte] }, partRows[1], partRows[2]];
const optionsOf = (label: string) =>
  Array.from((screen.getByLabelText(label) as HTMLSelectElement).options).map((option) => option.textContent);

test("aba Peças filtra pelo produto e mostra em estoque, reservadas e livres", async () => {
  renderWithPlant(<StockPage />, { api: partsApi(), actions: ["stock.read"] });
  fireEvent.click(screen.getByRole("tab", { name: "Peças" }));
  await screen.findByRole("row", { name: /Chalé A Branca/ });
  expect(cellsOf("Chalé A Branca")).toEqual(["P-1Chalé A Branca", "120 peças", "20 peças", "100 peças"]);
  expect(screen.getByRole("row", { name: /Roda/ })).toBeTruthy();
  enter("Produto", "vila2");
  expect(screen.getByRole("row", { name: /Casinha Branca/ })).toBeTruthy();
  expect(screen.queryByRole("row", { name: /Roda/ })).toBeNull();
  click("Ver Chalé A Branca");
  await screen.findByText("300 peças");
  expect(balances("Origem do saldo")).toEqual([
    "Produzidas nas OS 300 peças",
    "Inventário e ajustes 20 peças",
    "Usadas na montagem 200 peças",
  ]);
  expect(balances()).toEqual(["Em estoque 120 peças", "Reservadas 20 peças", "Livres 100 peças"]);
  expect(screen.getByRole("heading", { name: "Usada em" })).toBeTruthy();
  expect(screen.getByText("Vila Natalina 1 (2 por unidade)")).toBeTruthy();
  expect(move(/Inventário inicial 20 Contagem de 05\/12/)).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Lançar movimento" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Estornar" })).toBeNull();
  // Na volta, o filtro continua e o foco está na peça que estava aberta.
  click("Voltar à lista");
  expect(screen.queryByRole("row", { name: /Roda/ })).toBeNull();
  expect(document.activeElement).toBe(screen.getByRole("button", { name: "Ver Chalé A Branca" }));
});

test("a peça com saldo negativo traz o aviso na lista e no detalhe", async () => {
  const negative = { ...chale, physical: -1, reserved: 0, free: -1 };
  const api = partsApi([], [{ ...partRows[0], ...negative }, partRows[1]], { ...chaleDetail, ...negative });
  renderWithPlant(<StockPage />, { api, actions: ["stock.read"] });
  fireEvent.click(screen.getByRole("tab", { name: "Peças" }));
  const warning = "Saldo negativo em Chalé A Branca. Confira as conferências, as separações e as perdas.";
  expect((await screen.findByRole("alert")).textContent).toBe(warning);
  click("Ver Chalé A Branca");
  await screen.findByText("300 peças");
  expect(screen.getAllByRole("alert").map((alert) => alert.textContent)).toEqual(["Estoque negativo"]);
});

test("as livres que a reserva automática não oferece dizem por quê, e as da OS aberta não estão entre elas", async () => {
  await openChale(partsApi([], partRows, { ...chaleDetail, offered: 30 }), ["stock.read"]);
  expect(
    screen.getByText(
      "A reserva automática oferece às OS 30 de 100 livres: só as que vieram de inventário, ajuste, excedente ou sobra de OS encerrada e ainda não foram dadas a uma OS. As concluídas no lote de uma OS aberta não estão entre as livres: ficam reservadas para ela até o encerramento. A separação do Planejamento usa todas as livres.",
    ),
  ).toBeTruthy();
  cleanup();
  await openChale(partsApi(), ["stock.read"]);
  expect(screen.queryByText(/A reserva automática oferece/)).toBeNull();
});

test("administrador e responsável do estoque lançam peças; quem só consulta não lança", async () => {
  const sent: Sent = [];
  await openChale(partsApi(sent), ["stock.read", "admin.open"]);
  enter("Operação", "opening");
  enter("Quantidade de peças", "20");
  enter("Motivo", "Contagem");
  await act(async () => click("Lançar movimento"));
  expect(screen.getAllByRole("button", { name: "Estornar" })).toHaveLength(2);
  await reverse(move(/Quebra no corte/), "Contagem errada");
  expect(sent.map((s) => s.path.replace(/[0-9a-f-]{36}$/, "uuid"))).toEqual([
    "stock/parts/chale/movements/uuid",
    "stock/parts/chale/movements/uuid",
  ]);
  expect(sent.map((s) => s.body)).toEqual([
    { kind: "opening", quantity: 20, reason: "Contagem", stage: null, unitCost: null, orderId: null },
    { kind: "reversal", quantity: 5, reason: "Contagem errada", origin: chaleLoss.id, stage: null },
  ]);
  cleanup();
  await openChale(partsApi(), ["stock.read", "stock.write"]);
  expect(screen.getByRole("button", { name: "Lançar movimento" })).toBeTruthy();
  // ADR 0054: contar o estoque é do administrador; sobram as outras operações e o estorno da perda.
  expect(optionsOf("Operação")).toEqual([
    "Selecione",
    "Reserva",
    "Liberar reserva",
    "Montagem",
    "Montar peças reservadas",
    "Perda confirmada",
  ]);
  expect(within(move(/Inventário inicial/)).queryByRole("button")).toBeNull();
  expect(screen.getAllByRole("button", { name: "Estornar" })).toHaveLength(1);
  cleanup();
  await openChale(partsApi(), ["stock.read"]);
  expect(screen.queryByRole("button", { name: "Lançar movimento" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Estornar" })).toBeNull();
});

test("responsável do estoque sem administração lança e estorna peças", async () => {
  const sent: Sent = [];
  await openChale(partsApi(sent, costedRows, stagedDetail), ["stock.read", "stock.write"]);
  const excess = move(/Excedente da OS-0019 · Corte 3 Excedente do apontamento/);
  expect(within(excess).queryByRole("button")).toBeNull();
  expect(within(move(/Inventário inicial · Corte 10 Contagem do corte/)).queryByRole("button")).toBeNull();
  enter("Etapa", "corte");
  expect(optionsOf("Operação")).toEqual(["Selecione", "Perda confirmada"]);
  await reverse(move(/Quebra no corte/), "Lançada dobrada");
  expect(sent.map((s) => s.body)).toEqual([
    { kind: "reversal", quantity: 5, reason: "Lançada dobrada", origin: chaleLoss.id, stage: null },
  ]);
});

test("quem só consulta o estoque não vê o formulário de peças", async () => {
  await openChale(partsApi([], costedRows, stagedDetail), ["stock.read"]);
  expect(screen.queryByRole("button", { name: "Lançar movimento" })).toBeNull();
  expect(screen.queryByLabelText("Etapa")).toBeNull();
  expect(screen.queryByRole("button", { name: "Estornar" })).toBeNull();
});

test("aba Peças mostra o saldo por etapa e o custo médio", async () => {
  renderWithPlant(<StockPage />, { api: partsApi([], costedRows, stagedDetail), actions: ["stock.read"] });
  fireEvent.click(screen.getByRole("tab", { name: "Peças" }));
  await screen.findByRole("button", { name: "Ver Chalé A Branca · Corte" });
  expect(screen.getByRole("columnheader", { name: "Custo médio" })).toBeTruthy();
  expect(cellsOf("Chalé A Branca")).toEqual([
    "P-1Chalé A Branca",
    "120 peças",
    "20 peças",
    "100 peças",
    "R$\u00a04,00",
  ]);
  expect(cellsOf("Chalé A Branca · Corte")).toEqual([
    "Chalé A Branca · Corte",
    "10 peças",
    "0 peças",
    "10 peças",
    "R$\u00a02,50",
  ]);
  expect(cellsOf("Casinha Branca")).toEqual(["P-2Casinha Branca", "250 peças", "40 peças", "210 peças", "sem custo"]);
  enter("Produto", "carro");
  expect(screen.queryByRole("button", { name: "Ver Chalé A Branca · Corte" })).toBeNull();
  enter("Produto", "");
  // A2-28: a sub-linha da etapa também tem "Ver", que abre o detalhe da peça com o saldo de cada etapa.
  click("Ver Chalé A Branca · Corte");
  const stages = within(await screen.findByRole("table", { name: "Paradas em cada etapa" }));
  expect(stages.getByRole("row", { name: "Corte 10 peças 0 peças 10 peças" })).toBeTruthy();
});

test("inventário inicial por etapa envia etapa e custo", async () => {
  const sent: Sent = [];
  await openChale(partsApi(sent, costedRows, stagedDetail), ["stock.read", "stock.write", "admin.open"]);
  expect(optionsOf("Etapa")).toEqual(["Selecione", "Pronta", "Corte", "Pintura"]);
  enter("Etapa", "corte");
  expect(optionsOf("Operação")).toEqual(["Selecione", "Inventário inicial", "Perda confirmada", "Ajuste para mais"]);
  enter("Operação", "loss");
  expect(screen.getByText("De: Livre (10) → Para: Baixa por perda")).toBeTruthy();
  expect(screen.queryByLabelText("Custo unitário (R$)")).toBeNull();
  enter("Operação", "opening");
  enter("Quantidade de peças", "10");
  enter("Custo unitário (R$)", "2,50");
  enter("Motivo", "Contagem do corte");
  await act(async () => click("Lançar movimento"));
  expect(sent.map((s) => s.body)).toEqual([
    { kind: "opening", quantity: 10, reason: "Contagem do corte", stage: "corte", unitCost: "2.50", orderId: null },
  ]);
});

test("a perda da peça que uma OS guarda diz de onde ela saiu", async () => {
  const sent: Sent = [];
  const holders = [
    { orderId: "os-12", number: 12, quantity: 8 },
    { orderId: "os-13", number: 13, quantity: 3 },
  ];
  await openChale(partsApi(sent, partRows, { ...chaleDetail, holders }), ["stock.read", "stock.write"]);
  expect(screen.queryByLabelText("De onde a peça saiu")).toBeNull();
  enter("Operação", "loss");
  expect(optionsOf("De onde a peça saiu")).toEqual([
    "Selecione",
    "Livres (100)",
    "OS-0012 (guarda 8)",
    "OS-0013 (guarda 3)",
  ]);
  enter("Quantidade de peças", "9");
  expect(screen.getByText("Escolha de onde a peça saiu: das livres ou da OS que a guarda.")).toBeTruthy();
  expect(screen.getByLabelText<HTMLInputElement>("Peças estão em").value).toBe("—");
  enter("De onde a peça saiu", "os-12");
  expect(
    screen.getByText("De: OS-0012 (8) → Para: Baixa por perda. A OS-0012 guarda 8 peças destas, 9 pedidas."),
  ).toBeTruthy();
  expect(screen.getByLabelText<HTMLInputElement>("Peças estão em").value).toBe("OS-0012 (8)");
  enter("Quantidade de peças", "2");
  enter("Motivo", "Quebrou na bancada");
  await act(async () => click("Lançar movimento"));
  expect(sent.map((s) => s.body)).toEqual([
    { kind: "loss", quantity: 2, reason: "Quebrou na bancada", stage: null, unitCost: null, orderId: "os-12" },
  ]);
  // Outra operação tira o campo, e a escolha não volta com ele.
  enter("Operação", "loss");
  enter("De onde a peça saiu", "os-13");
  enter("Operação", "assembly");
  expect(screen.queryByLabelText("De onde a peça saiu")).toBeNull();
  enter("Operação", "loss");
  expect(screen.getByLabelText<HTMLSelectElement>("De onde a peça saiu").value).toBe("");
});

const holding = [{ orderId: "os-12", number: 12, quantity: 8 }];
const breaking = { stage: " ", kind: "loss", quantity: "2", reason: "Quebrou" };
const pendingLoss = (values: object) =>
  sessionStorage.setItem(
    'erp.entry.["account","plant","stock.parts:chale"]',
    JSON.stringify({ id: "7a1d1f0e-0000-4000-8000-000000000009", values }),
  );

test("a perda sem resposta de antes do campo é reenviada das livres com a mesma chave", async () => {
  const sent: Sent = [];
  pendingLoss(breaking);
  await openChale(partsApi(sent, partRows, { ...chaleDetail, holders: holding }), ["stock.read", "stock.write"]);
  expect(screen.getByLabelText<HTMLSelectElement>("De onde a peça saiu").value).toBe("free");
  expect(screen.getByText("De: Livre (100) → Para: Baixa por perda")).toBeTruthy();
  await act(async () => click("Reenviar lançar movimento"));
  expect(sent).toEqual([
    {
      path: "stock/parts/chale/movements/7a1d1f0e-0000-4000-8000-000000000009",
      method: "PUT",
      body: { kind: "loss", quantity: 2, reason: "Quebrou", stage: null, unitCost: null, orderId: null },
    },
  ]);
  expect(sessionStorage).toHaveLength(0);
});

test("a perda sem resposta de uma OS que já não guarda a peça é reenviada como foi", async () => {
  const sent: Sent = [];
  pendingLoss({ ...breaking, origin: "os-7" });
  await openChale(partsApi(sent), ["stock.read", "stock.write"]);
  expect(optionsOf("De onde a peça saiu")).toEqual(["Selecione", "Livres (100)", "OS que não guarda mais a peça"]);
  expect(screen.getByText("Envio sem resposta: a peça sai da OS escolhida nele.")).toBeTruthy();
  await act(async () => click("Reenviar lançar movimento"));
  expect(sent.map((s) => s.body)).toEqual([
    { kind: "loss", quantity: 2, reason: "Quebrou", stage: null, unitCost: null, orderId: "os-7" },
  ]);
});

test("a OS que passa a guardar a peça durante o envio sem resposta não muda o envio", async () => {
  let holders: typeof holding = [];
  const sent: unknown[] = [];
  const api = partsApi();
  const read = api.getMockImplementation();
  api.mockImplementation(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") {
      sent.push(body);
      if (sent.length > 1) return {};
      holders = holding;
      throw new Error("rede");
    }
    return path === "stock/parts/chale" ? { ...chaleDetail, holders } : ((await read?.(path, method, body)) ?? {});
  });
  await openChale(api, ["stock.read", "stock.write"]);
  enter("Operação", "loss");
  enter("Quantidade de peças", "2");
  enter("Motivo", "Quebrou");
  await act(async () => click("Lançar movimento"));
  expect(screen.queryByLabelText("De onde a peça saiu")).toBeNull();
  // A ficha é relida sem recarregar a página, e a OS já guarda a peça.
  const lost = screen.getAllByRole("row").find((row) => within(row).queryByRole("button", { name: "Estornar" }));
  await reverse(checkNotNull(lost, "linha do histórico"), "Lançada errada");
  expect(screen.getByLabelText<HTMLSelectElement>("De onde a peça saiu").value).toBe("free");
  expect(screen.getByText("De: Livre (100) → Para: Baixa por perda")).toBeTruthy();
  await act(async () => click("Reenviar lançar movimento"));
  expect(sent[2]).toEqual(sent[0]);
});

test("a OS que deixou de guardar a peça pede outra escolha", async () => {
  let holders = holding;
  const api = partsApi();
  const read = api.getMockImplementation();
  api.mockImplementation(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") {
      holders = [];
      throw new ApiError(409, "A OS escolhida não guarda peças destas: confira o saldo e escolha de novo");
    }
    return path === "stock/parts/chale" ? { ...chaleDetail, holders } : ((await read?.(path, method, body)) ?? {});
  });
  await openChale(api, ["stock.read", "stock.write"]);
  enter("Operação", "loss");
  enter("De onde a peça saiu", "os-12");
  enter("Quantidade de peças", "2");
  enter("Motivo", "Quebrou");
  await act(async () => click("Lançar movimento"));
  expect(
    await screen.findByText("A OS escolhida não guarda mais a peça: escolha de novo de onde ela saiu."),
  ).toBeTruthy();
  expect(screen.getByLabelText<HTMLInputElement>("Peças estão em").value).toBe("—");
  const launch = () => screen.getByRole<HTMLButtonElement>("button", { name: "Lançar movimento" }).disabled;
  expect(launch()).toBe(true);
  enter("De onde a peça saiu", "free");
  expect(launch()).toBe(false);
});

test("sem OS guardando a peça, a perda sai das livres sem perguntar", async () => {
  const sent: Sent = [];
  await openChale(partsApi(sent), ["stock.read", "stock.write"]);
  enter("Operação", "loss");
  expect(screen.queryByLabelText("De onde a peça saiu")).toBeNull();
  enter("Quantidade de peças", "2");
  enter("Motivo", "Quebrou");
  await act(async () => click("Lançar movimento"));
  expect(sent.map((s) => s.body)).toEqual([
    { kind: "loss", quantity: 2, reason: "Quebrou", stage: null, unitCost: null, orderId: null },
  ]);
});

test("quem não vê custos não vê a coluna Custo médio nem o campo de custo", async () => {
  await openChale(partsApi([], partRows, { ...chaleDetail, stageNames: ["Corte"] }), ["stock.read", "admin.open"]);
  enter("Operação", "opening");
  expect(screen.queryByLabelText("Custo unitário (R$)")).toBeNull();
  click("Voltar à lista");
  expect(screen.queryByRole("columnheader", { name: "Custo médio" })).toBeNull();
  expect(cellsOf("Chalé A Branca")).toEqual(["P-1Chalé A Branca", "120 peças", "20 peças", "100 peças"]);
});

test("custo com três casas tem a 3ª cortada enquanto se digita", async () => {
  const sent: Sent = [];
  await openChale(partsApi(sent, costedRows, stagedDetail), ["stock.read", "stock.write", "admin.open"]);
  enter("Operação", "opening");
  enter("Quantidade de peças", "10");
  enter("Custo unitário (R$)", "2,555");
  expect(screen.getByLabelText<HTMLInputElement>("Custo unitário (R$)").value).toBe("2,55");
  enter("Motivo", "Contagem");
  await act(async () => click("Lançar movimento"));
  expect(screen.queryByText("Informe no máximo 2 casas decimais.")).toBeNull();
  await waitFor(() => expect(sent).toHaveLength(1));
  expect(JSON.stringify(sent[0])).toContain('"unitCost":"2.55"');
});

test("histórico da peça anda pelas páginas e volta à mais recente", async () => {
  const older = { ...chaleEntry, id: "7a1d1f0e-0000-4000-8000-000000000002", reason: "Contagem antiga" };
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [];
    if (path === "stock/parts") return partRows;
    if (path === "stock/parts/chale") return { ...chaleDetail, history: { items: [chaleEntry], next: "c1" } };
    if (path === "stock/parts/chale?after=c1") return { ...chaleDetail, history: { items: [older], next: null } };
    throw Error(path);
  });
  renderWithPlant(<StockPage />, { api, actions: ["stock.read"] });
  fireEvent.click(screen.getByRole("tab", { name: "Peças" }));
  fireEvent.click(await screen.findByRole("button", { name: "Ver Chalé A Branca" }));
  await screen.findByText(/Contagem de 05\/12/);
  click("Mais antigos");
  await screen.findByText(/Contagem antiga/);
  click("Mais recentes");
  expect(await screen.findByText(/Contagem de 05\/12/)).toBeTruthy();
  expect(screen.queryByText(/Contagem antiga/)).toBeNull();
});

test("histórico da peça diz quando, quem e o que o estorno desfez", async () => {
  const undo = {
    ...chaleLoss,
    id: "7a1d1f0e-0000-4000-8000-000000000004",
    kind: "reversal",
    quantity: 3,
    reason: "Lançado a mais",
    origin: "7a1d1f0e-0000-4000-8000-000000000005",
    originKind: "gain",
    createdAt: "2026-12-11T13:30:00Z",
    actorName: "Ana",
  };
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [];
    if (path === "stock/parts") return partRows;
    if (path === "stock/parts/chale") return { ...chaleDetail, history: { items: [undo, chaleLoss], next: null } };
    throw Error(path);
  });
  renderWithPlant(<StockPage />, { api, actions: ["stock.read"] });
  fireEvent.click(screen.getByRole("tab", { name: "Peças" }));
  fireEvent.click(await screen.findByRole("button", { name: "Ver Chalé A Branca" }));
  expect(
    await screen.findByRole("row", { name: /^11\/12\/2026,? 10:30 Estorno de ajuste para mais 3 Lançado a mais Ana$/ }),
  ).toBeTruthy();
  expect(move(/^— Perda confirmada 5 Quebra no corte —$/)).toBeTruthy();
});

test("aba Peças pede de novo a lista e o detalhe que falharam", async () => {
  let lists = 0;
  let details = 0;
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [];
    if (path === "stock/parts" && ++lists === 1) throw Error("Falha");
    if (path === "stock/parts") return partRows;
    if (path === "stock/parts/chale" && ++details === 1) throw Error("Falha");
    if (path === "stock/parts/chale") return chaleDetail;
    throw Error(path);
  });
  renderWithPlant(<StockPage />, { api, actions: ["stock.read"] });
  fireEvent.click(screen.getByRole("tab", { name: "Peças" }));
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  fireEvent.click(await screen.findByRole("button", { name: "Ver Chalé A Branca" }));
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByText("300 peças")).toBeTruthy();
  expect([lists, details]).toEqual([2, 2]);
});

/** Revalidação R2CN01: o movimento estornado perde o "Estornar", e a confirmação fica no alto do histórico. */
test("o estorno de peças pede o motivo e confirma depois que o botão sai da linha", async () => {
  let loss = chaleLoss;
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") loss = { ...chaleLoss, reversed: true, reversible: false };
    if (path === "stock/materials") return [];
    if (path === "stock/parts") return partRows;
    return { ...chaleDetail, history: { items: [chaleEntry, loss], next: null } };
  });
  await openChale(api as ReturnType<typeof partsApi>, ["stock.read", "stock.write"]);
  fireEvent.click(within(move(/Quebra no corte/)).getByRole("button", { name: "Estornar" }));
  const dialog = screen.getByRole("dialog", { name: "Estornar 5 peças?" });
  expect(dialog.textContent).toContain(
    "Perda confirmada · Quebra no corte. O saldo da peça volta ao que era antes deste lançamento.",
  );
  // Sem o motivo nada é enviado, e a janela diz o que falta.
  click("Confirmar estorno");
  expect(screen.getByText("Informe o motivo, com até 500 caracteres.")).toBeTruthy();
  expect(document.activeElement).toBe(screen.getByLabelText(/^Motivo do estorno/));
  expect(api.mock.calls.filter(([, method]) => method === "PUT")).toHaveLength(0);
  fireEvent.change(screen.getByLabelText(/^Motivo do estorno/), { target: { value: "Contagem errada" } });
  expect(screen.queryByText("Informe o motivo, com até 500 caracteres.")).toBeNull();
  await act(async () => click("Confirmar estorno"));
  await waitFor(() => expect(within(move(/Quebra no corte/)).queryByRole("button")).toBeNull());
  expect(screen.getByText("Estorno registrado.")).toBeTruthy();
});

test("o estorno de peças recusado diz o porquê, e a resposta perdida reenvia o mesmo pedido", async () => {
  const keys: string[] = [];
  const answers = [new Error("rede"), new ApiError(409, "As peças já foram separadas para a OS-0012")];
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") {
      keys.push(path);
      throw checkNotNull(answers.shift(), "resposta");
    }
    if (path === "stock/materials") return [];
    return path === "stock/parts" ? partRows : chaleDetail;
  });
  await openChale(api as ReturnType<typeof partsApi>, ["stock.read", "stock.write"]);
  await reverse(move(/Quebra no corte/), "Contagem errada");
  expect(screen.getByText("Resultado pendente. Reenvie o estorno para consultar o mesmo pedido.")).toBeTruthy();
  await act(async () => click("Reenviar"));
  expect(screen.getByText("Estorno recusado. As peças já foram separadas para a OS-0012.")).toBeTruthy();
  expect(keys).toHaveLength(2);
  expect(keys[1]).toBe(keys[0]);
  expect(screen.queryByRole("button", { name: "Reenviar" })).toBeNull();
});

/** Revalidação R3C: o ajuste já dado a uma OS não se estorna, e a linha não oferece o "Estornar". */
test("o lançamento de peças que o servidor diz não se estornar fica sem Estornar", async () => {
  const given = { ...chaleEntry, id: "7a1d1f0e-0000-4000-8000-000000000005", kind: "gain", reason: "Ajuste dado" };
  const detail = { ...chaleDetail, history: { items: [chaleEntry, { ...given, reversible: false }], next: null } };
  await openChale(partsApi([], partRows, detail), ["stock.read", "stock.write", "admin.open"]);
  expect(within(move(/Ajuste dado/)).queryByRole("button")).toBeNull();
  expect(screen.getAllByRole("button", { name: "Estornar" })).toHaveLength(1);
});

/** Item 76: a tabela geral responde "quanto tem?" sem abrir item por item. */
test("a tabela de matéria-prima mostra o saldo de todos com a unidade, o negativo antes, e busca por código ou nome", async () => {
  const none = { physical: "0", reserved: "0", available: "0" };
  const items = [
    { ...material, reserved: "18.5", available: "81.5" },
    { ...material, id: "cola", code: "CO-1", name: "Cola branca", unitCode: "KG", ...none, opened: false },
    { ...material, id: "zero", code: "ZE-1", name: "Tinta contada", unitCode: "GL", ...none },
    {
      ...material,
      id: "fita",
      code: "FI-1",
      name: "Fita",
      unitCode: "RL",
      physical: "2",
      available: "-1",
      reserved: "3",
    },
  ];
  const api = vi.fn(async (path: string) => (path === "stock/materials" ? items : []));
  renderWithPlant(<StockPage />, { api, actions: ["stock.read"] });
  const table = within(await screen.findByRole("table", { name: "Saldos" }));
  expect(table.getAllByRole("columnheader").map((head) => head.textContent)).toEqual([
    "Material",
    "Físico",
    "Reservado",
    "Disponível",
  ]);
  expect(table.getAllByRole("button").map((button) => button.textContent)).toEqual([
    "Fita",
    "Placa MDF",
    "Cola branca",
    "Tinta contada",
  ]);
  expect(cellsOf("Placa MDF")).toEqual(["MDFPlaca MDF", "100 PL", "18,5 PL", "81,5 PL"]);
  // Sem inventário inicial não é zero; o zero contado continua zero.
  expect(cellsOf("Cola branca")).toEqual(["CO-1Cola branca", "Sem inventário inicial", "—", "—"]);
  expect(cellsOf("Tinta contada")).toEqual(["ZE-1Tinta contada", "0 GL", "0 GL", "0 GL"]);
  expect(screen.getByRole("cell", { name: "-1 RL" }).className).toBe("is-short");
  enter("Buscar por código ou nome", " co-1 ");
  expect(table.getAllByRole("button").map((button) => button.textContent)).toEqual(["Cola branca"]);
  enter("Buscar por código ou nome", "nada disso");
  expect(screen.getByText("Nenhum material com esse código ou nome.")).toBeTruthy();
});

test("o item do endereço que não está na lista deixa a tabela à vista", async () => {
  const api = vi.fn(async (path: string) => (path === "stock/materials" ? [material] : []));
  renderWithPlant(<StockPage materialId="sumiu" />, { api, actions: ["stock.read"] });
  expect(await screen.findByRole("table", { name: "Saldos" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Voltar à lista" })).toBeNull();
});

test("a falha da lista com um item no endereço oferece Tentar novamente e depois abre o item", async () => {
  let reads = 0;
  const api = vi.fn(async (path: string) => {
    if (path !== "stock/materials") return path.endsWith("/photo") ? { dataUrl: null } : balance;
    if (++reads === 1) throw Error("rede");
    return [material];
  });
  renderWithPlant(<StockPage materialId="mdf" />, { api, actions: ["stock.read"] });
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByRole("heading", { name: "Placa MDF" })).toBeTruthy();
});

/** Item 69: o inventário inicial do produto acabado saiu de Vendas e é lançado aqui. */
function productsApi(first: object, sent: { path: string; body: unknown }[]) {
  let product = { ...parents[0], opening: 0, physical: 0, reserved: 0, disputed: 0, available: 0, ...first };
  return vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") {
      sent.push({ path: path.replace(/[0-9a-f-]{36}$/, "uuid"), body });
      const { quantity } = body as { quantity: number };
      const free = quantity - product.reserved;
      product = { ...product, opening: quantity, physical: quantity, available: free, opened: true };
      return undefined;
    }
    if (path === "stock/products") return [product];
    if (path === "stock/products/quadro") return { ...product, intermediateProducts: [] };
    return path.endsWith("/photo") ? { dataUrl: null } : [];
  });
}
async function openProduct(first: object, actions: Action[]) {
  const sent: { path: string; body: unknown }[] = [];
  renderWithPlant(<StockPage />, { api: productsApi(first, sent), actions });
  fireEvent.click(screen.getByRole("tab", { name: "Produtos" }));
  await see("Quadro de rotina");
  await screen.findByRole("heading", { name: "Quadro de rotina" });
  await settled();
  return sent;
}

test("o produto sem inventário inicial o recebe no Estoque, uma vez, e o saldo muda na tela", async () => {
  const sent = await openProduct({ opened: false }, ["stock.read", "stock.write", "admin.open"]);
  expect(balances()).toEqual(["Físico Sem inventário inicial", "Reservado —", "Disponível —"]);
  enter("Saldo inicial (unidades)", "40");
  await act(async () => click("Registrar inventário inicial"));
  expect(sent).toEqual([{ path: "sales/products/quadro/opening/uuid", body: { quantity: 40 } }]);
  await waitFor(() =>
    expect(balances()).toEqual(["Físico 40 unidades", "Reservado 0 unidades", "Disponível 40 unidades"]),
  );
  expect(screen.queryByLabelText("Saldo inicial (unidades)")).toBeNull();
  await settled();
});

test("o administrador corrige o inventário inicial do produto, com motivo e sem ficar abaixo do já vendido", async () => {
  const sold = { opened: true, opening: 20, physical: 20, reserved: 12, available: 8 };
  const sent = await openProduct(sold, ["stock.read", "admin.open"]);
  fireEvent.click(screen.getByText("Corrigir inventário inicial"));
  enter("Saldo inicial correto (unidades)", "10");
  enter("Motivo da correção", "Contagem errada");
  await act(async () => click("Corrigir inventário"));
  expect(
    screen.getByText(/As vendas já comprometem 12 unidades: o saldo inicial correto é de no mínimo 12\./),
  ).toBeTruthy();
  expect(sent).toEqual([]);
  enter("Saldo inicial correto (unidades)", "15");
  await act(async () => click("Corrigir inventário"));
  expect(sent).toEqual([
    { path: "sales/products/quadro/opening/correction", body: { quantity: 15, reason: "Contagem errada" } },
  ]);
  await settled();
});

test("quem lança no estoque sem ser administrador vê o produto sem inventário inicial e não o lança", async () => {
  await openProduct({ opened: false }, ["stock.read", "stock.write"]);
  expect(balances()[0]).toBe("Físico Sem inventário inicial");
  expect(screen.queryByRole("button", { name: "Registrar inventário inicial" })).toBeNull();
  await settled();
});

test("quem só consulta o estoque não lança nem corrige o inventário inicial do produto", async () => {
  await openProduct({ opened: false }, ["stock.read"]);
  expect(screen.queryByRole("button", { name: "Registrar inventário inicial" })).toBeNull();
  expect(screen.queryByText("Corrigir inventário inicial")).toBeNull();
  await settled();
});
