import { expect, test } from "vitest";
import {
  historyCells,
  machineFields,
  machineName,
  maintenanceBody,
  maintenanceFields,
  newPreventiveFields,
  preventiveFields,
  reversalText,
  situation,
  upkeepCells,
  upkeepRows,
  type Machine,
  type Maintenance,
  type Preventive,
} from "../packages/productivity/src/domain/machines";
import {
  openingPeriod,
  periodRefusal,
  periodNotes,
  sectorCells,
  sectorName,
  sectorNotes,
  withoutSchedule,
  type SectorRow,
} from "../packages/productivity/src/domain/productivity";
import { daysBefore, periodProblem } from "../packages/shared/src/format/dates";

const cutting: SectorRow = {
  sectorId: "corte",
  sector: "Corte a Laser",
  good: 8420,
  lost: 36,
  teamMinutes: 4590,
  stoppedMinutes: 180,
  availableMinutes: 4410,
  producedMinutes: 3308,
  percent: 75,
  untimed: 0,
  unscheduledDays: 0,
};
const noSchedule: SectorRow = {
  ...cutting,
  teamMinutes: null,
  stoppedMinutes: 0,
  availableMinutes: null,
  percent: null,
};

test("a tela abre no mês atual, do dia 1 até hoje, e o período pede datas em ordem e até 1 ano", () => {
  expect(openingPeriod("2026-12-17")).toEqual({ from: "2026-12-01", until: "2026-12-17" });
  expect(openingPeriod("2026-12-01")).toEqual({ from: "2026-12-01", until: "2026-12-01" });
  expect(openingPeriod("2027-01-31")).toEqual({ from: "2027-01-01", until: "2027-01-31" });
  expect(openingPeriod("2028-02-29")).toEqual({ from: "2028-02-01", until: "2028-02-29" });
  expect(daysBefore("2027-01-01", 1)).toBe("2026-12-31");
  expect(periodProblem("2026-12-01", "2026-12-01")).toBeNull();
  expect(periodProblem("2026-12-01", "2027-12-01")).toBeNull();
  expect(periodProblem("2026-12-01", "2027-12-02")).toBe("O período máximo é de 1 ano.");
  for (const [from, until] of [
    ["2026-12-02", "2026-12-01"],
    ["", "2026-12-01"],
    ["2026-12-01", ""],
  ])
    expect(periodProblem(from, until)).toBe("Confira as datas do período.");
  expect(periodRefusal({ from: "2026-12-02", until: "2026-12-01" })).toBe("A data final vem antes da inicial.");
  expect(periodRefusal({ from: "2026-12-02", until: "" })).toBe("Confira as datas do período.");
  expect(periodRefusal({ from: "", until: "2026-12-01" })).toBe("Confira as datas do período.");
  expect(periodRefusal({ from: "2026-12-01", until: "2027-12-02" })).toBe("O período máximo é de 1 ano.");
  expect(periodRefusal({ from: "2026-12-01", until: "2026-12-01" })).toBeNull();
});

test("o setor mostra as horas e a porcentagem; sem horário, só o que produziu", () => {
  expect(sectorCells(cutting)).toEqual(["8.420", "36", "76 h 30", "3 h", "73 h 30", "55 h 08", "75%"]);
  expect(sectorCells(noSchedule)).toEqual(["8.420", "36", "—", "—", "—", "55 h 08", "—"]);
  expect(sectorName(cutting)).toBe("Corte a Laser");
  expect(sectorName({ ...noSchedule, sectorId: null, sector: null })).toBe("Sem setor");
});

test("cada setor diz o que falta na conta dele", () => {
  expect(sectorNotes(cutting)).toEqual([]);
  expect(sectorNotes({ ...cutting, untimed: 1 })).toEqual(["1 peça sem tempo na ficha: a produtividade real é maior"]);
  // A falta de horário é um aviso só, acima da tabela (auditoria de UI, item 54).
  expect(sectorNotes({ ...noSchedule, untimed: 1240 })).toEqual(["1.240 peças sem tempo na ficha"]);
  expect(withoutSchedule([cutting, noSchedule, { ...noSchedule, sectorId: null }])).toBe(1);
  expect(sectorNotes({ ...cutting, availableMinutes: 0, percent: null })).toEqual(["Sem hora disponível no período"]);
  expect(sectorNotes({ ...noSchedule, sectorId: null, sector: null })).toEqual([
    "Etapas sem setor na ficha, ou de setor excluído",
  ]);
});

