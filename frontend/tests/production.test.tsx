import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import React from "react";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { ReportReversal } from "../packages/production/src/components/ReportReversal";
import { checkNotNull } from "./support/checkNotNull";
import {
  idleStage,
  materialAccount,
  materialRow,
  openOrdersTab,
  orderListPath,
  receiptTotals,
} from "./support/production";
import { renderWithPlant } from "./support/renderWithPlant";
import { settled } from "./support/settled";

const grants = ["production.read", "production.create", "production.release"];
const product = { productId: "toy", code: "CAR", name: "Carrinho de madeira", version: 1 };
const draft = {
  id: "order-one",
  number: 19,
  productId: "toy",
  productCode: "CAR",
  productName: product.name,
  quantity: 100,
  version: 1,
  status: "draft",
  createdAt: "2026-11-27T12:30:00Z",
  releasedAt: null,
  materials: [{ materialId: "mdf", name: "Placa de MDF", unitCode: "PL", perKit: "0.30", required: "30" }],
  pieces: [{ name: "Roda", perKit: 4, steps: [{ name: "Corte" }, { name: "Pintura" }] }],
};
const released = { ...draft, status: "released", releasedAt: "2026-11-27T14:00:00Z" };
const base = "production-orders";
const page = (items: unknown[]) => ({ items, next: null });
const catalog = base + "/products";
type Handler = (path: string, init: RequestInit) => unknown;
const covered = [
  { materialId: "mdf", name: "Placa de MDF", unitCode: "PL", required: "30", available: "100", shortage: "0" },
];
/**
 * Necessário, disponível e falta que o servidor devolve para a OS e para a prévia da criação (composição, 5.4); uma função
 * devolve a resposta inteira, como a recusa.
 */
let availability: unknown = covered;
const noEconomy = { saving: null, excess: null, net: null, materials: [] };
/** Economia, Excesso e Economia líquida que o servidor devolve para a OS (Economia). */
let economy: unknown = noEconomy;
const idle = {
  reports: [],
  materials: [
    { materialId: "mdf", name: "Placa de MDF", unitCode: "PL", initial: "30", consumed: "0", remaining: "30" },
  ],
};
/** O andamento que o servidor devolve para a OS liberada. */
let progress: unknown = idle;

afterEach(() => {
  availability = covered;
  economy = noEconomy;
  progress = idle;
  cleanup();
  sessionStorage.clear();
  vi.unstubAllGlobals();
});

function portal(handler: Handler, actions = grants, managed = false) {
  const units = [
    { id: "eduk", groupName: "Grupo", name: "Fábrica", sectors: [{ id: "corte", name: "Corte" }], actions, managed },
  ];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init: RequestInit) => {
      if (!actions.includes("production.receive") && url.endsWith("/finished-receipts"))
        return new Response(JSON.stringify(receiptTotals({ received: 0, remaining: 100, stock: 0 })));
      if (url.endsWith("/team")) return new Response("[]");
      if (url.endsWith("/consumption")) return new Response(JSON.stringify(economy));
      if (/production-orders\/(materials\?|[^/]+\/materials$)/.test(url))
        return typeof availability === "function" ? availability() : new Response(JSON.stringify(availability));
      if (url.endsWith("/execution")) return new Response(JSON.stringify(progress));
      const result =
        url === "/api/me/context"
          ? { accountId: "operator", units }
          : await handler(orderListPath(url.replace("/api/units/eduk/", "")), init);
      // As fichas publicadas e o quadro são sempre listas, como no servidor; o teste que não fala delas não tem nenhuma.
      const listed = /\/production-orders\/(products|kanban)$/.test(url);
      const answer = listed && !Array.isArray(result) && !(result instanceof Response) ? [] : result;
      return answer instanceof Response ? answer : new Response(JSON.stringify(answer));
    }),
  );
  return render(<Workspace token={async () => "token"} logout={() => {}} />);
}
async function click(label: string | RegExp) {
  fireEvent.click(await screen.findByRole("button", { name: label }));
}
async function enter(label: string, value: string) {
  fireEvent.change(await screen.findByLabelText(label), { target: { value } });
}
test("a impressão de uma OS setorial usa apenas seu roteiro e omite os totais de materiais da unidade", async () => {
  const partial = {
    ...released,
    partial: true,
    materials: [],
    pieces: [{ ...draft.pieces[0], steps: [{ name: "Pintura" }] }],
  };
  const print = vi.fn();
  vi.stubGlobal("print", print);
  portal((path) => (path === base ? page([partial]) : partial), ["production.read"]);
  await click("Ordens de produção");
  await click(/OS-0019/);
  await click("Imprimir OS");
  expect(print).toHaveBeenCalledOnce();
  expect(document.querySelector(".print-routing")?.textContent).toContain("Pintura");
  expect(document.querySelector(".print-routing")?.textContent).not.toContain("Corte");
  expect(document.querySelector(".print-materials")).toBeNull();
  expect(screen.queryByText("Conferência de produtos acabados")).toBeNull();
  await settled();
});
/**
 * Dia na fábrica, A2-13: na impressão, a OS sai em folha branca. As cores do tema escuro viram as do papel na folha inteira
 * (o lote, as datas e os materiais deixam de ser caixas azul-escuras) e a etiqueta da situação fica legível, com borda.
 */
test("a OS impressa troca as cores do tema escuro pelas do papel, com a etiqueta da situação legível", () => {
  const css = readFileSync(resolve(__dirname, "../packages/production/src/production.css"), "utf8").replace(
    /\s+/g,
    " ",
  );
  const print = css.slice(css.indexOf("@media print {"));
  const paper = print.indexOf("body:has(.order-detail) { background: white; color: black; --canvas: white;");
  expect(paper).toBeGreaterThan(-1);
  for (const variable of ["--panel: white;", "--panel-inset: white;", "--text: #111;", "--muted: #333;"])
    expect(print.slice(paper, paper + 400)).toContain(variable);
  expect(print).toContain("border: 1px solid #777; background: white; color: #222;");
});
/**
 * Terceiro dia, T2-05: na impressão, o quadro da liberação perde só o rótulo e os botões; a situação da reserva e o que faltou
 * ("Reserva com falta", "Liberada com falta: 4 PL de …") saem no papel, com as datas, e o quadro não sai vazio em cima.
 */
test("a OS impressa diz a situação da reserva e o que faltou no quadro da liberação", async () => {
  const css = readFileSync(resolve(__dirname, "../packages/production/src/production.css"), "utf8").replace(
    /\s+/g,
    " ",
  );
  const print = css.slice(css.indexOf("@media print {"));
  expect(print).toContain(".order-detail .order-stage > :not(.order-log, h2, p) { display: none; }");
  expect(print).not.toContain(".order-stage > :not(.order-log) ");
  const short = { ...released, shortages: [{ materialId: "mdf", name: "Placa MDF", unitCode: "PL", quantity: "4" }] };
  portal((path) => (path === base ? page([short]) : short), grants);
  await open();
  await click(/OS-0019/);
  const stage = await screen.findByRole("region", { name: "Liberação da ordem" });
  expect(within(stage).getByRole("heading", { name: "Reserva com falta" })).toBeTruthy();
  expect(within(stage).getByText("Liberada com falta: 4 PL de Placa MDF.")).toBeTruthy();
  await settled();
});

test("a OS impressa lista o roteiro do produto depois das peças", async () => {
  const routed = {
    ...released,
    pieces: [{ ...draft.pieces[0], steps: [{ name: "Corte" }, { name: "Pintura", sectorId: "pintura" }] }],
    productSteps: [{ name: "Embalagem", sectorId: "expedicao", parameters: [] }],
  };
  vi.stubGlobal("print", vi.fn());
  portal((path) => (path === base ? page([routed]) : routed), ["production.read"]);
  await click("Ordens de produção");
  await click(/OS-0019/);
  await click("Imprimir OS");
  const rows = [...document.querySelectorAll(".print-routing tbody tr")].map((row) => row.textContent);
  expect(rows).toEqual(["Roda4400Corte → Pintura", "Carrinho de madeira1100Embalagem"]);
  const product = screen.getByRole("list", { name: "Roteiro de Carrinho de madeira" });
  expect(within(product).getByText("Embalagem")).toBeTruthy();
  await settled();
});
async function open() {
  await click("Ordens de produção");
}
async function newOrder() {
  await open();
  await click("Nova OS");
  await screen.findByRole("option", { name: /Carrinho de madeira/ });
  await enter("Produto", product.productId);
  await enter("Versão da ficha", "1");
  await enter("Quantidade de unidades", "100");
}

test("um botão que leva a outra tela pergunta antes de descartar a Nova OS digitada", async () => {
  portal((path) => (path === base ? page([draft]) : path === catalog ? [product] : draft));
  await newOrder();
  await click("Voltar para ordens");
  await click("Continuar editando");
  expect((screen.getByLabelText("Quantidade de unidades") as HTMLInputElement).value).toBe("100");
  await click("Voltar para ordens");
  await click("Sair e descartar");
  await click("Nova OS");
  // Sem nada digitado, o mesmo botão sai direto.
  await click("Voltar para ordens");
  expect(screen.queryByRole("dialog")).toBeNull();
  await settled();
});

test("a OS criada abre sem perguntar, porque o digitado já foi gravado", async () => {
  portal((path) => (path === base ? page([]) : path === catalog ? [product] : draft));
  await newOrder();
  await click("Criar OS");
  expect(await screen.findByRole("heading", { name: product.name, level: 1 })).toBeTruthy();
  expect(screen.queryByRole("dialog")).toBeNull();
  await settled();
});

/**
 * Produção interna custeada: o servidor guarda estimativa, conferência e encerramento; [start] diz o que já aconteceu.
 * A jornada fica em dois testes para que cada um caiba no tempo de um teste mesmo com a máquina carregada.
 */
