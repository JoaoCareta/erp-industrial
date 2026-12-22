import React from "react";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { ProductivityPage } from "../packages/productivity/src";
import type { Output, Person, PersonReport } from "../packages/productivity/src/domain/people";
import type { Maintenance } from "../packages/productivity/src/domain/machines";
import type { Report } from "../packages/productivity/src/domain/productivity";
import { DEFAULT_TIME_ZONE, daysBefore, todayIn } from "../packages/shared/src/format/dates";
import { checkNotNull } from "./support/checkNotNull";
import { renderWithPlant } from "./support/renderWithPlant";

const today = todayIn(DEFAULT_TIME_ZONE);
const opening = `from=${today.slice(0, 8)}01&until=${today}`;
const since = (days: number) => `from=${daysBefore(today, days)}&until=${today}`;

const output = (good: number, fields: Partial<Output> = {}): Output => ({
  good,
  lost: 0,
  days: 2,
  averagePerDay: good / 2,
  producedMinutes: good,
  untimed: 0,
  measuredMinutes: 0,
  efficiency: null,
  typed: 0,
  unmeasured: 0,
  ...fields,
});
const part = (sector: string, good: number) => ({
  sectorId: sector.toLowerCase(),
  sector,
  output: output(good, { untimed: good === 60 ? 60 : 0 }),
});
/** Trabalha no Corte e na Pintura. */
const first: Person = {
  id: "conta-1",
  name: "Pessoa Um",
  output: output(160, { untimed: 60 }),
  sectors: [part("Corte", 100), part("Pintura", 60)],
};
const second: Person = { id: "conta-2", name: "Pessoa Dois", output: output(40), sectors: [part("Corte", 40)] };

const done = (id: string, good: number, fields: Partial<PersonReport> = {}): PersonReport => ({
  id,
  occurredAt: "2026-12-15T19:40:00Z",
  piece: "Chassi",
  stage: "Corte",
  sectorId: "corte",
  good,
  lost: 2,
  startedAt: null,
  workedMinutes: null,
  typed: false,
  fixed: false,
  ...fields,
});

type Page = { items: PersonReport[]; next: string | null };
type Backend = { people: Person[] | null; reports?: (path: string) => Page | Error; history?: Maintenance[] };

/** O servidor da tela; o teste troca [backend] para mudar a resposta seguinte. */
function open(backend: Backend) {
  const api = vi.fn<(path: string) => Promise<unknown>>(async (path) => {
    if (path === "productivity/machines") return { machines: [], sectors: [], today };
    if (path.startsWith("productivity/maintenance")) return { items: backend.history ?? [], next: null };
    if (path.startsWith("productivity/people/")) {
      const page = backend.reports?.(path) ?? { items: [done("r1", 75)], next: null };
      if (page instanceof Error) throw page;
      return page;
    }
    const report: Report = { rows: [], people: backend.people, discountedDays: [], today };
    return report;
  });
  renderWithPlant(<ProductivityPage />, { api });
  return api;
}

const settled = () => screen.findByText("Nenhum setor com horário, apontamento ou parada no período.");
const row = (name: string) => checkNotNull(screen.getByRole("button", { name }).closest("tr"), name);
const cells = (name: string) =>
  within(row(name))
    .getAllByRole("cell")
    .map((cell) => cell.textContent);
const names = () => screen.queryAllByRole("button", { name: /^Pessoa/ }).map((button) => button.textContent);
const choose = (sector: string) => fireEvent.change(screen.getByLabelText("Setor"), { target: { value: sector } });
const chosen = () => screen.getByLabelText<HTMLSelectElement>("Setor").selectedOptions[0]?.textContent;
const from = (days: number) =>
  act(async () => {
    fireEvent.change(screen.getByLabelText("Início do período"), { target: { value: daysBefore(today, days) } });
  });

test("quem não vê nomes não vê título, filtro nem botão", async () => {
  open({ people: null });
  await settled();
  expect(screen.queryByText("Por funcionário")).toBeNull();
  expect(screen.queryByLabelText("Setor")).toBeNull();
  expect(screen.queryAllByRole("button")).toEqual([]);
});

test("sem apontamento no período, a seção diz", async () => {
  open({ people: [] });
  expect(await screen.findByText("Ninguém apontou no período.")).toBeTruthy();
  expect(screen.getByRole("heading", { name: "Por funcionário" })).toBeTruthy();
  expect(screen.queryByLabelText("Setor")).toBeNull();
});