test("a produção de antes do horário é avisada, porque infla a porcentagem", () => {
  const uncovered = "Sem horário em 4 dias com apontamento na fábrica: a produtividade real pode ser menor";
  expect(sectorNotes({ ...cutting, unscheduledDays: 4 })).toEqual([uncovered]);
  expect(sectorNotes({ ...cutting, unscheduledDays: 1, untimed: 2 })).toEqual([
    "Sem horário em 1 dia com apontamento na fábrica: a produtividade real pode ser menor",
    "2 peças sem tempo na ficha",
  ]);
  expect(sectorNotes({ ...cutting, unscheduledDays: 4, producedMinutes: 0, percent: 0 })).toEqual([]);
  expect(sectorNotes({ ...noSchedule, unscheduledDays: 4 })).toEqual([]);
});

test("o período diz se hoje está nele e quais dias não contaram horas", () => {
  const today = "2026-12-15";
  const notes = (from: string, until: string, discountedDays: string[] = []) =>
    periodNotes({ from, until }, { rows: [], people: null, today, discountedDays });
  const running = "Hoje ainda está em andamento: as horas das equipes já contam o dia inteiro.";
  expect(notes("2026-12-08", "2026-12-14")).toEqual([]);
  expect(notes("2026-12-16", "2026-12-20")).toEqual([]);
  expect(notes("2026-12-15", "2026-12-15")).toEqual([running]);
  expect(notes("2026-12-08", "2026-12-15", ["2026-12-08"])).toEqual([
    running,
    "Sem nenhum apontamento na fábrica em 08/12/2026: o dia não contou horas.",
  ]);
  expect(notes("2026-12-01", "2026-12-14", ["2026-12-08", "2026-12-09", "2026-12-10"])).toEqual([
    "Sem nenhum apontamento na fábrica em 08/12/2026, 09/12/2026 e 10/12/2026: esses dias não contaram horas.",
  ]);
  const week = ["01", "02", "03", "04", "07", "08", "09"].map((day) => "2026-12-" + day);
  expect(notes("2026-12-01", "2026-12-14", week)[0]).toContain("08/12/2026 e 09/12/2026: esses dias");
  expect(notes("2026-12-01", "2026-12-14", [...week, "2026-12-10"])).toEqual([
    "8 dias de trabalho sem nenhum apontamento na fábrica, entre 01/12/2026 e 10/12/2026, não contaram horas.",
  ]);
});

const preventive = (id: string, dueIn: number, more: Partial<Preventive> = {}): Preventive => ({
  id,
  service: "Serviço " + id,
  everyDays: 7,
  informed: "2026-11-20",
  lastDone: "2026-12-01",
  next: "2026-12-08",
  dueIn,
  ...more,
});
const machine = (name: string, preventives: Preventive[], sector: string | null = "Corte"): Machine => ({
  id: name,
  name,
  sectorId: sector && "corte",
  sector,
  preventives,
  canMaintain: true,
  canEdit: true,
});
const laser = machine("Laser 1", [preventive("lentes", -7), preventive("filtro", 47, { everyDays: 1 })]);
const booth = machine("Cabine", [preventive("filtro da cabine", 10)]);
const press = machine("Prensa", [], null);

test("a preventiva mais vencida vem primeiro e a máquina sem preventiva fica no fim", () => {
  expect(upkeepRows([press, booth, laser]).map((r) => [r.machine.name, r.preventive?.id])).toEqual([
    ["Laser 1", "lentes"],
    ["Cabine", "filtro da cabine"],
    ["Laser 1", "filtro"],
    ["Prensa", undefined],
  ]);
  expect(upkeepCells(laser.preventives[0])).toEqual(["Serviço lentes · a cada 7 dias", "01/12/2026", "08/12/2026"]);
  expect(upkeepCells(laser.preventives[1])[0]).toBe("Serviço filtro · a cada 1 dia");
  expect(upkeepCells(null)).toEqual(["Nenhuma preventiva cadastrada", "—", "—"]);
  expect([-7, -1, 0, 1, 10].map(situation)).toEqual([
    "Vencida há 7 dias",
    "Vencida há 1 dia",
    "Vence hoje",
    "Em 1 dia",
    "Em 10 dias",
  ]);
});

