const ISO_DATE_LENGTH = 10;
const DAYS_PER_WEEK = 7;
/** A quinta-feira, que decide o ano da semana ISO. */
const THURSDAY = 4;
const DAY_MS = 86_400_000;

/** Fuso usado quando a unidade não informa o seu. */
export const DEFAULT_TIME_ZONE = "America/Sao_Paulo";

/** O fuso como se fala: "Horário de Brasília", e não "America/Sao_Paulo". */
export function zoneName(timeZone: string): string {
  const parts = new Intl.DateTimeFormat("pt-BR", { timeZone, timeZoneName: "longGeneric" }).formatToParts(new Date());
  return parts.find((part) => part.type === "timeZoneName")?.value ?? timeZone;
}

/** Data e hora curtas no calendário da fábrica: `27/11/2026, 09:30`. */
export function formatDateTime(instant: string, timeZone: string, seconds = false): string {
  return new Intl.DateTimeFormat("pt-BR", {
    timeZone,
    dateStyle: "short",
    timeStyle: seconds ? "medium" : "short",
  }).format(new Date(instant));
}

/** Só a hora no relógio da fábrica: `08:12`; com [withDay], o dia e o mês antes: `16/12, 16:10`. */
export function formatTime(instant: string, timeZone: string, withDay = false): string {
  const day: Intl.DateTimeFormatOptions = withDay ? { day: "2-digit", month: "2-digit" } : {};
  return new Intl.DateTimeFormat("pt-BR", { timeZone, ...day, hour: "2-digit", minute: "2-digit" }).format(
    new Date(instant),
  );
}

/** Data civil de hoje na fábrica, no formato dos campos `date`: `2026-11-28`. */
export function todayIn(timeZone: string, now = new Date()): string {
  return new Intl.DateTimeFormat("sv-SE", { timeZone }).format(now);
}

/** Do domingo até hoje, no calendário da fábrica. */
export function currentWeek(timeZone: string, now = new Date()): { from: string; until: string } {
  const end = new Date(todayIn(timeZone, now) + "T00:00:00Z");
  const start = new Date(end);
  start.setUTCDate(end.getUTCDate() - end.getUTCDay());
  return { from: civil(start), until: civil(end) };
}

const civil = (date: Date) => date.toISOString().slice(0, ISO_DATE_LENGTH);

/** A data civil [days] dias antes de [day]. */
export function daysBefore(day: string, days: number): string {
  const date = new Date(day + "T00:00:00Z");
  date.setUTCDate(date.getUTCDate() - days);
  return civil(date);
}

/** O servidor aceita no máximo 1 ano entre o início e o fim de um período (29/02 conta até 28/02 do ano seguinte). */
export function withinYear(from: string, until: string): boolean {
  const [year, month, day] = from.split("-");
  const limit = `${Number(year) + 1}-${month}-${month === "02" && day === "29" ? "28" : day}`;
  return until <= limit;
}

/** O que falta nas datas do período antes de consultar, ou nulo. */
export function periodProblem(from: string, until: string): string | null {
  if (!from || !until) return "Confira as datas do período.";
  if (from > until) return "A data final vem antes da inicial.";
  return withinYear(from, until) ? null : "O período máximo é de 1 ano.";
}

/** Semana ISO `semana/ano`. A semana pertence ao ano da sua quinta-feira. */
export function isoWeek(date: string): string {
  const thursday = new Date(date + "T00:00:00Z");
  const weekday = thursday.getUTCDay() || DAYS_PER_WEEK;
  thursday.setUTCDate(thursday.getUTCDate() + THURSDAY - weekday);
  const year = thursday.getUTCFullYear();
  const firstDay = new Date(Date.UTC(year, 0, 1));
  const week = 1 + Math.floor((thursday.getTime() - firstDay.getTime()) / (DAYS_PER_WEEK * DAY_MS));
  return week + "/" + year;
}

/** Data civil `2026-12-01` como a interface mostra: `01/12/2026`. Outros textos passam sem mudança. */
export function formatDate(civil: string): string {
  const [year, month, day] = civil.split("-");
  return day && /^\d{4}-\d{2}-\d{2}$/.test(civil) ? day + "/" + month + "/" + year : civil;
}