test("a pessoa tem uma linha com os setores dela, e o filtro mostra só aquele setor sem consultar de novo", async () => {
  const api = open({ people: [first, second] });
  await settled();
  expect(cells("Pessoa Um")).toEqual([
    "Pessoa UmCorte, Pintura60 peças sem tempo na ficha",
    "160",
    "0",
    "2",
    "80",
    "2 h 40",
    "0 min",
    "—",
  ]);
  expect(chosen()).toBe("Todos os setores");
  const reads = api.mock.calls.length;
  choose("corte");
  expect(names()).toEqual(["Pessoa Dois", "Pessoa Um"]);
  expect(cells("Pessoa Um")).toEqual(["Pessoa UmCorte", "100", "0", "2", "50", "1 h 40", "0 min", "—"]);
  choose("pintura");
  expect(names()).toEqual(["Pessoa Um"]);
  expect(api.mock.calls).toHaveLength(reads);
});

test("o filtro sobrevive à troca do período e volta a todos quando o setor some", async () => {
  const backend: Backend = { people: [first, second] };
  open(backend);
  await settled();
  choose("pintura");
  await from(5);
  await settled();
  expect(chosen()).toBe("Pintura");
  expect(names()).toEqual(["Pessoa Um"]);
  backend.people = [second];
  await from(4);
  await settled();
  expect(chosen()).toBe("Todos os setores");
  expect(names()).toEqual(["Pessoa Dois"]);
});

const click = (name: string | RegExp) =>
  act(async () => {
    fireEvent.click(screen.getByRole("button", { name }));
  });
const heading = (name: string) => screen.getByRole("heading", { name: name + " · apontamentos do período" });
const closed = () => expect(screen.queryByText(/apontamentos do período/)).toBeNull();
const listed = () =>
  within(checkNotNull(screen.getByRole("heading", { name: /apontamentos do período/ }).parentElement, "bloco"))
    .getAllByRole("row")
    .slice(1)
    .map((line) =>
      within(line)
        .getAllByRole("cell")
        .map((cell) => cell.textContent),
    );
const personReads = (api: ReturnType<typeof open>) =>
  api.mock.calls.map(([path]) => path).filter((path) => path.startsWith("productivity/people/"));

test("o clique no nome abre os apontamentos da pessoa, leva o foco ao título e o segundo clique fecha", async () => {
  const api = open({ people: [first, second] });
  await settled();
  closed();
  const name = screen.getByRole("button", { name: "Pessoa Um" });
  expect(name.getAttribute("aria-expanded")).toBe("false");
  await click("Pessoa Um");
  expect(document.activeElement).toBe(heading("Pessoa Um"));
  expect(name.getAttribute("aria-expanded")).toBe("true");
  expect(heading("Pessoa Um").parentElement?.id).toBe(name.getAttribute("aria-controls"));
  expect(listed()).toEqual([["15/12/2026, 16:40", "Chassi", "Corte", "75", "2", "—", "—"]]);
  expect(personReads(api)).toEqual([`productivity/people/conta-1/reports?${opening}`]);
  await click("Pessoa Um");
  closed();
  expect(name.getAttribute("aria-expanded")).toBe("false");
});

test("abrir outra pessoa troca a lista sem mostrar linha da anterior", async () => {
  let answer: (page: Page) => void = () => undefined;
  const api = open({ people: [first, second] });
  await settled();
  await click("Pessoa Um");
  expect(listed()).toHaveLength(1);
  api.mockImplementationOnce(() => new Promise((resolve) => (answer = resolve)));
  await click("Pessoa Dois");
  expect(screen.getByText("Consultando apontamentos…")).toBeTruthy();
  expect(document.activeElement).toBe(heading("Pessoa Dois"));
  expect(screen.queryByText("Chassi")).toBeNull();
  await act(async () => answer({ items: [], next: null }));
  expect(screen.getByText("Nenhum apontamento no período.")).toBeTruthy();
});

test("trocar o período mantém a pessoa, relê a lista e não move o foco; quando ela some, o bloco fecha", async () => {
  const backend: Backend = { people: [first, second] };
  const api = open(backend);
  await settled();
  await click("Pessoa Um");
  const start = screen.getByLabelText("Início do período");
  start.focus();
  await from(5);
  await settled();
  expect(heading("Pessoa Um")).toBeTruthy();
  expect(document.activeElement).toBe(start);
  expect(personReads(api).at(-1)).toBe(`productivity/people/conta-1/reports?${since(5)}`);
  backend.people = [second];
  await from(4);
  await settled();
  closed();
});

