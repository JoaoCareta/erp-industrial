import React from "react";
import { cleanup, act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { ProductivityPage } from "../packages/productivity/src";
import type { Machine, MachineBoard, Maintenance } from "../packages/productivity/src/domain/machines";
import type { Report } from "../packages/productivity/src/domain/productivity";
import { visibleMenu } from "../packages/app/src/menu";
import { ApiError } from "../packages/shared/src/api/http";
import { DEFAULT_TIME_ZONE, daysBefore, todayIn } from "../packages/shared/src/format/dates";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { checkNotNull } from "./support/checkNotNull";
import { renderWithPlant } from "./support/renderWithPlant";

const today = todayIn(DEFAULT_TIME_ZONE);
const report: Report = {
  rows: [
    {
      sectorId: "corte",
      sector: "Corte a Laser",
      good: 8420,
      lost: 36,
      teamMinutes: 4590,
      stoppedMinutes: 180,
      availableMinutes: 4410,
      producedMinutes: 3308,
      percent: 75,
      untimed: 240,
      unscheduledDays: 0,
    },
  ],
  people: null,
  discountedDays: [],
  today,
};
const laser: Machine = {
  id: "laser",
  name: "Laser 1",
  sectorId: "corte",
  sector: "Corte a Laser",
  preventives: [
    {
      id: "lentes",
      service: "Limpeza das lentes",
      everyDays: 7,
      informed: daysBefore(today, 20),
      lastDone: daysBefore(today, 14),
      next: daysBefore(today, 7),
      dueIn: -7,
      revision: 1,
    },
  ],
  canMaintain: true,
  canEdit: true,
  revision: 1,
};
const board: MachineBoard = { machines: [laser], sectors: [{ id: "corte", name: "Corte a Laser" }], today };
const cleaned: Maintenance = {
  id: "limpeza",
  day: daysBefore(today, 2),
  machine: "Laser 1",
  sectorId: "corte",
  service: "Limpeza das lentes",
  stoppedMinutes: 120,
  note: "Lentes limpas",
  reversed: false,
  canReverse: true,
};

type Backend = { report?: Report; board?: MachineBoard; history?: Maintenance[]; refuse?: (path: string) => unknown };

/** O servidor da tela; o teste troca [backend] para mudar a resposta seguinte. */
function open(backend: Backend = {}) {
  const api = vi.fn<(path: string, method?: string, body?: unknown) => Promise<unknown>>(
    async (path, method = "GET") => {
      const refusal = backend.refuse?.(path);
      if (refusal) throw refusal;
      if (method !== "GET") return undefined;
      if (path === "productivity/machines") return backend.board ?? board;
      if (path.startsWith("productivity/maintenance")) return { items: backend.history ?? [cleaned], next: null };
      return backend.report ?? report;
    },
  );
  renderWithPlant(<ProductivityPage />, { api });
  return api;
}

/** A manutenção fica na aba dela (auditoria de UI, item 55). */
const maintenance = () => fireEvent.click(screen.getByRole("tab", { name: "Manutenção das máquinas" }));
const type = (form: HTMLElement, label: string, value: string) =>
  fireEvent.change(within(form).getByLabelText(label), { target: { value } });
const click = (name: string) =>
  act(async () => {
    fireEvent.click(screen.getByRole("button", { name }));
  });
/** O formulário do botão [name], já aberto. */
const formOf = (name: string) => checkNotNull(screen.getByRole("button", { name }).closest("form"), name);
const writes = (api: ReturnType<typeof open>) => api.mock.calls.filter(([, method]) => method && method !== "GET");

test("a tela abre no mês atual com a porcentagem, as preventivas e o histórico", async () => {
  const api = open();
  const row = checkNotNull((await screen.findByText("75%")).closest("tr"), "linha do setor");
  expect(within(row).getByText("Corte a Laser")).toBeTruthy();
  expect(within(row).getByText("240 peças sem tempo na ficha: a produtividade real é maior")).toBeTruthy();
  expect(within(row).getByText("3 h").dataset.label).toBe("Máquina parada");
  expect((await screen.findByText("Vencida há 7 dias")).className).toBe("is-short");
  expect(screen.getByText("Limpeza das lentes · a cada 7 dias", { selector: "td" })).toBeTruthy();
  expect(await screen.findByText("Lentes limpas")).toBeTruthy();
  const period = "?from=" + today.slice(0, 8) + "01&until=" + today;
  expect(api.mock.calls.map(([path]) => path).sort()).toEqual([
    "productivity/machines",
    "productivity/maintenance" + period,
    "productivity" + period,
  ]);
  expect(screen.getByText(/Hoje ainda está em andamento/)).toBeTruthy();
});

test("o período errado não consulta, e o recusado pelo servidor mostra o motivo e mantém as máquinas", async () => {
  const api = open({
    refuse: (path) => path.includes("from=1999") && new ApiError(400, "Informe um período entre 2000 e 2100."),
  });
  await screen.findByText("75%");
  const from = screen.getByLabelText("Início do período");
  fireEvent.change(from, { target: { value: daysBefore(today, -1) } });
  const refusal = await screen.findByRole("alert");
  expect(refusal.textContent).toBe("A data final vem antes da inicial.");
  expect(refusal.className).toBe("field-refusal");
  expect(screen.queryByRole("heading", { name: "Por setor" })).toBeNull();
  expect(from.getAttribute("aria-invalid")).toBe("true");
  expect(screen.queryByText("Manutenções do período")).toBeNull();
  fireEvent.change(screen.getByLabelText("Fim do período"), { target: { value: "1999-12-31" } });
  fireEvent.change(from, { target: { value: "1999-12-01" } });
  expect((await screen.findByRole("alert")).textContent).toBe("Informe um período entre 2000 e 2100.");
  expect(screen.getByText("Vencida há 7 dias")).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Fim do período"), { target: { value: today } });
  fireEvent.change(from, { target: { value: today } });
  expect(await screen.findByText(/Hoje ainda está em andamento/)).toBeTruthy();
  expect(screen.getByRole("heading", { name: "Por setor" })).toBeTruthy();
  expect(api.mock.calls.some(([path]) => path === `productivity?from=${today}&until=${today}`)).toBe(true);
});

test("registrar manutenção manda a preventiva escolhida e relê a conta, as datas e o histórico", async () => {
  const api = open();
  maintenance();
  await screen.findByText("Registrar manutenção", { selector: "summary" });
  const form = formOf("Registrar manutenção");
  type(form, "Máquina", "laser");
  type(form, "Serviço", "lentes");
  type(form, "Tempo parada (min)", "90");
  type(form, "O que foi feito", "Lentes limpas e alinhadas");
  const before = api.mock.calls.length;
  await click("Registrar manutenção");
  const recorded =
    "Manutenção registrada. Ela entra no histórico e na conta quando o período da tela inclui a data dela.";
  expect(await screen.findByText(recorded)).toBeTruthy();
  expect(writes(api)).toEqual([
    [
      expect.stringMatching(/^productivity\/maintenance\/[0-9a-f-]{36}$/),
      "PUT",
      {
        machineId: "laser",
        preventiveId: "lentes",
        day: today,
        stoppedMinutes: 90,
        note: "Lentes limpas e alinhadas",
      },
    ],
  ]);
  await waitFor(() => expect(api.mock.calls).toHaveLength(before + 4));
});

test("o estorno pede confirmação, e a recusa do servidor fica junto do botão", async () => {
  const backend: Backend = {};
  const api = open(backend);
  maintenance();
  const name = "Estornar Limpeza das lentes (preventiva) de Laser 1";
  await screen.findByRole("button", { name });
  await click(name);
  expect(screen.getByText(/O tempo parada volta às horas do setor/)).toBeTruthy();
  await click("Manter manutenção");
  expect(writes(api)).toEqual([]);
  backend.refuse = (path) => path.endsWith("/reversal") && new ApiError(404, "Manutenção não encontrada");
  await click(name);
  await click("Estornar manutenção");
  expect(await screen.findByText("Operação recusada. Manutenção não encontrada.")).toBeTruthy();
  backend.refuse = (path) => path.endsWith("/reversal") && new TypeError("rede");
  await click(name);
  await click("Estornar manutenção");
  expect(await screen.findByText("Sem confirmação do servidor. Tente de novo.")).toBeTruthy();
  backend.refuse = undefined;
  backend.history = [{ ...cleaned, reversed: true, canReverse: false }];
  await click(name);
  await click("Estornar manutenção");
  expect(await screen.findByText("Estornada")).toBeTruthy();
  expect(screen.getByText("Manutenção estornada.")).toBeTruthy();
  expect(document.activeElement?.textContent).toBe("Manutenções do período");
  expect(writes(api).at(-1)).toEqual(["productivity/maintenance/limpeza/reversal", "PUT"]);
  expect(screen.queryByRole("button", { name })).toBeNull();
});

/** Achado 18 do manual: a manutenção diz quem a registrou; sem ver os nomes, a coluna some. */
test("o histórico de manutenções diz quem registrou cada uma", async () => {
  open({
    history: [
      { ...cleaned, actorName: "Mecânica" },
      { ...cleaned, id: "outra", actorName: null },
    ],
  });
  maintenance();
  expect(await screen.findByRole("columnheader", { name: "Registrada por" })).toBeTruthy();
  expect(screen.getByRole("cell", { name: "Mecânica" })).toBeTruthy();
  cleanup();
  open();
  maintenance();
  expect(await screen.findByRole("columnheader", { name: "O que foi feito" })).toBeTruthy();
  expect(screen.queryByRole("columnheader", { name: "Registrada por" })).toBeNull();
});

test("cadastrar a primeira máquina abre o cadastro da preventiva dela", async () => {
  const backend: Backend = { board: { ...board, machines: [] }, history: [] };
  const api = open(backend);
  maintenance();
  expect(await screen.findByText("Nenhuma máquina cadastrada.")).toBeTruthy();
  expect(await screen.findByText("Nenhuma manutenção registrada no período.")).toBeTruthy();
  expect(screen.queryByText("Registrar manutenção")).toBeNull();
  expect(screen.queryByRole("button", { name: "Cadastrar preventiva" })).toBeNull();
  type(formOf("Cadastrar máquina"), "Nome da máquina", "Laser 1");
  type(formOf("Cadastrar máquina"), "Setor", "corte");
  backend.board = { ...board, machines: [{ ...laser, preventives: [] }] };
  await click("Cadastrar máquina");
  expect(await screen.findByText("Máquina cadastrada.")).toBeTruthy();
  expect(await screen.findByText("Nenhuma preventiva cadastrada")).toBeTruthy();
  const form = formOf("Cadastrar preventiva");
  type(form, "Máquina", "laser");
  type(form, "Serviço", "Troca do filtro");
  type(form, "Repete a cada (dias)", "90");
  type(form, "Última vez feita", today);
  await click("Cadastrar preventiva");
  expect(await screen.findByText("Preventiva cadastrada.")).toBeTruthy();
  expect(writes(api)).toEqual([
    [expect.stringMatching(/^productivity\/machines\/[0-9a-f-]{36}$/), "PUT", { name: "Laser 1", sectorId: "corte" }],
    [
      expect.stringMatching(/^productivity\/machines\/laser\/preventives\/[0-9a-f-]{36}$/),
      "PUT",
      { service: "Troca do filtro", everyDays: 90, lastDone: today },
    ],
  ]);
});

test("a máquina e a preventiva cadastradas se editam no lugar e se excluem depois de confirmar", async () => {
  const api = open();
  maintenance();
  const preventive = "Limpeza das lentes · a cada 7 dias";
  await screen.findByText("Cadastrar máquina ou preventiva");
  // O mesmo nome: abrir o registro recolhe o cadastro, e o botão principal à vista é um só.
  const groups = Array.from(document.querySelectorAll("details.action-disclosure"), (d) => d.getAttribute("name"));
  expect(groups).toEqual(["machine-action", "machine-action"]);
  await click("Editar Laser 1 · Corte a Laser");
  type(formOf("Salvar máquina"), "Nome da máquina", "Laser grande");
  await click("Salvar máquina");
  expect(await screen.findByText("Alteração da máquina salva.")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Salvar máquina" })).toBeNull();
  expect(document.activeElement).toBe(screen.getByRole("button", { name: "Editar Laser 1 · Corte a Laser" }));
  await click("Editar " + preventive);
  const last = within(formOf("Salvar preventiva")).getByLabelText("Última vez feita");
  expect((last as HTMLInputElement).value).toBe(daysBefore(today, 20));
  await click("Cancelar " + preventive);
  await click("Editar " + preventive);
  type(formOf("Salvar preventiva"), "Repete a cada (dias)", "15");
  await click("Salvar preventiva");
  await click("Excluir " + preventive);
  expect(screen.getByText(/Limpeza das lentes de Laser 1 sai das listas/)).toBeTruthy();
  await click("Excluir preventiva");
  await click("Excluir Laser 1 · Corte a Laser");
  expect(screen.getByText(/Laser 1 sai das listas com as preventivas/)).toBeTruthy();
  await click("Excluir máquina");
  expect(await screen.findByText("Laser 1 · Corte a Laser: máquina excluída.")).toBeTruthy();
  expect(screen.queryByText(/preventiva excluída/)).toBeNull();
  expect(document.activeElement?.textContent).toBe("Máquinas cadastradas");
  expect(writes(api)).toEqual([
    ["productivity/machines/laser", "PUT", { name: "Laser grande", sectorId: "corte", revision: 1 }],
    [
      "productivity/machines/laser/preventives/lentes",
      "PUT",
      { service: "Limpeza das lentes", everyDays: 15, lastDone: daysBefore(today, 20), revision: 1 },
    ],
    ["productivity/machines/laser/preventives/lentes", "DELETE"],
    ["productivity/machines/laser", "DELETE"],
  ]);
});

test("a edição recusada continua aberta, com o que foi digitado e o motivo", async () => {
  const backend: Backend = {};
  const api = open(backend);
  maintenance();
  await screen.findByText("Cadastrar máquina ou preventiva");
  await click("Editar Laser 1 · Corte a Laser");
  type(formOf("Salvar máquina"), "Nome da máquina", "Laser 2");
  backend.refuse = (path) =>
    path === "productivity/machines/laser" && new ApiError(409, "O setor já tem uma máquina com este nome");
  await click("Salvar máquina");
  expect(await screen.findByText("Operação recusada. O setor já tem uma máquina com este nome.")).toBeTruthy();
  const name = within(formOf("Salvar máquina")).getByLabelText("Nome da máquina");
  expect((name as HTMLInputElement).value).toBe("Laser 2");
  backend.refuse = undefined;
  type(formOf("Salvar máquina"), "Nome da máquina", "Laser 3");
  await click("Salvar máquina");
  expect(await screen.findByText("Alteração da máquina salva.")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Salvar máquina" })).toBeNull();
  expect(writes(api).map(([, , body]) => (body as { name: string }).name)).toEqual(["Laser 2", "Laser 3"]);
});

test("a edição vai com a revisão da tela em que começou, mesmo depois de outra leitura da lista", async () => {
  const conflict = "Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual.";
  const reading = (machine: number, preventive: number) => {
    const preventives = laser.preventives.map((p) => ({ ...p, revision: preventive }));
    return { ...board, machines: [{ ...laser, revision: machine, preventives }] };
  };
  const backend: Backend = { board: reading(3, 5) };
  const api = open(backend);
  maintenance();
  await screen.findByText("Cadastrar máquina ou preventiva");
  await click("Editar Laser 1 · Corte a Laser");
  await click("Editar Limpeza das lentes · a cada 7 dias");
  type(formOf("Salvar preventiva"), "Repete a cada (dias)", "15");
  type(formOf("Salvar máquina"), "Nome da máquina", "Laser 2");
  backend.board = reading(4, 6);
  await click("Salvar preventiva");
  expect(await screen.findByText("Alteração da preventiva salva.")).toBeTruthy();
  backend.refuse = (path) => path === "productivity/machines/laser" && new ApiError(409, conflict);
  backend.board = reading(5, 6);
  await click("Salvar máquina");
  expect(await screen.findByText("Operação recusada. " + conflict)).toBeTruthy();
  const name = within(formOf("Salvar máquina")).getByLabelText("Nome da máquina");
  expect((name as HTMLInputElement).value).toBe("Laser 2");
  // A recusa relê a lista sem trocar a edição aberta; reabrir parte da versão atual.
  await click("Salvar máquina");
  await click("Cancelar Laser 1 · Corte a Laser");
  await click("Editar Laser 1 · Corte a Laser");
  await click("Salvar máquina");
  expect(writes(api).map(([path, , body]) => [path, (body as { revision?: number }).revision])).toEqual([
    ["productivity/machines/laser/preventives/lentes", 5],
    ["productivity/machines/laser", 3],
    ["productivity/machines/laser", 3],
    ["productivity/machines/laser", 5],
  ]);
});

test("a edição que ficou sem resposta é reenviada com a revisão de quando começou, mesmo depois de recarregar a página", async () => {
  const backend: Backend = {};
  const api = open(backend);
  maintenance();
  await screen.findByText("Cadastrar máquina ou preventiva");
  await click("Editar Laser 1 · Corte a Laser");
  type(formOf("Salvar máquina"), "Nome da máquina", "Laser 2");
  backend.refuse = (path) => path === "productivity/machines/laser" && new TypeError("Failed to fetch");
  await click("Salvar máquina");
  expect(await screen.findByRole("button", { name: "Reenviar salvar máquina" })).toBeTruthy();
  cleanup();
  const conflict = "Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual.";
  const again = open({
    board: { ...board, machines: [{ ...laser, revision: 2 }] },
    refuse: (path) => path === "productivity/machines/laser" && new ApiError(409, conflict),
  });
  maintenance();
  await screen.findByText("Cadastrar máquina ou preventiva");
  await click("Editar Laser 1 · Corte a Laser");
  await click("Reenviar salvar máquina");
  expect(await screen.findByText("Operação recusada. " + conflict)).toBeTruthy();
  const sent = { name: "Laser 2", sectorId: "corte", revision: 1 };
  expect([...writes(api), ...writes(again)].map(([, , body]) => body)).toEqual([sent, sent]);
});

test("a máquina excluída em outra aba não leva embora a edição nem o motivo", async () => {
  const backend: Backend = {};
  open(backend);
  maintenance();
  await screen.findByText("Cadastrar máquina ou preventiva");
  await click("Editar Laser 1 · Corte a Laser");
  type(formOf("Salvar máquina"), "Nome da máquina", "Laser 2");
  backend.refuse = (path) =>
    path === "productivity/machines/laser" && new ApiError(404, "Máquina não encontrada. Ela pode ter sido excluída.");
  backend.board = { ...board, machines: [] };
  await click("Salvar máquina");
  expect(
    await screen.findByText("Operação recusada. Máquina não encontrada. Ela pode ter sido excluída."),
  ).toBeTruthy();
  expect(formOf("Salvar máquina")).toBeTruthy();
});

test("quem só consulta não vê registro, cadastro nem estorno", async () => {
  const reader = { ...laser, canMaintain: false, canEdit: false };
  open({ board: { ...board, machines: [reader], sectors: [] }, history: [{ ...cleaned, canReverse: false }] });
  maintenance();
  await screen.findByText("Lentes limpas");
  await screen.findByText("Vencida há 7 dias");
  expect(screen.queryAllByRole("button")).toEqual([]);
  expect(screen.queryByText("Cadastrar máquina ou preventiva")).toBeNull();
});

test("cada leitura que falha oferece nova tentativa sem derrubar as outras", async () => {
  const backend: Backend = { refuse: () => new Error("fora do ar") };
  const api = open(backend);
  maintenance();
  const retries = () => screen.getAllByRole("button", { name: "Tentar novamente", hidden: true });
  await waitFor(() => expect(retries()).toHaveLength(3));
  // Cada falha diz qual parte não veio (item 27).
  for (const part of ["a produtividade do período", "as máquinas", "as manutenções do período"])
    expect(screen.getByText("Não foi possível carregar " + part + ".")).toBeTruthy();
  backend.refuse = undefined;
  for (const retry of retries()) fireEvent.click(retry);
  expect(await screen.findByText("75%")).toBeTruthy();
  expect(await screen.findByText("Vencida há 7 dias")).toBeTruthy();
  expect(await screen.findByText("Lentes limpas")).toBeTruthy();
  expect(api.mock.calls).toHaveLength(6);
});

test("sem nada no período a tela diz, e o menu mostra a Produtividade a quem a consulta", async () => {
  open({ report: { ...report, rows: [] } });
  expect(await screen.findByText("Nenhum setor com horário, apontamento ou parada no período.")).toBeTruthy();
  const shown = (managed: boolean, ...actions: Action[]) =>
    visibleMenu({ id: "f", name: "F", groupName: "G", actions, sectors: [], managed, accessRevision: "1" }).some(
      (entry) => entry.page === "productivity",
    );
  expect(shown(true, "productivity.open")).toBe(true);
  expect(shown(true, "dashboard.read")).toBe(false);
  expect(shown(false, "access.operations")).toBe(true);
  expect(shown(false, "dashboard.read")).toBe(false);
});

const unscheduled = {
  ...report.rows[0],
  sectorId: "pintura",
  sector: "pintura",
  teamMinutes: null,
  availableMinutes: null,
  percent: null,
  untimed: 0,
};

test("os setores sem horário dão um aviso só, com o caminho para cadastrar a quem abre as Permissões", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "productivity/machines") return board;
    if (path.startsWith("productivity/maintenance")) return { items: [], next: null };
    return { ...report, rows: [report.rows[0], unscheduled, { ...unscheduled, sectorId: "corte2", sector: "Corte" }] };
  });
  const { navigate, unmount } = renderWithPlant(<ProductivityPage />, { api, actions: ["access.operations"] });
  const notice = /2 setores sem horário: sem ele não há horas nem produtividade\./;
  expect(await screen.findAllByText(notice)).toHaveLength(1);
  // O setor cadastrado em minúscula aparece com inicial maiúscula, como nas outras telas (item 21).
  expect(screen.getByText("Pintura")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar horários" }));
  expect(navigate).toHaveBeenCalledWith({ page: "access", tab: "teams" });
  unmount();
  renderWithPlant(<ProductivityPage />, { api, actions: [] });
  expect((await screen.findByText(notice)).textContent).toContain("O horário fica em Permissões › Equipes e setores.");
  expect(screen.queryByRole("button", { name: "Cadastrar horários" })).toBeNull();
});

test("trocar de aba não apaga o que foi digitado no registro da manutenção", async () => {
  open();
  maintenance();
  await screen.findByText("Registrar manutenção", { selector: "summary" });
  type(formOf("Registrar manutenção"), "O que foi feito", "Troca do filtro");
  fireEvent.click(screen.getByRole("tab", { name: "Produtividade" }));
  expect(screen.queryByRole("button", { name: "Registrar manutenção" })).toBeNull();
  maintenance();
  const note = within(formOf("Registrar manutenção")).getByLabelText<HTMLInputElement>("O que foi feito");
  expect(note.value).toBe("Troca do filtro");
});
