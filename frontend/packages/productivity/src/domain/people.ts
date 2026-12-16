import type { components } from "@erp/shared/api/schema";
import { formatDateTime } from "@erp/shared/format/dates";
import { displayHours } from "@erp/shared/format/hours";
import { displayInteger } from "@erp/shared/format/quantity";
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
];

/** As células da pessoa depois do nome. */
export const peopleCells = (output: Output): string[] => [
  displayInteger(output.good),
  displayInteger(output.lost),
  displayInteger(output.days),
  displayInteger(output.averagePerDay),
  displayHours(output.producedMinutes),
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

/** O que ficou fora do tempo produzido da pessoa. */
export const personNotes = ({ untimed }: Output): string[] => (untimed > 0 ? [untimedNote(untimed)] : []);

export const reportColumns = ["Quando", "Peça", "Etapa", "Concluídas", "Perdidas"];

export const reportCells = (report: PersonReport, timeZone: string): string[] => [
  formatDateTime(report.occurredAt, timeZone),
  report.piece,
  report.stage,
  displayInteger(report.good),
  displayInteger(report.lost),
];
