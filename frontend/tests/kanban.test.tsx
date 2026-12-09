import React from "react";
import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { checkNotNull } from "./support/checkNotNull";

const plant = { id: "eduk", name: "Fábrica", groupName: "Grupo", sectors: [{ id: "corte", name: "Corte" }] };
const initial = {
  orderId: "vila",
  number: 1,
  productName: "Vila Natalina",
  version: 1,
  quantity: 150,
  pieces: [
    {
      pieceIndex: 0,
      name: "Casinha Branca",
      total: "300",
      steps: [
        { stepIndex: 0, name: "Corte Laser", available: "300", completed: "0" },
        { stepIndex: 1, name: "Limpeza", available: "0", completed: "0" },
      ],
    },
  ],
  materials: [
    { materialId: "branca", name: "Placa branca", unitCode: "PL", initial: "30", consumed: "0", remaining: "30" },
  ],
  reports: [],
};
const report = {
  requestId: "saved",
  pieceIndex: 0,
  stepIndex: 0,
  quantity: 60,
  actor: "Ana",
  occurredAt: "2026-11-27T13:00:00Z",
  consumption: { materialId: "branca", quantity: "12" },
};
const afterCut = {
  ...initial,
  materials: [{ ...initial.materials[0], consumed: "12", remaining: "18" }],
  reports: [report],
  pieces: [
    {
      ...initial.pieces[0],
      steps: [
        { ...initial.pieces[0].steps[0], available: "240", completed: "60" },
        { ...initial.pieces[0].steps[1], available: "60" },
      ],
    },
  ],
};
const board = "production-orders/kanban",
  execution = "production-orders/vila/execution?view=board";
type Handler = (path: string, method: string, body?: string) => unknown;
function portal(handler: Handler, actions = ["production.read", "production.report"], managed = false) {
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init: RequestInit) => {
      const result =
        url === "/api/me/context"
          ? { accountId: "ana", units: [{ ...plant, actions, managed }] }
          : url.endsWith("/team")
            ? []
            : await handler(
                url.replace("/api/units/eduk/", ""),
                checkNotNull(init.method, "método"),
                init.body as string,
              );
      return result instanceof Response ? result : new Response(JSON.stringify(result));
    }),
  );
  return render(<Workspace token={async () => "token"} logout={() => {}} />);
}
afterEach(() => {
  cleanup();
  sessionStorage.clear();
  vi.unstubAllGlobals();
});
const click = async (name: string | RegExp) => fireEvent.click(await screen.findByRole("button", { name }));
const change = async (label: string, value: string) =>
  fireEvent.change(await screen.findByLabelText(label), { target: { value } });
const cut = "OS-0001 · Casinha Branca · Corte Laser";

test("campos liberados da etapa aparecem no cartão e no detalhe do operador sem acesso às ordens", async () => {
  const step = {
    ...initial.pieces[0].steps[0],
    canReport: false,
    fields: [{ label: "Preço de referência · Loja", value: "R$ 55,90" }],
  };
  const projected = {
    ...initial,
    partial: true,
    materials: [],
    pieces: [{ ...initial.pieces[0], includesLastStep: false, steps: [step] }],
  };
  portal((path) => (path === board ? [projected] : projected), ["board.open", "board.report"], true);
  const card = await screen.findByRole("button", { name: cut });
  expect(card.textContent).toContain("R$ 55,90");
  fireEvent.click(card);
  expect(await screen.findByText("Preço de referência · Loja", { exact: true })).toBeTruthy();
  expect(screen.getByText("R$ 55,90", { exact: true })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Abrir OS" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Registrar apontamento" })).toBeNull();
  expect(screen.queryByRole("heading", { name: "Materiais da ordem" })).toBeNull();
});

test.each([
  { target: "peça", pieces: [] },
  { target: "etapa", pieces: [{ ...initial.pieces[0], steps: [] }] },
])("a perda de acesso à $target entre a lista e o detalhe permite voltar ao quadro", async ({ pieces }) => {
  portal((path) => (path === board ? [initial] : { ...initial, pieces }));
  await click("Kanban");
  await click(cut);
  expect(await screen.findByText("Esta etapa não está disponível.")).toBeTruthy();
  await click("Voltar ao Kanban");
  expect(await screen.findByRole("button", { name: cut })).toBeTruthy();
});

