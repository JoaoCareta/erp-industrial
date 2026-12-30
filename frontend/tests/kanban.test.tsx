import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import React from "react";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { checkNotNull } from "./support/checkNotNull";
import { idleStage, materialRow, orderListPath, receiptTotals } from "./support/production";

const plant = { id: "eduk", name: "Fábrica", groupName: "Grupo", sectors: [{ id: "corte", name: "Corte" }] };
/** Economia: o previsto do disponível inteiro, que a tela reparte pelas peças apontadas (60 peças, 12 placas). */
const plates = { materialId: "branca", name: "Placa branca", unitCode: "PL", quantity: "60" };
/** Início e fim da tarefa: o início às 08:12 na fábrica (fuso padrão, America/Sao_Paulo); a tela é vista às 09:37. */
const startedAt = "2026-12-17T11:12:00Z";
const seenAt = new Date("2026-12-17T12:37:00Z");
/** A própria conta iniciou o corte: o apontamento mede o tempo e não pede quanto levou. */
const mine = { since: startedAt, mine: true, id: "inicio-ana" };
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
        {
          stepIndex: 0,
          name: "Corte Laser",
          ...idleStage,
          available: "300",
          completed: "0",
          planned: [plates],
          starts: [mine],
        },
        { stepIndex: 1, name: "Limpeza", ...idleStage, available: "0", completed: "0" },
      ],
    },
  ],
  materials: [
    { materialId: "branca", name: "Placa branca", unitCode: "PL", initial: "30", consumed: "0", remaining: "30" },
  ],
  reports: [],
};
/** O corte com outros inícios abertos (nenhum, sem [starts]). */
const startedBy = (starts?: object[]) => ({
  ...initial,
  pieces: [{ ...initial.pieces[0], steps: [{ ...initial.pieces[0].steps[0], starts }, initial.pieces[0].steps[1]] }],
});
const unstarted = startedBy();
const report = {
  requestId: "saved",
  pieceIndex: 0,
  stepIndex: 0,
  quantity: 60,
  lost: 0,
  actor: "Ana",
  occurredAt: "2026-11-27T13:00:00Z",
  consumption: [{ materialId: "branca", quantity: "12" }],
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
/** O previsto exato do servidor; por padrão indisponível, e a tela fica com o estimado. */
const offline = () => new Response("", { status: 503 });
let exact: (path: string) => unknown = offline;
function portal(handler: Handler, actions = ["production.read", "production.report"], managed = false) {
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init: RequestInit) => {
      const result =
        url === "/api/me/context"
          ? { accountId: "ana", units: [{ ...plant, actions, managed }] }
          : url.endsWith("/team")
            ? []
            : url.includes("/planned-materials?")
              ? exact(url.replace("/api/units/eduk/", ""))
              : await handler(
                  orderListPath(url.replace("/api/units/eduk/", "")),
                  checkNotNull(init.method, "método"),
                  init.body as string,
                );
      return result instanceof Response ? result : new Response(JSON.stringify(result));
    }),
  );
  return render(<Workspace token={async () => "token"} logout={() => {}} />);
}
afterEach(() => {
  vi.useRealTimers();
  exact = offline;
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
  // Terceiro dia, T2-16: a versão da ficha com a grafia da Engenharia e do Planejamento.
  expect(screen.getByText("Ficha técnica V1")).toBeTruthy();
  expect(screen.getByText("R$ 55,90", { exact: true })).toBeTruthy();
  // Dia na fábrica, A2-21: o preço e as comissões são da OS, num bloco próprio, e não entram na lista dos parâmetros da etapa.
  const values = screen.getByRole("region", { name: "Valores da OS" });
  expect(within(values).getByText("R$ 55,90", { exact: true })).toBeTruthy();
  const stage = screen.getByRole("region", { name: "Etapa da peça" });
  expect(
    within(checkNotNull(stage.querySelector<HTMLElement>(".work-totals"), "totais")).queryByText("R$ 55,90"),
  ).toBeNull();
  expect(screen.queryByRole("button", { name: "Abrir OS" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Registrar apontamento" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Iniciar etapa" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Cancelar início" })).toBeNull();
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

const sentConsumption = (body?: string) => JSON.parse(checkNotNull(body, "corpo do apontamento")).consumption;
const plateField = "Consumo real de Placa branca";
/** A recusa das 601 peças no corte de 300 (o lote da peça), antes de enviar (dia na fábrica, A2-17). */
const overLot = "Você informou 601 peças, mas só há 300 nesta etapa (e até mais 300 de excedente, o lote da peça).";

/** Economia: a tela preenche o previsto do servidor pelas peças apontadas; o operador corrige e envia o real. */
test("o apontamento já traz os materiais da etapa com o previsto e envia o real corrigido", async () => {
  let sent: unknown;
  portal((path, method, body) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    sent = sentConsumption(body);
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  const field = (await screen.findByLabelText(plateField)) as HTMLInputElement;
  expect(field.value).toBe("0");
  await change("Peças concluídas", "50");
  await change("Peças perdidas", "10");
  expect(field.value).toBe("12");
  expect(screen.getByText("Previsto 12 PL (estimado)")).toBeTruthy();
  await change(plateField, "11,5");
  await change("Peças concluídas", "40");
  expect(field.value).toBe("11,5");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual([{ materialId: "branca", quantity: "11.5" }]);
});

/** Só quem vê a OS inteira conhece os outros materiais dela; o zerado vai como zero. */
test("incluir outro material da OS só aparece para quem vê a OS inteira", async () => {
  let sent: unknown;
  const glue = { ...initial.materials[0], materialId: "cola", name: "Cola", unitCode: "G" };
  const whole = { ...initial, materials: [...initial.materials, glue] };
  portal((path, method, body) => {
    if (path === board) return [whole];
    if (path === execution) return whole;
    sent = sentConsumption(body);
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  const include = await screen.findByRole("combobox", { name: "Incluir material da OS" });
  expect(within(include).queryByRole("option", { name: "Placa branca" })).toBeNull();
  await change("Incluir material da OS", "cola");
  expect(screen.queryByRole("combobox", { name: "Incluir material da OS" })).toBeNull();
  await change("Peças concluídas", "60");
  await change(plateField, "0");
  await change("Consumo real de Cola", "250");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual([
    { materialId: "branca", quantity: "0" },
    { materialId: "cola", quantity: "250" },
  ]);
  cleanup();
  const partial = { ...initial, partial: true, materials: [] };
  portal((path) => (path === board ? [partial] : partial), ["board.open", "board.report"], true);
  await click(cut);
  expect(await screen.findByLabelText(plateField)).toBeTruthy();
  expect(screen.queryByRole("combobox", { name: "Incluir material da OS" })).toBeNull();
});

/**
 * Dia na fábrica, A2-16: o consumo real acima do dobro do previsto pede confirmação antes de gravar, sem bloquear. 60 peças
 * preveem 12 PL: 24 (o dobro) vai direto; 25 pergunta, nada sai até confirmar, e mudar um campo desfaz a pergunta.
 */
test("o consumo real acima do dobro do previsto pede confirmação antes de gravar", async () => {
  const sent: unknown[] = [];
  portal((path, method, body) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    sent.push(sentConsumption(body));
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await change(plateField, "25");
  await click("Registrar apontamento");
  const question = "25 PL de Placa branca é mais que o dobro do previsto, 12 PL. Confirma?";
  expect((await screen.findByRole("alert")).textContent).toBe(question);
  expect(sent).toEqual([]);
  await change(plateField, "26");
  expect(screen.queryByRole("alert")).toBeNull();
  expect(screen.getByRole("button", { name: "Registrar apontamento" })).toBeTruthy();
  await click("Registrar apontamento");
  await click("Confirmar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual([[{ materialId: "branca", quantity: "26" }]]);
});

test("o consumo real no dobro do previsto vai sem pergunta", async () => {
  const sent: unknown[] = [];
  portal((path, method, body) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    sent.push(sentConsumption(body));
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await change(plateField, "24");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual([[{ materialId: "branca", quantity: "24" }]]);
});

/** O previsto que o operador não alterou não vai: o servidor baixa o seu previsto exato, sem excesso nem economia. */
test("apontar sem mexer envia lista vazia", async () => {
  let sent: unknown;
  portal((path, method, body) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    sent = sentConsumption(body);
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  expect(((await screen.findByLabelText(plateField)) as HTMLInputElement).value).toBe("12");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual([]);
});

/** Economia: com o servidor à vista, a tela mostra o previsto exato da baixa automática, uma consulta por pausa na digitação. */
test("o previsto exato do servidor substitui o estimado", async () => {
  const asked: string[] = [];
  exact = (path) => {
    asked.push(path);
    return [{ ...plates, quantity: "2" }];
  };
  portal((path) => (path === board ? [initial] : initial));
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "5");
  await change("Peças concluídas", "50");
  await change("Peças perdidas", "10");
  expect(screen.getByText("Previsto 12 PL (estimado)")).toBeTruthy();
  expect(await screen.findByText("Previsto 2 PL")).toBeTruthy();
  expect(((await screen.findByLabelText(plateField)) as HTMLInputElement).value).toBe("2");
  expect(asked).toEqual(["production-orders/vila/planned-materials?pieceIndex=0&stepIndex=0&quantity=50&lost=10"]);
});

/**
 * A reserva não limita o apontamento: o que passa dela sai do livre ou deixa o estoque negativo, com alerta no painel. 45 é
 * mais que o dobro das 12 previstas: a tela pergunta antes (A2-16), e confirmado vai.
 */
test("consumo acima do reservado é enviado e confirmado como qualquer apontamento", async () => {
  let sent: unknown;
  portal((path, method, body) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    sent = sentConsumption(body);
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await change(plateField, "45");
  await click("Registrar apontamento");
  await click("Confirmar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual([{ materialId: "branca", quantity: "45" }]);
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
      consumption: [],
    });
    saved = true;
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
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

test("de volta ao quadro, as peças apontadas viajam para a etapa seguinte uma vez só, e a contagem mostra a mudança", async () => {
  const animate = vi.fn(() => ({ finished: new Promise(() => {}) }));
  vi.stubGlobal("matchMedia", () => ({ matches: true }));
  vi.spyOn(Element.prototype, "getBoundingClientRect").mockReturnValue(new DOMRect(0, 0, 100, 40));
  Object.assign(Element.prototype, { animate });
  Object.assign(Range.prototype, { getBoundingClientRect: () => new DOMRect() });
  let saved = false;
  portal((path, method) => {
    saved ||= method === "PUT";
    if (path === board) return [saved ? afterCut : initial];
    return saved ? afterCut : initial;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await click("Registrar apontamento");
  await screen.findByText("Apontamento registrado.");
  await click("Voltar ao Kanban");
  await waitFor(() => expect(document.querySelectorAll(".travelling")).toHaveLength(1));
  expect(document.querySelector<HTMLElement>(".travelling")?.dataset.card).toBe("vila/0/1/step");
  const left = within(screen.getByRole("button", { name: cut })).getByText("240 para fazer");
  expect(left.dataset.before).toBe("300 para fazer");
  await click(cut);
  await click("Voltar ao Kanban");
  expect(document.querySelectorAll(".travelling")).toHaveLength(1);
  document.querySelector(".travelling")?.remove();
  Reflect.deleteProperty(Element.prototype, "animate");
  Reflect.deleteProperty(Range.prototype, "getBoundingClientRect");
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
    steps: [{ stepIndex: 0, name: "Limpeza", ...idleStage, available: "40", completed: "0" }],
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
  expect(await screen.findByText("Unidades no lote")).toBeTruthy();
  expect(screen.getByText("150 unidades")).toBeTruthy();
});

test("o apontamento mostra tempo, material previsto, informativos e números da etapa", async () => {
  const parameters = [
    { kind: "time", name: "Tempo da etapa", minutes: 0.5 },
    { kind: "material", name: "Placa do corte", materialId: "branca", quantity: 0.2 },
    { kind: "info", name: "Cor", text: "Branca" },
    { kind: "number", name: "Demãos", value: 2 },
    { kind: "number", name: "Furos" },
  ];
  const step = { ...initial.pieces[0].steps[0], available: "60", parameters };
  const work = { ...initial, pieces: [{ ...initial.pieces[0], steps: [step, initial.pieces[0].steps[1]] }] };
  portal((path) => (path === board ? [work] : work));
  await click("Kanban");
  await click(cut);
  const totals = (await screen.findByText("Tempo da etapa")).closest("dl");
  const read = (label: string) =>
    checkNotNull(within(checkNotNull(totals, "totais")).getByText(label).nextSibling, label);
  // Dia na fábrica, A2-19: o total do cartão diz que é o previsto e, ao lado, o tempo por peça.
  expect(read("Tempo da etapa").textContent).toBe("15 min previstos (0,25 min por peça)");
  expect(read("Placa do corte").textContent).toBe("Placa branca · 6 PL");
  expect(read("Cor").textContent).toBe("Branca");
  expect(read("Demãos").textContent).toBe("2");
  expect(read("Furos").textContent).toBe("0");
});

test("o tempo a cada N peças aparece no cartão já dividido, o previsto com duas casas e o por peça", async () => {
  const parameters = [{ kind: "time", name: "Tempo de corte", minutes: 114, every: 98 }];
  const step = { ...initial.pieces[0].steps[0], available: "6", parameters };
  const piece = { ...initial.pieces[0], total: "300", steps: [step, initial.pieces[0].steps[1]] };
  const work = { ...initial, quantity: 150, pieces: [piece] };
  portal((path) => (path === board ? [work] : work));
  await click("Kanban");
  await click(cut);
  const time = (await screen.findByText("Tempo de corte")).nextSibling;
  expect(time?.textContent).toBe("3,49 min previstos (0,5816 min por peça)");
});

/**
 * Dia na fábrica, A2-19: o nome do parâmetro de tempo do setor traz "(min por peça)"; a tela tira o parêntese e diz o previsto
 * do cartão e o por kit, sem contradizer o rótulo. Na visão do setor, sem os materiais da OS, a unidade do material vem do
 * previsto da etapa: "Cola · 0,95 L", e não "0,95" solto.
 */
test("a etapa do produto na visão do setor diz o tempo previsto e o por kit, e o material com a unidade", async () => {
  const parameters = [
    { kind: "time", name: "Tempo (min por peça)", minutes: 12 },
    { kind: "material", name: "Cola", materialId: "cola", quantity: 0.05 },
  ];
  const planned = [{ materialId: "cola", name: "Cola branca", unitCode: "L", quantity: "0.95" }];
  const kit = {
    pieceIndex: 1,
    name: "Casinha Branca",
    total: "20",
    product: true,
    steps: [{ stepIndex: 0, name: "Montagem", ...idleStage, available: "19", completed: "0", parameters, planned }],
  };
  const work = { ...initial, quantity: 20, partial: true, materials: [], pieces: [kit] };
  portal((path) => (path === board ? [work] : work), ["board.open", "board.report"], true);
  await click("OS-0001 · Casinha Branca · Montagem (produto)");
  const totals = checkNotNull((await screen.findByText("Tempo")).closest("dl"), "totais");
  const read = (label: string) => checkNotNull(within(totals).getByText(label).nextSibling, label);
  expect(read("Tempo").textContent).toBe("228 min previstos (12 min por unidade)");
  expect(read("Cola").textContent).toBe("Cola branca · 0,95 L");
  expect(within(totals).queryByText(/min por peça/)).toBeNull();
});

/** Dia na fábrica, A2-22: o roteiro do produto conta kits no formulário e nos apontamentos da etapa. */
test("a etapa do produto pede e mostra kits, não peças", async () => {
  const kit = {
    pieceIndex: 1,
    name: "Casinha Branca",
    total: "20",
    product: true,
    steps: [{ stepIndex: 0, name: "Montagem", ...idleStage, available: "10", completed: "10", parameters: [] }],
  };
  const done = { ...report, requestId: "kits", pieceIndex: 1, quantity: 9, lost: 1, consumption: [] };
  const work = { ...initial, quantity: 20, pieces: [initial.pieces[0], kit], reports: [done] };
  portal((path) => (path === board ? [work] : work), ["production.read", "production.report", "production.correct"]);
  await click("Kanban");
  await click("OS-0001 · Casinha Branca · Montagem (produto)");
  expect(await screen.findByLabelText("Unidades concluídas")).toBeTruthy();
  expect(screen.getByLabelText("Unidades perdidas")).toBeTruthy();
  expect(screen.queryByLabelText("Peças concluídas")).toBeNull();
  const history = screen.getByRole("region", { name: "Apontamentos da etapa" });
  expect(within(history).getByText("9 unidades · 1 perdida")).toBeTruthy();
  // Terceiro dia, Q2-04: o aviso do estorno também conta kits, e sem material baixado não cita o consumo.
  await click("Estornar");
  expect(screen.getByText("O estorno devolve 10 unidades à etapa.")).toBeTruthy();
});

test("ausência de ordem liberada e falha da consulta permitem atualizar o quadro", async () => {
  let reads = 0;
  portal(() => (++reads === 1 ? new Response("", { status: 503 }) : []));
  await click("Tentar novamente");
  await screen.findByText("Nenhuma OS liberada nesta unidade.");
  expect(screen.getByText(/^Atualizado às \d{2}:\d{2}$/)).toBeTruthy();
  await click("Atualizar");
  // Reler não apaga o quadro: ele fica à vista até a leitura nova chegar.
  expect(screen.getByText("Nenhuma OS liberada nesta unidade.")).toBeTruthy();
  await waitFor(() => expect(reads).toBe(3));
});

test("a falha do quadro diz qual parte não veio", async () => {
  portal(() => new Response("", { status: 503 }));
  expect(await screen.findByText("Não foi possível carregar o quadro de produção.")).toBeTruthy();
  expect(screen.queryByText(/^Atualizado às/)).toBeNull();
});

test("valida quantidade e consumo, atualiza saldos recusados e registra uma etapa sem material", async () => {
  let put = 0,
    reads = 0;
  const noMaterial = {
    ...initial,
    materials: [],
    reports: [{ ...report, consumption: [] }],
    pieces: [{ ...initial.pieces[0], steps: [{ ...initial.pieces[0].steps[0], planned: undefined }] }],
  };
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
  const send = await screen.findByRole("button", { name: "Registrar apontamento" });
  await change("Peças concluídas", "601");
  fireEvent.click(send);
  expect((await screen.findByRole("alert")).textContent).toBe(overLot);
  await change("Peças concluídas", "1");
  await change(plateField, "");
  fireEvent.click(send);
  expect((await screen.findByRole("alert")).textContent).toMatch(/consumo real de cada material/);
  // Varredura V22 (ADR 0016): o campo corta o sinal e a 3ª casa enquanto se digita, e o ponto vira vírgula.
  const plate = screen.getByLabelText<HTMLInputElement>(plateField);
  await change(plateField, "-1");
  expect(plate.value).toBe("1");
  await change(plateField, "1,125");
  expect(plate.value).toBe("1,12");
  await change(plateField, "0.5");
  expect(plate.value).toBe("0,5");
  expect(put).toBe(0);
  await change(plateField, "1,25");
  await click("Registrar apontamento");
  await click("Confirmar apontamento");
  const refusal = (await screen.findByRole("alert")).textContent;
  expect(refusal).toMatch(/recusado/i);
  expect(refusal).not.toMatch(/reserva/);
  expect(sessionStorage).toHaveLength(0);
  await screen.findByText("Esta ficha não exige reserva de material.");
  expect(screen.queryByLabelText(plateField)).toBeNull();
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
    if (path.endsWith("/finished-receipts"))
      return receiptTotals({ received: 0, lost: 0, remaining: order.quantity, stock: 0 });
    if (path === "production-orders") return { items: [order], next: null };
    if (path.endsWith("/consumption")) return { saving: null, excess: null, net: null, materials: [] };
    if (path === execution || path === "production-orders/vila/execution")
      return ++reads === 1 ? new Response("", { status: 503 }) : afterCut;
    return order;
  });
  await click("Ordens de produção");
  await click(/OS-0001/);
  await click("Tentar novamente");
  await screen.findByRole("heading", { name: "Em andamento" });
  expect(screen.getByText("Liberada", { exact: true })).toBeTruthy();
  expect((await materialRow("Placa branca"))["Reserva restante"]).toBe("18 PL");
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
  const lostReport = { ...report, requestId: "loss", quantity: 0, lost: 4, consumption: [] };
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
      consumption: [],
      lost: 4,
    });
    saved = true;
    return afterLoss;
  });
  await click("Kanban");
  await click(cut);
  const send = await screen.findByRole("button", { name: "Registrar apontamento" });
  fireEvent.click(send);
  expect((await screen.findByRole("alert")).textContent).toMatch(/concluídas ou perdidas/);
  await change("Peças perdidas", "4");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(screen.getByText(/0 peças · 4 perdidas/)).toBeTruthy();
});

test("quem administra os acessos consulta o histórico de apontamentos com pessoa e perdas", async () => {
  const entry = {
    requestId: "apontou",
    orderId: "vila",
    number: 1,
    piece: "Casinha Branca",
    stage: "Corte Laser",
    quantity: 58,
    lost: 2,
    consumption: [],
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

const reversedCut = { ...initial, reports: [{ ...report, reversed: true }] };
const reversal = /^production-orders\/vila\/report-reversals\/[\w-]+$/;
const correcting = ["production.read", "production.report", "production.correct"];

/** Economia, estorno: o apontamento errado volta à etapa com as peças e o consumo, depois da confirmação. */
test("Estornar pede confirmação, devolve as peças e marca o apontamento como estornado", async () => {
  const sent: unknown[] = [];
  let reversed = false;
  portal((path, method, body) => {
    if (path === board) return [reversed ? reversedCut : afterCut];
    if (path === execution) return reversed ? reversedCut : afterCut;
    expect(method).toBe("PUT");
    expect(path).toMatch(reversal);
    sent.push(JSON.parse(checkNotNull(body, "corpo do estorno")));
    reversed = true;
    return { ...reversedCut, partial: false };
  }, correcting);
  await click("Kanban");
  await click(cut);
  const history = await screen.findByRole("region", { name: "Apontamentos da etapa" });
  await click("Estornar");
  await click("Manter apontamento");
  expect(sent).toEqual([]);
  await click("Estornar");
  expect(screen.getByText(/O estorno devolve 60 peças à etapa e o consumo ao estoque/)).toBeTruthy();
  await click("Estornar apontamento");
  expect(await screen.findByText("Apontamento estornado.")).toBeTruthy();
  expect(sent).toEqual([{ reportId: "saved" }]);
  expect(await within(history).findByText("Estornado")).toBeTruthy();
  expect(within(history).queryByRole("button", { name: "Estornar" })).toBeNull();
  expect(await screen.findByText("300", { selector: "dd" })).toBeTruthy();
});

test("Estornar não aparece sem Estornar apontamento", async () => {
  portal((path) => (path === board ? [afterCut] : afterCut));
  await click("Kanban");
  await click(cut);
  const history = await screen.findByRole("region", { name: "Apontamentos da etapa" });
  expect(within(history).getByText("Ana")).toBeTruthy();
  expect(within(history).queryByRole("button", { name: "Estornar" })).toBeNull();
});

/** Dia na fábrica, A2-15: "Estornar apontamento" vale no setor da etapa; a etapa de outro setor vem marcada sem estorno. */
test("Estornar segue o setor da etapa para a conta gerenciada", async () => {
  const leader = ["board.open", "board.reverse"];
  const elsewhere = {
    ...afterCut,
    pieces: afterCut.pieces.map((p) => ({ ...p, steps: p.steps.map((s) => ({ ...s, canReverse: false })) })),
  };
  for (const [work, offered] of [
    [elsewhere, false],
    [afterCut, true],
  ] as const) {
    cleanup();
    sessionStorage.clear();
    portal((path) => (path === board ? [work] : work), leader, true);
    await click(cut);
    const history = await screen.findByRole("region", { name: "Apontamentos da etapa" });
    expect(within(history).queryByRole("button", { name: "Estornar" }) !== null).toBe(offered);
  }
});

test("recusa do estorno mostra a mensagem do servidor", async () => {
  const message = "As peças deste apontamento já seguiram para a etapa seguinte";
  portal((path) => {
    if (path === board) return [afterCut];
    if (path === execution) return afterCut;
    return new Response(JSON.stringify({ error: message }), { status: 409 });
  }, correcting);
  await click("Kanban");
  await click(cut);
  await click("Estornar");
  await click("Estornar apontamento");
  expect((await screen.findByRole("alert")).textContent).toBe("Estorno recusado. " + message);
  expect(screen.getByRole("button", { name: "Estornar" })).toBeTruthy();
});

test("estorno sem resposta não é dado como recusado", async () => {
  portal((path) => {
    if (path === board) return [afterCut];
    if (path === execution) return afterCut;
    return new Response(null, { status: 500 });
  }, correcting);
  await click("Kanban");
  await click(cut);
  await click("Estornar");
  await click("Estornar apontamento");
  expect((await screen.findByRole("alert")).textContent).toBe(
    "O estorno não foi confirmado. Consulte a etapa e tente de novo.",
  );
});

test("o histórico da fábrica marca o apontamento estornado", async () => {
  const entry = {
    requestId: "apontou",
    orderId: "vila",
    number: 1,
    piece: "Casinha Branca",
    stage: "Corte Laser",
    quantity: 60,
    lost: 0,
    consumption: [],
    actor: "Ana",
    occurredAt: "2026-11-27T13:00:00Z",
  };
  portal(
    (path) =>
      path === "production-orders/reports"
        ? [
            { ...entry, requestId: "estornado", reversed: true },
            { ...entry, actor: "Bia" },
          ]
        : [initial],
    ["production.read", "access.operations"],
  );
  await click("Kanban");
  fireEvent.click(await screen.findByText("Histórico de apontamentos"));
  // Item 85: sem a coluna Situação, a marca fica junto do tempo, e a linha estornada sai riscada.
  const reversed = await screen.findByRole("row", { name: /Ana .* 60 0 —\s?Estornado/ });
  expect(reversed.dataset.void).toBe("true");
  expect(screen.queryByRole("columnheader", { name: "Situação" })).toBeNull();
  expect(within(screen.getByRole("row", { name: /Bia/ })).queryByText("Estornado")).toBeNull();
});

/** Estoque de peças: o corte passa do lote e a tela pergunta o destino do excedente antes de enviar. */
const sentBody = (body?: string) => JSON.parse(checkNotNull(body, "corpo do apontamento"));
const twoStepPiece = (cut: object, cleaning: object) => ({
  ...initial,
  pieces: [
    {
      ...initial.pieces[0],
      steps: [
        { ...initial.pieces[0].steps[0], ...cut },
        { ...initial.pieces[0].steps[1], ...cleaning },
      ],
    },
  ],
});

test("apontar excedente fora da última etapa pergunta se segue ou vai para o estoque e envia a escolha", async () => {
  const bodies: unknown[] = [];
  portal((path, method, body) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    bodies.push(sentBody(body));
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "305");
  expect(
    await screen.findByText("O excedente de 5 peças segue para a próxima etapa ou vai para o estoque?"),
  ).toBeTruthy();
  await click("Registrar apontamento");
  expect((await screen.findByRole("alert")).textContent).toBe(
    "Escolha se o excedente segue para a próxima etapa ou vai para o estoque.",
  );
  expect(bodies).toEqual([]);
  fireEvent.click(screen.getByRole("radio", { name: "Vai para o estoque" }));
  fireEvent.click(screen.getByRole("radio", { name: "Segue para Limpeza" }));
  await click("Registrar apontamento");
  expect((await screen.findByRole("alert")).textContent).toBe(
    "Você informou 305 peças: 300 do lote e 5 de excedente para Limpeza. Confirma?",
  );
  await click("Confirmar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(bodies).toEqual([
    { pieceIndex: 0, stepIndex: 0, quantity: 300, consumption: [], excess: 5, excessTo: "next" },
  ]);
  cleanup();
  // OS de produto intermediário: no meio do roteiro o excedente só segue, sem a opção do estoque.
  const intermediateProduct = { ...initial, intermediateProduct: true };
  portal((path, method, body) => {
    if (path === board) return [intermediateProduct];
    if (path === execution) return intermediateProduct;
    bodies.push(sentBody(body));
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "302");
  expect(
    await screen.findByText(
      "O excedente de 2 peças segue para Limpeza: o do produto intermediário só vai ao estoque pronto.",
    ),
  ).toBeTruthy();
  expect(screen.queryByRole("radio", { name: "Vai para o estoque" })).toBeNull();
  await click("Registrar apontamento");
  await click("Confirmar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(bodies.at(-1)).toEqual({
    pieceIndex: 0,
    stepIndex: 0,
    quantity: 300,
    consumption: [],
    excess: 2,
    excessTo: "next",
  });
});

const cleaning = "OS-0001 · Casinha Branca · Limpeza";

test("na última etapa o excedente vai para o estoque sem perguntar", async () => {
  const bodies: unknown[] = [];
  const atCleaning = twoStepPiece(
    { available: "0", completed: "300" },
    { available: "60", excess: "5", starts: [mine] },
  );
  portal((path, method, body) => {
    if (path === board || path === execution) return path === board ? [atCleaning] : atCleaning;
    bodies.push(sentBody(body));
    return atCleaning;
  });
  await click("Kanban");
  await click(cleaning);
  await change("Peças concluídas", "63");
  await change("Peças perdidas", "1");
  expect(await screen.findByText("O excedente de 3 peças vai para o estoque como peça pronta.")).toBeTruthy();
  expect(screen.queryByRole("radio")).toBeNull();
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(bodies).toEqual([{ pieceIndex: 0, stepIndex: 1, quantity: 60, consumption: [], excess: 3, excessLost: 1 }]);
  cleanup();
  const intermediateProduct = { ...atCleaning, intermediateProduct: true };
  portal((path) => (path === board ? [intermediateProduct] : intermediateProduct));
  await click("Kanban");
  await click(cleaning);
  await change("Peças concluídas", "62");
  expect(
    await screen.findByText("O excedente de 2 peças entra no estoque do produto intermediário pela conferência."),
  ).toBeTruthy();
  await change("Peças concluídas", "61");
  expect(
    await screen.findByText("O excedente de 1 peça entra no estoque do produto intermediário pela conferência."),
  ).toBeTruthy();
});

/**
 * Terceiro dia, T2-06: "40 em vez de 4" na única etapa de 20 placas. As peças além do saldo da primeira etapa nascem excedente:
 * a tela diz o que fica no lote e o que vai para o estoque e pede confirmação; nada é gravado (nem baixado) antes. Mudar a
 * quantidade desfaz a pergunta, e a do consumo acima do dobro vem junto, numa confirmação só.
 */
test("as peças além do saldo da primeira etapa pedem confirmação antes de gravar o excedente", async () => {
  const bodies: unknown[] = [];
  const painting = {
    stepIndex: 0,
    name: "Pintura",
    ...idleStage,
    available: "20",
    completed: "0",
    planned: [{ ...plates, quantity: "20" }],
    starts: [mine],
  };
  const plate = {
    ...initial,
    intermediateProduct: true,
    pieces: [{ ...initial.pieces[0], total: "20", steps: [painting] }],
  };
  portal((path, method, body) => {
    if (path === board || path === execution) return path === board ? [plate] : plate;
    bodies.push(sentBody(body));
    return plate;
  });
  await click("Kanban");
  await click("OS-0001 · Casinha Branca · Pintura");
  await change("Peças concluídas", "40");
  await click("Registrar apontamento");
  const question = "Você informou 40 peças: 20 do lote e 20 de excedente para o estoque. Confirma?";
  expect((await screen.findByRole("alert")).textContent).toBe(question);
  expect(bodies).toEqual([]);
  await change("Peças concluídas", "4");
  expect(screen.queryByRole("alert")).toBeNull();
  await change("Peças concluídas", "40");
  await change(plateField, "500");
  await click("Registrar apontamento");
  expect((await screen.findByRole("alert")).textContent).toBe(
    "Você informou 40 peças: 20 do lote e 20 de excedente para o estoque. 500 PL de Placa branca é mais que o dobro do previsto, 40 PL. Confirma?",
  );
  await click("Confirmar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(bodies).toEqual([
    { pieceIndex: 0, stepIndex: 0, quantity: 20, consumption: [{ materialId: "branca", quantity: "500" }], excess: 20 },
  ]);
});

test("o cartão da etapa seguinte mostra 5 do estoque", async () => {
  const withStock = twoStepPiece({}, { available: "60", excess: "2", fromStock: "5" });
  portal((path) => (path === board ? [withStock] : withStock));
  await click("Kanban");
  const card = await screen.findByRole("button", { name: cleaning });
  expect(card.textContent).toContain("60 + 2 excedente para fazer");
  expect(card.textContent).toContain("5 do estoque");
  expect((await screen.findByRole("button", { name: cut })).textContent).not.toContain("do estoque");
  fireEvent.click(card);
  expect(await screen.findByText("Excedente nesta etapa")).toBeTruthy();
});

test("com peças do estoque adiante, o cartão e a etapa mostram o pedido menos o que já tem", async () => {
  const covered = twoStepPiece({ available: "30", completed: "0", coveredByStock: "270" }, { available: "0" });
  portal((path) => (path === board ? [covered] : covered));
  await click("Kanban");
  const card = await screen.findByRole("button", { name: cut });
  expect(card.textContent).toContain("30 para fazer300 pedidas − 270 do estoque");
  fireEvent.click(card);
  const label = await screen.findByText("Pedido da OS");
  const totals = checkNotNull(label.closest("dl"), "totais");
  expect([...totals.children].slice(0, 3).map((row) => row.textContent)).toEqual([
    "Pedido da OS300",
    "Já tem no estoque− 270",
    "Para fazer nesta etapa30",
  ]);
});

test("o cartão diz quantas peças estão com o terceiro, também quando nada mais espera na etapa (R1-07)", async () => {
  const sent = twoStepPiece({ available: "0", completed: "300" }, { available: "16", withPartner: "4" });
  portal((path) => (path === board ? [sent] : sent));
  await click("Kanban");
  const card = await screen.findByRole("button", { name: cleaning });
  expect(card.textContent).toContain("16 para fazer");
  expect(card.textContent).toContain("4 no terceiro");
  cleanup();
  const away = twoStepPiece(
    { available: "0", completed: "300" },
    { available: "0", completed: "296", withPartner: "4" },
  );
  portal((path) => (path === board ? [away] : away));
  await click("Kanban");
  expect((await screen.findByRole("button", { name: cleaning })).textContent).toContain("4 no terceiro");
});

/** Terceiro dia, Q2-06: o terceiro devolve sem apontamento, e a etapa não diz que não há nada apontado. */
test("a etapa feita no terceiro lista o que ele devolveu e perdeu, e não diz que não há apontamento (R1-07)", async () => {
  const away = twoStepPiece(
    { available: "0", completed: "300" },
    { available: "0", completed: "4", lost: "1", withPartner: "5" },
  );
  portal((path) => (path === board ? [away] : away));
  await click("Kanban");
  await click(cleaning);
  const history = await screen.findByRole("region", { name: "Apontamentos da etapa" });
  expect(within(history).getByText("4 feitas no terceiro · 1 perdida no terceiro")).toBeTruthy();
  expect(within(history).queryByText("Nenhum apontamento nesta etapa.")).toBeNull();
});

test("o previsto exato pede o material do excedente", async () => {
  const asked: string[] = [];
  exact = (path) => {
    asked.push(path);
    return [{ ...plates, quantity: "61" }];
  };
  portal((path) => (path === board ? [initial] : initial));
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "305");
  expect(await screen.findByText("Previsto 61 PL")).toBeTruthy();
  expect(asked).toEqual([
    "production-orders/vila/planned-materials?pieceIndex=0&stepIndex=0&quantity=300&lost=0&excess=5",
  ]);
});

/** Decisão 15: o histórico da fábrica mostra o excedente, o destino dele e o excedente perdido. */
test("o histórico de apontamentos mostra o excedente e o destino dele", async () => {
  const entry = {
    requestId: "apontou",
    orderId: "vila",
    number: 1,
    piece: "Casinha Branca",
    stage: "Corte Laser",
    quantity: 100,
    lost: 0,
    excess: 5,
    excessLost: 1,
    excessTo: "next",
    consumption: [],
    actor: "Ana",
    occurredAt: "2026-11-27T13:00:00Z",
  };
  portal(
    (path) => (path === "production-orders/reports" ? [entry] : [initial]),
    ["production.read", "access.operations"],
  );
  await click("Kanban");
  fireEvent.click(await screen.findByText("Histórico de apontamentos"));
  expect(await screen.findByRole("row", { name: /Corte Laser 100 \+ 5 excedente · segue 1 excedente/ })).toBeTruthy();
});

/** Revisão da Task 9 (I2): quem estorna vê o excedente do apontamento, e a confirmação conta as peças dele. */
test("o histórico da etapa mostra o excedente do apontamento que se estorna", async () => {
  const onlyExcess = { ...report, requestId: "extra", quantity: 0, excess: 3, excessLost: 1, excessTo: "next" };
  const withExcess = { ...afterCut, reports: [onlyExcess] };
  portal((path) => (path === board ? [withExcess] : withExcess), correcting);
  await click("Kanban");
  await click(cut);
  const history = await screen.findByRole("region", { name: "Apontamentos da etapa" });
  expect(within(history).getByText("0 peças + 3 excedente · segue · 1 excedente perdida")).toBeTruthy();
  await click("Estornar");
  // Terceiro dia, T2-07: no corte, onde o excedente nasce, o estorno o desfaz em vez de devolvê-lo à etapa.
  expect(screen.getByText("O estorno desfaz o excedente de 4 peças e devolve o consumo ao estoque.")).toBeTruthy();
});

/** Varredura V12: o previsto decimal abre no campo com vírgula, como o operador digita, e vai ao servidor com ponto. */
test("o consumo real abre com vírgula decimal e envia o valor canônico", async () => {
  let sent: unknown;
  exact = () => [{ ...plates, quantity: "0.12" }];
  portal((path, method, body) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    sent = sentConsumption(body);
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "1");
  expect(await screen.findByText("Previsto 0,12 PL")).toBeTruthy();
  const field = (await screen.findByLabelText(plateField)) as HTMLInputElement;
  expect(field.value).toBe("0,12");
  await change(plateField, "0,1");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual([{ materialId: "branca", quantity: "0.1" }]);
});

/** Varredura V09: a recusa de um estorno some quando outro estorno vale; fica só a mensagem da última ação. */
test("o estorno confirmado tira a recusa do estorno anterior", async () => {
  const older = { ...report, requestId: "older", quantity: 20, occurredAt: "2026-11-27T12:00:00Z" };
  const two = { ...afterCut, reports: [report, older] };
  const undone = { ...two, reports: [{ ...report, reversed: true }, older] };
  let state = two;
  const message = "Estorne antes os apontamentos mais recentes desta etapa";
  portal((path, method, body) => {
    if (path === board) return [state];
    if (path === execution) return state;
    if (JSON.parse(checkNotNull(body, "corpo do estorno")).reportId === "older")
      return new Response(JSON.stringify({ error: message }), { status: 409 });
    state = undone;
    return undone;
  }, correcting);
  await click("Kanban");
  await click(cut);
  const history = await screen.findByRole("region", { name: "Apontamentos da etapa" });
  const [newest, oldest] = within(history).getAllByRole("button", { name: "Estornar" });
  fireEvent.click(oldest);
  await click("Estornar apontamento");
  expect((await screen.findByRole("alert")).textContent).toBe("Estorno recusado. " + message);
  fireEvent.click(newest);
  await click("Estornar apontamento");
  expect(await screen.findByText("Apontamento estornado.")).toBeTruthy();
  expect(screen.queryByText(/Estorno recusado/)).toBeNull();
});

/** Varredura V09: o aviso do teto some quando a quantidade volta ao limite, sem esperar outro envio. */
test("o aviso do excedente acima do lote some ao corrigir a quantidade", async () => {
  portal((path) => (path === board ? [initial] : initial));
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "601");
  await click("Registrar apontamento");
  expect((await screen.findByRole("alert")).textContent).toBe(overLot);
  await change("Peças concluídas", "301");
  expect(screen.queryByText(overLot)).toBeNull();
});

/**
 * Revalidação RCN04: no cartão da etapa, o rótulo "Consumo real de {material}" não encosta em "Incluir material da OS". O
 * formulário zera a margem dos rótulos; os do consumo real voltam a ter espaço entre si.
 */
test("os rótulos do consumo real têm espaço entre si no cartão da etapa", () => {
  const css = readFileSync(resolve(__dirname, "../packages/production/src/kanban.css"), "utf8").replace(/\s+/g, " ");
  const reset = css.indexOf(".report-form label { margin: 0; }");
  const spaced = css.indexOf(".consumption-fields label { margin-inline-end: 1.5rem;");
  expect(reset).toBeGreaterThan(-1);
  expect(spaced).toBeGreaterThan(reset);
});

/** Revalidação R3CN01: a recusa feita antes de enviar marca só o campo recusado, e a marca sai quando o valor muda. */
test("a recusa do apontamento marca só o campo recusado até o valor mudar", async () => {
  portal((path) => (path === board ? [initial] : initial));
  await click("Kanban");
  await click(cut);
  const fields = ["Peças concluídas", "Peças perdidas", plateField];
  const marked = () =>
    fields.filter((label) => screen.getByLabelText(label, { exact: true }).getAttribute("aria-invalid") === "true");
  await change("Peças concluídas", "601");
  await click("Registrar apontamento");
  expect((await screen.findByRole("alert")).textContent).toBe(overLot);
  expect(marked()).toEqual(["Peças concluídas"]);
  await change("Peças concluídas", "301");
  expect(marked()).toEqual([]);
  await change("Peças concluídas", "");
  await change("Peças perdidas", "601");
  await click("Registrar apontamento");
  expect(marked()).toEqual(["Peças perdidas"]);
  await change("Peças perdidas", "0");
  await click("Registrar apontamento");
  expect((await screen.findByRole("alert")).textContent).toMatch(/^Informe peças concluídas ou perdidas/);
  expect(marked()).toEqual(["Peças concluídas"]);
  await change("Peças concluídas", "1");
  await change(plateField, "");
  await click("Registrar apontamento");
  expect((await screen.findByRole("alert")).textContent).toMatch(/consumo real de cada material/);
  expect(marked()).toEqual([plateField]);
  await change(plateField, "1");
  expect(marked()).toEqual([]);
});

/** Início e fim da tarefa: o relógio da máquina fica parado às 09:37 da fábrica; os timers continuam reais. */
const freezeClock = () => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(seenAt);
};
const timeGroup = () => screen.queryByRole("group", { name: "Quanto tempo levou" });
const runningOf = (card: HTMLElement) => checkNotNull(card.querySelector<HTMLElement>(".card-running"), "em andamento");
/** R23: a tela usa o relógio da parede; o tempo medido desconta o almoço e o fora do horário. */
const lunchNote = "Almoço e fora do horário da equipe não contam no tempo medido.";

test("Iniciar etapa mostra o tempo correndo, dispensa o tempo informado e o cartão diz quem está na etapa", async () => {
  freezeClock();
  const bruno = { since: startedAt, mine: true, id: "inicio-bruno", person: "Bruno" };
  const elisa = { since: "2026-12-17T11:40:00Z", mine: false, person: "Elisa" };
  const calls: string[] = [];
  let work: object = unstarted;
  portal((path, method, body) => {
    if (path === board) return [work];
    if (path === execution) return work;
    calls.push(method + " " + path + " " + body);
    work = startedBy([bruno, elisa]);
    return work;
  });
  await click("Kanban");
  expect((await screen.findByRole("button", { name: cut })).querySelector(".card-running")).toBeNull();
  await click(cut);
  expect(await screen.findByText("Sem iniciar, informe no apontamento quanto tempo levou.")).toBeTruthy();
  // Item 6: um amarelo por passo; antes do início, o Registrar fica neutro.
  expect(screen.getByRole("button", { name: "Iniciar etapa" }).className).toBe("order-action");
  expect(screen.getByRole("button", { name: "Registrar apontamento" })).toHaveProperty("value", "save");
  expect(timeGroup()).toBeTruthy();
  expect(screen.queryByText(lunchNote)).toBeNull();
  await click("Iniciar etapa");
  expect(await screen.findByText("Desde 08:12 · 1 h 25 até agora")).toBeTruthy();
  expect(screen.getByText(lunchNote)).toBeTruthy();
  expect(screen.getByText("Em andamento")).toBeTruthy();
  expect(screen.getByText("Bruno")).toBeTruthy();
  expect(screen.getByText("O tempo para quando você registrar o apontamento.")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Iniciar etapa" })).toBeNull();
  expect(timeGroup()).toBeNull();
  expect(screen.getByRole("button", { name: "Registrar apontamento" })).toHaveProperty("value", "");
  expect(calls).toHaveLength(1);
  expect(calls[0]).toMatch(
    /^PUT production-orders\/vila\/stage-starts\/[0-9a-f-]{36} \{"pieceIndex":0,"stepIndex":0\}$/,
  );
  await click("Voltar ao Kanban");
  const running = runningOf(await screen.findByRole("button", { name: cut }));
  expect(running.textContent).toBe("Em andamento desde 08:12Bruno e Elisa");
  expect(running.querySelector("small")?.textContent).toBe("Bruno e Elisa");
});

test("Iniciar etapa tira a recusa do envio anterior", async () => {
  let work: object = unstarted;
  portal((path) => {
    if (path === board) return [work];
    if (path !== execution) work = startedBy([{ since: startedAt, mine: true, id: "inicio-bruno" }]);
    return work;
  });
  await click("Kanban");
  await click(cut);
  await screen.findByRole("button", { name: "Iniciar etapa" });
  await click("Registrar apontamento");
  expect(document.querySelectorAll(".field-error").length).toBeGreaterThan(0);
  await click("Iniciar etapa");
  expect(await screen.findByText("Em andamento")).toBeTruthy();
  expect(document.querySelectorAll(".field-error")).toHaveLength(0);
});

test("o tempo correndo anda de minuto em minuto, e Cancelar início volta o Iniciar etapa e o tempo informado", async () => {
  vi.useFakeTimers({ toFake: ["Date", "setInterval", "clearInterval"] });
  vi.setSystemTime(seenAt);
  const ticking = vi.spyOn(window, "setInterval");
  const calls: string[] = [];
  let work: object = initial;
  portal((path, method) => {
    if (path === board) return [work];
    if (path === execution) return work;
    calls.push(method + " " + path);
    work = unstarted;
    return work;
  });
  await click("Kanban");
  await click(cut);
  expect(await screen.findByText("Desde 08:12 · 1 h 25 até agora")).toBeTruthy();
  // O texto aparece antes de o relógio da tela ligar: só então o minuto avança.
  await vi.waitFor(() => expect(ticking).toHaveBeenCalledWith(expect.any(Function), 60_000));
  act(() => vi.advanceTimersByTime(60_000));
  expect(screen.getByText("Desde 08:12 · 1 h 26 até agora")).toBeTruthy();
  expect(timeGroup()).toBeNull();
  await click("Cancelar início");
  expect(await screen.findByRole("button", { name: "Iniciar etapa" })).toBeTruthy();
  expect(timeGroup()).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Cancelar início" })).toBeNull();
  expect(calls).toEqual(["DELETE production-orders/vila/stage-starts/inicio-ana"]);
});

test("a falta de confirmação e a recusa do início aparecem na etapa; a recusa relê a etapa", async () => {
  let reads = 0;
  let starts = 0;
  portal((path) => {
    if (path === board) return [unstarted];
    if (path === execution) return ++reads === 1 ? unstarted : { ...unstarted, reports: [report] };
    if (++starts === 1) throw Error("rede");
    return new Response(JSON.stringify({ error: "Não há peças para iniciar nesta etapa" }), { status: 409 });
  });
  await click("Kanban");
  await click(cut);
  await click("Iniciar etapa");
  expect((await screen.findByRole("alert")).textContent).toBe(
    "A confirmação não chegou. Consulte a etapa e tente de novo.",
  );
  expect(reads).toBe(1);
  await click("Iniciar etapa");
  expect(await screen.findByText("Não há peças para iniciar nesta etapa")).toBeTruthy();
  expect(await screen.findByText("Ana")).toBeTruthy();
});

test("apontar sem iniciar pede quanto tempo levou, recusa no campo sem enviar e envia os minutos", async () => {
  const sent: unknown[] = [];
  portal((path, method, body) => {
    if (path === board) return [unstarted];
    if (path === execution) return unstarted;
    sent.push(JSON.parse(checkNotNull(body, "corpo do apontamento")));
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await click("Registrar apontamento");
  const time = checkNotNull(timeGroup(), "tempo informado");
  expect(within(time).getByRole("alert").textContent).toBe("Informe quanto tempo levou");
  expect(within(time).getByLabelText("h").getAttribute("aria-invalid")).toBe("true");
  expect(within(time).getByLabelText("min").getAttribute("aria-invalid")).toBe("true");
  expect(sent).toEqual([]);
  await change("min", "6000");
  expect(within(time).getByRole("alert").textContent).toBe("Informe um tempo de 1 min a 99 h 59");
  const invalid = new Event("invalid", { cancelable: true });
  expect(fireEvent(within(time).getByLabelText("min"), invalid)).toBe(false);
  await change("h", "1");
  await change("min", "30");
  expect(within(time).queryByRole("alert")).toBeNull();
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent).toEqual([{ pieceIndex: 0, stepIndex: 0, quantity: 60, consumption: [], minutes: 90 }]);
});

test("o campo h aceita fração de hora com vírgula: digitar 1,5 mostra 1,5 e grava 90 min", async () => {
  const sent: { minutes: number }[] = [];
  portal((path, method, body) => {
    if (path === board) return [unstarted];
    if (path === execution) return unstarted;
    sent.push(JSON.parse(checkNotNull(body, "corpo do apontamento")));
    return afterCut;
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await change("h", "1.5");
  expect((screen.getByLabelText("h") as HTMLInputElement).value).toBe("1,5");
  await click("Registrar apontamento");
  expect(await screen.findByText("Apontamento registrado.")).toBeTruthy();
  expect(sent.map((report) => report.minutes)).toEqual([90]);
});

test("o apontamento pendente guarda e reenvia o mesmo tempo informado", async () => {
  const attempts: string[] = [];
  const handler: Handler = (path, method, body) => {
    if (path === board) return [unstarted];
    if (path === execution) return unstarted;
    attempts.push(path + body);
    if (attempts.length === 1) throw Error("rede");
    return afterCut;
  };
  const first = portal(handler);
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await change("h", "2");
  await change("min", "5");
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
  expect(attempts[0]).toMatch(/"minutes":125\}$/);
});

test("o apontamento de quem iniciou não leva o tempo e diz o tempo medido", async () => {
  let sent: unknown;
  portal((path, method, body) => {
    if (path === board) return [initial];
    if (path === execution) return initial;
    sent = JSON.parse(checkNotNull(body, "corpo do apontamento"));
    const requestId = checkNotNull(path.split("/").at(-1), "chave");
    const measured = { ...report, requestId, startedAt, occurredAt: seenAt.toISOString(), workedMinutes: 85 };
    return { ...unstarted, reports: [measured] };
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await click("Registrar apontamento");
  const confirmed = await screen.findByText("Apontamento registrado. Tempo medido: 1 h 25.");
  // O formulário saiu da tela com o foco: ele vai à confirmação, e não ao início da página.
  expect(document.activeElement?.contains(confirmed)).toBe(true);
  expect(document.activeElement).not.toBe(document.body);
  expect(sent).toEqual({ pieceIndex: 0, stepIndex: 0, quantity: 60, consumption: [] });
  expect(await screen.findByRole("button", { name: "Iniciar etapa" })).toBeTruthy();
  expect(screen.getByText("Tempo medido: 1 h 25 · das 08:12 às 09:37")).toBeTruthy();
});

test("o histórico da etapa mostra o tempo medido, o informado e a correção do administrador", async () => {
  const timed = (requestId: string, time: object) => ({
    ...report,
    requestId,
    occurredAt: seenAt.toISOString(),
    ...time,
  });
  const history = {
    ...initial,
    reports: [
      timed("medido", { startedAt, workedMinutes: 85 }),
      timed("informado", { workedMinutes: 90, workedTyped: true }),
      timed("corrigido", { startedAt, workedMinutes: 120, workedFixed: true }),
      report,
    ],
  };
  portal((path) => (path === board ? [history] : history));
  await click("Kanban");
  await click(cut);
  const region = await screen.findByRole("region", { name: "Apontamentos da etapa" });
  expect(Array.from(region.querySelectorAll(".event-time"), (line) => line.textContent)).toEqual([
    "Tempo medido: 1 h 25 · das 08:12 às 09:37",
    "Tempo informado: 1 h 30",
    "Tempo medido: 2 h · das 08:12 às 09:37 · corrigido pelo administrador",
  ]);
});

test("sem board.data.people o cartão diz desde quando, sem nomes, e o início de outro dia leva a data", async () => {
  freezeClock();
  const others = startedBy([
    { since: "2026-12-16T19:10:00Z", mine: false },
    { since: startedAt, mine: false },
  ]);
  portal((path) => (path === board ? [others] : others), ["board.open", "board.report"], true);
  const card = await screen.findByRole("button", { name: cut });
  const running = runningOf(card);
  expect(running.textContent).toBe("Em andamento desde 16/12, 16:10");
  expect(running.querySelector("small")).toBeNull();
  fireEvent.click(card);
  expect(await screen.findByRole("button", { name: "Iniciar etapa" })).toBeTruthy();
  expect(screen.queryByText(/^Desde/)).toBeNull();
  expect(screen.queryByText(lunchNote)).toBeNull();
});

test("o próprio início de outro dia mostra só a data e a hora, sem o relógio cru da véspera", async () => {
  freezeClock();
  const yesterday = startedBy([{ since: "2026-12-16T19:10:00Z", mine: true, id: "inicio-ana" }]);
  portal((path) => (path === board ? [yesterday] : yesterday));
  await click("Kanban");
  await click(cut);
  expect(await screen.findByText("Desde 16/12, 16:10")).toBeTruthy();
  expect(screen.queryByText(/até agora/)).toBeNull();
  expect(screen.getByRole("button", { name: "Cancelar início" })).toBeTruthy();
});

/** Revisão final: o corte zerou com o próprio início aberto (outra pessoa apontou tudo); com ele, o corte fica no quadro. */
const drained = (starts?: object[]) => {
  const [cutStep, cleaning] = initial.pieces[0].steps;
  const done = { ...cutStep, available: "0", completed: "300", starts };
  return { ...initial, pieces: [{ ...initial.pieces[0], steps: [done, { ...cleaning, available: "300" }] }] };
};

test("a etapa sem peças com o próprio início continua no quadro, e Cancelar início a tira", async () => {
  freezeClock();
  const calls: string[] = [];
  let work: object = drained([mine]);
  portal((path, method) => {
    if (path === board) return [work];
    if (path === execution) return work;
    calls.push(method + " " + path);
    work = drained([]);
    return work;
  });
  await click("Kanban");
  const card = await screen.findByRole("button", { name: cut });
  expect(runningOf(card).textContent).toBe("Em andamento desde 08:12");
  fireEvent.click(card);
  expect(await screen.findByText("Desde 08:12 · 1 h 25 até agora")).toBeTruthy();
  expect(screen.getByText(lunchNote)).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Registrar apontamento" })).toBeNull();
  await click("Cancelar início");
  await waitFor(() => expect(screen.queryByRole("button", { name: "Cancelar início" })).toBeNull());
  expect(screen.queryByText(lunchNote)).toBeNull();
  expect(screen.queryByRole("button", { name: "Iniciar etapa" })).toBeNull();
  expect(calls).toEqual(["DELETE production-orders/vila/stage-starts/inicio-ana"]);
  await click("Voltar ao Kanban");
  await screen.findByRole("button", { name: "OS-0001 · Casinha Branca · Limpeza" });
  expect(screen.queryByRole("button", { name: cut })).toBeNull();
});

test("cancelar o início com o apontamento pendente: o reenvio recusado aparece e pede quanto tempo levou", async () => {
  let work: object = initial;
  const attempts: string[] = [];
  portal((path, method, body) => {
    if (path === board) return [work];
    if (path === execution) return work;
    if (method === "DELETE") {
      work = unstarted;
      return work;
    }
    attempts.push(checkNotNull(body, "corpo do apontamento"));
    if (attempts.length === 1) throw Error("rede");
    return new Response(JSON.stringify({ error: "Informe quanto tempo levou" }), { status: 400 });
  });
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "60");
  await click("Registrar apontamento");
  await screen.findByRole("button", { name: "Reenviar apontamento" });
  await click("Cancelar início");
  expect(await screen.findByRole("button", { name: "Iniciar etapa" })).toBeTruthy();
  expect(timeGroup()).toBeNull();
  await click("Reenviar apontamento");
  expect(await screen.findByText("Apontamento recusado. Informe quanto tempo levou")).toBeTruthy();
  expect(await screen.findByRole("group", { name: "Quanto tempo levou" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Reenviar apontamento" })).toBeNull();
  expect(attempts).toHaveLength(2);
  expect(attempts[1]).toBe(attempts[0]);
  expect(attempts[0]).not.toMatch(/minutes/);
});

/** Início e fim da tarefa, 9: o administrador corrige o tempo no histórico de apontamentos. */
const timedEntry = {
  requestId: "medido",
  orderId: "vila",
  number: 1,
  piece: "Casinha Branca",
  stage: "Corte Laser",
  quantity: 58,
  lost: 0,
  consumption: [],
  actor: "Ana",
  occurredAt: "2026-11-27T13:00:00Z",
  workedMinutes: 85,
};
const correction = /^production-orders\/vila\/worked-corrections\/[\w-]+$/;

test("o administrador corrige o tempo no histórico, e a linha relida mostra o novo tempo corrigido", async () => {
  let entry: object = timedEntry;
  const sent: { path: string; body: unknown }[] = [];
  portal(
    (path, method, body) => {
      if (path === "production-orders/reports") return [entry];
      if (method === "PUT") {
        sent.push({ path, body: JSON.parse(checkNotNull(body, "corpo")) });
        entry = { ...timedEntry, workedMinutes: 135, workedFixed: true };
        return new Response(null, { status: 204 });
      }
      return [initial];
    },
    ["production.read", "access.operations"],
  );
  await click("Kanban");
  fireEvent.click(await screen.findByText("Histórico de apontamentos"));
  expect(await screen.findByRole("row", { name: /58 0 1 h 25/ })).toBeTruthy();
  await click("Corrigir tempo");
  fireEvent.change(screen.getByLabelText("h"), { target: { value: "2" } });
  fireEvent.change(screen.getByLabelText("min"), { target: { value: "15" } });
  await click("Salvar");
  expect(await screen.findByRole("row", { name: /58 0 2 h 15 · corrigido/ })).toBeTruthy();
  expect(sent).toHaveLength(1);
  expect(sent[0].path).toMatch(correction);
  expect(sent[0].body).toEqual({ reportId: "medido", minutes: 135 });
  expect(screen.queryByRole("button", { name: "Salvar" })).toBeNull();
});

test("a recusa do servidor aparece na linha, e o tempo vazio recusa sem ir ao servidor", async () => {
  let puts = 0;
  portal(
    (path, method) => {
      if (path === "production-orders/reports") return [timedEntry];
      if (method === "PUT") {
        puts += 1;
        return new Response(JSON.stringify({ error: "Chave de correção reutilizada com outros dados" }), {
          status: 409,
        });
      }
      return [initial];
    },
    ["production.read", "access.operations"],
  );
  await click("Kanban");
  fireEvent.click(await screen.findByText("Histórico de apontamentos"));
  await click("Corrigir tempo");
  await click("Salvar");
  expect((await screen.findByRole("alert")).textContent).toBe("Informe quanto tempo levou");
  expect(puts).toBe(0);
  fireEvent.change(screen.getByLabelText("min"), { target: { value: "30" } });
  await click("Salvar");
  expect(await screen.findByText("Correção recusada. Chave de correção reutilizada com outros dados")).toBeTruthy();
  expect(puts).toBe(1);
  await click("Cancelar");
  expect(screen.queryByRole("button", { name: "Salvar" })).toBeNull();
});

test("correção de tempo sem resposta mantém o que foi digitado", async () => {
  portal(
    (path, method) => {
      if (path === "production-orders/reports") return [timedEntry];
      return method === "PUT" ? new Response(null, { status: 500 }) : [initial];
    },
    ["production.read", "access.operations"],
  );
  await click("Kanban");
  fireEvent.click(await screen.findByText("Histórico de apontamentos"));
  await click("Corrigir tempo");
  fireEvent.change(screen.getByLabelText("min"), { target: { value: "30" } });
  await click("Salvar");
  expect(await screen.findByText("A correção não foi confirmada. Consulte o histórico e tente de novo.")).toBeTruthy();
  expect(screen.getByLabelText<HTMLInputElement>("min").value).toBe("30");
});

test("o apontamento estornado não oferece a correção; o sem tempo mostra o traço e a oferece", async () => {
  portal(
    (path) =>
      path === "production-orders/reports"
        ? [
            { ...timedEntry, reversed: true },
            { ...timedEntry, requestId: "antigo", actor: "Bia", workedMinutes: undefined },
            { ...timedEntry, requestId: "zero", actor: "Caio", workedMinutes: 0 },
          ]
        : [initial],
    ["production.read", "access.operations"],
  );
  await click("Kanban");
  fireEvent.click(await screen.findByText("Histórico de apontamentos"));
  const reversed = await screen.findByRole("row", { name: /Ana/ });
  expect(within(reversed).queryByRole("button", { name: "Corrigir tempo" })).toBeNull();
  const old = screen.getByRole("row", { name: /Bia/ });
  expect(within(old).getByText("—")).toBeTruthy();
  expect(within(old).getByRole("button", { name: "Corrigir tempo" })).toBeTruthy();
  expect(within(screen.getByRole("row", { name: /Caio/ })).getByText("0 min")).toBeTruthy();
});

const lane = (name: string) => screen.findByRole("region", { name });

/** O endereço antigo filtra com qualquer grafia da etapa, e o cartão segue com o nome gravado nele. */
test("o filtro do endereço vale para as duas grafias da etapa", async () => {
  const other = structuredClone(afterCut);
  other.orderId = "outra";
  other.number = 2;
  for (const step of other.pieces[0].steps) step.name = step.name.toLowerCase();
  for (const stage of ["limpeza", "Limpeza"]) {
    history.replaceState(null, "", "/?page=kanban&stage=" + stage);
    portal(() => [afterCut, other]);
    const cards = within(await lane("Limpeza")).getAllByRole("button");
    expect(cards.map((card) => card.getAttribute("aria-label"))).toEqual([
      "OS-0001 · Casinha Branca · Limpeza",
      "OS-0002 · Casinha Branca · Limpeza",
    ]);
    expect(screen.queryByRole("region", { name: "Corte Laser" })).toBeNull();
    const filter = screen.getByRole<HTMLSelectElement>("combobox", { name: "Filtrar por etapa" });
    expect(filter.selectedOptions[0].textContent).toBe("Limpeza");
    expect(within(filter).getAllByRole("option", { name: "Limpeza" })).toHaveLength(1);
    cleanup();
  }
});

/** Item 82: a raia vazia fica marcada (estreita no computador), e no celular aparece uma etapa por vez. */
test("no celular a etapa que abre é a primeira com trabalho, e a escolha troca a etapa", async () => {
  const cleaning = { ...afterCut.pieces[0].steps[1] };
  const empty = { ...afterCut.pieces[0].steps[0], available: "0", starts: undefined };
  const work = { ...afterCut, pieces: [{ ...afterCut.pieces[0], steps: [empty, cleaning] }] };
  portal(() => [work]);
  await click("Kanban");
  const picker = await screen.findByRole("combobox", { name: "Etapa" });
  expect([...picker.querySelectorAll("option")].map((o) => o.textContent)).toEqual([
    "Corte Laser (0)",
    "Limpeza (1)",
    "Concluído (0)",
  ]);
  expect((await lane("Corte Laser")).dataset).toMatchObject({ empty: "true" });
  expect((await lane("Corte Laser")).dataset.phone).toBeUndefined();
  expect((await lane("Limpeza")).dataset.phone).toBe("true");
  fireEvent.change(picker, { target: { value: "Corte Laser" } });
  expect((await lane("Corte Laser")).dataset.phone).toBe("true");
  expect(screen.getByText("Sem peças nesta etapa")).toBeTruthy();
});

/** Item 16: abrir a etapa leva o foco ao título, e voltar o devolve ao cartão. */
test("abrir foca a peça e voltar foca o cartão de onde se saiu", async () => {
  portal((path) => (path === board ? [initial] : initial));
  await click("Kanban");
  await click(cut);
  expect(await screen.findByRole("heading", { name: "Casinha Branca" })).toBe(document.activeElement);
  await click("Voltar ao Kanban");
  expect(await screen.findByRole("button", { name: cut })).toBe(document.activeElement);
  // O filtro redesenha os cartões, e o foco fica com quem filtra.
  const filter = screen.getByRole("combobox", { name: "Filtrar por OS" });
  filter.focus();
  fireEvent.change(filter, { target: { value: "vila" } });
  expect(document.activeElement).toBe(filter);
});

/** Item 81: apontado além do recebido não é um número comum, no cartão e na etapa. */
test("o disponível negativo fica em alerta e diz o motivo", async () => {
  const [first, second] = initial.pieces[0].steps;
  const work = { ...initial, pieces: [{ ...initial.pieces[0], steps: [{ ...first, available: "-2" }, second] }] };
  portal((path) => (path === board ? [work] : work));
  await click("Kanban");
  const card = await screen.findByRole("button", { name: cut });
  const short = checkNotNull(card.querySelector(".is-short"), "alerta do cartão");
  expect(short.textContent).toBe("-2 para fazerApontado além do recebido. Confira.");
  fireEvent.click(card);
  const stage = await screen.findByRole("region", { name: "Etapa da peça" });
  expect(stage.querySelector("dd.is-short")?.textContent).toBe("-2Apontado além do recebido. Confira.");
});

/** Item 8: o envio incompleto diz tudo de uma vez, cada recusa sob o seu campo, e o foco vai ao primeiro. */
test("o apontamento sem peças, sem tempo e sem consumo recusa os três campos juntos", async () => {
  portal((path) => (path === board ? [unstarted] : unstarted));
  await click("Kanban");
  await click(cut);
  await change("Peças concluídas", "1");
  await change(plateField, "");
  await change("Peças concluídas", "");
  await click("Registrar apontamento");
  const refusals = (await screen.findAllByRole("alert")).map((alert) => alert.textContent);
  expect(refusals).toHaveLength(3);
  expect(refusals[0]).toMatch(/concluídas ou perdidas/);
  expect(refusals[1]).toBe("Informe quanto tempo levou");
  expect(refusals[2]).toMatch(/consumo real de cada material/);
  const pieces = screen.getByLabelText("Peças concluídas");
  expect(document.activeElement).toBe(pieces);
  const described = document.getElementById(checkNotNull(pieces.getAttribute("aria-describedby"), "motivo"));
  expect(described?.textContent).toBe(refusals[0]);
});
