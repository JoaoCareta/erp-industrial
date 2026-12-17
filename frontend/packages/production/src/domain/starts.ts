import { formatTime, todayIn } from "@erp/shared/format/dates";
import { displayHours } from "@erp/shared/format/hours";
import type { StageReport, StageStart, StepProgress } from "./execution";

/** O teto do tempo informado: 99 h 59 (`WORKED_MINUTES_MAX` da Produção). */
export const WORKED_MINUTES_MAX = 5999;
/** Os campos `h` e `min` do "Quanto tempo levou". */
export const HOURS_MAX = 99;
const HOUR_MINUTES = 60;
export const MINUTES_MAX = HOUR_MINUTES - 1;
const MINUTE_MS = 60_000;

export const NO_TIME = "Informe quanto tempo levou";
const TIME_RANGE = "Informe um tempo de 1 min a 99 h 59";

/** O padrão do ListFormat é a conjunção longa: "a, b e c". */
const list = new Intl.ListFormat("pt-BR");

/** O instante cai no mesmo dia de [reference], no calendário da fábrica. */
const sameDay = (instant: string, reference: Date, timeZone: string) =>
  todayIn(timeZone, new Date(instant)) === todayIn(timeZone, reference);

/** `08:12` quando o instante cai no mesmo dia de [reference], no calendário da fábrica; senão `16/12, 16:10`. */
const sinceLabel = (instant: string, reference: Date, timeZone: string) =>
  formatTime(instant, timeZone, !sameDay(instant, reference, timeZone));

/** A etapa sem peças do lote nem excedente: nada a apontar, nada a iniciar. */
export const idleStep = (step: Pick<StepProgress, "available" | "excess">) =>
  step.available === "0" && (step.excess ?? "0") === "0";

/**
 * O início aberto da própria conta, com a chave que o "Cancelar início" usa. É ele que o apontamento fecha: com ele, o tempo é
 * medido e a tela não pergunta quanto levou.
 */
export function ownStart({ starts }: Pick<StepProgress, "starts">): (StageStart & { id: string }) | undefined {
  const own = starts?.find((start) => start.mine);
  return own?.id ? { ...own, id: own.id } : undefined;
}

/**
 * O cartão do Kanban: "Em andamento desde" o início mais antigo (o servidor manda do mais antigo) e os nomes de quem iniciou,
 * que só vêm para quem tem `board.data.people`; nulo sem início aberto.
 */
export function runningCard({ starts = [] }: Pick<StepProgress, "starts">, now: Date, timeZone: string) {
  const [first] = starts;
  if (!first) return null;
  const people = starts.flatMap((start) => (start.person ? [start.person] : []));
  return { since: "Em andamento desde " + sinceLabel(first.since, now, timeZone), people: list.format(people) };
}

/**
 * O tempo correndo na etapa: "Desde 08:12 · 1 h 25 até agora", pelo relógio da parede. O tempo gravado no apontamento conta só o
 * horário da equipe, então o início de outro dia mostra só "Desde 16/12, 16:10": o relógio cru da véspera contradiria o medido.
 * Antes de um minuto (ou com a máquina atrás do servidor), só a hora do início.
 */
export function clockLine(since: string, now: Date, timeZone: string): string {
  const label = "Desde " + sinceLabel(since, now, timeZone);
  const minutes = Math.floor((now.getTime() - Date.parse(since)) / MINUTE_MS);
  return minutes > 0 && sameDay(since, now, timeZone) ? label + " · " + displayHours(minutes) + " até agora" : label;
}

/** Um campo do "Quanto tempo levou": vazio é zero (o `Number` de texto vazio); inteiro de 0 até [max], ou nulo. */
function field(text: string, max: number): number | null {
  const value = Number(text);
  return Number.isInteger(value) && value >= 0 && value <= max ? value : null;
}

/** O "Quanto tempo levou" de quem não iniciou: os minutos, de 1 min a 99 h 59, ou a recusa, a mesma do servidor. */
export function typedMinutes(hours: string, minutes: string): number | string {
  if (!hours.trim() && !minutes.trim()) return NO_TIME;
  const h = field(hours, HOURS_MAX);
  const m = field(minutes, MINUTES_MAX);
  if (h === null || m === null || h + m === 0) return TIME_RANGE;
  return h * HOUR_MINUTES + m;
}

/** O tempo trabalhado na tela: o `displayHours`, menos o "0 h" do zero, que aqui é "0 min". */
export const workedTime = (minutes: number) => (minutes === 0 ? "0 min" : displayHours(minutes));

/** A coluna "Tempo" do histórico de apontamentos: o tempo e de onde veio ("informado", "corrigido"), ou "—" sem tempo. */
export function workedColumn({
  workedMinutes,
  workedTyped,
  workedFixed,
}: Pick<StageReport, "workedMinutes" | "workedTyped" | "workedFixed">) {
  if (workedMinutes === undefined) return "—";
  return [workedTime(workedMinutes), workedTyped && "informado", workedFixed && "corrigido"]
    .filter(Boolean)
    .join(" · ");
}

type Worked = Pick<StageReport, "occurredAt" | "startedAt" | "workedMinutes" | "workedTyped" | "workedFixed">;

/**
 * O tempo de um apontamento no histórico: "Tempo medido: 1 h 25 · das 08:12 às 09:37" ou "Tempo informado: 1 h 30", com
 * " · corrigido pelo administrador" quando ele corrigiu (os minutos já são os da correção); vazio no apontamento sem tempo.
 */
export function workedLabel(report: Worked, timeZone: string): string {
  const { occurredAt, startedAt, workedMinutes, workedTyped, workedFixed } = report;
  if (workedMinutes === undefined) return "";
  const time = workedTime(workedMinutes);
  const span = startedAt
    ? " · das " + sinceLabel(startedAt, new Date(occurredAt), timeZone) + " às " + formatTime(occurredAt, timeZone)
    : "";
  const label = workedTyped ? "Tempo informado: " + time : "Tempo medido: " + time + span;
  return label + (workedFixed ? " · corrigido pelo administrador" : "");
}

/** O aviso do apontamento confirmado: com o tempo medido, que a pessoa ainda não viu; o informado ela acabou de digitar. */
export function reportedNotice(
  work: { reports: Pick<StageReport, "requestId" | "startedAt" | "workedMinutes" | "workedTyped">[] },
  requestId: string,
): string {
  const saved = work.reports.find((report) => report.requestId === requestId);
  if (!saved?.startedAt || saved.workedTyped || saved.workedMinutes === undefined) return "Apontamento registrado.";
  return "Apontamento registrado. Tempo medido: " + workedTime(saved.workedMinutes) + ".";
}
