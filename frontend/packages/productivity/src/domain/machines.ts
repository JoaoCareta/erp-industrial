import type { components } from "@erp/shared/api/schema";
import { counted } from "@erp/shared/domain/plural";
import { textLimits } from "@erp/shared/domain/textLimits";
import { formatDate } from "@erp/shared/format/dates";
import { workedTime } from "@erp/shared/format/hours";
import { stageName } from "@erp/shared/navigation/routes";
import type { TableColumn } from "@erp/shared/ui/DataTable";
import type { EntryField, EntryValues } from "@erp/shared/ui/entryValues";

type Schemas = components["schemas"];
export type MachineBoard = Schemas["MachineBoard"];
export type Machine = Schemas["Machine"];
export type Preventive = Schemas["Preventive"];
export type Maintenance = Schemas["Maintenance"];

const NONE = "—";

/** Coluna de texto ou de data, à esquerda. */
const text = (label: string): TableColumn => ({ label, text: true });

export const upkeepColumns = ["Máquina", ...["Setor", "Preventiva", "Última", "Próxima", "Situação"].map(text)];

/** Uma linha por preventiva, da mais vencida à que vence depois; a máquina sem preventiva fica no fim. */
export function upkeepRows(machines: Machine[]): { machine: Machine; preventive: Preventive | null }[] {
  const due = machines.flatMap((machine) => machine.preventives.map((preventive) => ({ machine, preventive })));
  due.sort((a, b) => a.preventive.dueIn - b.preventive.dueIn);
  const idle = machines.filter((machine) => machine.preventives.length === 0);
  return [...due, ...idle.map((machine) => ({ machine, preventive: null }))];
}

const days = (count: number) => counted(count, "dia", "dias");

export const preventiveName = ({ service, everyDays }: Preventive) => service + " · a cada " + days(everyDays);

export function situation(dueIn: number): string {
  if (dueIn === 0) return "Vence hoje";
  return dueIn < 0 ? "Vencida há " + days(-dueIn) : "Em " + days(dueIn);
}

/** As células de uma preventiva depois da máquina e do setor, sem a situação. */
export const upkeepCells = (preventive: Preventive | null): string[] =>
  preventive === null
    ? ["Nenhuma preventiva cadastrada", NONE, NONE]
    : [preventiveName(preventive), formatDate(preventive.lastDone), formatDate(preventive.next)];

export const machineSector = (machine: Machine) => stageName(machine.sector ?? "Sem setor");

/** A máquina com o setor: dois setores podem ter uma com o mesmo nome. */
export const machineName = (machine: Machine) => machine.name + " · " + machineSector(machine);

const machineOptions = (machines: Machine[]) => machines.map((m) => ({ value: m.id, label: machineName(m) }));

/** O serviço que não é uma preventiva da máquina. */
const REPAIR = "repair";
const REPAIR_LABEL = "Conserto (corretiva)";
const preventiveLabel = (service: string) => service + " (preventiva)";

/** Os campos do registro; os serviços são as preventivas da máquina escolhida ([machineId]) e o conserto. */
export function maintenanceFields(machines: Machine[], machineId: string | undefined, today: string): EntryField[] {
  const machine = machines.find((m) => m.id === machineId);
  const services = machine && [
    ...machine.preventives.map((p) => ({ value: p.id, label: preventiveLabel(p.service) })),
    { value: REPAIR, label: REPAIR_LABEL },
  ];
  return [
    { name: "machine", label: "Máquina", options: machineOptions(machines) },
    { name: "service", label: "Serviço", options: services ?? [] },
    { name: "day", label: "Data", kind: "date", defaultValue: today },
    { name: "stoppedMinutes", label: "Tempo parada (min)", kind: "integer", min: "0", max: "1440" },
    { name: "note", label: "O que foi feito", maxLength: textLimits.note },
  ];
}

export const maintenanceBody = ({ machine, service, ...rest }: EntryValues) => ({
  ...rest,
  machineId: machine,
  preventiveId: service === REPAIR ? null : service,
});

/** Os campos da máquina, com os valores dela na edição. */
export const machineFields = (sectors: MachineBoard["sectors"], machine?: Machine): EntryField[] => [
  { name: "name", label: "Nome da máquina", maxLength: textLimits.name, defaultValue: machine?.name },
  {
    name: "sectorId",
    label: "Setor",
    options: sectors.map((s) => ({ value: s.id, label: stageName(s.name) })),
    defaultValue: machine?.sectorId ?? undefined,
  },
];

/** Os campos da preventiva, com os valores dela na edição. */
export const preventiveFields = (preventive?: Preventive): EntryField[] => [
  { name: "service", label: "Serviço", maxLength: textLimits.name, defaultValue: preventive?.service },
  {
    name: "everyDays",
    label: "Repete a cada (dias)",
    kind: "integer",
    min: "1",
    max: "3650",
    defaultValue: preventive && String(preventive.everyDays),
  },
  { name: "lastDone", label: "Última vez feita", kind: "date", defaultValue: preventive?.informed },
];

/** A preventiva nova escolhe antes a máquina dela. */
export const newPreventiveFields = (machines: Machine[]): EntryField[] => [
  { name: "machine", label: "Máquina", options: machineOptions(machines) },
  ...preventiveFields(),
];

/** Com [people], quem registrou cada manutenção; quem não vê os nomes não ganha uma coluna vazia. */
export const historyColumns = (people: boolean) => [
  "Data",
  text("Máquina"),
  text("Serviço"),
  "Tempo parada",
  text("O que foi feito"),
  ...(people ? [text("Registrada por")] : []),
  text("Estorno"),
];

export const serviceName = ({ service }: Maintenance) => (service === null ? REPAIR_LABEL : preventiveLabel(service));

/** As células de uma manutenção antes do estorno. */
export const historyCells = (entry: Maintenance, people: boolean): string[] => [
  formatDate(entry.day),
  entry.machine,
  serviceName(entry),
  workedTime(entry.stoppedMinutes),
  entry.note,
  ...(people ? [entry.actorName ?? NONE] : []),
];

/** Qual manutenção é e o que o estorno dela desfaz. */
export function reversalText(entry: Maintenance): string {
  const what = entry.machine + ", " + serviceName(entry) + ", em " + formatDate(entry.day) + `: “${entry.note}”.`;
  const time = entry.stoppedMinutes > 0 ? " O tempo parada volta às horas do setor." : "";
  return what + time + (entry.service === null ? "" : " A preventiva volta à data anterior.");
}