async function costedOrder(
  start: { estimated: boolean; checked: boolean },
  closure: unknown = { reason: "Fim do lote", totalCost: "290" },
) {
  const order = {
    ...released,
    output: {
      materialId: "mdf",
      materialCode: "MDF",
      materialName: "Placa intermediária",
      unitId: "unit",
      unitCode: "PL",
    },
  };
  let { checked, estimated } = start;
  let closed = false;
  const view = () => ({
    estimateSource: estimated ? "Ensaio de corte" : null,
    estimatedUnitCost: estimated ? "4" : null,
    provisionalValue: checked ? "232.00" : "0.00",
    received: checked ? 58 : 0,
    lost: checked ? 2 : 0,
    finalTotal: closed ? "290.00" : null,
    finalUnitCost: closed ? "5" : null,
    adjustment: closed ? "58.00" : "0.00",
    remainingQuantity: checked ? "48" : "0",
    remainingValue: closed ? "240.00" : "0.00",
    lossValue: "0.00",
    consumptions: [],
  });
  portal(
    (path, init) => {
      const body = init.body && JSON.parse(String(init.body));
      if (path === base) return page([order]);
      if (path.endsWith("/closure-cost")) return { total: "280.00", unitCosts: { mdf: "5" }, service: "12.50" };
      if (path.endsWith("/estimate")) {
        expect(body).toEqual({ unitCost: "4", source: "Ensaio de corte" });
        estimated = true;
        return view();
      }
      if (path.startsWith("costs/internal-orders/")) return view();
      if (path.includes("/finished-receipts")) {
        if (init.method === "PUT") {
          expect(body).toEqual({ quantity: 58, lost: 2 });
          checked = true;
        }
        return {
          received: checked ? 58 : 0,
          lost: checked ? 2 : 0,
          stock: checked ? 58 : 0,
          remaining: checked ? 40 : 100,
        };
      }
      if (path.endsWith("/receipt-lines")) return [];
      if (path.endsWith("/closure")) {
        expect(body).toEqual(closure);
        closed = true;
      }
      return { ...order, status: closed ? "closed" : "released" };
    },
    [...grants, "production.receive", "production.close", "costs.read"],
  );
  await open();
  await click(/Carrinho de madeira/);
}

test("registra a estimativa do custeio, confere 58 placas e registra a avaria", async () => {
  await costedOrder({ estimated: false, checked: false });
  await enter("Custo provisório por unidade (R$)", "4");
  await enter("Origem da estimativa", "Ensaio de corte");
  await click("Registrar estimativa");
  await screen.findByText("Ensaio de corte");
  await enter("Unidades aprovadas", "58");
  await enter("Unidades com avaria", "2");
  await click("Confirmar conferência");
  await waitFor(() => {
    expect(screen.getByText("Aprovadas", { selector: "dt" }).nextElementSibling?.textContent).toBe("58 PL");
    expect(screen.getByText("Perdas", { selector: "dt" }).nextElementSibling?.textContent).toBe("2 PL");
  });
  await settled();
});

/**
 * Dia na fábrica, A2-20: quem confere sem ver custos sabe antes que falta a estimativa e quem a registra, em vez de só ter a
 * recusa depois. Registrada a estimativa, o aviso some. Quem vê custos lê o mesmo aviso, além do bloco do custeio.
 */
test("a conferência do intermediário avisa antes que falta a estimativa de custo e quem a registra", async () => {
  const warning =
    "Falta a estimativa de custo desta OS, e sem ela a conferência é recusada. Quem a registra é Custos, no Custeio da produção interna.";
  let missing = true;
  const order = {
    ...released,
    output: { materialId: "mdf", materialCode: "PL-MDF", materialName: "Placa", unitId: "pl", unitCode: "PL" },
  };
  const balance = () => receiptTotals({ received: 0, lost: 0, stock: 0, remaining: 100, estimateMissing: missing });
  const valuation = { estimateSource: null, estimatedUnitCost: null, provisionalValue: "0.00", received: 0, lost: 0 };
  const reply = (path: string) => {
    if (path === base) return page([order]);
    if (path.startsWith("costs/internal-orders/")) return { ...valuation, adjustment: "0.00", consumptions: [] };
    if (path.includes("/finished-receipts")) return balance();
    if (path.endsWith("/receipt-lines")) return [];
    return order;
  };
  portal(reply, [...grants, "production.receive"]);
  await open();
  await click(/Carrinho de madeira/);
  expect(await screen.findByText(warning)).toBeTruthy();
  cleanup();
  missing = false;
  portal(reply, [...grants, "production.receive"]);
  await open();
  await click(/Carrinho de madeira/);
  await screen.findByLabelText("Unidades aprovadas");
  expect(screen.queryByText(warning)).toBeNull();
  cleanup();
  missing = true;
  portal(reply, [...grants, "production.receive", "costs.read"]);
  await open();
  await click(/Carrinho de madeira/);
  expect(await screen.findByText(warning)).toBeTruthy();
  expect(await screen.findByText("Estimativa aguardando registro.")).toBeTruthy();
  await settled();
});

/** Terceiro dia, T2-08: registrada a estimativa no Custeio, a conferência do intermediário relê o saldo e o aviso some na hora. */
test("depois de registrar a estimativa, a conferência do intermediário deixa de dizer que ela falta, sem recarregar", async () => {
  const warning =
    "Falta a estimativa de custo desta OS, e sem ela a conferência é recusada. Quem a registra é Custos, no Custeio da produção interna.";
  let estimated = false;
  const order = {
    ...released,
    output: { materialId: "mdf", materialCode: "PL-MDF", materialName: "Placa", unitId: "pl", unitCode: "PL" },
  };
  const valuation = () => ({
    ...{
      estimateSource: estimated ? "Ficha do produto intermediário V1" : null,
      estimatedUnitCost: estimated ? "42.88" : null,
    },
    ...{ provisionalValue: "0.00", received: 0, lost: 0, finalTotal: null, finalUnitCost: null, adjustment: "0.00" },
    ...{ remainingQuantity: "0", remainingValue: "0.00", lossValue: "0.00", consumptions: [] },
  });
  portal(
    (path) => {
      if (path === base) return page([order]);
      if (path.endsWith("/estimate")) {
        estimated = true;
        return valuation();
      }
      if (path.startsWith("costs/internal-orders/")) return valuation();
      if (path.endsWith("/closure-cost")) return { total: "0.00", unitCosts: {}, service: "0.00" };
      if (path.includes("/finished-receipts"))
        return receiptTotals({ received: 0, lost: 0, stock: 0, remaining: 19, estimateMissing: !estimated });
      if (path.endsWith("/receipt-lines")) return [];
      return order;
    },
    [...grants, "production.receive", "production.close", "costs.read"],
  );
  await open();
  await click(/Carrinho de madeira/);
  expect(await screen.findByText(warning)).toBeTruthy();
  await enter("Custo provisório por unidade (R$)", "42,88");
  await enter("Origem da estimativa", "Ficha do produto intermediário V1");
  await click("Registrar estimativa");
  await screen.findByText("Ficha do produto intermediário V1");
  await waitFor(() => expect(screen.queryByText(warning)).toBeNull());
  await settled();
});

test("consulta a diferença do custeio no encerramento da produção conferida", async () => {
  await costedOrder({ estimated: true, checked: true });
  await click("Encerrar OS");
  await enter("Motivo do encerramento", "Fim do lote");
  await enter("Custo total apurado (R$)", "290");
  await click("Confirmar encerramento");
  await screen.findByRole("heading", { name: "OS encerrada" });
  expect(await screen.findByText(/290,00/)).toBeTruthy();
  await settled();
});

test("a fila de divergências abre a OS correspondente", async () => {
  portal(
    (path) =>
      path === base + "/corrections?state=pending"
        ? page([
            {
              id: "question",
              orderId: draft.id,
              orderNumber: 19,
              productName: product.name,
              prior: 30,
              counted: 28,
              missing: 1,
              state: "pending",
              reason: "Conferir expedição",
            },
          ])
        : path === base
          ? page([draft])
          : draft,
    [...grants, "production.correct"],
  );
  await open();
  // A2-27: a fila diz a OS, o produto e a quantidade, não só o motivo.
  const queue = await screen.findByRole("table", { name: "Divergências abertas na unidade" });
  const cells = [...within(queue).getAllByRole("row")[1].querySelectorAll("td")].map((cell) => cell.textContent);
  expect(cells).toEqual(["OS-0019", product.name, "30 → 28 unidades", "Conferir expedição", "Conferir divergência"]);
  await click("Conferir divergência");
  expect(await screen.findByRole("heading", { name: product.name })).toBeTruthy();
  await settled();
});

