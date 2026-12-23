import React from "react";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { OutsourcingPage } from "../packages/outsourcing/src";
import type { Shipment } from "../packages/outsourcing/src/domain/lots";
import { openText, type PartnerTotals, type Statement } from "../packages/outsourcing/src/domain/statement";
import { ApiError } from "../packages/shared/src/api/http";
import { DEFAULT_TIME_ZONE, todayIn } from "../packages/shared/src/format/dates";
import { renderWithPlant } from "./support/renderWithPlant";
import { emptyStatement } from "./support/withoutPartners";

const bent: PartnerTotals = {
  lots: 2,
  openLots: 1,
  pieces: { lots: 1, sent: 1800, returned: 1796, lost: 4, open: 60 },
  kits: { lots: 1, sent: 40, returned: 40, lost: 0, open: 0 },
  payable: "512.00",
};
const welded: PartnerTotals = {
  lots: 0,
  openLots: 2,
  pieces: { lots: 0, sent: 0, returned: 0, lost: 0, open: 120 },
  kits: null,
  payable: "0.00",
};
const statement: Statement = {
  partners: [
    { partner: "Dobra Fácil", totals: bent },
    { partner: "Solda Norte", totals: welded },
  ],
  total: { ...bent, openLots: 3, pieces: { lots: 1, sent: 1800, returned: 1796, lost: 4, open: 180 } },
};
const lot: Shipment = {
  id: "bent",
  state: "closed",
  number: 32,
  lotNumber: 15,
  piece: "Chassi · Dobra",
  partner: "Dobra Fácil",
  date: "2026-11-26",
  quantity: 1796,
  unitPrice: "0.50",
  contractUnit: "piece",
  delivered: 1796,
  pending: 0,
  withPartner: 0,
  releaseOnCompletion: true,
  releasedOn: "2026-12-03",
  serviceOnReturned: "398.00",
  deliveries: [{ id: "d", date: "2026-12-03", returned: 1796, lost: 4, note: "Retorno" }],
  supplements: [{ id: "s", date: "2026-12-01", quantity: 4, note: "Reposição" }],
};
const kits: Shipment = {
  ...lot,
  id: "kits",
  number: 35,
  lotNumber: 18,
  piece: "Vila",
  contractUnit: "kit",
  quantity: 40,
  delivered: 40,
  unitPrice: "2.85",
  serviceOnReturned: "114.00",
  deliveries: [],
  supplements: [],
};

const today = todayIn(DEFAULT_TIME_ZONE);
const monthStart = today.slice(0, 8) + "01";

type Backend = { statement?: Statement; names?: string[]; rows?: Shipment[]; refuse?: (path: string) => boolean };

/** O servidor da tela: o resumo e os lotes como em [backend], que o teste pode trocar durante a tela. */
function serve(backend: Backend) {
  return vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") return lot;
    if (backend.refuse?.(path)) throw new ApiError(400, "A data inicial não pode ser posterior à data final.");
    if (path === "outsourcing/summary") return [];
    if (path === "outsourcing/partners") return backend.names ?? ["Dobra Fácil", "Solda Norte"];
    if (path === "outsourcing/orders")
      return [{ id: "os", number: 10, productName: "Vila", pieces: [], kits: true, productSteps: [] }];
    if (path.startsWith("outsourcing/statement")) return backend.statement ?? statement;
    if (path.startsWith("outsourcing?partner=")) return { items: backend.rows ?? [lot, kits], next: null };
    if (path.startsWith("outsourcing/")) return lot;
    return { items: [], next: null };
  });
}

/** O resumo por terceiro fica na segunda aba. */
const openSummary = () => fireEvent.click(screen.getByRole("tab", { name: "Resumo" }));

const called = (api: { mock: { calls: [string, string?][] } }, start: string) =>
  api.mock.calls.map(([path]) => path).filter((path) => path.startsWith(start));

const rows = (table: HTMLElement) =>
  within(table)
    .getAllByRole("row")
    .map((row) => Array.from(row.children, (cell) => cell.textContent));

/** O rótulo de cada número na tela estreita, onde a tabela vira lista e o cabeçalho some. */
const narrow = (table: HTMLElement) =>
  Array.from(within(table).getAllByRole("row")[2].children, (cell) => cell.getAttribute("data-label"));

