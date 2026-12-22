import type { components } from "@erp/shared/api/schema";
import { formatDateTime, formatTime } from "@erp/shared/format/dates";
import { counted } from "@erp/shared/domain/plural";
import { workedTime } from "@erp/shared/format/hours";
import { displayInteger } from "@erp/shared/format/quantity";
import { stageName } from "@erp/shared/navigation/routes";
import type { TableColumn } from "@erp/shared/ui/DataTable";
import { sectorName, untimedNote } from "./productivity";

type Schemas = components["schemas"];
export type Person = Schemas["PersonProductivity"];
export type Output = Schemas["PersonOutput"];
export type PersonReport = Schemas["PersonReport"];
/** A linha da tela: o total da pessoa ou, com filtro, só a parte do setor escolhido. */
export type PersonRow = { id: string; name: string; sectors: string[]; output: Output };

export const peopleColumns = [
  "Funcionário",
  "Peças boas",
  "Perdas",
  "Dias com apontamento",
  "Média por dia",
  "Tempo produzido",
  "Tempo medido",
  "Eficiência",
];

const NONE = "—";

/** As células da pessoa depois do nome. */
export const peopleCells = (output: Output): string[] => [
  displayInteger(output.good),
  displayInteger(output.lost),
  displayInteger(output.days),
  displayInteger(output.averagePerDay),
  workedTime(output.producedMinutes),
  workedTime(output.measuredMinutes),
  output.efficiency === null ? NONE : displayInteger(output.efficiency) + "%",
];

const byName = (a: { name: string }, b: { name: string }) => a.name.localeCompare(b.name, "pt-BR");

/** Os setores do filtro: cada um em que alguém apontou, uma vez, por nome. */
export function peopleSectors(people: Person[]): { id: string; name: string }[] {
  const found = new Map<string, string>();
  for (const part of people.flatMap((person) => person.sectors))
    if (part.sectorId !== null) found.set(part.sectorId, sectorName(part));
  return [...found].map(([id, name]) => ({ id, name })).sort(byName);
}

/** Todos, na ordem do servidor (setor e nome); com [sectorId], só quem apontou nele e o que fez nele, por nome. */
export function peopleIn(people: Person[], sectorId: string): PersonRow[] {
  if (!sectorId) return people.map((person) => ({ ...person, sectors: person.sectors.map(sectorName) }));
  return people
    .flatMap(({ id, name, sectors }) =>
      sectors
        .filter((part) => part.sectorId === sectorId)
        .map((part) => ({ id, name, sectors: [sectorName(part)], output: part.output })),
    )
    .sort(byName);
}

/** O que ficou fora do tempo produzido da pessoa e de onde veio o tempo medido. */
export const personNotes = ({ untimed, typed, unmeasured }: Output): string[] =>
  [
    untimed > 0 && untimedNote(untimed),
    typed > 0 && counted(typed, "tempo informado", "tempos informados"),
    unmeasured > 0 && counted(unmeasured, "apontamento sem tempo medido", "apontamentos sem tempo medido"),
  ].filter((note) => note !== false);

export const reportColumns: TableColumn[] = [
  "Quando",
  { label: "Peça", text: true },
  { label: "Etapa", text: true },
  "Concluídas",
  "Perdidas",
  "Início",
  "Tempo medido",
];

/** O tempo medido do apontamento e de onde veio ("informado", "corrigido"), ou o traço sem tempo. */
const measured = ({ workedMinutes, typed, fixed }: PersonReport) =>
  workedMinutes == null
    ? NONE
    : [workedTime(workedMinutes), typed && "informado", fixed && "corrigido"].filter(Boolean).join(" · ");

export const reportCells = (report: PersonReport, timeZone: string): string[] => [
  formatDateTime(report.occurredAt, timeZone),
  report.piece,
  stageName(report.stage),
  displayInteger(report.good),
  displayInteger(report.lost),
  report.startedAt ? formatTime(report.startedAt, timeZone, true) : NONE,
  measured(report),
];