test("com filtro, a lista é a do setor, em páginas que levam ao título", async () => {
  const api = open({
    people: [first, second],
    reports: (path) => {
      if (path.includes("after=41")) return { items: [done("r9", 60, { stage: "Pintura" })], next: null };
      if (path.includes("sector=")) return { items: [done("r10", 70, { stage: "Pintura" })], next: "41" };
      return { items: [], next: null };
    },
  });
  await settled();
  await click("Pessoa Um");
  expect(await screen.findByText("Nenhum apontamento no período.")).toBeTruthy();
  choose("pintura");
  await waitFor(() => expect(listed()).toEqual([["15/12/2026, 16:40", "Chassi", "Pintura", "70", "2", "—", "—"]]));
  expect(personReads(api).at(-1)).toBe(`productivity/people/conta-1/reports?${opening}&sector=pintura`);
  screen.getByRole("button", { name: "Mais antigos" }).focus();
  await click("Mais antigos");
  expect(listed()).toEqual([["15/12/2026, 16:40", "Chassi", "Pintura", "60", "2", "—", "—"]]);
  expect(document.activeElement).toBe(heading("Pessoa Um"));
  expect(screen.getByRole("button", { name: "Mais recentes" })).toBeTruthy();
  choose("corte");
  await waitFor(() => expect(personReads(api).at(-1)).toMatch(/&sector=corte$/));
});

test("a mudança que relê o relatório relê também a lista aberta", async () => {
  const cleaned = { id: "limpeza", day: daysBefore(today, 2), machine: "Laser 1", service: "Limpeza", note: "Feita" };
  const backend: Backend = {
    people: [first],
    history: [{ ...cleaned, sectorId: "corte", stoppedMinutes: 120, reversed: false, canReverse: true }],
  };
  open(backend);
  await settled();
  await click("Pessoa Um");
  expect(listed()).toHaveLength(1);
  backend.people = [{ ...first, output: output(170) }];
  backend.reports = () => ({ items: [done("r2", 95), done("r1", 75)], next: null });
  fireEvent.click(screen.getByRole("tab", { name: "Manutenção das máquinas" }));
  await click(/^Estornar Limpeza/);
  await click("Estornar manutenção");
  // A pessoa aberta continua aberta ao voltar para a aba dela.
  fireEvent.click(screen.getByRole("tab", { name: "Produtividade" }));
  await waitFor(() => expect(cells("Pessoa Um")[1]).toBe("170"));
  await waitFor(() => expect(listed()).toHaveLength(2));
});

test("a lista da pessoa mostra o início no fuso da fábrica e o tempo medido com a origem", async () => {
  const backend: Backend = {
    people: [first],
    reports: () => ({
      items: [
        done("a", 75, { startedAt: "2026-12-15T16:15:00Z", workedMinutes: 185, typed: true, fixed: true }),
        done("b", 60, { workedMinutes: 45 }),
      ],
      next: null,
    }),
  };
  open(backend);
  await settled();
  await click("Pessoa Um");
  expect(listed().map((line) => line.slice(5))).toEqual([
    ["15/12, 13:15", "3 h 05 · informado · corrigido"],
    ["—", "45 min"],
  ]);
});

test("a frase abaixo da tabela explica o tempo medido e a eficiência", async () => {
  open({ people: [first] });
  await settled();
  expect(
    screen.getByText((_, node) => node?.tagName === "P" && !!node.textContent?.startsWith("Tempo medido: do"))
      .textContent,
  ).toBe(
    "Tempo medido: do Iniciar ao apontamento, só no horário da equipe (sem noite e sem almoço). " +
      "Eficiência: tempo da ficha ÷ tempo medido, só nos apontamentos com tempo medido.",
  );
});

test("a lista que falha oferece uma nova tentativa sem derrubar as tabelas", async () => {
  const backend: Backend = { people: [first], reports: () => new Error("fora do ar") };
  open(backend);
  await settled();
  await click("Pessoa Um");
  expect(heading("Pessoa Um")).toBeTruthy();
  expect(cells("Pessoa Um")).toHaveLength(8);
  backend.reports = undefined;
  await click("Tentar novamente");
  expect(listed()).toHaveLength(1);
});