test("UI-OS criar e liberar a ordem de 100 kits confirma a reserva de 30 placas", async () => {
  let saved: typeof draft | undefined;
  let releaseCount = 0;
  portal((path, init) => {
    if (path === base) return page(saved ? [saved] : []);
    if (path === catalog) return [{ ...product, version: 2 }, product];
    if (init.method === "PUT" && !path.endsWith("/release")) {
      expect(JSON.parse(String(init.body))).toEqual({ productId: "toy", version: 1, quantity: 100 });
      saved = { ...draft, id: checkNotNull(path.split("/").pop(), "ordem na rota") };
    }
    if (path.endsWith("/release")) {
      const order = checkNotNull(saved, "ordem criada");
      expect(path).toBe(base + "/" + order.id + "/release");
      releaseCount++;
      return { ...order, status: "released", releasedAt: released.releasedAt };
    }
    return saved;
  });
  await newOrder();
  await click("Criar OS");
  expect(await screen.findByRole("heading", { name: product.name, level: 1 })).toBeTruthy();
  expect(screen.getByText("Rascunho", { exact: true })).toBeTruthy();
  const print = vi.spyOn(window, "print").mockImplementation(() => {});
  await click("Imprimir OS");
  expect(print).toHaveBeenCalledOnce();
  expect((await materialRow("Placa de MDF")).Necessário).toBe("30 PL");
  expect((await materialAccount("Placa de MDF")).values).toEqual({ "Por unidade": "0,3 PL" });
  expect(screen.getByText("Pintura")).toBeTruthy();
  expect(screen.getByText("400 no lote")).toBeTruthy();
  await click("Liberar OS");
  await click("Cancelar");
  expect(screen.queryByRole("button", { name: "Confirmar liberação" })).toBeNull();
  await click("Liberar OS");
  await click("Confirmar liberação");
  expect(await screen.findByText("Liberada", { exact: true })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Liberar OS" })).toBeNull();
  expect(releaseCount).toBe(1);
  await settled();
});

test("recupera a criação após perda de resposta usando a mesma chave e os mesmos dados", async () => {
  const attempts: Array<[string, string]> = [];
  const handler: Handler = (path, init) => {
    if (path === base) return page([]);
    if (path === catalog) return [product];
    if (init.method === "PUT") {
      attempts.push([path, String(init.body)]);
      if (attempts.length === 1) throw Error("conexão perdida");
    }
    return draft;
  };
  const first = portal(handler);
  await newOrder();
  await click("Criar OS");
  await screen.findByRole("button", { name: "Reenviar criação" });
  first.unmount();
  portal(handler);
  await open();
  await click("Retomar criação da OS");
  await click("Reenviar criação");
  expect(await screen.findByRole("heading", { name: product.name, level: 1 })).toBeTruthy();
  expect(attempts).toHaveLength(2);
  expect(attempts[1]).toEqual(attempts[0]);
  expect(sessionStorage).toHaveLength(0);
  await settled();
});

test("ordem consultada usa a ficha da criação e separa consulta, criação e liberação", async () => {
  const app = portal((path) => (path === base ? page([released]) : released), ["production.read"]);
  await open();
  await click(/OS-0019/);
  expect(await screen.findByRole("heading", { name: product.name, level: 1 })).toBeTruthy();
  // Terceiro dia, T2-16: a versão da ficha com a grafia da Engenharia e do Planejamento ("V1").
  expect(screen.getByText("Ficha técnica V1")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Liberar OS" })).toBeNull();
  await click("Voltar para ordens");
  expect(await screen.findByRole("button", { name: /OS-0019/ })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Nova OS" })).toBeNull();
  app.unmount();
  portal((path) => (path === base ? page([draft]) : draft), ["production.read", "production.create"]);
  await open();
  expect(await screen.findByRole("button", { name: "Nova OS" })).toBeTruthy();
  await click(/OS-0019/);
  await screen.findByText("Rascunho", { exact: true });
  expect(screen.queryByRole("button", { name: "Liberar OS" })).toBeNull();
  await settled();
});

test("liberação recusada preserva o rascunho e a mesma OS pode ser reenviada após falha de rede", async () => {
  const releases: string[] = [];
  portal(
    (path, init) => {
      if (path === base) return page([draft]);
      if (init.method !== "PUT") return draft;
      releases.push(path);
      if (releases.length === 1) return new Response("", { status: 409 });
      if (releases.length === 2) throw Error("rede");
      return released;
    },
    ["production.read", "production.release"],
  );
  await open();
  await click(/OS-0019/);
  await click("Liberar OS");
  await click("Confirmar liberação");
  expect((await screen.findByRole("alert")).textContent).toMatch(/saldo/i);
  expect(screen.getByText("Rascunho", { exact: true })).toBeTruthy();
  await click("Confirmar liberação");
  expect((await screen.findByRole("alert")).textContent).toMatch(/confirmar/i);
  await click("Confirmar liberação");
  expect(await screen.findByText("Liberada", { exact: true })).toBeTruthy();
  expect(releases).toEqual(Array(3).fill(base + "/" + draft.id + "/release"));
  await settled();
});

test("listas e detalhe permitem tentar novamente, incluindo uma unidade sem fichas", async () => {
  const reads = new Map<string, number>();
  portal((path) => {
    const count = (reads.get(path) ?? 0) + 1;
    reads.set(path, count);
    if (count === 1) return new Response("", { status: 503 });
    if (path === base) return page([draft]);
    if (path === catalog) return [];
    return draft;
  });
  await open();
  await click("Tentar novamente");
  await click(/OS-0019/);
  await click("Tentar novamente");
  await screen.findByRole("heading", { name: product.name, level: 1 });
  await click("Voltar para ordens");
  await click("Nova OS");
  await click("Tentar novamente");
  await screen.findByText(/Nenhuma ficha publicada/);
  await click("Voltar para ordens");
  expect(await screen.findByRole("button", { name: /OS-0019/ })).toBeTruthy();
  await settled();
});

test("criação rejeitada libera a correção dos dados para uma nova tentativa", async () => {
  const attempts: string[] = [];
  portal((path, init) => {
    if (path === base) return page([]);
    if (path === catalog) return [product, { ...product, productId: "barco", name: "Barco" }];
    if (init.method === "PUT") {
      attempts.push(path);
      if (attempts.length === 1) return new Response("", { status: 422 });
    }
    return draft;
  });
  await newOrder();
  await click("Criar OS");
  expect((await screen.findByRole("alert")).textContent).toMatch(/ficha/i);
  expect(sessionStorage).toHaveLength(0);
  await enter("Produto", "barco");
  await enter("Versão da ficha", "1");
  await enter("Quantidade de unidades", "20");
  await click("Criar OS");
  expect(await screen.findByRole("heading", { name: product.name, level: 1 })).toBeTruthy();
  expect(attempts[1]).not.toBe(attempts[0]);
  await settled();
});

test("ordem sem matéria-prima informa que a ficha dispensa reserva", async () => {
  const noMaterials = { ...draft, materials: [] };
  portal((path, init) => {
    if (path === base) return page([noMaterials]);
    return init.method === "PUT" ? { ...released, materials: [] } : noMaterials;
  });
  await open();
  await click(/OS-0019/);
  await screen.findByText("Esta ficha não exige reserva de material.");
  await click("Liberar OS");
  await click("Confirmar liberação");
  expect(await screen.findByText("OS liberada", { exact: true })).toBeTruthy();
  expect(screen.queryByText("Reserva confirmada")).toBeNull();
  await settled();
});

test("dois acionamentos antes da resposta enviam uma só criação e liberação", async () => {
  let finishCreate!: (value: unknown) => void;
  let finishRelease!: (value: unknown) => void;
  const puts: string[] = [];
  portal((path, init) => {
    if (path === base) return page([]);
    if (path === catalog) return [product];
    if (init.method !== "PUT") return draft;
    puts.push(path);
    if (path.endsWith("/release"))
      return new Promise((resolve) => {
        finishRelease = resolve;
      });
    return new Promise((resolve) => {
      finishCreate = resolve;
    });
  });
  await newOrder();
  const form = checkNotNull(screen.getByRole("button", { name: "Criar OS" }).closest("form"), "formulário");
  await act(async () => {
    fireEvent.submit(form);
    fireEvent.submit(form);
  });
  expect(puts).toHaveLength(1);
  // A delayed reply must leave a newer intent belonging to this same tab intact.
  const key = checkNotNull(sessionStorage.key(0), "intenção guardada");
  sessionStorage.setItem(key, JSON.stringify({ id: "subsequent" }));
  await act(async () => finishCreate(draft));
  expect(sessionStorage.getItem(key)).toContain("subsequent");
  await click("Liberar OS");
  const submit = screen.getByRole("button", { name: "Confirmar liberação" });
  await act(async () => {
    fireEvent.click(submit);
    fireEvent.click(submit);
  });
  expect(puts).toHaveLength(2);
  await act(async () => finishRelease(released));
  await screen.findByText("Liberada", { exact: true });
  await settled();
});

test("UI-OS conferir 30 kits e retomar a entrada após perder a resposta", async () => {
  let saves = 0;
  let key = "";
  let received = 0;
  portal(
    (path, init) => {
      if (path === base) return page([released]);
      if (path === base + "/" + released.id) return released;
      if (init.method === "PUT") {
        expect(JSON.parse(String(init.body))).toEqual({ quantity: 30 });
        if (++saves === 1) {
          key = path;
          received = 30;
          throw new Error("offline");
        }
        expect(path).toBe(key);
      }
      return receiptTotals({ received, remaining: 100 - received, stock: received });
    },
    [...grants, "production.receive"],
  );
  await open();
  await click(/OS-0019/);
  await click("Conferir produtos");
  await click("Cancelar");
  await click("Conferir produtos");
  await enter("Unidades conferidas", "30");
  await click("Confirmar entrada");
  await screen.findByText("Reenvie a mesma conferência para confirmar a entrada.");
  await click("Reenviar conferência");
  expect(await screen.findByText("Entrada confirmada de 30 unidades.")).toBeTruthy();
  expect(screen.getByText("30 unidades")).toBeTruthy();
  expect(screen.getByText("Liberada")).toBeTruthy();
  await settled();
});

/** Defeito 13 do manual: com 1 kit no estoque, o saldo do produto na conferência fica no singular. */
test("o saldo de 1 kit na conferência fica no singular", async () => {
  portal(
    (path) => {
      if (path === base) return page([released]);
      if (path === base + "/" + released.id) return released;
      return receiptTotals({ received: 1, remaining: 99, stock: 1 });
    },
    [...grants, "production.receive"],
  );
  await open();
  await click(/OS-0019/);
  const panel = await screen.findByRole("region", { name: "Conferência de acabados" });
  expect(await within(panel).findByText("1 unidade")).toBeTruthy();
  expect(within(panel).queryByText("1 unidades")).toBeNull();
  await settled();
});

/**
 * Terceiro dia, T2-09 e T2-12: "Por conferir" é o que a conferência interna aceita agora, sem o kit perdido no terceiro nem o
 * que a última etapa ainda não concluiu, e o campo vai até ele; sem nada a conferir, o botão sai.
 */
test("Por conferir mostra só os kits que a conferência aceita e o campo vai até eles", async () => {
  let checkable = 3;
  const reply = (path: string) => {
    if (path === base) return page([released]);
    if (path === base + "/" + released.id) return released;
    return receiptTotals({ received: 0, remaining: 4, lost: 1, stock: 9, checkable });
  };
  portal(reply, [...grants, "production.receive"]);
  await open();
  await click(/OS-0019/);
  const panel = await screen.findByRole("region", { name: "Conferência de acabados" });
  expect((await within(panel).findByText("Por conferir")).nextElementSibling?.textContent).toBe("3");
  await click("Conferir produtos");
  expect(screen.getByLabelText("Unidades conferidas").getAttribute("max")).toBe("3");
  cleanup();
  checkable = 0;
  portal(reply, [...grants, "production.receive"]);
  await open();
  await click(/OS-0019/);
  const empty = await screen.findByRole("region", { name: "Conferência de acabados" });
  expect((await within(empty).findByText("Por conferir")).nextElementSibling?.textContent).toBe("0");
  expect(within(empty).queryByRole("button", { name: "Conferir produtos" })).toBeNull();
  await settled();
});

/**
 * Terceiro dia, Q2-05: a conferência acima do "Por conferir" diz o porquê e marca o campo, sem a bolha do navegador, e só o
 * valor que cabe é enviado.
 */
test("a conferência acima do Por conferir diz a frase, marca o campo e não envia", async () => {
  const sent: unknown[] = [];
  portal(
    (path, init) => {
      if (path === base) return page([released]);
      if (path === base + "/" + released.id) return released;
      if (init.method === "PUT") {
        sent.push(JSON.parse(String(init.body)));
        return receiptTotals({ received: 17, remaining: 0, stock: 17, checkable: 0 });
      }
      return receiptTotals({ received: 0, remaining: 20, stock: 0, checkable: 17 });
    },
    [...grants, "production.receive"],
  );
  await open();
  await click(/OS-0019/);
  await click("Conferir produtos");
  await enter("Unidades conferidas", "18");
  expect((await screen.findByRole("alert")).textContent).toBe(
    "A conferência cabe até 17 unidades: é o que está em «Por conferir».",
  );
  const field = screen.getByLabelText("Unidades conferidas");
  expect(field.getAttribute("aria-invalid")).toBe("true");
  fireEvent.click(screen.getByRole("button", { name: "Confirmar entrada" }));
  expect(sent).toEqual([]);
  // Terceiro dia, R2-01: o zero e o fracionado também dizem a frase, não só a bolha do navegador.
  for (const typed of ["0", "2.5"]) {
    await enter("Unidades conferidas", typed);
    expect((await screen.findByRole("alert")).textContent).toBe("Informe um número inteiro de 1 a 17 unidades.");
    expect(field.getAttribute("aria-invalid")).toBe("true");
    expect(fireEvent(field, new Event("invalid", { cancelable: true }))).toBe(false);
  }
  await enter("Unidades conferidas", "17");
  expect(screen.queryByRole("alert")).toBeNull();
  expect(field.getAttribute("aria-invalid")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Confirmar entrada" }));
  await screen.findByText("Entrada confirmada de 17 unidades.");
  expect(sent).toEqual([{ quantity: 17 }]);
  await settled();
});

test("UI-OS recupera a consulta e atualiza o saldo após recusar um lote", async () => {
  let reads = 0;
  portal(
    (path, init) => {
      if (path === base) return page([released]);
      if (path === base + "/" + released.id) return released;
      if (init.method === "PUT") return new Response("", { status: 409 });
      if (!path.endsWith("/finished-receipts")) return [];
      if (++reads === 1) return new Response("", { status: 500 });
      return receiptTotals({ received: 0, remaining: 100, stock: 0 });
    },
    [...grants, "production.receive"],
  );
  await open();
  await click(/OS-0019/);
  const panel = await screen.findByRole("region", { name: "Conferência de acabados" });
  fireEvent.click(await within(panel).findByRole("button"));
  await click("Conferir produtos");
  await enter("Unidades conferidas", "30");
  await click("Confirmar entrada");
  await screen.findByText(/Entrada recusada/);
  expect(sessionStorage.length).toBeLessThan(3);
  await settled();
});

test("encerramento preserva recebimentos e permite consultar o motivo", async () => {
  let closed = false;
  portal(
    (path) => {
      if (path === base) return page([released]);
      if (path.endsWith("/closure")) {
        closed = true;
        return { ...released, status: "closed", closureReason: "Fim do turno" };
      }
      if (path.endsWith("/receipt-lines")) return [];
      if (path.includes("/corrections?")) return page([]);
      return { ...released, ...(closed ? { status: "closed", closureReason: "Fim do turno" } : {}) };
    },
    [...grants, "production.close", "production.correct"],
  );
  await open();
  await click(/OS-0019/);
  fireEvent.click(await screen.findByText("Encerrar OS"));
  await enter("Motivo do encerramento", "Fim do turno");
  await click("Confirmar encerramento");
  expect(await screen.findByText("Encerrada", { exact: true })).toBeTruthy();
  expect((await screen.findByText("Fim do turno")).textContent).toBe("Motivo: Fim do turno");
  expect(screen.queryByRole("button", { name: "Confirmar encerramento" })).toBeNull();
  // Revalidação R2CN01: a OS encerrada tira o "Encerrar OS", e a confirmação fica no lugar.
  expect(screen.getByText("Registro confirmado.")).toBeTruthy();
  // O carimbo é de quem encerrou agora: aberta de novo, a OS já encerrada não o repete.
  expect(document.querySelector("[data-stamped]")).toBeTruthy();
  await click("Voltar para ordens");
  await click(/OS-0019/);
  await screen.findByText("Encerrada", { exact: true, selector: ".order-badge" });
  expect(document.querySelector("[data-stamped]")).toBeNull();
  await settled();
});

test("a OS encerrada separa o não produzido do produzido e não recebido (R2-09)", async () => {
  portal(
    (path) => {
      if (path === base) return page([released]);
      if (path.endsWith("/finished-receipts"))
        return receiptTotals({ received: 8, remaining: 11, stock: 0, lost: 1, produced: 19 });
      if (path.endsWith("/receipt-lines")) return [];
      if (path.includes("/corrections?")) return page([]);
      return { ...released, status: "closed", closureReason: "Lote encerrado" };
    },
    [...grants, "production.receive"],
  );
  await open();
  await click(/OS-0019/);
  const totals = await screen.findByRole("region", { name: "Conferência de acabados" });
  const value = (label: string) => within(totals).getByText(label).nextElementSibling?.textContent;
  await within(totals).findByText("Recebidas desta OS");
  expect(
    ["Recebidas desta OS", "Produzidas e não recebidas", "Perdidas no roteiro", "Unidades não produzidas"].map(value),
  ).toEqual(["8", "11", "1", "0"]);
  expect(within(totals).queryByText("Por conferir")).toBeNull();
  await settled();
});

test("a correção da conferência e a fila de divergências só aparecem a quem corrige na unidade inteira", async () => {
  const handler: Handler = (path) =>
    path === base
      ? page([released])
      : path.endsWith("/receipt-lines")
        ? []
        : path.includes("/corrections?")
          ? page([
              {
                id: "question",
                orderId: released.id,
                orderNumber: 19,
                productName: product.name,
                prior: 30,
                counted: 28,
                missing: 1,
                state: "pending",
                reason: "Conferir expedição",
                createdAt: "2026-11-27T12:00:00Z",
              },
            ])
          : released;
  const sector = [
    "orders.open",
    "orders.unit",
    "board.open",
    "orders.correct",
    "production.read",
    "production.correct",
  ];
  portal(handler, sector, true);
  await open();
  await click(/OS-0019/);
  await screen.findByRole("heading", { name: "Conferência de produtos acabados" });
  expect(screen.queryByText("Consultando conferências…") ?? screen.queryByText("Corrigir conferência")).toBeNull();
  await open();
  await screen.findByText("OS-0019");
  expect(screen.queryByText(/Conferir expedição/)).toBeNull();
  cleanup();
  sessionStorage.clear();
  portal(handler, [...sector, "orders.correct.unit"], true);
  await open();
  expect(await screen.findByText(/Conferir expedição/)).toBeTruthy();
  await click(/OS-0019/);
  expect(await screen.findByText("Corrigir conferência")).toBeTruthy();
  await settled();
});

test("lista de OS anda pelas páginas pelo cursor do servidor e volta às mais recentes", async () => {
  const older = { ...released, id: "old", number: 3 };
  portal(
    (path) =>
      path === base ? { items: [released], next: "19" } : path === base + "?after=19" ? page([older]) : released,
    ["production.read"],
  );
  await open();
  await click("Mais antigos");
  expect(await screen.findByText("OS-0003")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Mais antigos" })).toBeNull();
  await click("Mais recentes");
  expect(await screen.findByText("OS-0019")).toBeTruthy();
  await settled();
});

const short = [
  { materialId: "mdf", name: "Placa de MDF", unitCode: "PL", required: "30", available: "6", shortage: "24" },
  { materialId: "box", name: "Caixa", unitCode: "CX", required: "100", available: "100", shortage: "0", spared: "0" },
];

test("a OS sem saldo mostra o necessário, o disponível e a falta, também antes de criar", async () => {
  availability = short;
  const reads: string[] = [];
  portal((path) => {
    reads.push(path);
    if (path === base) return page([draft]);
    if (path === catalog) return [product];
    return draft;
  });
  await newOrder();
  const preview = await screen.findByRole("region", { name: "Faltam materiais" });
  expect(within(screen.getByRole("table")).queryByRole("button")).toBeNull();
  expect(preview.textContent).toContain("24 PL de Placa de MDF");
  expect(preview.textContent).not.toContain("Caixa");
  // Item 90: antes de criar, todos os materiais da ficha, e não só os que faltam.
  expect(await materialRow("Placa de MDF")).toEqual({ Necessário: "30 PL", Disponível: "6 PL", Falta: "24 PL" });
  expect((await materialRow("Caixa")).Falta).toBe("0 CX");
  await click("Voltar para ordens");
  // A quantidade digitada ainda não virou OS: sair da tela pergunta antes.
  expect(screen.getByRole("dialog", { name: "Sair desta tela?" })).toBeTruthy();
  await click("Sair e descartar");
  await click(/OS-0019/);
  // Item 97: um aviso só, no alto da OS, e a linha do material com os três números.
  expect((await screen.findAllByRole("region", { name: "Faltam materiais" })).map((n) => n.textContent)).toEqual([
    "Faltam materiais24 PL de Placa de MDF",
  ]);
  expect(await materialRow("Placa de MDF")).toEqual({ Necessário: "30 PL", Disponível: "6 PL", Falta: "24 PL" });
  expect(reads).not.toContain(base + "/materials?productId=toy&version=1&quantity=0");
});

/** Item 90: na Nova OS de um kit, os produtos prontos que o lote leva aparecem com a falta, contados em unidades. */
test("a prévia da Nova OS de um kit mostra os produtos do kit e o que falta deles", async () => {
  const bundled = (materialId: string, name: string, required: string, free: string, shortage: string) => ({
    ...{ materialId, name, unitCode: "", required, available: free, shortage, spared: "0" },
  });
  const paint = { ...short[1], materialId: "ink", name: "Tinta", unitCode: "L", required: "0.0375", available: "2" };
  availability = [bundled("crate", "Caixa montada", "6", "0", "6"), bundled("base", "Base", "3", "2", "1"), paint];
  portal((path) => (path === base ? page([]) : path === catalog ? [product] : draft));
  await newOrder();
  const notice = await screen.findByRole("region", { name: "Faltam materiais" });
  expect(notice.textContent).toContain("6 unidades de Caixa montada, 1 unidade de Base");
  const units = { Necessário: "6 unidades", Disponível: "0 unidades", Falta: "6 unidades" };
  expect(await materialRow("Caixa montada")).toEqual(units);
  expect((await materialRow("Base")).Falta).toBe("1 unidade");
  expect((await materialRow("Tinta")).Necessário).toBe("0,0375 L");
  await settled();
});

/**
 * As peças livres do estoque que a OS receberia na liberação poupam 4 PL: o Necessário continua o da OS inteira (30 PL), o
 * poupado aparece ao lado dele e a conta fecha na tela, 30 - 4 - 6 = 20 de falta. O material sem poupado não ganha a linha.
 */
test("a OS em rascunho mostra o poupado pelas peças do estoque ao lado do necessário", async () => {
  availability = [{ ...short[0], spared: "4.000000", shortage: "20" }, short[1]];
  portal((path) => (path === base ? page([draft]) : draft));
  await open();
  await click(/OS-0019/);
  const materials = await screen.findByRole("region", { name: "Materiais da ordem" });
  await waitFor(async () => expect((await materialRow("Placa de MDF", materials)).Falta).toBe("20 PL"));
  expect(
    within(materials)
      .getAllByText(/^Poupado/)
      .map((note) => note.textContent),
  ).toEqual(["Poupado pelas peças do estoque: 4 PL"]);
  expect((await materialAccount("Placa de MDF", materials)).values).toEqual({ "Por unidade": "0,3 PL" });
  await settled();
});

/**
 * A placa é reservada por ciclo inteiro, de 2 em 2 placas: 0,75 PL por kit × 20 kits dá 15, e a OS reserva 16. A
 * linha do material diz por quê; a Caixa, sem ciclo, não ganha a nota mesmo com o necessário acima da conta.
 */
test("o necessário arredondado para ciclos inteiros diz isso na linha do material, no rascunho e na OS liberada", async () => {
  const plate = { materialId: "mdf", name: "Placa de MDF", unitCode: "PL", perKit: "0.75", required: "16" };
  const box = { materialId: "cx", name: "Caixa", unitCode: "CX", perKit: "1", required: "21" };
  const inputs = [{ materialId: "mdf", step: "Corte", piecesPerPlate: 16, platesPerCut: 2 }];
  const cut = { ...draft, quantity: 20, materials: [plate, box], pieces: [{ ...draft.pieces[0], inputs }] };
  availability = [
    { ...covered[0], required: "16" },
    { ...covered[0], materialId: "cx", name: "Caixa", unitCode: "CX", required: "21" },
  ];
  portal((path) => (path === base ? page([cut]) : cut));
  await open();
  await click(/OS-0019/);
  const materials = await screen.findByRole("region", { name: "Materiais da ordem" });
  const note = "Necessário arredondado: sai de 2 em 2 PL.";
  expect((await materialAccount("Placa de MDF", materials)).note).toBe(note);
  expect((await materialAccount("Caixa", materials)).note).toBeNull();
  cleanup();
  progress = { reports: [], materials: [{ ...idle.materials[0], initial: "16", remaining: "16" }] };
  const live = { ...cut, status: "released", releasedAt: "2026-11-27T14:00:00Z", materials: [plate] };
  portal((path) => (path === base ? page([live]) : live));
  await open();
  await click(/OS-0019/);
  const reserved = await screen.findByRole("region", { name: "Materiais da ordem" });
  expect((await materialAccount("Placa de MDF", reserved)).note).toBe(note);
  await settled();
});

/** Sem falta na tela, a falta só aparece na recusa do servidor (o saldo mudou), que então oferece liberar mesmo assim. */
test("a liberação recusada por falta oferece liberar mesmo assim e a OS mostra a falta", async () => {
  const bodies: unknown[] = [];
  const withShortage = {
    ...released,
    shortages: [{ materialId: "mdf", name: "Placa de MDF", unitCode: "PL", quantity: "24" }],
  };
  portal(
    (path, init) => {
      if (path === base) return page([draft]);
      if (init.method !== "PUT") return draft;
      bodies.push(init.body === undefined ? null : JSON.parse(String(init.body)));
      if (bodies.length === 1)
        return new Response(JSON.stringify({ error: "Faltam 24 PL de Placa de MDF para reservar" }), { status: 409 });
      return withShortage;
    },
    ["production.read", "production.release"],
  );
  await open();
  await click(/OS-0019/);
  await click("Liberar OS");
  expect(screen.queryByRole("button", { name: "Liberar mesmo assim" })).toBeNull();
  await click("Confirmar liberação");
  expect((await screen.findByRole("alert")).textContent).toContain("Faltam 24 PL de Placa de MDF");
  await click("Liberar mesmo assim");
  await click("Confirmar liberação com falta");
  expect(await screen.findByText("Liberada", { exact: true })).toBeTruthy();
  expect(screen.getByText("Liberada com falta: 24 PL de Placa de MDF.")).toBeTruthy();
  expect(bodies).toEqual([null, { withShortage: true }]);
  await settled();
});

/**
 * Dia na fábrica, A2-29: com a falta já na faixa "Faltam materiais", a primeira confirmação oferece "Liberar mesmo assim",
 * sem passar pela recusa do servidor, e só ela, que é o caminho que funciona (validação da auditoria de UI).
 */
test("com a falta conhecida, a primeira confirmação já oferece liberar mesmo assim", async () => {
  availability = short;
  const bodies: unknown[] = [];
  portal(
    (path, init) => {
      if (path === base) return page([draft]);
      if (init.method !== "PUT") return draft;
      bodies.push(init.body === undefined ? null : JSON.parse(String(init.body)));
      return { ...released, shortages: [{ materialId: "mdf", name: "Placa de MDF", unitCode: "PL", quantity: "24" }] };
    },
    ["production.read", "production.release"],
  );
  await open();
  await click(/OS-0019/);
  await screen.findByRole("region", { name: "Faltam materiais" });
  await click("Liberar OS");
  const confirm = screen.getByRole("group", { name: "Confirmar reserva dos materiais" });
  expect(
    within(confirm)
      .getAllByRole("button")
      .map((button) => button.textContent),
  ).toEqual(["Liberar mesmo assim", "Cancelar"]);
  expect(confirm.textContent).toContain("reserva só o disponível de cada material");
  const anyway = within(confirm).getByRole("button", { name: "Liberar mesmo assim" });
  fireEvent.click(anyway);
  // O segundo clique de um clique duplo não confirma.
  fireEvent.click(within(confirm).getByRole("button", { name: "Confirmar liberação com falta" }), { detail: 2 });
  expect(bodies).toEqual([]);
  await click("Confirmar liberação com falta");
  expect(await screen.findByText("Liberada com falta: 24 PL de Placa de MDF.")).toBeTruthy();
  expect(bodies).toEqual([{ withShortage: true }]);
  await settled();
});

/** A falta que aparece entre a leitura e o clique: a recusa do servidor fica na tela, e a confirmação passa ao caminho que funciona. */
test("a falta que surge depois da leitura mostra a recusa e passa a oferecer só liberar mesmo assim", async () => {
  portal(
    (path, init) => {
      if (path === base) return page([draft]);
      if (init.method !== "PUT") return draft;
      availability = short;
      return new Response(JSON.stringify({ error: "Faltam 24 PL de Placa de MDF para reservar" }), { status: 409 });
    },
    ["production.read", "production.release"],
  );
  await open();
  await click(/OS-0019/);
  await click("Liberar OS");
  await click("Confirmar liberação");
  expect((await screen.findByRole("alert")).textContent).toContain("Faltam 24 PL de Placa de MDF");
  await waitFor(() => expect(screen.queryByRole("button", { name: "Confirmar liberação" })).toBeNull());
  expect(screen.getAllByRole("button", { name: "Liberar mesmo assim" })).toHaveLength(1);
  await settled();
});

test("quem não libera OS lê o porquê no rascunho", async () => {
  portal((path) => (path === base ? page([draft]) : draft), ["production.read"]);
  await open();
  await click(/OS-0019/);
  expect(await screen.findByText("Seu acesso não permite liberar OS.")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Liberar OS" })).toBeNull();
  await settled();
});

const costed = {
  saving: "30.00",
  excess: "10.00",
  net: "20.00",
  materials: [
    {
      materialId: "mdf",
      name: "Placa de MDF",
      unitCode: "PL",
      planned: "12",
      actual: "11.5",
      amount: "-20.00",
      uncosted: false,
      steps: [
        { pieceIndex: 0, stepIndex: 0, stage: "Corte", planned: "12", actual: "11", amount: "-30.00", uncosted: false },
        {
          pieceIndex: null,
          stepIndex: null,
          stage: "Encerramento",
          planned: "0",
          actual: "0.5",
          amount: "10.00",
          uncosted: false,
        },
      ],
    },
  ],
};

async function openReleased(actions = grants) {
  portal((path) => (path === base ? page([released]) : released), actions);
  await open();
  await click(/OS-0019/);
}

test("o topo da OS mostra Economia, Excesso e Economia líquida e abre a aba Consumo", async () => {
  economy = costed;
  await openReleased();
  const badge = await screen.findByRole("button", { name: /Economia líquida/ });
  expect(badge.textContent).toContain("Economia R$\u00a030,00");
  expect(badge.textContent).toContain("Excesso R$\u00a010,00");
  expect(badge.textContent).toContain("Economia líquida R$\u00a020,00");
  expect(screen.getByRole("tab", { name: "Ordem" }).getAttribute("aria-selected")).toBe("true");
  fireEvent.click(badge);
  expect(screen.getByRole("tab", { name: "Consumo" }).getAttribute("aria-selected")).toBe("true");
  const table = screen.getByRole("table", { name: "Consumo da ordem" });
  expect(within(table).getByText("12,0 PL")).toBeTruthy();
  expect(within(table).getByText("11,5 PL")).toBeTruthy();
  expect(within(table).getByText("-0,5 PL")).toBeTruthy();
  expect(within(table).getByText("-R$ 20,00")).toBeTruthy();
  await settled();
});

test("economia líquida negativa aparece como Excesso líquido em vermelho", async () => {
  economy = { ...costed, saving: "5.00", excess: "10.00", net: "-5.00" };
  await openReleased();
  const net = await screen.findByText("Excesso líquido");
  expect(net.closest("[data-tone]")?.getAttribute("data-tone")).toBe("excess");
  expect(net.closest("[data-tone]")?.textContent).toBe("Excesso líquido R$\u00a05,00");
  expect(screen.queryByText("Economia líquida")).toBeNull();
  await settled();
});

test("a linha do material expande o detalhe por etapa e a linha Encerramento", async () => {
  economy = costed;
  await openReleased();
  fireEvent.click(await screen.findByRole("tab", { name: "Consumo" }));
  expect(screen.queryByText("Encerramento")).toBeNull();
  const row = await screen.findByRole("button", { name: "Placa de MDF" });
  expect(row.getAttribute("aria-expanded")).toBe("false");
  fireEvent.click(row);
  expect(row.getAttribute("aria-expanded")).toBe("true");
  const table = screen.getByRole("table", { name: "Consumo da ordem" });
  expect(within(table).getByText("Corte")).toBeTruthy();
  expect(within(table).getByText("Encerramento")).toBeTruthy();
  expect(within(table).getByText("R$ 10,00")).toBeTruthy();
  await settled();
});

test("sem orders.data.costs a aba mostra só quantidades", async () => {
  const material = { ...costed.materials[0], amount: null, steps: [] };
  economy = { saving: null, excess: null, net: null, materials: [material] };
  await openReleased();
  fireEvent.click(await screen.findByRole("tab", { name: "Consumo" }));
  const table = await screen.findByRole("table", { name: "Consumo da ordem" });
  expect(within(table).getByText("-0,5 PL")).toBeTruthy();
  expect(within(table).queryByText("R$")).toBeNull();
  expect(screen.queryByRole("button", { name: /Economia líquida/ })).toBeNull();
  await settled();
});

test("material com parte sem custo mostra o R$ e avisa a parte sem custo", async () => {
  economy = { ...costed, materials: [{ ...costed.materials[0], uncosted: true, steps: [] }] };
  await openReleased();
  fireEvent.click(await screen.findByRole("tab", { name: "Consumo" }));
  const table = await screen.findByRole("table", { name: "Consumo da ordem" });
  expect(within(table).getByText("-R$ 20,00 (parte sem custo)")).toBeTruthy();
  await settled();
});

test("material sem custo mostra sem custo", async () => {
  economy = { ...costed, materials: [{ ...costed.materials[0], amount: null, uncosted: true, steps: [] }] };
  await openReleased();
  fireEvent.click(await screen.findByRole("tab", { name: "Consumo" }));
  const table = await screen.findByRole("table", { name: "Consumo da ordem" });
  expect(within(table).getByText("sem custo")).toBeTruthy();
  await settled();
});

test("Encerrar OS abre a conferência e envia a perda por material", async () => {
  economy = costed;
  const bodies: unknown[] = [];
  portal(
    (path, init) => {
      if (path === base) return page([released]);
      if (path.endsWith("/closure")) bodies.push(JSON.parse(String(init.body)));
      if (path.endsWith("/receipt-lines")) return [];
      return released;
    },
    [...grants, "production.close"],
  );
  await open();
  await click(/OS-0019/);
  fireEvent.click(await screen.findByText("Encerrar OS"));
  const review = await screen.findByRole("table", { name: "Conferência dos materiais" });
  const row = within(review).getByText("Placa de MDF").closest("tr");
  expect(row?.textContent).toContain("12 PL");
  expect(row?.textContent).toContain("0 PL");
  expect(row?.textContent).toContain("30 PL");
  // Varredura V22 (ADR 0016): a perda corta a 3ª casa enquanto se digita, e a sobra acompanha o que ficou no campo.
  await enter("Perda de Placa de MDF", "1,555");
  expect(screen.getByLabelText<HTMLInputElement>("Perda de Placa de MDF").value).toBe("1,55");
  expect(row?.textContent).toContain("28,45 PL");
  expect(screen.queryByText("Informe no máximo 2 casas decimais.")).toBeNull();
  await enter("Motivo do encerramento", "Fim do turno");
  expect(bodies).toEqual([]);
  await enter("Perda de Placa de MDF", "1.5");
  expect(row?.textContent).toContain("28,5 PL");
  fireEvent.click(screen.getByRole("tab", { name: "Consumo" }));
  expect(screen.queryByRole("table", { name: "Conferência dos materiais" })).toBeNull();
  fireEvent.click(screen.getByRole("tab", { name: "Ordem" }));
  expect(screen.getByLabelText<HTMLInputElement>("Perda de Placa de MDF").value).toBe("1,5");
  expect(screen.getByLabelText<HTMLInputElement>("Motivo do encerramento").value).toBe("Fim do turno");
  await click("Confirmar encerramento");
  await waitFor(() =>
    expect(bodies).toEqual([{ reason: "Fim do turno", materials: [{ materialId: "mdf", quantity: "1.5" }] }]),
  );
  await settled();
});

/** A perda maior que o estoque é aceita: a conferência avisa como o saldo vai ficar (livre + sobra − perda) e não bloqueia. */
test("a perda que deixa o estoque negativo avisa antes de confirmar, sem bloquear", async () => {
  availability = [{ ...short[0], available: "-19" }];
  const bodies: unknown[] = [];
  portal(
    (path, init) => {
      if (path === base) return page([released]);
      if (path.endsWith("/closure")) bodies.push(JSON.parse(String(init.body)));
      return path.endsWith("/receipt-lines") ? [] : released;
    },
    [...grants, "production.close"],
  );
  await open();
  await click(/OS-0019/);
  fireEvent.click(await screen.findByText("Encerrar OS"));
  // A OS guarda 30 PL, que voltam ao livre: -19 + 30 = 11.
  await enter("Perda de Placa de MDF", "11");
  expect(screen.queryByText(/vai ficar em/)).toBeNull();
  await enter("Perda de Placa de MDF", "50");
  expect(await screen.findByText("O estoque de Placa de MDF vai ficar em -39 PL.")).toBeTruthy();
  await enter("Motivo do encerramento", "Fim do turno");
  await click("Confirmar encerramento");
  await waitFor(() =>
    expect(bodies).toEqual([{ reason: "Fim do turno", materials: [{ materialId: "mdf", quantity: "50" }] }]),
  );
  await settled();
});

/** ADR 0028: a separação dos produtos é do Planejamento; a OS do kit diz quanto já foi separado e leva até lá. */
test.each([
  ["falta separar", 60, true],
  ["tudo separado", 0, false],
])("a OS de kit mostra os produtos separados: %s", async (_, remaining, link) => {
  const order = { ...released, pieces: [], bundleLines: [{ productId: "crate", name: "Caixa montada", perBundle: 2 }] };
  const separation = { consumed: 0, cancelled: false, lost: 0 };
  const separations = [
    { ...separation, id: "s1", quantity: 30 },
    { ...separation, id: "s2", quantity: 50, consumed: 10, cancelled: true },
  ];
  const paths: string[] = [];
  portal(
    (path) => {
      if (path.endsWith("/capacity")) return { kits: 0, parts: [] };
      if (path === "planning/products") return [];
      if (path.startsWith("planning/")) {
        paths.push(path);
        return [{ orderId: order.id, orderNumber: order.number, remaining, separations, held: {} }];
      }
      return path === base ? page([order]) : order;
    },
    ["production.read", "planning.read"],
  );
  await open();
  await click(/OS-0019/);
  expect(await screen.findByText("Produtos separados: 40 de 100 unidades.")).toBeTruthy();
  expect(paths).toEqual(["planning/products/toy/versions/1/orders"]);
  expect(!!screen.queryByRole("button", { name: "Separar no Planejamento" })).toBe(link);
  if (!link) return;
  await click("Separar no Planejamento");
  expect(await screen.findByRole("heading", { name: "Montagem por ficha" })).toBeTruthy();
  await settled();
});

/**
 * Dia na fábrica, A2-23 e A2-24: o encerramento do intermediário traz o custo que o ERP calcula (R$ 280,00, com os R$ 12,50 de
 * serviço dos terceiros à parte no texto, R1-07) e a perda digitada entra nele pelo custo médio (2 PL a R$ 5,00); sem
 * alteração, a tela não manda o valor e o servidor grava a conta exata dele.
 */
test("o encerramento do intermediário traz o custo calculado com a perda, e sem alteração o servidor grava o calculado", async () => {
  await costedOrder(
    { estimated: true, checked: true },
    { reason: "Fim do lote", materials: [{ materialId: "mdf", quantity: "2" }] },
  );
  await click("Encerrar OS");
  const cost = await screen.findByLabelText<HTMLInputElement>("Custo total apurado (R$)");
  await waitFor(() => expect(cost.value).toBe("280,00"));
  expect(cost.closest(".closure-cost")?.textContent).toContain("serviço reconhecido dos terceiros (R$\u00a012,50).");
  await enter("Perda de Placa de MDF", "2");
  expect(cost.value).toBe("290,00");
  await enter("Motivo do encerramento", "Fim do lote");
  await click("Confirmar encerramento");
  await screen.findByRole("heading", { name: "OS encerrada" });
  await settled();
});

test("quem vê custos ajusta o custo calculado do intermediário", async () => {
  await costedOrder(
    { estimated: true, checked: true },
    { reason: "Fim do lote", totalCost: "295", materials: [{ materialId: "mdf", quantity: "2" }] },
  );
  await click("Encerrar OS");
  await enter("Motivo do encerramento", "Fim do lote");
  await enter("Custo total apurado (R$)", "295");
  await enter("Perda de Placa de MDF", "2");
  expect(screen.getByLabelText<HTMLInputElement>("Custo total apurado (R$)").value).toBe("295");
  await click("Confirmar encerramento");
  await screen.findByRole("heading", { name: "OS encerrada" });
  await settled();
});

/** Dia na fábrica, A2-23: o PCP, com "Encerrar OS" e sem custos, encerra a OS de intermediário sem ver nem informar o custo. */
test("o PCP sem custos encerra a OS de intermediário e o ERP grava o custo calculado", async () => {
  economy = costed;
  const order = {
    ...released,
    output: { materialId: "pl", materialCode: "PL-B", materialName: "Placa branca", unitId: "pl", unitCode: "PL" },
  };
  const bodies: unknown[] = [];
  const asked: string[] = [];
  portal(
    (path, init) => {
      asked.push(path);
      if (path === base) return page([order]);
      if (path.endsWith("/closure")) bodies.push(JSON.parse(String(init.body)));
      if (path.includes("/finished-receipts")) return receiptTotals({ received: 0, lost: 0, stock: 0, remaining: 0 });
      if (path.endsWith("/receipt-lines")) return [];
      return order;
    },
    [...grants, "production.receive", "production.close"],
  );
  await open();
  await click(/Carrinho de madeira/);
  fireEvent.click(await screen.findByText("Encerrar OS"));
  expect(screen.getByText("O ERP calcula e grava o custo apurado desta OS ao encerrar.")).toBeTruthy();
  expect(screen.queryByLabelText("Custo total apurado (R$)")).toBeNull();
  await enter("Motivo do encerramento", "Fim do lote");
  await click("Confirmar encerramento");
  await waitFor(() => expect(bodies).toEqual([{ reason: "Fim do lote" }]));
  expect(asked.some((path) => path.endsWith("/closure-cost"))).toBe(false);
  await settled();
});

/** Estoque de peças: a OS que recebeu peças do estoque mostra quantas e, para quem vê custos, o valor delas. */
test("a aba Consumo mostra as peças do estoque e o R$ só para quem vê custos", async () => {
  economy = { ...costed, stockParts: { quantity: 5, amount: "50.00" } };
  await openReleased();
  fireEvent.click(await screen.findByRole("tab", { name: "Consumo" }));
  expect(await screen.findByText("Peças do estoque: 5 · R$ 50,00")).toBeTruthy();
  cleanup();
  economy = { saving: null, excess: null, net: null, materials: [], stockParts: { quantity: 1200, amount: null } };
  await openReleased();
  fireEvent.click(await screen.findByRole("tab", { name: "Consumo" }));
  expect(await screen.findByText("Peças do estoque: 1.200")).toBeTruthy();
  expect(screen.getByText("Nenhum apontamento de material nesta OS.")).toBeTruthy();
  cleanup();
  economy = { ...costed, stockParts: { quantity: 5, amount: null } };
  await openReleased();
  fireEvent.click(await screen.findByRole("tab", { name: "Consumo" }));
  expect(await screen.findByText("Peças do estoque: 5 · sem custo")).toBeTruthy();
  cleanup();
  economy = costed;
  await openReleased();
  fireEvent.click(await screen.findByRole("tab", { name: "Consumo" }));
  await screen.findByRole("table", { name: "Consumo da ordem" });
  expect(screen.queryByText(/Peças do estoque/)).toBeNull();
  await settled();
});

const cutReport = {
  requestId: "cut",
  pieceIndex: 0,
  stepIndex: 1,
  quantity: 40,
  lost: 0,
  consumption: [],
  actor: "Ana",
  occurredAt: "2026-11-27T15:00:00Z",
};
const painting = {
  ...idle,
  pieces: [
    {
      pieceIndex: 0,
      name: "Roda",
      total: "400",
      steps: [
        { stepIndex: 0, name: "Corte", ...idleStage, completed: "400", available: "0" },
        { stepIndex: 1, name: "Pintura", ...idleStage, completed: "40", available: "360" },
      ],
    },
  ],
  reports: [cutReport],
};

/** Revisão 6: a OS lista os apontamentos de todas as etapas, e quem corrige a OS estorna dali, sem passar pelo Kanban. */
test("a OS lista os apontamentos por peça e etapa e estorna o apontamento errado", async () => {
  progress = painting;
  const sent: unknown[] = [];
  portal(
    (path, init) => {
      if (path === base) return page([released]);
      if (path.endsWith("/receipt-lines")) return [];
      if (!/report-reversals\/[\w-]+$/.test(path)) return released;
      sent.push(JSON.parse(String(init.body)));
      progress = { ...painting, reports: [{ ...cutReport, reversed: true }] };
      return progress;
    },
    [...grants, "production.correct"],
  );
  await open();
  await click(/OS-0019/);
  const history = await screen.findByRole("region", { name: "Apontamentos" });
  expect(within(history).getByRole("row", { name: /Roda Pintura/ })).toBeTruthy();
  expect(within(history).getByText("Ana")).toBeTruthy();
  fireEvent.click(within(history).getByRole("button", { name: "Estornar" }));
  await click("Estornar apontamento");
  expect(await within(history).findByText("Estornado")).toBeTruthy();
  expect(within(history).getByText("Apontamento estornado.")).toBeTruthy();
  expect(sent).toEqual([{ reportId: "cut" }]);
  expect(within(history).queryByRole("button", { name: "Estornar" })).toBeNull();
  await settled();
});

/** Varredura V17: o aviso do estorno concorda com a quantidade, "1 peça" sem artigo, como "60 peças". */
test("o aviso do estorno de uma peça fica no singular", async () => {
  const ignore = () => undefined;
  const reversal = (
    <ReportReversal orderId="o" report={{ ...cutReport, quantity: 1 }} done={ignore} start={ignore} refused={ignore} />
  );
  renderWithPlant(reversal, {
    api: vi.fn(),
  });
  fireEvent.click(screen.getByRole("button", { name: "Estornar" }));
  expect(await screen.findByText("O estorno devolve 1 peça à etapa e o consumo ao estoque.")).toBeTruthy();
});

test("sem Estornar apontamento a OS lista os apontamentos sem Estornar", async () => {
  progress = painting;
  portal((path) => (path === base ? page([released]) : path.endsWith("/receipt-lines") ? [] : released));
  await open();
  await click(/OS-0019/);
  const history = await screen.findByRole("region", { name: "Apontamentos" });
  expect(within(history).getByRole("row", { name: /Roda Pintura/ })).toBeTruthy();
  expect(within(history).queryByRole("button", { name: "Estornar" })).toBeNull();
  await settled();
});

/** Varredura V20: a linha do tempo da OS encerrada segue a ordem dos fatos, com a liberação antes do encerramento. */
test("a linha do tempo da OS encerrada vai da criação à liberação e ao encerramento", async () => {
  const closed = { ...released, status: "closed", closureReason: "Fim do turno", closedAt: "2026-11-28T10:00:00Z" };
  portal((path) => (path === base ? page([closed]) : path.endsWith("/receipt-lines") ? [] : closed));
  await open();
  await click(/OS-0019/);
  const history = await screen.findByLabelText("Histórico da OS");
  expect([...history.querySelectorAll("dt")].map((dt) => dt.textContent)).toEqual([
    "Criação",
    "Liberação",
    "Encerramento",
  ]);
  await settled();
});

/** Varredura V09: a recusa da conferência anterior some no novo envio, enquanto ele grava. */
test("a recusa da conferência anterior some enquanto a nova entrada grava", async () => {
  let puts = 0;
  let answer: (reply: Response) => void = () => undefined;
  portal(
    (path, init) => {
      if (path === base) return page([released]);
      if (path === base + "/" + released.id) return released;
      if (init.method !== "PUT") return receiptTotals({ received: 0, remaining: 100, stock: 0 });
      if (++puts === 1)
        return new Response(
          JSON.stringify({ error: "A conferência passa do que a última etapa do roteiro concluiu" }),
          {
            status: 409,
          },
        );
      return new Promise<Response>((resolve) => (answer = resolve));
    },
    [...grants, "production.receive"],
  );
  await open();
  await click(/OS-0019/);
  await click("Conferir produtos");
  await enter("Unidades conferidas", "6");
  await click("Confirmar entrada");
  expect(await screen.findByText(/Entrada recusada/)).toBeTruthy();
  await enter("Unidades conferidas", "5");
  await click("Confirmar entrada");
  await waitFor(() => expect(puts).toBe(2));
  expect(screen.queryByText(/Entrada recusada/)).toBeNull();
  await act(async () => answer(new Response(JSON.stringify(receiptTotals({ received: 5, remaining: 95, stock: 5 })))));
  expect(await screen.findByText("Entrada confirmada de 5 unidades.")).toBeTruthy();
  await settled();
});
/** A2-27 (dia na fábrica): a conferência que entra com divergência aberta na OS diz se a cobriu. */
test("a conferência que cobre a divergência aberta diz isso", async () => {
  portal(
    (path, init) => {
      if (path === base) return page([released]);
      if (path === base + "/" + released.id) return released;
      if (init.method === "PUT") return receiptTotals({ received: 6, remaining: 94, stock: 0, missing: 0 });
      return receiptTotals({ received: 5, remaining: 95, stock: 0, missing: 1 });
    },
    [...grants, "production.receive"],
  );
  await open();
  await click(/OS-0019/);
  await click("Conferir produtos");
  await enter("Unidades conferidas", "1");
  await click("Confirmar entrada");
  expect(
    await screen.findByText(
      "Entrada confirmada de 1 unidade. A entrada cobre a divergência aberta desta OS: concilie em Corrigir conferência.",
    ),
  ).toBeTruthy();
  await settled();
});

/** Varredura V15: o lote da Nova OS para no teto do servidor, o aviso fala em kits e a recusa da prévia fica junto do campo. */
test("a quantidade da Nova OS para no teto e a recusa da prévia aparece junto do campo", async () => {
  const reads: string[] = [];
  availability = () => new Response(JSON.stringify({ error: "Ficha publicada ausente" }), { status: 404 });
  portal((path) => {
    reads.push(path);
    return path === base ? page([]) : path === catalog ? [product] : draft;
  });
  await newOrder();
  expect((await screen.findByRole("alert")).textContent).toBe("Ficha publicada ausente");
  expect(screen.getByLabelText("Quantidade de unidades").getAttribute("max")).toBe("1000000");
  await enter("Quantidade de unidades", "1000001");
  expect((await screen.findByRole("alert")).textContent).toBe("Informe de 1 a 1.000.000 unidades na OS.");
  expect(screen.getByRole("button", { name: "Criar OS" })).toBeTruthy();
  await settled();
});

/** Terceiro dia, Q2-05: o lote da Nova OS acima do teto marca o campo e não cria a OS; a frase já está na tela. */
test("o lote da Nova OS fora da faixa marca o campo e o Criar OS não envia", async () => {
  const posts: string[] = [];
  portal((path, init) => {
    if (init.method === "PUT" || init.method === "POST") posts.push(path);
    return path === base ? page([]) : path === catalog ? [product] : draft;
  });
  await newOrder();
  const field = screen.getByLabelText("Quantidade de unidades");
  expect(field.getAttribute("aria-invalid")).toBeNull();
  await enter("Quantidade de unidades", "1000001");
  expect((await screen.findByRole("alert")).textContent).toBe("Informe de 1 a 1.000.000 unidades na OS.");
  expect(field.getAttribute("aria-invalid")).toBe("true");
  fireEvent.click(screen.getByRole("button", { name: "Criar OS" }));
  expect(posts).toEqual([]);
  await enter("Quantidade de unidades", "1000000");
  expect(field.getAttribute("aria-invalid")).toBeNull();
  await settled();
});

/**
 * Dia na fábrica, A2-12: o campo numérico aceita "1e3", mas a OS conta kits inteiros: "1e3" e "2.5" têm o aviso dos outros
 * valores inválidos, a prévia não vai ao servidor com eles e Criar OS não cria.
 */
test("a quantidade da Nova OS escrita com expoente ou decimal tem o aviso de kits e não vai ao servidor", async () => {
  const reads: string[] = [];
  const posts: string[] = [];
  portal((path, init) => {
    reads.push(path);
    if (init.method === "PUT" || init.method === "POST") posts.push(path);
    return path === base ? page([]) : path === catalog ? [product] : draft;
  });
  await newOrder();
  for (const typed of ["1e3", "2.5"]) {
    await enter("Quantidade de unidades", typed);
    expect((await screen.findByRole("alert")).textContent).toBe("Informe de 1 a 1.000.000 unidades na OS.");
    fireEvent.click(screen.getByRole("button", { name: "Criar OS" }));
  }
  expect(reads.some((path) => path.includes("quantity=1e3") || path.includes("quantity=2.5"))).toBe(false);
  expect(posts).toEqual([]);
  await settled();
});

/** Dia na fábrica, A2-12: liberada com falta, o título do bloco não diz "Reserva confirmada" acima de "Liberada com falta". */
test("a OS liberada com falta tem o título Reserva com falta, e não Reserva confirmada", async () => {
  const withShortage = {
    ...released,
    shortages: [{ materialId: "mdf", name: "Placa de MDF", unitCode: "PL", quantity: "24" }],
  };
  portal((path) => (path === base ? page([withShortage]) : withShortage));
  await open();
  await click(/OS-0019/);
  expect(await screen.findByRole("heading", { name: "Reserva com falta" })).toBeTruthy();
  expect(screen.queryByText("Reserva confirmada")).toBeNull();
  expect(screen.getByText("Liberada com falta: 24 PL de Placa de MDF.")).toBeTruthy();
  await settled();
});

/** Varredura V02: a OS que o servidor recusa (id inexistente) mostra o motivo, com a tela de pé e o caminho de volta. */
test("a OS recusada pelo servidor mostra o motivo e volta à lista", async () => {
  portal((path) =>
    path === base
      ? page([released])
      : new Response(JSON.stringify({ error: "OS ausente nesta unidade" }), { status: 404 }),
  );
  await open();
  await click(/OS-0019/);
  expect((await screen.findByRole("alert")).textContent).toBe("OS ausente nesta unidade");
  expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
  await click("Voltar para ordens");
  expect(await screen.findByRole("button", { name: /OS-0019/ })).toBeTruthy();
  await settled();
});

/**
 * Varredura V04: a OS encerrada mostra o que aconteceu com cada material, e não o planejado: o reservado, o consumo
 * apontado, a perda do encerramento e o que voltou ao estoque (30 - 24 - 2 = 4). O apontamento não ganha "Estornar".
 */
test("a OS encerrada mostra o reservado, o consumido, a perda e o devolvido", async () => {
  const closed = { ...released, status: "closed", closureReason: "Fim do turno", closedAt: "2026-11-28T10:00:00Z" };
  const cut = {
    requestId: "cut",
    pieceIndex: 0,
    stepIndex: 0,
    quantity: 400,
    consumption: [],
    occurredAt: closed.releasedAt,
  };
  progress = {
    ...idle,
    pieces: [],
    reports: [cut],
    materials: [{ ...idle.materials[0], consumed: "24", remaining: "0" }],
  };
  const line = (stage: string, actual: string, at: number | null) => ({
    pieceIndex: at,
    stepIndex: at,
    stage,
    planned: actual,
    actual,
    amount: null,
    uncosted: false,
  });
  const steps = [line("Corte", "24", 0), line("Encerramento", "2", null)];
  economy = {
    ...noEconomy,
    materials: [
      {
        materialId: "mdf",
        name: "Placa de MDF",
        unitCode: "PL",
        planned: "24",
        actual: "26",
        amount: null,
        uncosted: false,
        steps,
      },
    ],
  };
  portal((path) => (path === base ? page([closed]) : closed), [...grants, "production.correct"]);
  await open();
  await click(/OS-0019/);
  const materials = await screen.findByRole("region", { name: "Materiais da ordem" });
  await within(materials).findByText("Devolvido ao estoque");
  expect(await materialRow("Placa de MDF", materials)).toEqual({
    "Reserva inicial": "30 PL",
    "Consumo apontado": "24 PL",
    "Perda no encerramento": "2 PL",
    "Devolvido ao estoque": "4 PL",
  });
  expect(within(materials).queryByText("Necessário para a OS")).toBeNull();
  expect(within(materials).queryByText("Reserva restante")).toBeNull();
  expect(screen.queryByRole("button", { name: "Estornar" })).toBeNull();
  await settled();
});

const orderRow = (row: HTMLElement) => [...row.querySelectorAll("td")].map((cell) => cell.textContent);

/** Itens 86 a 88: a lista por situação, com busca no servidor e colunas; a visão do setor não tem andamento. */
test("a lista de ordens tem abas, busca por OS ou produto e o andamento de cada OS", async () => {
  const urls: string[] = [];
  const done = { ...released, id: "done", number: 7, status: "closed", checked: 1000, quantity: 1200 };
  portal(() => page([]), ["production.read"]);
  const answer = vi.mocked(fetch).getMockImplementation();
  vi.mocked(fetch).mockImplementation(async (url, init) => {
    const query = String(url).split("production-orders?")[1];
    if (query === undefined) return checkNotNull(answer, "respostas")(url, init);
    urls.push(query);
    if (query.includes("q=")) return new Response(JSON.stringify(page([])));
    return new Response(JSON.stringify(page([query === "status=closed" ? done : { ...released, checked: 58 }])));
  });
  await open();
  const table = await screen.findByRole("table", { name: "Ordens da unidade" });
  expect(
    within(table)
      .getAllByRole("columnheader")
      .map((th) => th.textContent),
  ).toEqual(["OS", "Produto", "Quantidade", "Andamento", "Criada em"]);
  expect(orderRow(within(table).getAllByRole("row")[1])).toEqual([
    "OS-0019",
    product.name,
    "100 unidades",
    "58 de 100",
    "27/11/2026, 09:30",
  ]);
  await openOrdersTab("Encerradas");
  expect(orderRow((await screen.findByText("OS-0007")).closest("tr") ?? document.body)[3]).toBe("1.000 de 1.200");
  await enter("Buscar por OS ou produto", "vila ");
  expect(await screen.findByText("Nenhuma OS com “vila” nesta aba.")).toBeTruthy();
  await click("Limpar busca");
  expect(document.activeElement).toBe(screen.getByLabelText("Buscar por OS ou produto"));
  expect(await screen.findByText("OS-0007")).toBeTruthy();
  expect(urls).toEqual(["status=released", "status=closed", "status=closed&q=vila", "status=closed"]);
  await settled();
});

test("a lista do setor não mostra andamento, e a aba vazia diz qual situação não tem OS", async () => {
  portal((path) => (path === base ? page([{ ...released, partial: true }]) : released), ["production.read"]);
  await open();
  await screen.findByText("OS-0019");
  expect(screen.queryByRole("columnheader", { name: "Andamento" })).toBeNull();
  cleanup();
  portal(() => page([]), ["production.read"]);
  await open();
  expect(await screen.findByText("Nenhuma OS aberta nesta unidade.")).toBeTruthy();
  await openOrdersTab("Rascunhos");
  expect(await screen.findByText("Nenhum rascunho de OS nesta unidade.")).toBeTruthy();
  await openOrdersTab("Encerradas");
  expect(await screen.findByText("Nenhuma OS encerrada nesta unidade.")).toBeTruthy();
  await settled();
});

/** Itens 16 e 28: abrir a OS foca o título e dá nome à janela; voltar cai na aba dela, com o foco na linha. */
test("abrir a OS foca o título, e voltar foca a linha na aba da situação dela", async () => {
  portal((path) => (path === base ? page([draft]) : draft));
  await open();
  await click(/OS-0019/);
  expect(await screen.findByRole("heading", { name: product.name, level: 1 })).toBe(document.activeElement);
  await waitFor(() => expect(document.title).toBe("OS-0019 · ERP Fábrica"));
  await click("Voltar para ordens");
  const row = await screen.findByRole("button", { name: /OS-0019/ });
  await waitFor(() => expect(document.activeElement).toBe(row));
  expect(screen.getByRole("tab", { name: "Rascunhos" }).getAttribute("aria-selected")).toBe("true");
  await waitFor(() => expect(document.title).toBe("Ordens de produção · ERP Fábrica"));
  await settled();
});

/** Item 89: a última versão vem preenchida, e "Criar OS" diz o que falta em cada campo, todos de uma vez. */
test("a Nova OS preenche a última versão e diz o que falta em cada campo", async () => {
  const sent: string[] = [];
  portal((path, init) => {
    if (path === base) return page([]);
    if (path === catalog) return [product, { ...product, version: 3 }];
    if (init.method === "PUT") sent.push(String(init.body));
    return draft;
  });
  await open();
  await click("Nova OS");
  await click("Criar OS");
  expect((await screen.findAllByRole("alert")).map((alert) => alert.textContent)).toEqual([
    "Escolha o produto.",
    "Informe de 1 a 1.000.000 unidades na OS.",
  ]);
  expect(document.activeElement).toBe(screen.getByLabelText("Produto"));
  await enter("Produto", product.productId);
  expect(screen.getByLabelText("Versão da ficha")).toHaveProperty("value", "3");
  await click("Criar OS");
  expect(document.activeElement).toBe(screen.getByLabelText("Quantidade de unidades"));
  expect(sent).toEqual([]);
  await enter("Quantidade de unidades", "5");
  expect(screen.queryByRole("alert")).toBeNull();
  await click("Criar OS");
  await waitFor(() => expect(sent).toEqual(['{"productId":"toy","version":3,"quantity":5}']));
  await settled();
});

/** Sem o poupado, 30 necessários, 6 disponíveis e 20 de falta não fecham a conta. */
test("a prévia da Nova OS mostra na linha o que o estoque de peças já cobre", async () => {
  availability = [{ ...short[0], spared: "4", shortage: "20" }];
  portal((path) => (path === base ? page([]) : path === catalog ? [product] : draft));
  await newOrder();
  expect(await screen.findByText("Poupado pelas peças do estoque: 4 PL")).toBeTruthy();
  await settled();
});

test("a prévia da Nova OS diz que a ficha não tem material e quando a leitura falha", async () => {
  availability = [];
  portal((path) => (path === base ? page([]) : path === catalog ? [product] : draft));
  await newOrder();
  expect(await screen.findByText("Esta ficha não exige reserva de material.")).toBeTruthy();
  cleanup();
  availability = () => new Response("", { status: 503 });
  portal((path) => (path === base ? page([]) : path === catalog ? [product] : draft));
  await newOrder();
  expect(await screen.findByText("Não foi possível carregar os materiais desta OS.")).toBeTruthy();
  await settled();
});

/** Itens 91 e 96: o encerramento abre pelo botão do alto, e a economia zerada não aparece. */
test("Encerrar OS abre e fecha o painel no alto, também a partir do Consumo", async () => {
  economy = { ...costed, saving: "0.00", excess: "0.00", net: "0.00" };
  await openReleased([...grants, "production.close"]);
  const button = await screen.findByRole("button", { name: "Encerrar OS" });
  expect(screen.queryByRole("button", { name: /Economia/ })).toBeNull();
  expect(button.getAttribute("aria-expanded")).toBe("false");
  expect(screen.queryByRole("region", { name: "Encerramento da OS" })).toBeNull();
  fireEvent.click(screen.getByRole("tab", { name: "Consumo" }));
  fireEvent.click(button);
  expect(screen.getByRole("tab", { name: "Ordem" }).getAttribute("aria-selected")).toBe("true");
  expect(screen.getByRole("region", { name: "Encerramento da OS" })).toBeTruthy();
  expect(button.getAttribute("aria-expanded")).toBe("true");
  fireEvent.click(button);
  expect(screen.queryByRole("region", { name: "Encerramento da OS" })).toBeNull();
  await settled();
});