test("o resumo abre com todos os terceiros, pela liberação, do primeiro dia do mês até hoje", async () => {
  const api = serve({});
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  const table = await screen.findByRole("table", { name: "Resumo por terceiro" });
  expect(called(api, "outsourcing/statement")).toEqual([
    "outsourcing/statement?by=release&from=" + monthStart + "&until=" + today,
  ]);
  expect(rows(table)).toEqual([
    ["Terceiro", "Lotes no período", "Peças", "Produtos", "A pagar"],
    ["Enviadas", "Devolvidas", "Perdas", "Em aberto hoje", "Enviados", "Devolvidos", "Perdas", "Em aberto hoje"],
    ["Dobra Fácil", "2", "1.800", "1.796", "4", "60", "40", "40", "0", "0", "R$ 512,00"],
    // Só serviço em aberto: o traço no período, e kits, sem movimento nenhum, com o traço em tudo.
    ["Solda Norte", "0", "—", "—", "—", "120", "—", "—", "—", "—", "R$ 0,00"],
    ["Total", "2", "1.800", "1.796", "4", "180", "40", "40", "0", "0", "R$ 512,00"],
  ]);
  expect(narrow(table)).toEqual([
    "Terceiro",
    "Lotes no período",
    ...["Peças enviadas", "Peças devolvidas", "Peças perdidas", "Peças em aberto hoje"],
    ...["Produtos enviados", "Produtos devolvidos", "Produtos perdidos", "Produtos em aberto hoje"],
    "A pagar",
  ]);
});

test("o nome abre os lotes do terceiro com o total dele, e o lote abre o detalhe", async () => {
  const api = serve({});
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  fireEvent.click(await screen.findByRole("button", { name: "Dobra Fácil" }));
  const table = await screen.findByRole("table", { name: "Lotes de Dobra Fácil" });
  expect(called(api, "outsourcing?partner=")).toEqual([
    "outsourcing?partner=Dobra+F%C3%A1cil&by=release&from=" + monthStart + "&until=" + today,
  ]);
  const filter = screen.getByLabelText<HTMLSelectElement>("Terceiro", { selector: "select" });
  expect(filter.value).toBe("Dobra Fácil");
  expect(document.activeElement).toBe(filter);
  expect(narrow(table)).toEqual([
    ...["Lote e OS", "Serviço", "Enviado em", "Liberado em"],
    ...["Peças enviadas", "Peças devolvidas", "Peças perdidas"],
    ...["Produtos enviados", "Produtos devolvidos", "Produtos perdidos"],
    ...["Valor unitário", "A pagar"],
  ]);
  expect(rows(table)).toEqual([
    ["Lote e OS", "Serviço", "Enviado em", "Liberado em", "Peças", "Produtos", "Valor unitário", "A pagar"],
    ["Enviadas", "Devolvidas", "Perdas", "Enviados", "Devolvidos", "Perdas"],
    [
      "Lote 15 · OS-0032",
      "Chassi · Dobra",
      "26/11/2026",
      "03/12/2026",
      ...["1.800", "1.796", "4", "—", "—", "—"],
      "R$ 0,50",
      "R$ 398,00",
    ],
    [
      "Lote 18 · OS-0035",
      "Vila",
      "26/11/2026",
      "03/12/2026",
      ...["—", "—", "—", "40", "40", "0"],
      "R$ 2,85",
      "R$ 114,00",
    ],
    ["Total de Dobra Fácil", "", "", "", "1.800", "1.796", "4", "40", "40", "0", "", "R$ 512,00"],
  ]);
  expect(
    screen.getByText("1 lote deste terceiro ainda não foi liberado e não entra no total a pagar: 60 peças a entregar."),
  ).toBeTruthy();

  fireEvent.click(within(table).getByRole("button", { name: "Lote 15 · OS-0032" }));
  // O lote abre na aba Lotes, com o foco no título dele.
  const title = await screen.findByRole("heading", { name: "Lote 15 · Chassi · Dobra" });
  await waitFor(() => expect(document.activeElement).toBe(title));
  expect(screen.getByRole("tab", { name: "Lotes" }).getAttribute("aria-selected")).toBe("true");
  expect(screen.getByText("Entregas recebidas")).toBeTruthy();
  // De volta ao resumo, os filtros continuam; "Todos" volta ao resumo inteiro.
  openSummary();
  const kept = screen.getByLabelText<HTMLSelectElement>("Terceiro", { selector: "select" });
  expect(kept.value).toBe("Dobra Fácil");
  fireEvent.change(kept, { target: { value: "" } });
  expect(await screen.findByRole("table", { name: "Resumo por terceiro" })).toBeTruthy();
});