test("o registro oferece as preventivas da máquina escolhida e o conserto", () => {
  const services = (id?: string) =>
    maintenanceFields([laser, press], id, "2026-12-15").find((f) => f.name === "service")?.options;
  const repair = { value: "repair", label: "Conserto (corretiva)" };
  expect(services()).toEqual([]);
  expect(services("Laser 1")).toEqual([
    { value: "lentes", label: "Serviço lentes (preventiva)" },
    { value: "filtro", label: "Serviço filtro (preventiva)" },
    repair,
  ]);
  expect(services("Prensa")).toEqual([repair]);
  expect(maintenanceFields([laser, press], undefined, "2026-12-15")).toMatchObject([
    {
      name: "machine",
      options: [
        { value: "Laser 1", label: "Laser 1 · Corte" },
        { value: "Prensa", label: "Prensa · Sem setor" },
      ],
    },
    { name: "service" },
    { name: "day", kind: "date", defaultValue: "2026-12-15" },
    { name: "stoppedMinutes", kind: "integer", min: "0", max: "1440" },
    { name: "note", maxLength: 500 },
  ]);
  const typed = { machine: "Laser 1", day: "2026-12-15", stoppedMinutes: 90, note: "Feito" };
  const sent = { machineId: "Laser 1", day: "2026-12-15", stoppedMinutes: 90, note: "Feito" };
  expect(maintenanceBody({ ...typed, service: "lentes" })).toEqual({ ...sent, preventiveId: "lentes" });
  expect(maintenanceBody({ ...typed, service: "repair" })).toEqual({ ...sent, preventiveId: null });
});

test("a edição parte do cadastro, com a data informada nele, e o novo começa vazio", () => {
  const sectors = [{ id: "corte", name: "Corte" }];
  const defaults = (fields: { name: string; defaultValue?: string }[]) =>
    Object.fromEntries(fields.map((f) => [f.name, f.defaultValue]));
  expect(defaults(machineFields(sectors, laser))).toEqual({ name: "Laser 1", sectorId: "corte" });
  expect(defaults(machineFields(sectors, press))).toEqual({ name: "Prensa", sectorId: undefined });
  expect(defaults(machineFields(sectors))).toEqual({ name: undefined, sectorId: undefined });
  expect(machineFields(sectors)).toMatchObject([{ maxLength: 160 }, { options: [{ value: "corte", label: "Corte" }] }]);
  expect(defaults(preventiveFields(laser.preventives[0]))).toEqual({
    service: "Serviço lentes",
    everyDays: "7",
    lastDone: "2026-11-20",
  });
  expect(defaults(newPreventiveFields([laser]))).toEqual({
    machine: undefined,
    service: undefined,
    everyDays: undefined,
    lastDone: undefined,
  });
  expect(preventiveFields()).toMatchObject([
    { maxLength: 160 },
    { kind: "integer", min: "1", max: "3650" },
    { kind: "date" },
  ]);
  expect(machineName(press)).toBe("Prensa · Sem setor");
});

test("o histórico nomeia o serviço e o estorno diz o que volta", () => {
  const entry: Maintenance = {
    id: "m",
    day: "2026-12-10",
    machine: "Laser 1",
    sectorId: "corte",
    service: "Limpeza",
    stoppedMinutes: 120,
    note: "Feito",
    reversed: false,
    canReverse: true,
  };
  expect(historyCells(entry)).toEqual(["10/12/2026", "Laser 1", "Limpeza (preventiva)", "2 h", "Feito"]);
  const what = "Laser 1, Limpeza (preventiva), em 10/12/2026: “Feito”.";
  const time = " O tempo parada volta às horas do setor.";
  const renewed = " A preventiva volta à data anterior.";
  expect(reversalText(entry)).toBe(what + time + renewed);
  expect(reversalText({ ...entry, stoppedMinutes: 0 })).toBe(what + renewed);
  expect(reversalText({ ...entry, service: null })).toBe(
    "Laser 1, Conserto (corretiva), em 10/12/2026: “Feito”." + time,
  );
});
