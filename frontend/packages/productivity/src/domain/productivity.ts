import type { components } from "@erp/shared/api/schema";
import { counted, pluralOf } from "@erp/shared/domain/plural";
import { formatDate, periodProblem } from "@erp/shared/format/dates";
import { workedTime } from "@erp/shared/format/hours";
import { displayInteger } from "@erp/shared/format/quantity";
import { stageName } from "@erp/shared/navigation/routes";

type Schemas = components["schemas"];
export type Report = Schemas["ProductivityReport"];
export type SectorRow = Schemas["SectorProductivity"];
export type Period = { from: string; until: string };

/** Mais dias do que isso viram a contagem e o intervalo: a lista de um ano não ajuda ninguém. */
const LISTED_DAYS = 7;
const NONE = "—";

/** A tela abre no mês atual, do dia 1 até hoje; o dia em andamento traz a nota que `periodNotes` já mostra. */
export const openingPeriod = (today: string): Period => ({
  from: today.slice(0, today.lastIndexOf("-")) + "-01",
  until: today,
});

/** O que impede a consulta do período, ou nulo; as datas invertidas têm a mesma frase da reposição. */
export function periodRefusal({ from, until }: Period): string | null {
  return until && from > until ? "A data final vem antes da inicial." : periodProblem(from, until);
}

export const sectorColumns = [
  "Setor",
  "Peças boas",
  "Perdas",
  "Horas das equipes",
  "Máquina parada",
  "Disponível",
  "Produzido",
  "Produtividade",
];

const hours = (minutes: number | null) => (minutes === null ? NONE : workedTime(minutes));

export const sectorName = (row: Pick<SectorRow, "sectorId" | "sector">) => stageName(row.sector ?? "Sem setor");

export const untimedNote = (pieces: number) =>
  displayInteger(pieces) + pluralOf(pieces, " peça", " peças") + " sem tempo na ficha";

/** As células de um setor depois do nome; sem horário cadastrado não há horas nem porcentagem. */
export const sectorCells = (row: SectorRow): string[] => [
  displayInteger(row.good),
  displayInteger(row.lost),
  hours(row.teamMinutes),
  hours(row.teamMinutes === null ? null : row.stoppedMinutes),
  hours(row.availableMinutes),
  workedTime(row.producedMinutes),
  row.percent === null ? NONE : displayInteger(row.percent) + "%",
];

const texts = (notes: (string | false)[]) => notes.filter((note) => note !== false);

/** Os setores que ainda não têm horário: a tela avisa uma vez só, acima da tabela. */
export const withoutSchedule = (rows: SectorRow[]) =>
  rows.filter((row) => row.sectorId !== null && row.teamMinutes === null).length;

function scheduleNote(row: SectorRow): string | false {
  if (row.sectorId === null) return "Etapas sem setor na ficha, ou de setor excluído";
  if (row.teamMinutes === null) return false;
  return row.availableMinutes === 0 && "Sem hora disponível no período";
}

/** O que o setor produziu em dia sem horário entra na conta sem horas: é a primeira semana de quem acabou de cadastrá-lo. */
const uncovered = (row: SectorRow) => !!row.percent && row.unscheduledDays > 0;

/** O que falta para a porcentagem do setor existir ou dizer tudo. */
export const sectorNotes = (row: SectorRow): string[] =>
  texts([
    scheduleNote(row),
    uncovered(row) &&
      `Sem horário em ${counted(row.unscheduledDays, "dia", "dias")} com apontamento na fábrica: ` +
        "a produtividade real pode ser menor",
    row.untimed > 0 &&
      untimedNote(row.untimed) + (row.percent === null || uncovered(row) ? "" : ": a produtividade real é maior"),
  ]);

function discounted(days: string[]): string {
  const dates = days.map((day) => formatDate(day));
  if (dates.length > LISTED_DAYS)
    return (
      counted(dates.length, "dia", "dias de trabalho sem nenhum apontamento na fábrica, entre ") +
      [dates[0], dates.at(-1)].join(" e ") +
      ", não contaram horas."
    );
  return (
    "Sem nenhum apontamento na fábrica em " +
    new Intl.ListFormat("pt-BR").format(dates) +
    pluralOf(dates.length, ": o dia não contou horas.", ": esses dias não contaram horas.")
  );
}

/** O que a conta do período deixou de fora, ou ainda não tem por inteiro. */
export const periodNotes = (period: Period, { today, discountedDays }: Report): string[] =>
  texts([
    period.from <= today &&
      today <= period.until &&
      "Hoje ainda está em andamento: as horas das equipes já contam o dia inteiro.",
    discountedDays.length > 0 && discounted(discountedDays),
  ]);