/** Composição, 7.3: a sobra sai a menos que a baixa automática; o formulário envia o ajuste negativo. */
test("UI-KAN ajuste de sobra envia a quantidade negativa", async () => {
  let sent: unknown;
  const automatic = { ...initial, materials: [{ ...initial.materials[0], automatic: "0", adjusted: "0" }] };
  portal((path, method, body) => {
    if (path === board) return [automatic];
    if (path === execution) return automatic;
    sent = JSON.parse(checkNotNull(body, "corpo do apontamento")).consumption;
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await change("Ajuste de material (sobra ou perda)", "branca");
  expect((await screen.findByLabelText("Tipo do ajuste")) as HTMLSelectElement).toHaveProperty("value", "perda");
  await change("Tipo do ajuste", "sobra");
  await change("Quantidade do ajuste", "1,5");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual({ materialId: "branca", quantity: "-1.5" });
});

/**
 * Correção 1 da Fase 7: a OS antiga, sem baixa automática, não oferece a sobra, que o servidor sempre recusa.
 * Revisão final do PR #44: nela o operador informa o consumo, com os textos de antes e só o material ainda reservado.
 */
test("UI-KAN OS antiga sem baixa automática não oferece a sobra", async () => {
  const spent = { ...initial.materials[0], materialId: "tinta", name: "Tinta gasta", remaining: "0" };
  const old = { ...initial, materials: [...initial.materials, spent] };
  portal((path) => (path === board ? [old] : old));
  await click("Kanban");
  await click(cut);
  const select = await screen.findByRole("combobox", { name: "Material consumido" });
  expect(within(select).getByRole("option", { name: "Sem consumo de material" })).toBeTruthy();
  expect(within(select).queryByRole("option", { name: "Tinta gasta" })).toBeNull();
  await change("Material consumido", "branca");
  expect(await screen.findByLabelText("Quantidade consumida")).toBeTruthy();
  expect(screen.queryByLabelText("Tipo do ajuste")).toBeNull();
});

/**
 * Decisão A do merge do #44 no #45: na OS antiga com material de etapa, só ele tem baixa automática e recebe ajuste; a placa
 * e os itens diretos seguem com o consumo informado.
 */
test("UI-KAN OS antiga com material de etapa ajusta a tinta e informa a placa", async () => {
  let sent: unknown;
  const paint = { ...initial.materials[0], materialId: "tinta", name: "Tinta", automatic: "0", adjusted: "0" };
  const mixed = { ...initial, materials: [...initial.materials, paint] };
  portal((path, method, body) => {
    if (path === board) return [mixed];
    if (path === execution) return mixed;
    sent = JSON.parse(checkNotNull(body, "corpo do apontamento")).consumption;
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  const select = await screen.findByRole("combobox", { name: "Material consumido ou ajuste" });
  expect(within(select).getByRole("option", { name: "Sem consumo nem ajuste de material" })).toBeTruthy();
  await change("Material consumido ou ajuste", "branca");
  expect(await screen.findByLabelText("Quantidade consumida")).toBeTruthy();
  expect(screen.queryByLabelText("Tipo do ajuste")).toBeNull();
  await change("Material consumido ou ajuste", "tinta");
  await change("Tipo do ajuste", "sobra");
  await change("Quantidade do ajuste", "0,5");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual({ materialId: "tinta", quantity: "-0.5" });
});

test("UI-KAN corte da Casinha Branca consome 12 placas e libera peças para limpeza", async () => {
  let saved = false;
  portal((path, method, body) => {
    if (path === board) return [saved ? afterCut : initial];
    if (path === execution) return saved ? afterCut : initial;
    expect(method).toBe("PUT");
    expect(path).toMatch(/^production-orders\/vila\/reports\//);
    expect(JSON.parse(checkNotNull(body, "corpo do apontamento"))).toEqual({
      pieceIndex: 0,
      stepIndex: 0,
      quantity: 60,
      consumption: { materialId: "branca", quantity: "12" },
    });
    saved = true;
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await change("Material consumido", "branca");
  await change("Quantidade consumida", "12");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  const materials = screen.getByRole("region", { name: "Materiais da etapa" });
  expect(within(materials).getByText("12 PL")).toBeTruthy();
  expect(within(materials).getByText("18 PL")).toBeTruthy();
  expect(screen.getByText("Ana")).toBeTruthy();
  await click("Voltar ao Kanban");
  await click("OS-0001 · Casinha Branca · Limpeza");
  expect(await screen.findByRole("heading", { name: "Limpeza" })).toBeTruthy();
});

test("uma confirmação perdida pode ser recuperada após recarregar e reenviar a mesma chave", async () => {
  const attempts: string[] = [];
  const handler: Handler = (path, method, body) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    expect(method).toBe("PUT");
    attempts.push(path + body);
    if (attempts.length === 1) throw Error("rede");
    return afterCut;
  };
  const first = portal(handler);
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await click("Registrar apontamento");
  await screen.findByRole("button", { name: "Reenviar apontamento" });
  first.unmount();
  portal(handler);
  await click("Kanban");
  await click("Retomar apontamento");
  await click("Reenviar apontamento");
  await screen.findByText("Apontamento registrado.");
  expect(attempts).toHaveLength(2);
  expect(attempts[1]).toEqual(attempts[0]);
  expect(sessionStorage).toHaveLength(0);
});

test("consulta permite filtrar o quadro e abrir o histórico das peças concluídas", async () => {
  const done = {
    ...afterCut,
    pieces: [
      {
        ...initial.pieces[0],
        steps: [
          { ...initial.pieces[0].steps[0], available: "0", completed: "300" },
          { ...initial.pieces[0].steps[1], available: "0", completed: "300" },
        ],
      },
    ],
  };
  portal((path) => (path === board ? [done] : done), ["production.read"]);
  await click("Kanban");
  await change("Filtrar por OS", "vila");
  await change("Filtrar por etapa", "Limpeza");
  expect(screen.queryByRole("region", { name: "Corte Laser" })).toBeNull();
  await change("Filtrar por etapa", "");
  await click("OS-0001 · Casinha Branca · Concluído");
  await screen.findByRole("region", { name: "Materiais da etapa" });
  expect(screen.queryByRole("button", { name: "Registrar apontamento" })).toBeNull();
  await click("Voltar ao Kanban");
  await screen.findByRole("region", { name: "Concluído" });
});

test("o cartão do produto mostra o nome do produto", async () => {
  const kit = {
    pieceIndex: 1,
    name: "Vila Natalina",
    total: "150",
    product: true,
    steps: [{ stepIndex: 0, name: "Limpeza", available: "40", completed: "0" }],
  };
  const routed = { ...initial, pieces: [...initial.pieces, kit] };
  portal((path) => (path === board ? [routed] : routed), ["production.read"]);
  await click("Kanban");
  const lane = await screen.findByRole("region", { name: "Limpeza (produto)" });
  const card = within(lane).getByRole("button", { name: "OS-0001 · Vila Natalina · Limpeza (produto)" });
  expect(card.querySelector(".card-product")).toBeNull();
  expect(screen.getByRole("region", { name: "Limpeza" })).toBeTruthy();
  await change("Filtrar por etapa", "#product:Limpeza");
  expect(screen.queryByRole("region", { name: "Limpeza" })).toBeNull();
  fireEvent.click(card);
  expect(await screen.findByText("Kits no lote")).toBeTruthy();
  expect(screen.getByText("150 kits")).toBeTruthy();
});

test("o apontamento mostra tempo, material previsto e informativos da etapa", async () => {
  const parameters = [
    { kind: "time", name: "Tempo da etapa", minutes: 0.5 },
    { kind: "material", name: "Placa do corte", materialId: "branca", quantity: 0.2 },
    { kind: "info", name: "Cor", text: "Branca" },
  ];
  const step = { ...initial.pieces[0].steps[0], available: "60", parameters };
  const work = { ...initial, pieces: [{ ...initial.pieces[0], steps: [step, initial.pieces[0].steps[1]] }] };
  portal((path) => (path === board ? [work] : work));
  await click("Kanban");
  await click(cut);
  const totals = (await screen.findByText("Tempo da etapa")).closest("dl");
  const read = (label: string) =>
    checkNotNull(within(checkNotNull(totals, "totais")).getByText(label).nextSibling, label);
  expect(read("Tempo da etapa").textContent).toBe("15 min");
  expect(read("Placa do corte").textContent).toBe("Placa branca · 6 PL");
  expect(read("Cor").textContent).toBe("Branca");
});

test("ausência de ordem liberada e falha da consulta permitem atualizar o quadro", async () => {
  let reads = 0;
  portal(() => (++reads === 1 ? new Response("", { status: 503 }) : []));
  await click("Kanban");
  await click("Tentar novamente");
  await screen.findByText("Nenhuma OS liberada nesta unidade.");
  await click("Atualizar quadro");
  await screen.findByText("Nenhuma OS liberada nesta unidade.");
  expect(reads).toBe(3);
});

test("valida quantidade e consumo, atualiza saldos recusados e registra uma etapa sem material", async () => {
  let put = 0,
    reads = 0;
  const noMaterial = { ...initial, materials: [], reports: [{ ...report, consumption: null }] };
  portal((path, method) => {
    if (path === board) return [initial];
    if (path === execution) {
      reads++;
      if (reads === 1) return new Response("", { status: 503 });
      return reads === 2 ? initial : noMaterial;
    }
    expect(method).toBe("PUT");
    return ++put === 1 ? new Response("", { status: 409 }) : noMaterial;
  });
  await click("Kanban");
  await click(cut);
  await click("Tentar novamente");
  const form = checkNotNull(
    (await screen.findByRole("button", { name: "Registrar apontamento" })).closest("form"),
    "formulário",
  );
  await change("Peças concluídas", "301");
  fireEvent.submit(form);
  expect((await screen.findByRole("alert")).textContent).toMatch(/inteira/);
  await change("Peças concluídas", "1");
  await change("Material consumido", "branca");
  await change("Quantidade consumida", "0");
  fireEvent.submit(form);
  expect((await screen.findByRole("alert")).textContent).toMatch(/consumo positivo/);
  await change("Quantidade consumida", "0,0000007");
  fireEvent.submit(form);
  expect(put).toBe(0);
  // ADR 0016: o consumo digitado tem no máximo duas casas, com a recusa do servidor.
  await change("Quantidade consumida", "1,125");
  fireEvent.submit(form);
  expect((await screen.findByRole("alert")).textContent).toBe("Informe no máximo 2 casas decimais");
  expect(put).toBe(0);
  await change("Quantidade consumida", "1,25");
  await click("Registrar apontamento");
  expect((await screen.findByRole("alert")).textContent).toMatch(/recusado/i);
  expect(sessionStorage).toHaveLength(0);
  await screen.findByText("Esta ficha não exige reserva de material.");
  expect(screen.queryByRole("combobox", { name: "Material consumido" })).toBeNull();
  await change("Peças concluídas", "1");
  await click("Registrar apontamento");
  await screen.findByText("Apontamento registrado.");
});

test("ligação entre OS e quadro preserva a seleção e mostra as reservas após consumo", async () => {
  const order = {
    id: initial.orderId,
    number: 1,
    productCode: "VL",
    productName: initial.productName,
    status: "released",
    quantity: 150,
    version: 1,
    createdAt: report.occurredAt,
    releasedAt: report.occurredAt,
    pieces: [{ name: "Casinha Branca", perKit: 2, steps: [{ name: "Corte Laser" }, { name: "Limpeza" }] }],
    materials: [{ ...initial.materials[0], perKit: "0.2", required: "30" }],
  };
  let reads = 0;
  portal((path) => {
    if (path === board) return [afterCut, { ...initial, orderId: "other", number: 2 }];
    if (path.endsWith("/finished-receipts")) return { received: 0, lost: 0, remaining: order.quantity, stock: 0 };
    if (path === "production-orders") return { items: [order], next: null };
    if (path === execution || path === "production-orders/vila/execution")
      return ++reads === 1 ? new Response("", { status: 503 }) : afterCut;
    return order;
  });
  await click("Ordens de produção");
  await click(/OS-0001/);
  await click("Tentar novamente");
  await screen.findByRole("heading", { name: "Em andamento" });
  expect(screen.getByText("Liberada", { exact: true })).toBeTruthy();
  expect(screen.getByText("18 PL", { exact: true })).toBeTruthy();
  await click("Acompanhar etapas");
  expect(await screen.findByRole("button", { name: cut })).toBeTruthy();
  expect(screen.queryByRole("button", { name: /OS-0002/ })).toBeNull();
  await click(cut);
  await click("Abrir OS");
  expect(await screen.findByRole("heading", { name: "Vila Natalina" })).toBeTruthy();
});

test("bloqueia clique duplo e conserva um apontamento posterior no armazenamento", async () => {
  let finish!: (result: unknown) => void;
  let calls = 0;
  portal((path, method) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    expect(method).toBe("PUT");
    calls++;
    return new Promise((resolve) => {
      finish = resolve;
    });
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "2");
  const form = checkNotNull(
    screen.getByRole("button", { name: "Registrar apontamento" }).closest("form"),
    "formulário",
  );
  await act(async () => {
    fireEvent.submit(form);
    fireEvent.submit(form);
  });
  expect(calls).toBe(1);
  const key = checkNotNull(sessionStorage.key(0), "intenção guardada");
  sessionStorage.setItem(key, JSON.stringify({ requestId: "outra" }));
  await act(async () => finish(initial));
  expect(sessionStorage.getItem(key)).toContain("outra");
});

test("duas peças no mesmo corte compartilham a coluna e um envio pendente identifica a etapa original", async () => {
  const second = { ...initial.pieces[0], pieceIndex: 1, name: "Moinho Branco" };
  const twoPieces = { ...initial, pieces: [initial.pieces[0], second] };
  portal((path, method) => {
    if (path === board) return [twoPieces];
    if (path === execution) return twoPieces;
    expect(method).toBe("PUT");
    throw Error("rede");
  });
  await click("Kanban");
  const col = await screen.findByRole("region", { name: "Corte Laser" });
  expect(within(col).getAllByRole("button")).toHaveLength(2);
  await click(cut);
  await change("Peças concluídas", "3");
  await click("Registrar apontamento");
  await screen.findByRole("button", { name: "Reenviar apontamento" });
  await click("Voltar ao Kanban");
  await click("OS-0001 · Moinho Branco · Corte Laser");
  expect(screen.queryByRole("button", { name: "Registrar apontamento" })).toBeNull();
  await click("Retomar apontamento");
  await screen.findByRole("heading", { name: "Casinha Branca" });
  expect(await screen.findByRole("button", { name: "Reenviar apontamento" })).toBeTruthy();
});

test("apontamento registra só a perda da etapa e mostra as perdas no histórico", async () => {
  let saved = false;
  const lostReport = { ...report, requestId: "loss", quantity: 0, lost: 4, consumption: null };
  const afterLoss = {
    ...initial,
    reports: [lostReport],
    pieces: [
      {
        ...initial.pieces[0],
        steps: [{ ...initial.pieces[0].steps[0], available: "296", lost: "4" }, initial.pieces[0].steps[1]],
      },
    ],
  };
  portal((path, method, body) => {
    if (path === board) return [saved ? afterLoss : initial];
    if (path === execution) return saved ? afterLoss : initial;
    expect(JSON.parse(checkNotNull(body, "corpo do apontamento"))).toEqual({
      pieceIndex: 0,
      stepIndex: 0,
      quantity: 0,
      consumption: null,
      lost: 4,
    });
    saved = true;
    return afterLoss;
  });
  await click("Kanban");
  await click(cut);
  const form = checkNotNull(
    (await screen.findByRole("button", { name: "Registrar apontamento" })).closest("form"),
    "formulário",
  );
  fireEvent.submit(form);
  expect((await screen.findByRole("alert")).textContent).toMatch(/concluídas ou perdidas/);
  await change("Peças perdidas", "4");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(screen.getByText(/0 peças · 4 perdidas/)).toBeTruthy();
});

test("quem administra os acessos consulta o histórico de apontamentos com pessoa e perdas", async () => {
  const entry = {
    orderId: "vila",
    number: 1,
    piece: "Casinha Branca",
    stage: "Corte Laser",
    quantity: 58,
    lost: 2,
    consumption: null,
    actor: "Ana",
    occurredAt: "2026-11-27T13:00:00Z",
  };
  portal(
    (path) => (path === "production-orders/reports" ? [entry] : [initial]),
    ["production.read", "access.operations"],
  );
  await click("Kanban");
  const history = await screen.findByText("Histórico de apontamentos");
  fireEvent.click(history);
  const row = await screen.findByRole("row", { name: /Ana OS-0001 Casinha Branca Corte Laser 58 2/ });
  expect(row).toBeTruthy();
});

test("o histórico de apontamentos fica oculto para quem só aponta", async () => {
  portal(() => [initial]);
  await click("Kanban");
  await screen.findByRole("region", { name: "Corte Laser" });
  expect(screen.queryByText("Histórico de apontamentos")).toBeNull();
});