test("pelo envio, o lote aberto e o contrato antigo aparecem sem valor a pagar", async () => {
  const waiting = { ...lot, id: "waiting", releasedOn: null, delivered: 0, serviceOnReturned: "0.00", deliveries: [] };
  const old = { ...waiting, id: "old", releaseOnCompletion: false };
  const api = serve({ rows: [waiting, old] });
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  fireEvent.click(await screen.findByRole("button", { name: "Dobra Fácil" }));
  fireEvent.change(screen.getByLabelText("Período de"), { target: { value: "dispatch" } });
  expect(await screen.findByText("Ainda não liberado")).toBeTruthy();
  expect(screen.getByText("Serviço sobre peças devolvidas")).toBeTruthy();
  await waitFor(() => expect(called(api, "outsourcing/statement").at(-1)).toContain("by=dispatch"));
});

test("sem ver preços, as colunas de valor não existem", async () => {
  const hidden = (t: PartnerTotals) => ({ ...t, payable: null });
  const api = serve({
    statement: {
      partners: statement.partners.map((p) => ({ ...p, totals: hidden(p.totals) })),
      total: hidden(statement.total),
    },
    rows: [{ ...lot, unitPrice: null, serviceOnReturned: null }],
  });
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  await screen.findByRole("table", { name: "Resumo por terceiro" });
  expect(screen.queryByText("A pagar")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Dobra Fácil" }));
  const table = await screen.findByRole("table", { name: "Lotes de Dobra Fácil" });
  expect(rows(table).at(-1)).toEqual(["Total de Dobra Fácil", "", "", "", "1.800", "1.796", "4", "40", "40", "0"]);
  expect(within(table).queryByText("Valor unitário")).toBeNull();
  expect(screen.getByText("1 lote deste terceiro ainda não foi liberado: 60 peças a entregar.")).toBeTruthy();
});

test("o período recusado mostra o motivo, marca as datas e mantém os filtros e o resto da tela", async () => {
  const api = serve({ refuse: (path) => path.includes("from=2999-01-01") });
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  await screen.findByRole("table", { name: "Resumo por terceiro" });
  fireEvent.change(screen.getByLabelText("De"), { target: { value: "2999-01-01" } });
  expect((await screen.findByRole("alert")).textContent).toBe("A data inicial não pode ser posterior à data final.");
  expect(screen.getByLabelText("De").getAttribute("aria-invalid")).toBe("true");
  expect(screen.getByLabelText("Até").getAttribute("aria-invalid")).toBe("true");
  expect(screen.queryByRole("table")).toBeNull();
  expect(screen.getByRole("option", { name: "Solda Norte" })).toBeTruthy();
  // Sem as datas, o histórico inteiro.
  fireEvent.change(screen.getByLabelText("De"), { target: { value: "" } });
  fireEvent.change(screen.getByLabelText("Até"), { target: { value: "" } });
  expect(await screen.findByRole("table", { name: "Resumo por terceiro" })).toBeTruthy();
  expect(called(api, "outsourcing/statement").at(-1)).toBe("outsourcing/statement?by=release");
});

test("sem lote no período, o resumo diz qual dia o período conta", async () => {
  const api = serve({ statement: emptyStatement });
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  expect(await screen.findByText("Nenhum lote liberado no período.")).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Período de"), { target: { value: "dispatch" } });
  expect(await screen.findByText("Nenhum lote enviado no período.")).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Terceiro", { selector: "select" }), { target: { value: "Solda Norte" } });
  expect(await screen.findByRole("heading", { name: "Solda Norte" })).toBeTruthy();
  expect(screen.getByText("Nenhum lote enviado no período.")).toBeTruthy();
});

test("o terceiro só com serviço em aberto diz o que falta entregar, no plural", async () => {
  const both = { ...welded, kits: { lots: 0, sent: 0, returned: 0, lost: 0, open: 1 } };
  const api = serve({ statement: { partners: [{ partner: "Solda Norte", totals: both }], total: both } });
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  fireEvent.click(await screen.findByRole("button", { name: "Solda Norte" }));
  expect(await screen.findByText("Nenhum lote liberado no período.")).toBeTruthy();
  expect(
    screen.getByText(
      "2 lotes deste terceiro ainda não foram liberados e não entram no total a pagar: 120 peças e 1 produto a entregar.",
    ),
  ).toBeTruthy();
});

test("a remessa sugere os terceiros já usados, e o registro relê o resumo com o nome novo", async () => {
  const backend: Backend = {};
  const api = serve(backend);
  renderWithPlant(<OutsourcingPage />, { api, actions: ["outsourcing.write"] });
  openSummary();
  fireEvent.click(await screen.findByRole("button", { name: "Dobra Fácil" }));
  await screen.findByRole("table", { name: "Lotes de Dobra Fácil" });
  fireEvent.click(screen.getByText("Nova remessa"));
  const partner = screen.getByLabelText<HTMLInputElement>("Terceiro", { selector: "input" });
  expect(Array.from(partner.list?.options ?? [], (o) => o.value)).toEqual(["Dobra Fácil", "Solda Norte"]);

  // Outra grafia do terceiro escolhido: o filtro continua nele, com o nome da remessa mais recente.
  backend.names = ["DOBRA FACIL", "Solda Norte"];
  backend.statement = { ...statement, partners: [{ partner: "DOBRA FACIL", totals: bent }] };
  await act(async () => {
    fireEvent.change(screen.getByLabelText("OS e serviço"), { target: { value: "os|kit" } });
    fireEvent.change(partner, { target: { value: "DOBRA FACIL" } });
    fireEvent.change(screen.getByLabelText("Data de envio"), { target: { value: today } });
    fireEvent.change(screen.getByLabelText("Quantidade enviada"), { target: { value: "1" } });
    fireEvent.change(screen.getByLabelText("Valor unitário do serviço"), { target: { value: "4,50" } });
    fireEvent.click(screen.getByRole("button", { name: "Registrar remessa" }));
  });
  // A remessa gravada abre o lote dela; o resumo, relido, espera na outra aba.
  expect(await screen.findByRole("heading", { name: "Lote 15 · Chassi · Dobra" })).toBeTruthy();
  openSummary();
  expect(await screen.findByRole("table", { name: "Lotes de DOBRA FACIL" })).toBeTruthy();
  expect(screen.getByLabelText<HTMLSelectElement>("Terceiro", { selector: "select" }).value).toBe("DOBRA FACIL");
  expect(called(api, "outsourcing/partners")).toHaveLength(2);
});

test("a falha passageira do resumo oferece tentar de novo sem derrubar a tela", async () => {
  let fails = true;
  const healthy = serve({});
  const api = vi.fn(async (path: string, method?: string) => {
    if (fails && path.startsWith("outsourcing/statement")) throw new Error("fora do ar");
    return healthy(path, method);
  });
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  const retry = await screen.findByRole("button", { name: "Tentar novamente" });
  expect(screen.getByRole("heading", { name: "Total de todos os lotes" })).toBeTruthy();
  fails = false;
  fireEvent.click(retry);
  expect(await screen.findByRole("table", { name: "Resumo por terceiro" })).toBeTruthy();
});

test("ao trocar de terceiro, os lotes do anterior não ficam sob o nome do novo enquanto a resposta não chega", async () => {
  const both = { ...statement, partners: statement.partners.map((p) => ({ ...p, totals: bent })) };
  const healthy = serve({ statement: both });
  let answer: (page: unknown) => void = () => undefined;
  const api = vi.fn(async (path: string, method?: string) =>
    path.startsWith("outsourcing?partner=Solda")
      ? new Promise((resolve) => {
          answer = resolve;
        })
      : healthy(path, method),
  );
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  fireEvent.click(await screen.findByRole("button", { name: "Dobra Fácil" }));
  await screen.findByRole("button", { name: "Lote 15 · OS-0032" });
  fireEvent.change(screen.getByLabelText("Terceiro", { selector: "select" }), { target: { value: "Solda Norte" } });
  expect(await screen.findByRole("heading", { name: "Solda Norte" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Lote 15 · OS-0032" })).toBeNull();
  // O título aparece antes de o pedido dos lotes sair: respondida antes dele, a resposta se perderia.
  await waitFor(() => expect(called(api, "outsourcing?partner=Solda")).toHaveLength(1));
  await act(async () => answer({ items: [{ ...lot, id: "other", lotNumber: 21 }], next: null }));
  expect(await screen.findByRole("button", { name: "Lote 21 · OS-0032" })).toBeTruthy();
});

test("os filtros do resumo continuam depois de uma falha na lista de lotes e da troca de aba", async () => {
  let fails = false;
  const healthy = serve({});
  const api = vi.fn(async (path: string, method?: string) => {
    if (fails && path.startsWith("outsourcing?q=")) throw new Error("fora do ar");
    return healthy(path, method);
  });
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  fireEvent.click(await screen.findByRole("button", { name: "Dobra Fácil" }));
  fireEvent.change(screen.getByLabelText("Período de"), { target: { value: "dispatch" } });
  await screen.findByRole("table", { name: "Lotes de Dobra Fácil" });
  fireEvent.click(screen.getByRole("tab", { name: "Lotes" }));
  fails = true;
  fireEvent.change(screen.getByLabelText(/Pesquisar OS/), { target: { value: "x" } });
  const retry = await screen.findByRole("button", { name: "Tentar novamente" });
  expect(screen.getByText("Não foi possível carregar os lotes.")).toBeTruthy();
  fails = false;
  fireEvent.click(retry);
  expect(await screen.findByLabelText(/Pesquisar OS/)).toHaveProperty("value", "x");
  openSummary();
  expect(await screen.findByRole("table", { name: "Lotes de Dobra Fácil" })).toBeTruthy();
  expect(screen.getByLabelText<HTMLSelectElement>("Período de").value).toBe("dispatch");
});

test("o lote aberto por outra tela, mesmo encerrado, abre na aba Lotes com a tela no título dele, uma vez só", async () => {
  const scroll = vi.spyOn(Element.prototype, "scrollIntoView");
  const api = serve({});
  renderWithPlant(<OutsourcingPage lotId="bent" />, { api });
  const heading = await screen.findByRole("heading", { name: "Lote 15 · Chassi · Dobra" });
  expect(document.activeElement).toBe(heading);
  expect(scroll.mock.contexts).toEqual([heading]);
  // Só na chegada: mexer na busca não tira a pessoa de onde ela está.
  const search = screen.getByLabelText(/Pesquisar OS/);
  search.focus();
  fireEvent.change(search, { target: { value: "x" } });
  await waitFor(() => expect(called(api, "outsourcing?q=x")).toHaveLength(1));
  expect(document.activeElement).toBe(search);
  expect(scroll).toHaveBeenCalledTimes(1);
  scroll.mockRestore();
});

test("sem número nenhum de peças ou de produtos, o grupo de colunas não aparece", async () => {
  const none = { lots: 0, sent: 0, returned: 0, lost: 0, open: 3 };
  const onlyKits = { ...bent, pieces: null };
  const api = serve({ statement: { partners: [{ partner: "Dobra Fácil", totals: onlyKits }], total: onlyKits } });
  const view = renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  expect(rows(await screen.findByRole("table", { name: "Resumo por terceiro" })).slice(0, 3)).toEqual([
    ["Terceiro", "Lotes no período", "Produtos", "A pagar"],
    ["Enviados", "Devolvidos", "Perdas", "Em aberto hoje"],
    ["Dobra Fácil", "2", "40", "40", "0", "0", "R$\u00a0512,00"],
  ]);
  view.unmount();
  // Com produtos só em aberto, a tabela de lotes do período fica sem as colunas deles.
  const openKits = { ...bent, kits: none };
  renderWithPlant(<OutsourcingPage />, {
    api: serve({
      rows: [lot],
      statement: { partners: [{ partner: "Dobra Fácil", totals: openKits }], total: openKits },
    }),
  });
  openSummary();
  fireEvent.click(await screen.findByRole("button", { name: "Dobra Fácil" }));
  expect(rows(await screen.findByRole("table", { name: "Lotes de Dobra Fácil" }))[0]).toEqual([
    ...["Lote e OS", "Serviço", "Enviado em", "Liberado em", "Peças", "Valor unitário", "A pagar"],
  ]);
});

test("outra página dos lotes volta ao começo da tabela, com o foco no nome do terceiro", async () => {
  const scroll = vi.spyOn(Element.prototype, "scrollIntoView");
  const healthy = serve({});
  const api = vi.fn(async (path: string, method?: string) => {
    if (path.includes("after=")) return { items: [{ ...lot, id: "old", lotNumber: 2 }], next: null };
    if (path.startsWith("outsourcing?partner=")) return { items: [lot], next: "2026-11-26~15" };
    return healthy(path, method);
  });
  renderWithPlant(<OutsourcingPage />, { api });
  openSummary();
  fireEvent.click(await screen.findByRole("button", { name: "Dobra Fácil" }));
  fireEvent.click(await screen.findByRole("button", { name: "Mais antigos" }));
  const name = screen.getByRole("heading", { name: "Dobra Fácil" });
  expect(document.activeElement).toBe(name);
  expect(scroll.mock.contexts).toEqual([name]);
  expect(await screen.findByRole("button", { name: "Lote 2 · OS-0032" })).toBeTruthy();
  scroll.mockRestore();
});

test("a frase do que falta entregar só existe com lote em aberto e cita só a unidade que falta", () => {
  expect(openText({ ...bent, openLots: 0, pieces: null, kits: null })).toBeNull();
  const kitsOnly = { ...bent, pieces: null, kits: { lots: 0, sent: 0, returned: 0, lost: 0, open: 1250 } };
  expect(openText(kitsOnly)).toBe(
    "1 lote deste terceiro ainda não foi liberado e não entra no total a pagar: 1.250 produtos a entregar.",
  );
});
