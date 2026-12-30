import React from "react";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { AppShell } from "../packages/app/src/AppShell";
import { PriceSimulation } from "../packages/costs/src";
import { ShiftDashboard } from "../packages/dashboard/src";
import { OutsourcingPage } from "../packages/outsourcing/src";
import { PlanningPage } from "../packages/planning/src";
import { IntermediateReceipt } from "../packages/production/src/components/IntermediateReceipt";
import { KitRecount } from "../packages/production/src/components/KitRecount";
import { PurchasesPage } from "../packages/purchasing/src";
import { SalesPage } from "../packages/sales/src";
import { ApiError } from "../packages/shared/src/api/http";
import { EntryForm } from "../packages/shared/src/ui/EntryForm";
import { renderWithPlant } from "./support/renderWithPlant";
import { emptyStatement, OPEN_LOTS_PATH, withoutPartners } from "./support/withoutPartners";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { checkNotNull } from "./support/checkNotNull";
import { fortnightItem, fortnightView } from "./support/fortnight";
import { field } from "./support/field";
import { settled } from "./support/settled";
import { receiptTotals } from "./support/production";

const key = "7f480b4c-bde2-4585-8ad8-369ba08c3300";
const product = { productId: "toy", name: "Kit", version: 1 };
const material = { id: "mdf", name: "Placa", unitId: "un", unitCode: "PL", canReceive: true };
const balance = { opening: 0, produced: 30, sold: 10, available: 20 };
function mock(read: (path: string) => unknown) {
  const fn = vi.fn(async (p: string, m?: string) => (m === "PUT" ? {} : read(p)));
  return { fn };
}
type Api = Parameters<typeof renderWithPlant>[1]["api"];
/** Página única de uma lista paginada pelo servidor. */
const page = (items: unknown[]) => ({ items, next: null });
const show = (ui: React.ReactElement, api: Api, actions: Action[] = []) => renderWithPlant(ui, { api, actions });
const sheet = { productId: "toy", version: 1 };
async function send(label: string) {
  fireEvent.click(await screen.findByRole("button", { name: label, hidden: true }));
  await settled();
}
async function sent(fn: ReturnType<typeof vi.fn>, path: string, body: unknown) {
  await waitFor(() => expect(fn).toHaveBeenCalledWith(expect.stringContaining(path), "PUT", body));
}
test("compras filtram período e fornecedor e estornam pela origem", async () => {
  const row = {
    id: "p1",
    materialId: "mdf",
    date: "2026-11-27",
    supplier: "Serraria",
    quantity: "10",
    amount: "140",
    reversed: false,
  };
  const m = mock((path) =>
    path === "purchases/materials"
      ? [material, { ...material, id: "inactive", canReceive: false }]
      : path.startsWith("purchases/summary")
        ? { quantity: "10", amount: "140", last: "14", average: "14" }
        : path.startsWith("purchases")
          ? { items: path.includes("supplier=outra") ? [] : [row, { ...row, id: "p2", reversed: true }], next: null }
          : {},
  );
  show(<PurchasesPage />, m.fn, ["purchases.write"]);
  await field("Matéria-prima", "mdf|un");
  await field("Fornecedor", "Serraria");
  await field("Data da compra", "2026-11-27");
  // ADR 0016: a quantidade digitada tem no máximo duas casas; a 3ª é cortada enquanto se digita, como no dinheiro.
  await field("Quantidade comprada", "10,125");
  expect(screen.getByLabelText<HTMLInputElement>("Quantidade comprada").value).toBe("10,12");
  await field("Quantidade comprada", "10");
  // Ponto vira vírgula e o que passa de duas casas é cortado enquanto a pessoa digita.
  await field("Valor total (R$)", "140.567");
  expect(screen.getByLabelText<HTMLInputElement>("Valor total (R$)").value).toBe("140,56");
  await send("Registrar compra");
  await sent(m.fn, "purchases/", {
    materialId: "mdf",
    unitId: "un",
    supplier: "Serraria",
    date: "2026-11-27",
    quantity: "10",
    amount: "140.56",
  });
  await field("Material", "mdf");
  await field("Pesquisar fornecedor", "Serr");
  await field("Data inicial", "2026-11-26");
  await field("Data final", "2026-11-28");
  await screen.findByText(/Custo médio: R\$ 14,00/);
  fireEvent.click(screen.getByRole("button", { name: "Estornar" }));
  await send("Estornar compra");
  await waitFor(() => expect(m.fn).toHaveBeenCalledWith("purchases/p1/reversal", "PUT"));
  await field("Pesquisar fornecedor", "outra");
  await waitFor(() => expect(screen.queryByRole("row", { name: /Serraria/ })).toBeNull());
  expect(m.fn).toHaveBeenCalledWith(
    "purchases?materialId=mdf&supplier=outra&from=2026-11-26&until=2026-11-28",
    "GET",
    undefined,
    expect.anything(),
  );
  await settled();
});
test("a origem de um estorno no painel abre a compra correspondente", async () => {
  const purchase = {
    id: "invoice",
    materialId: "mdf",
    date: "2026-11-27",
    supplier: "Serraria",
    quantity: "10",
    amount: "140",
    reversed: true,
  };
  const m = mock((p) =>
    p === "purchases/materials"
      ? [material]
      : {
          items: p.includes("id=invoice")
            ? [purchase]
            : [purchase, { ...purchase, id: "other", supplier: "Outro fornecedor" }],
          next: null,
        },
  );
  const view = show(<PurchasesPage purchaseId="invoice" />, m.fn);
  await screen.findByRole("row", { name: /Serraria.*Estornada/ });
  expect(screen.queryByText(/Outro fornecedor/)).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Ver todas as compras" }));
  expect(view.navigate).toHaveBeenCalledWith({ page: "purchases" });
  view.rerender(<PurchasesPage />);
  expect(await screen.findByText(/Outro fornecedor/)).toBeTruthy();
});
test("terceiros exibem remessa parcial e lançam o retorno", async () => {
  const s = {
    id: "ship",
    number: 7,
    piece: "Roda",
    partner: "Oficina",
    date: "2026-11-27",
    quantity: 100,
    lotNumber: 104,
    contractUnit: "piece",
    delivered: 60,
    pending: 40,
    withPartner: 40,
    unitPrice: "2",
    supplements: [],
    serviceOnReturned: "120",
    deliveries: [{ id: "r", date: "2026-11-27", returned: 60, lost: 0, note: "Parcial" }],
  };
  const m = mock((p) =>
    p === "outsourcing/orders"
      ? [
          {
            id: "os",
            number: 7,
            productName: "Kit",
            status: "released",
            pieces: [
              { name: "Roda", registered: true, steps: ["Corte", "Pintura"] },
              { name: "Eixo", registered: false, steps: ["Corte"] },
            ],
            kits: true,
            productSteps: [],
          },
        ]
      : p === "outsourcing/summary"
        ? [{ contractUnit: "piece", lots: 2, planned: 200, delivered: 120, pending: 40, lost: 0 }]
        : p.startsWith("outsourcing?q=")
          ? page([])
          : p === OPEN_LOTS_PATH
            ? page([s, { ...s, id: "done" }])
            : s,
  );
  show(<OutsourcingPage />, withoutPartners(m.fn), ["outsourcing.write"]);
  expect(
    await screen.findByText(/Peças da OS sem vínculo com o cadastro não vão a terceiros: OS-0007 · Eixo/),
  ).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Nova remessa" }));
  expect(screen.queryByRole("option", { name: /Eixo/ })).toBeNull();
  // R1-07: a remessa por peça escolhe a etapa que o terceiro faz.
  expect(screen.getByRole("option", { name: "OS-0007 · Kit · Roda · Pintura por peça" })).toBeTruthy();
  await field("OS e serviço", "os|0|1");
  fireEvent.change(await screen.findByLabelText("Terceiro", { selector: "input" }), { target: { value: "Oficina" } });
  await field("Data de envio", "2026-11-27");
  await field("Quantidade enviada", "100");
  await field("Valor unitário do serviço", "2");
  await send("Registrar remessa");
  await sent(m.fn, "outsourcing/", {
    orderId: "os",
    pieceIndex: 0,
    stepIndex: 1,
    partner: "Oficina",
    date: "2026-11-27",
    quantity: 100,
    unitPrice: "2",
  });
  await field("Data do retorno", "2026-11-28");
  await field("Devolvidas", "35");
  await field("Perda confirmada", "5");
  await field("Observação", "Contagem");
  await send("Registrar retorno ou perda");
  await sent(m.fn, "ship/returns/", { date: "2026-11-28", returned: 35, lost: 5, note: "Contagem" });
  await field("Pesquisar OS, peça ou terceiro", "inexistente");
  expect(screen.queryByText(/40 pendentes/)).toBeNull();
});
test("abre o lote indicado no painel, discrimina a unidade e repõe perdas antes da entrega final", async () => {
  const lot = {
    id: "kit",
    lotNumber: 104,
    orderId: "os",
    number: 7,
    piece: "Vila",
    partner: "Oficina",
    date: "2021-01-03",
    quantity: 100,
    unitPrice: "2.00",
    contractUnit: "kit",
    delivered: 95,
    pending: 5,
    withPartner: 0,
    releaseOnCompletion: true,
    supplements: [],
    deliveries: [{ id: "r", date: "2026-11-27", returned: 95, lost: 5, note: "Avaria" }],
  };
  const m = mock((p) =>
    p === "outsourcing/orders"
      ? [{ id: "os", number: 7, productName: "Vila", pieces: [], kits: true, productSteps: [] }]
      : p === "outsourcing/summary"
        ? []
        : /^outsourcing\/[\da-f-]{36}$/.test(p)
          ? { ...lot, id: p.slice("outsourcing/".length), lotNumber: 105, delivered: 0, deliveries: [] }
          : page([
              {
                ...lot,
                id: "done",
                lotNumber: 103,
                date: "2024-12-30",
                delivered: 100,
                pending: 0,
                releasedOn: "2026-11-30",
                supplements: [{ id: "s", date: "2026-11-30", quantity: 5, note: "Substituição de avarias" }],
              },
              lot,
            ]),
  );
  show(<OutsourcingPage lotId="kit" />, withoutPartners(m.fn), ["outsourcing.write"]);
  expect(await screen.findByText("95% concluído")).toBeTruthy();
  expect(screen.getByText(/Envio em 03\/01\/2021 · Semana 53 de 2020/)).toBeTruthy();
  expect(screen.getByText(/liberação aguarda/i)).toBeTruthy();
  await field("Data do complemento", "2026-11-30");
  await field("Quantidade de reposição", "5");
  await field("Motivo do complemento", "Reposição");
  await send("Registrar complemento");
  await sent(m.fn, "kit/supplements/", { date: "2026-11-30", quantity: 5, note: "Reposição" });
  expect(await screen.findByText("Complemento do lote 104 registrado.")).toBeTruthy();
  expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Lote 104 · Vila" }));
  fireEvent.click(await screen.findByRole("button", { name: /Lote 103/ }));
  expect(await screen.findByText(/R\$ 200,00 liberados/)).toBeTruthy();
  expect(screen.getByText(/Semana 1 de 2025/)).toBeTruthy();
  expect(screen.getByText(/Substituição de avarias/)).toBeTruthy();
  await field("OS e serviço", "os|kit");
  fireEvent.change(await screen.findByLabelText("Terceiro", { selector: "input" }), { target: { value: "Oficina" } });
  await field("Data de envio", "2026-11-27");
  await field("Quantidade enviada", "100");
  await field("Valor unitário do serviço", "2");
  await send("Registrar remessa");
  await sent(m.fn, "outsourcing/", {
    orderId: "os",
    contractUnit: "kit",
    partner: "Oficina",
    date: "2026-11-27",
    quantity: 100,
    unitPrice: "2",
  });
});
test("planejamento mostra o gargalo e simula reposição", async () => {
  const m = mock((p) =>
    p === "stock/materials"
      ? [material]
      : p === "planning/products"
        ? [product]
        : p === "planning/fortnight"
          ? fortnightView()
          : p.endsWith("/orders")
            ? []
            : p.includes("capacity")
              ? {
                  kits: 5,
                  parts: [{ partId: "r", name: "Roda", perKit: 2, ready: 10, reserved: 0, free: 10, kits: 5 }],
                }
              : { consumed: "25", physical: "50", available: "20", unit: "PL", reorder: true },
  );
  show(<PlanningPage />, m.fn, ["planning.write", "stock.read"]);
  await field("Ficha publicada", "toy|1");
  await screen.findByText(/Capacidade de montagem: 5/);
  expect(screen.queryByRole("button", { name: "Movimentar peças" })).toBeNull();
  await field("Material", "mdf");
  await field("De", "2026-11-01");
  await field("Até", "2026-11-27");
  await send("Simular reposição");
  await screen.findByText(/Consumo no período: 25/);
  expect(
    m.fn.mock.calls.some(([url]) => String(url).includes("basis=physical") && !String(url).includes("threshold=")),
  ).toBe(true);
  // ADR 0016: o limite digitado tem no máximo duas casas; a 3ª é cortada enquanto se digita e a consulta leva o ponto.
  await field("Limite na unidade do material", "25.125");
  expect(screen.getByLabelText<HTMLInputElement>("Limite na unidade do material").value).toBe("25,12");
  await send("Simular reposição");
  await waitFor(() => expect(m.fn.mock.calls.some(([url]) => String(url).includes("threshold=25.12"))).toBe(true));
  await screen.findByText(/Consumo no período: 25/);
  await settled();
});
test("reposição recupera a consulta e mostra saldo acima do consumo", async () => {
  let failed = false;
  const m = mock((path) => {
    if (path === "stock/materials") return [material];
    if (path === "planning/fortnight") return fortnightView();
    if (!path.startsWith("planning/replenishment?")) return [];
    if (!failed) {
      failed = true;
      throw Error("indisponível");
    }
    return { consumed: "6", physical: "10", available: "10", unit: "PL", reorder: false };
  });
  show(<PlanningPage />, m.fn, ["stock.read"]);
  await field("Material", "mdf");
  await send("Simular reposição");
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByText(/Saldo suficiente/)).toBeTruthy();
  await settled();
});
test("ficha aberta pelo painel simula, separa componentes pela OS e libera o restante", async () => {
  let separated = false;
  const fn = vi.fn(async (path: string, method?: string) => {
    if (path === "planning/products") return [product];
    if (path === "stock/materials") return [material];
    if (path.endsWith("/capacity"))
      return {
        kits: separated ? 4 : 5,
        parts: [
          {
            partId: "c",
            name: "Casinha",
            perKit: 2,
            ready: 10,
            reserved: separated ? 2 : 0,
            free: separated ? 8 : 10,
            kits: separated ? 4 : 5,
          },
        ],
      };
    if (path.endsWith("/orders"))
      return [
        {
          orderId: "os",
          orderNumber: 13,
          remaining: separated ? 9 : 10,
          separations: separated ? [{ id: "sep", quantity: 1, consumed: 0, cancelled: false, lost: 0 }] : [],
        },
      ];
    if (method === "PUT") {
      separated = !path.endsWith("/cancellation");
      return {};
    }
    return fortnightView({ materials: [fortnightItem({ id: "m", name: "Placa branca", unit: "PL", total: "25" })] });
  });
  show(<PlanningPage sheet={sheet} />, fn, ["planning.write", "stock.read"]);
  await screen.findByText("Placa branca");
  expect(await screen.findByText(/Capacidade de montagem: 5/)).toBeTruthy();
  await field("OS da montagem", "os");
  await field("Unidades para simular", "6");
  await send("Simular separação");
  expect(await screen.findByText(/Faltam 2 peças/)).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Limpar simulação" }));
  await field("Unidades para simular", "1");
  await send("Simular separação");
  await screen.findByText("Capacidade depois de separar: 4 unidades");
  expect(fn.mock.calls.some(([, method]) => method === "PUT")).toBe(false);
  await send("Confirmar separação");
  await screen.findByText(/Capacidade de montagem: 4/);
  await field("OS da montagem", "os");
  // A2-32: cancelar pede confirmação; "Manter separação" não envia nada.
  const cancellation = () => fn.mock.calls.some(([path]) => path === "planning/orders/os/separations/sep/cancellation");
  await send("Cancelar separação");
  expect(screen.getByText("As peças de 1 unidade ainda não conferida voltam ao saldo livre.")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Manter separação" }));
  expect(cancellation()).toBe(false);
  await send("Cancelar separação");
  fireEvent.click(screen.getByRole("button", { name: "Liberar saldo" }));
  await screen.findByText(/Capacidade de montagem: 5/);
  expect(cancellation()).toBe(true);
  await settled();
});
test("a prévia da separação usa primeiro as peças que a OS guarda, depois as livres (R2-06)", async () => {
  const fn = vi.fn(async (path: string) => {
    if (path === "planning/products") return [product];
    if (path === "stock/materials") return [material];
    if (path.endsWith("/capacity"))
      return { kits: 1, parts: [{ partId: "p", name: "Parede", perKit: 4, ready: 12, reserved: 8, free: 4, kits: 1 }] };
    if (path.endsWith("/orders"))
      return [{ orderId: "os", orderNumber: 7, remaining: 5, separations: [], held: { p: 8 } }];
    return fortnightView();
  });
  show(<PlanningPage sheet={sheet} />, fn, ["planning.write", "stock.read"]);
  expect(await screen.findByText(/Capacidade de montagem: 1/)).toBeTruthy();
  const cell = (label: string) => document.querySelector(`td[data-label="${label}"]`)?.textContent;
  await field("OS da montagem", "os");
  await field("Unidades para simular", "2");
  await send("Simular separação");
  await screen.findByText("Capacidade depois de separar: 1 unidade");
  expect([cell("Reservadas"), cell("Livres")]).toEqual(["8→após separar 8", "4→após separar 4"]);
  expect(screen.getByRole("button", { name: "Confirmar separação" })).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Limpar simulação" }));
  await field("Unidades para simular", "3");
  await send("Simular separação");
  await screen.findByText("Capacidade depois de separar: 0 unidades");
  expect([cell("Reservadas"), cell("Livres")]).toEqual(["8→após separar 12", "4→após separar 0"]);
  fireEvent.click(screen.getByRole("button", { name: "Limpar simulação" }));
  await field("Unidades para simular", "5");
  await send("Simular separação");
  expect(await screen.findByText("Faltam 8 peças de Parede.")).toBeTruthy();
  // Terceiro dia, T2-03: com falta, a separação não tira nenhuma peça: a tabela fica como está, sem livre negativo.
  expect([cell("Reservadas"), cell("Livres")]).toEqual(["8", "4"]);
});
/** Terceiro dia, T2-04: a simulação mostra os números grandes com separador de milhar, como o resto do sistema. */
test("a simulação de separação mostra os números grandes com separador de milhar", async () => {
  const parts = [{ partId: "p", name: "Parede", perKit: 4, ready: 1200000, reserved: 0, free: 1200000, kits: 300000 }];
  const fn = vi.fn(async (path: string) => {
    if (path === "planning/products") return [product];
    if (path === "stock/materials") return [material];
    if (path.endsWith("/capacity")) return { kits: 300000, parts };
    if (path.endsWith("/orders"))
      return [{ orderId: "os", orderNumber: 7, remaining: 1000000, separations: [], held: {} }];
    return fortnightView();
  });
  show(<PlanningPage sheet={sheet} />, fn, ["planning.write", "stock.read"]);
  const cell = (label: string) => document.querySelector(`td[data-label="${label}"]`)?.textContent;
  expect(await screen.findByText("Físico 1.200.000 · 4 por unidade")).toBeTruthy();
  await field("OS da montagem", "os");
  await field("Unidades para simular", "1000000");
  await send("Simular separação");
  expect(await screen.findByText("Faltam 2.800.000 peças de Parede.")).toBeTruthy();
  expect([cell("Reservadas"), cell("Livres")]).toEqual(["0", "1.200.000"]);
  fireEvent.click(screen.getByRole("button", { name: "Limpar simulação" }));
  await field("Unidades para simular", "1000");
  await send("Simular separação");
  await screen.findByText("Capacidade depois de separar: 299.000 unidades");
  expect([cell("Reservadas"), cell("Livres")]).toEqual(["0→após separar 4.000", "1.200.000→após separar 1.196.000"]);
});
test("consulta de montagem recupera as OS e permite conferir uma separação cancelada em modo leitura", async () => {
  let fail = true;
  const m = mock((path) => {
    if (path === "planning/products") return [product];
    if (path.endsWith("/orders")) {
      if (fail) {
        fail = false;
        throw Error("indisponível");
      }
      return [
        {
          orderId: "os",
          orderNumber: 4,
          remaining: 1,
          separations: [{ id: "s", quantity: 2, consumed: 1, cancelled: true, lost: 0 }],
        },
      ];
    }
    return { kits: 5, parts: [{ partId: "p", name: "Base", perKit: 1, ready: 5, reserved: 0, free: 5, kits: 5 }] };
  });
  const { navigate: open } = show(<PlanningPage sheet={sheet} />, m.fn, ["production.read"]);
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  await field("OS da montagem", "os");
  await field("Unidades para simular", "2");
  await send("Simular separação");
  await screen.findByText("A OS permite separar até 1 unidade.");
  expect(screen.getByText(/Saldo liberado/)).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Confirmar separação" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Cancelar separação" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Abrir conferências da OS" }));
  expect(open).toHaveBeenCalledWith({ page: "order", orderId: "os" });
});
/** O texto do elemento com o espaço comum no lugar do que prende o "R$" ao número. */
const spaced = (element: Element) => element.textContent?.replaceAll("\u00a0", " ");
test("custos exigem taxas por etapa e identificam material sem compra", async () => {
  let fail = true;
  const fn = vi.fn(async (p: string) =>
    p === "costs/products"
      ? [product]
      : p.endsWith("stages")
        ? ["Corte"]
        : p === "costs/stage-rates"
          ? {}
          : fail
            ? Promise.reject(Error())
            : {
                channel: "Loja",
                materials: [
                  { name: "MDF", quantity: "1", unit: "PL", unitCost: null, amount: null },
                  { name: "Parafuso", quantity: "8", unit: "un", unitCost: "0.05", amount: "0.36" },
                  { name: "Cola", quantity: "1", unit: "un", unitCost: "0.04", amount: "0.04" },
                ],
                stages: [{ name: "Corte", minutes: "6", rate: "60", amount: "6.00" }],
                external: "0",
                labor: "6.00",
                materialTotal: null,
                direct: null,
                price: null,
                missing: [],
              },
  );
  show(<PriceSimulation />, fn);
  await field("Produto e versão", "toy|1");
  await field("R$/hora em Corte", "60");
  await field("Serviço externo por unidade (R$)", "0");
  await send("Calcular custo");
  await screen.findByRole("alert");
  fail = false;
  await send("Calcular custo");
  await screen.findByText("R$ 6,40", { exact: true });
  const line = (name: string) => {
    const cells = within(screen.getByRole("table", { name: "Como o custo foi calculado" }));
    const row = checkNotNull(cells.getByRole("cell", { name }).closest("tr"), name);
    return within(row)
      .getAllByRole("cell")
      .slice(1)
      .map((cell) => spaced(cell));
  };
  expect(line("MDF")).toEqual(["1 PL", "Sem custo", "Pendente"]);
  // O servidor manda o preço por unidade já em centavos; o total usa o preço exato (8 × 0,045 = 0,36).
  expect(line("Parafuso")).toEqual(["8 un", "R$ 0,05", "R$ 0,36"]);
  expect(line("Cola")).toEqual(["1 un", "R$ 0,04", "R$ 0,04"]);
  expect(screen.getByRole("status").textContent).toBe(
    "Valor parcial, sem MDF: esses materiais não têm compra registrada nem preço digitado. Lance uma compra ou informe o preço por unidade em Compras.",
  );
  expect(line("Corte")).toEqual(["6 min", "R$ 60,00/h", "R$ 6,00"]);
  // Revalidação R3AN04: a memória do custo quebra o nome longo sem espaço dentro da caixa (regra em costs.css).
  const summary = checkNotNull(screen.getByText("Custo direto por unidade").closest("section"), "resumo");
  expect(summary.className).toBe("quote-memory");
  expect([...summary.querySelectorAll(".price-row")].map(spaced)).toEqual([
    "MateriaisPendente",
    "Mão de obraR$ 6,00",
    "Serviço externoR$ 0,00",
  ]);
  // O custo antigo sai na hora: a tela nunca mostra um valor que não bate com os campos.
  await field("Custo dos materiais", "last");
  expect(screen.queryByText("R$ 6,40", { exact: true })).toBeNull();
  await settled();
});
test("o material com preço em unidade diferente da ficha não se confunde com o que não tem preço", async () => {
  const pending = { quantity: "1", unit: "KG", unitCost: null, amount: null, calculated: false };
  const fn = vi.fn(async (p: string) =>
    p === "costs/products"
      ? [product]
      : p.endsWith("stages")
        ? ["Corte"]
        : {
            channel: "",
            materials: [
              { name: "Placa crua", ...pending },
              { name: "Cola", ...pending },
            ],
            stages: [{ name: "Corte", minutes: "6", rate: "60", amount: "6.00" }],
            external: "0",
            labor: "6.00",
            materialTotal: null,
            direct: null,
            price: null,
            missing: [{ gap: "unit", name: "Placa crua" }],
          },
  );
  show(<PriceSimulation />, fn);
  await field("Produto e versão", "toy|1");
  await field("R$/hora em Corte", "60");
  await send("Calcular custo");
  await screen.findByRole("table", { name: "Como o custo foi calculado" });
  expect(screen.getAllByRole("status").map((status) => status.textContent)).toEqual([
    "Valor parcial, sem Cola: esses materiais não têm compra registrada nem preço digitado. Lance uma compra ou informe o preço por unidade em Compras.",
    "Valor parcial, sem Placa crua: o preço em Compras está em unidade diferente da ficha. Confira a unidade na ficha ou cadastre um material novo.",
  ]);
  await settled();
});
test("o produto intermediário com ficha publicada entra pelo custo calculado; o indeterminado diz o que falta", async () => {
  const fn = vi.fn(async (p: string) =>
    p === "costs/products"
      ? [product]
      : p.endsWith("stages")
        ? ["Corte"]
        : {
            channel: "",
            materials: [
              {
                name: "Placa branca pintada",
                quantity: "0.5",
                unit: "PL",
                unitCost: "49.10",
                amount: "24.55",
                calculated: true,
              },
              {
                name: "Placa preta pintada",
                quantity: "1",
                unit: "PL",
                unitCost: null,
                amount: null,
                calculated: true,
              },
              { name: "Caixa", quantity: "1", unit: "CX", unitCost: "2.00", amount: "2.00", calculated: false },
            ],
            stages: [{ name: "Corte", minutes: "6", rate: "60", amount: "6.00" }],
            external: "0",
            labor: "6.00",
            materialTotal: null,
            direct: null,
            price: null,
            missing: [{ gap: "rate", name: "Pintura" }],
          },
  );
  show(<PriceSimulation />, fn);
  await field("Produto e versão", "toy|1");
  await field("R$/hora em Corte", "60");
  await send("Calcular custo");
  const table = await screen.findByRole("table", { name: "Como o custo foi calculado" });
  const rows = within(table)
    .getAllByRole("row")
    .slice(1)
    .map((row) =>
      within(row)
        .getAllByRole("cell")
        .map((cell) => spaced(cell)),
    );
  expect(rows.slice(0, 3)).toEqual([
    ["Placa branca pintadacusto calculado da ficha", "0,5 PL", "R$ 49,10", "R$ 24,55"],
    ["Placa preta pintadacusto calculado da ficha", "1 PL", "Sem custo", "Pendente"],
    ["Caixa", "1 CX", "R$ 2,00", "R$ 2,00"],
  ]);
  expect(screen.getByRole("status").textContent).toBe(
    "Valor parcial, sem o custo calculado de Placa preta pintada. Custo indeterminado: falta o R$/hora de Pintura.",
  );
  await settled();
});
test("painel filtra datas, abre origem e só exibe áreas autorizadas", async () => {
  const m = mock((p) =>
    p.includes("/current/")
      ? {
          asOf: "2026-11-27T12:00:00Z",
          rows: p.endsWith("/assembly")
            ? [{ productId: "toy", productName: "Kit", version: 1, kits: 5, limitingParts: ["Roda"] }]
            : [],
        }
      : [
          {
            kind: "finished",
            sourceId: "rec",
            orderId: "os",
            label: "Kit",
            date: "2026-11-27",
            quantity: "30",
            unit: "kits",
          },
        ],
  );
  const { navigate: open } = show(<ShiftDashboard />, m.fn, ["production.read", "planning.read"]);
  await screen.findByText("Produtos conferidos líquidos ·", { exact: false, selector: "summary" });
  fireEvent.click(screen.getByRole("button", { name: "Abrir OS", hidden: true }));
  expect(open).toHaveBeenCalledWith({ page: "order", orderId: "os" });
  fireEvent.click(await screen.findByRole("button", { name: "Kit · V1" }));
  expect(open).toHaveBeenCalledWith({ page: "planning", ...sheet });
  expect(screen.queryByText(/Produtos vendidos/)).toBeNull();
  await field("Início do período", "");
  await screen.findByText("Confira as datas do período.");
  await field("Início do período", "2025-11-26");
  await screen.findByText("O período máximo é de 1 ano.");
  await field("Início do período", "2026-01-01");
  await field("Fim do período", "2026-11-27");
  await screen.findByText("Produtos conferidos líquidos ·", { exact: false, selector: "summary" });
  await settled();
});
test("correção identifica a conferência por data, conferente e quantidade e envia revisão e justificativa", async () => {
  const m = mock((p) =>
    p.endsWith("receipt-lines")
      ? [{ id: "rec", quantity: 30, effective: 30, revision: 0, actor: "Ana", receivedAt: "2026-11-27T12:30:00Z" }]
      : p.endsWith("finished-receipts")
        ? receiptTotals({ received: 30, remaining: 70, stock: 1 })
        : page([
            {
              id: "a",
              orderId: "os",
              prior: 30,
              counted: 28,
              missing: 1,
              state: "pending",
              reason: "Recontagem",
              createdAt: "2026-11-27T14:05:00.521272Z",
              actor: "Líder",
            },
            {
              id: "b",
              orderId: "os",
              prior: 10,
              counted: 9,
              state: "applied",
              reason: "Outra",
              createdAt: "2026-11-27T15:10:00Z",
              actor: "Líder",
            },
          ]),
  );
  show(<KitRecount orderId="os" refresh={() => {}} />, m.fn);
  expect(await screen.findByRole("option", { name: "27/11/2026, 09:30 · Ana · 30 unidades" })).toBeTruthy();
  expect(screen.queryByRole("option", { name: /rec/ })).toBeNull();
  // A revisão mostra a data no fuso da fábrica, não o texto cru do servidor em UTC (validação dos defeitos do manual).
  expect(await screen.findByText("27/11/2026, 11:05")).toBeTruthy();
  expect(screen.getByText("27/11/2026, 12:10")).toBeTruthy();
  await field("Conferência original", "rec|0");
  await field("Quantidade recontada", "29");
  await screen.findByText(/Saldo projetado: 0/);
  await field("Quantidade recontada", "28");
  await screen.findByText("Ajuste de -2 unidades. Falta 1 unidade para conciliar.");
  // A2-27: a divergência aberta diz o que ficou retido e o que falta.
  expect(
    screen.getByText(/A conferência segue com 30 unidades até conciliar, e a divergência retém 1 unidade do saldo/),
  ).toBeTruthy();
  await field("Motivo da correção", "Recontagem");
  await send("Confirmar correção");
  await sent(m.fn, "os/corrections/", { receiptId: "rec", revision: 0, counted: 28, reason: "Recontagem" });
  await field("Movimento que regularizou o saldo", "Entrada extra");
  await send("Conciliar divergência");
  await sent(m.fn, "a/resolution", { reason: "Entrada extra" });
  await settled();
});
/**
 * Terceiro dia, T2-11: com a divergência aberta da conferência (12 → 0, 9 kits retidos), voltar a 12 não é recusado e a
 * prévia diz que só fecha a divergência; recontar 10 diz que substitui a aberta e projeta o saldo com a retenção de volta. A
 * divergência refeita aparece como "Refeita", com o motivo da recontagem que a substituiu.
 */
test("a recontagem refeita com a divergência aberta diz o efeito antes de confirmar", async () => {
  const m = mock((p) =>
    p.endsWith("receipt-lines")
      ? [{ id: "rec", quantity: 12, effective: 12, revision: 0, actor: "Ana", receivedAt: "2026-12-12T11:00:00Z" }]
      : p.endsWith("finished-receipts")
        ? receiptTotals({ received: 12, remaining: 0, stock: 0 })
        : page([
            {
              ...{ id: "a", orderId: "os", receiptId: "rec", revision: 0, prior: 12, counted: 0, missing: 3 },
              ...{ state: "pending", reason: "Engano", createdAt: "2026-12-12T11:34:00Z", actor: "Sérgio" },
            },
            {
              ...{ id: "b", orderId: "os", receiptId: "rec", revision: 0, prior: 12, counted: 2, missing: 0 },
              ...{
                state: "replaced",
                reason: "Outro engano",
                resolution: "Eram 12",
                createdAt: "2026-12-12T11:20:00Z",
              },
              actor: "Sérgio",
            },
          ]),
  );
  show(<KitRecount orderId="os" refresh={() => {}} />, m.fn);
  expect(await screen.findByRole("cell", { name: "Refeita: Eram 12" })).toBeTruthy();
  await field("Conferência original", "rec|0");
  await field("Quantidade recontada", "12");
  const close =
    "Fecha a divergência aberta (12 → 0) sem mexer no saldo: a conferência segue com 12 unidades, e a retenção acaba.";
  expect(await screen.findByText(close)).toBeTruthy();
  const confirm = screen.getByRole<HTMLButtonElement>("button", { name: "Confirmar correção" });
  expect(confirm.disabled).toBe(false);
  await field("Quantidade recontada", "10");
  expect(
    await screen.findByText("Substitui a divergência aberta (12 → 0). Ajuste de -2 unidades. Saldo projetado: 7."),
  ).toBeTruthy();
  await field("Motivo da correção", "Eram 10");
  await send("Confirmar correção");
  await sent(m.fn, "os/corrections/", { receiptId: "rec", revision: 0, counted: 10, reason: "Eram 10" });
  await settled();
});
/** Varredura V10: a correção que o servidor recusaria avisa antes de confirmar e não envia nada. */
test("corrigir conferência avisa o total acima do lote e a recontagem igual antes de confirmar", async () => {
  const lines = [
    { id: "five", quantity: 5, effective: 5, revision: 0, actor: "Ana", receivedAt: "2026-11-27T12:30:00Z" },
    { id: "three", quantity: 3, effective: 3, revision: 0, actor: "Ana", receivedAt: "2026-11-27T13:30:00Z" },
  ];
  const m = mock((p) =>
    p.endsWith("receipt-lines")
      ? lines
      : p.endsWith("finished-receipts")
        ? receiptTotals({ received: 8, remaining: 2, stock: 8 })
        : page([]),
  );
  show(<KitRecount orderId="os" refresh={() => {}} />, m.fn);
  await field("Conferência original", "five|0");
  await field("Quantidade recontada", "8");
  await field("Motivo da correção", "Recontagem");
  expect(
    await screen.findByText("A correção passa do lote da OS: as conferências somariam 11 de no máximo 10 unidades."),
  ).toBeTruthy();
  // Revalidação V10: enquanto o aviso vale, "Confirmar correção" fica desabilitado, como nos formulários que barram antes.
  const confirm = screen.getByRole<HTMLButtonElement>("button", { name: "Confirmar correção" });
  expect(confirm.disabled).toBe(true);
  await send("Confirmar correção");
  await field("Quantidade recontada", "5");
  expect(await screen.findByText("A quantidade recontada é igual à vigente desta conferência.")).toBeTruthy();
  expect(confirm.disabled).toBe(true);
  await send("Confirmar correção");
  expect(m.fn).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
  await field("Quantidade recontada", "7");
  expect(await screen.findByText("Ajuste de 2 unidades. Saldo projetado: 10.")).toBeTruthy();
  expect(confirm.disabled).toBe(false);
  await send("Confirmar correção");
  await sent(m.fn, "os/corrections/", { receiptId: "five", revision: 0, counted: 7, reason: "Recontagem" });
  await settled();
});
/** Achado 13 do manual: a prévia não promete o ajuste acima do que a última etapa terminou, que o servidor recusa. */
test("corrigir conferência avisa antes de confirmar o total acima do que ficou pronto", async () => {
  const lines = [
    { id: "three", quantity: 3, effective: 3, revision: 0, actor: "Ana", receivedAt: "2026-11-27T13:30:00Z" },
  ];
  const m = mock((p) => {
    if (p.endsWith("receipt-lines")) return lines;
    return p.endsWith("finished-receipts")
      ? receiptTotals({ received: 3, remaining: 2, checkable: 0, stock: 3 })
      : page([]);
  });
  show(<KitRecount orderId="os" refresh={() => {}} />, m.fn);
  await field("Conferência original", "three|0");
  await field("Quantidade recontada", "4");
  const refusal =
    "A correção passa do que a última etapa do roteiro terminou: as conferências somariam 4 de no máximo 3 unidades. Aponte antes a produção que falta.";
  expect(await screen.findByText(refusal)).toBeTruthy();
  expect(screen.getByRole<HTMLButtonElement>("button", { name: "Confirmar correção" }).disabled).toBe(true);
  await field("Quantidade recontada", "2");
  expect(await screen.findByText("Ajuste de -1 unidade. Saldo projetado: 2.")).toBeTruthy();
});
/** Revalidação V09: depois da recusa do servidor, a nova recontagem tira a recusa antiga; fica só a prévia nova. */
test("corrigir conferência apaga a recusa anterior quando a recontagem muda", async () => {
  const lines = [
    { id: "five", quantity: 5, effective: 5, revision: 0, actor: "Ana", receivedAt: "2026-11-27T12:30:00Z" },
  ];
  const refusal = "Esta conferência já foi corrigida; consulte a revisão atual";
  const fn = vi.fn(async (p: string, method?: string) => {
    if (method === "PUT") throw new ApiError(409, refusal);
    if (p.endsWith("receipt-lines")) return lines;
    return p.endsWith("finished-receipts") ? receiptTotals({ received: 5, remaining: 5, stock: 5 }) : page([]);
  });
  show(<KitRecount orderId="os" refresh={() => {}} />, fn);
  await field("Conferência original", "five|0");
  await field("Quantidade recontada", "4");
  await field("Motivo da correção", "Recontagem");
  await send("Confirmar correção");
  // Dia na fábrica, A1-37: a mensagem do servidor ganha o ponto final.
  expect(await screen.findByText("Operação recusada. " + refusal + ".")).toBeTruthy();
  await field("Quantidade recontada", "3");
  expect(await screen.findByText("Ajuste de -2 unidades. Saldo projetado: 3.")).toBeTruthy();
  expect(screen.queryByText(/Operação recusada/)).toBeNull();
  await settled();
});
test("conferências do intermediário mostram data, conferente e quantidades, sem o código interno", async () => {
  const m = mock((p) =>
    p.endsWith("receipt-lines")
      ? [
          {
            id: "c3f2a",
            quantity: 58,
            effective: 58,
            revision: 0,
            lost: 2,
            actor: "Ana",
            receivedAt: "2026-11-27T12:30:00Z",
          },
          {
            id: "one",
            quantity: 1,
            effective: 1,
            revision: 0,
            lost: 1,
            actor: "Bia",
            receivedAt: "2026-11-27T13:30:00Z",
          },
        ]
      : receiptTotals({ received: 58, lost: 2, stock: 58, remaining: 40 }),
  );
  const output = { materialId: "mdf", materialCode: "MDF", materialName: "Placa", unitId: "un", unitCode: "PL" };
  show(<IntermediateReceipt orderId="os" output={output} canReceive={false} refresh={() => {}} />, m.fn);
  // Revalidação RCN03: a quantidade com a unidade do intermediário e o singular com 1.
  const table = await screen.findByRole("table", { name: "Conferências registradas" });
  const rows = within(table).getAllByRole("row");
  expect(rows.slice(1).map((row) => [...row.querySelectorAll("td")].map((cell) => cell.textContent))).toEqual([
    ["27/11/2026, 09:30", "Ana", "58 PL", "2"],
    ["27/11/2026, 10:30", "Bia", "1 PL", "1"],
  ]);
  expect(screen.queryByText(/c3f2a/)).toBeNull();
});
test("lançamento retoma a mesma chave após perder resposta e descarta rejeição definitiva", async () => {
  const submit = vi.fn().mockRejectedValueOnce(Error()).mockRejectedValueOnce(new ApiError(409)).mockResolvedValue({});
  const storageKey = "erp.entry." + JSON.stringify(["account", "plant", "retry"]);
  const props = {
    command: "retry",
    label: "Registrar",
    fields: [{ name: "value", label: "Valor" }],
    submit,
    done: vi.fn(),
  };
  for (const stored of [
    "{",
    "null",
    JSON.stringify({ id: "bad", values: {} }),
    JSON.stringify({ id: key, values: { value: 1 } }),
  ]) {
    sessionStorage.setItem(storageKey, stored);
    const view = show(<EntryForm {...props} />, vi.fn());
    expect(screen.getByRole("button", { name: "Registrar" })).toBeTruthy();
    view.unmount();
  }
  const view = show(<EntryForm {...props} />, vi.fn());
  await field("Valor", "100");
  await send("Registrar");
  await screen.findByText(/Resultado pendente/);
  view.unmount();
  show(<EntryForm {...props} />, vi.fn());
  await send("Reenviar registrar");
  await screen.findByText(/Operação recusada/);
  expect(submit.mock.calls[0]).toEqual(submit.mock.calls[1]);
  expect(sessionStorage.getItem(storageKey)).toBeNull();
  await settled();
});
test("vendas filtra o histórico; o inventário inicial de acabados fica em Estoque", async () => {
  const m = mock((p) =>
    p === "sales/products"
      ? [{ ...product, balance }]
      : p === "sales?q=Inexistente"
        ? { items: [], next: null }
        : {
            items: [
              {
                id: key,
                productId: "toy",
                date: "2026-11-27",
                channel: "Loja",
                quantity: 2,
                total: "10",
                unitPrice: "5",
              },
            ],
            next: null,
          },
  );
  show(<SalesPage />, m.fn, ["stock.write"]);
  expect(await screen.findByRole("row", { name: /Loja/ })).toBeTruthy();
  expect(screen.queryByText(/inventário/i)).toBeNull();
  await field("Filtrar por produto, canal ou data", "Inexistente");
  await waitFor(() => expect(screen.queryByRole("row", { name: /Loja/ })).toBeNull());
  expect(m.fn).toHaveBeenCalledWith("sales?q=Inexistente", "GET", undefined, expect.anything());
});

test.each(["Vendas", "Compras", "Terceiros", "Planejamento", "Custos", "Painel", "Correções"])(
  "%s permite repetir uma consulta indisponível",
  async (name) => {
    const fn = vi.fn(async () => {
      throw Error("conexão");
    });
    const components: Record<string, React.ReactElement> = {
      Vendas: <SalesPage />,
      Compras: <PurchasesPage />,
      Terceiros: <OutsourcingPage />,
      Planejamento: <PlanningPage />,
      Custos: <PriceSimulation />,
      Painel: <ShiftDashboard />,
      Correções: <KitRecount orderId="os" refresh={() => {}} />,
    };
    // O Painel sem nenhum movimento liberado não consulta o período (Dia na fábrica, A1-44): a compra liberada consulta.
    const actions: Record<string, Action[]> = { Planejamento: ["stock.read"], Painel: ["purchases.read"] };
    show(components[name], fn, actions[name] ?? []);
    const retry = (await screen.findAllByRole("button", { name: "Tentar novamente" }))[0];
    const calls = fn.mock.calls.length;
    fireEvent.click(retry);
    await waitFor(() => expect(fn.mock.calls.length).toBeGreaterThan(calls));
  },
);
test("mostra módulos liberados no menu do posto", async () => {
  const actions: Action[] = [
    "access.operations",
    "admin.open",
    "dashboard.read",
    "costs.read",
    "planning.read",
    "outsourcing.read",
    "purchases.read",
    "sales.read",
  ];
  vi.stubGlobal(
    "fetch",
    vi.fn(
      async (url: string) =>
        new Response(
          JSON.stringify(
            url.endsWith("me/context")
              ? { accountId: "a", units: [{ id: "f", name: "Fábrica", groupName: "Grupo", actions, sectors: [] }] }
              : url.endsWith("user-administration")
                ? { capabilities: [], teams: [], profiles: [], sectors: [], modules: [] }
                : url.includes("user-administration/people")
                  ? { items: [], next: null }
                  : url.includes("outsourcing/statement")
                    ? emptyStatement
                    : url.includes("dashboard/current/")
                      ? { asOf: "2026-11-27T12:00:00Z", rows: [] }
                      : [],
          ),
        ),
    ),
  );
  try {
    render(<AppShell token={async () => "token"} logout={() => {}} />);
    for (const page of [
      "Permissões",
      "Painel do turno",
      "Custos e preços",
      "Planejamento",
      "Terceiros",
      "Compras",
      "Vendas",
    ]) {
      fireEvent.click(await screen.findByRole("button", { name: page }));
      expect(await screen.findByRole("heading", { name: page, level: 1 })).toBeTruthy();
    }
  } finally {
    vi.unstubAllGlobals();
  }
  await settled();
});
test("planejamento exige OS para simular e mostra a quinzena antes da ficha e da reposição", async () => {
  const m = mock((p) =>
    p === "planning/products"
      ? [product]
      : p === "stock/materials"
        ? [material]
        : p === "planning/fortnight"
          ? fortnightView()
          : p.endsWith("/orders")
            ? [{ orderId: "os", orderNumber: 1, remaining: 3, separations: [] }]
            : {
                kits: 5,
                parts: [{ partId: "r", name: "Roda", perKit: 2, ready: 12, reserved: 0, free: 12, kits: 5 }],
              },
  );
  show(<PlanningPage />, m.fn, ["planning.write", "stock.read"]);
  await screen.findByRole("option", { name: "Kit · V1" });
  await field("Ficha publicada", "toy|1");
  const simulate = await screen.findByRole("button", { name: "Simular separação" });
  expect(simulate).toHaveProperty("disabled", true);
  expect(screen.getByText("Selecione uma OS para simular a separação.")).toBeTruthy();
  await field("OS da montagem", "os");
  expect(simulate).toHaveProperty("disabled", false);
  const replenish = await screen.findByRole("button", { name: "Simular reposição" });
  const fortnight = screen.getByRole("region", { name: "Tendência e sugestão da quinzena" });
  expect(fortnight.compareDocumentPosition(simulate) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(fortnight.compareDocumentPosition(replenish) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  await settled();
});
test("terceiros somam as perdas do lote e mostram datas no formato brasileiro", async () => {
  const lot = {
    id: "lot",
    lotNumber: 1,
    number: 2,
    piece: "Casinha",
    partner: "Pintora",
    date: "2026-12-02",
    quantity: 150,
    unitPrice: "1.00",
    contractUnit: "piece",
    delivered: 100,
    pending: 50,
    withPartner: 46,
    releaseOnCompletion: true,
    releasedOn: null,
    serviceOnReturned: "0",
    supplements: [],
    deliveries: [{ id: "d", date: "2026-12-03", returned: 100, lost: 4, note: "Quebra" }],
  };
  const m = mock((p) =>
    p === "outsourcing/orders"
      ? []
      : p === "outsourcing/summary"
        ? [{ contractUnit: "piece", lots: 1, planned: 150, delivered: 100, pending: 50, lost: 4 }]
        : page([lot]),
  );
  show(<OutsourcingPage />, withoutPartners(m.fn), ["outsourcing.write"]);
  expect(await screen.findByText(/Envio em 02\/12\/2026/)).toBeTruthy();
  expect(screen.getByText("03/12/2026")).toBeTruthy();
  const losses = screen.getAllByText("Perdas").map((dt) => dt.nextElementSibling?.textContent);
  expect(losses).toContain("4 peças");
  expect(screen.getByLabelText("Perda confirmada", { exact: true })).toBeTruthy();
});

/** Revalidação R2CN01: a conferência que zera "Restantes a conferir" tira o formulário, e a confirmação fica. */
test("a última conferência do intermediário confirma mesmo sem restante a conferir", async () => {
  let balance = receiptTotals({ received: 1, lost: 0, stock: 1, remaining: 1 });
  const fn = vi.fn(async (p: string, method?: string) => {
    if (method === "PUT") balance = receiptTotals({ received: 1, lost: 1, stock: 1, remaining: 0 });
    return p.endsWith("receipt-lines") ? [] : balance;
  });
  const output = { materialId: "cpl", materialCode: "C-PL", materialName: "Placa", unitId: "un", unitCode: "C-PL" };
  show(<IntermediateReceipt orderId="os" output={output} canReceive refresh={() => {}} />, fn);
  await field("Unidades aprovadas", "0");
  await field("Unidades com avaria", "1");
  await send("Confirmar conferência");
  await waitFor(() => expect(screen.queryByLabelText("Unidades aprovadas")).toBeNull());
  expect(screen.getByText("Registro confirmado.")).toBeTruthy();
  await settled();
});

/** Revalidação R2CN01: a divergência conciliada vira "Aplicada", e a confirmação da conciliação fica. */
test("a divergência conciliada confirma depois que o formulário sai da tela", async () => {
  const lines = [
    { id: "rec", quantity: 30, effective: 28, revision: 1, actor: "Ana", receivedAt: "2026-11-27T12:30:00Z" },
  ];
  const open = { id: "a", orderId: "os", prior: 30, counted: 28, reason: "Recontagem", actor: "Líder" };
  let state = "pending";
  const fn = vi.fn(async (p: string, method?: string) => {
    if (method === "PUT") state = "applied";
    if (p.endsWith("receipt-lines")) return lines;
    if (p.endsWith("finished-receipts")) return receiptTotals({ received: 28, remaining: 72, stock: 0 });
    return page([{ ...open, state, createdAt: "2026-11-27T14:05:00Z" }]);
  });
  show(<KitRecount orderId="os" refresh={() => {}} />, fn);
  await field("Movimento que regularizou o saldo", "Entrada extra");
  await send("Conciliar divergência");
  expect(await screen.findByRole("cell", { name: "Aplicada" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Conciliar divergência", hidden: true })).toBeNull();
  expect(screen.getByText("Registro confirmado.")).toBeTruthy();
  await settled();
});
