const ISO_DATE_LENGTH = 10;
const DAYS_PER_WEEK = 7;
/** A quinta-feira, que decide o ano da semana ISO. */
const THURSDAY = 4;
const DAY_MS = 86_400_000;

/** Fuso usado quando a unidade não informa o seu. */
export const DEFAULT_TIME_ZONE = "America/Sao_Paulo";

/** Data e hora curtas no calendário da fábrica: `27/11/2026, 09:30`. */
export function formatDateTime(instant: string, timeZone: string, seconds = false): string {
  return new Intl.DateTimeFormat("pt-BR", {
    timeZone,
    dateStyle: "short",
    timeStyle: seconds ? "medium" : "short",
  }).format(new Date(instant));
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
  const civil = (date: Date) => date.toISOString().slice(0, ISO_DATE_LENGTH);
  return { from: civil(start), until: civil(end) };
}

/** O servidor aceita no máximo 1 ano entre o início e o fim de um período (29/02 conta até 28/02 do ano seguinte). */
export function withinYear(from: string, until: string): boolean {
  const [year, month, day] = from.split("-");
  const limit = `${Number(year) + 1}-${month}-${month === "02" && day === "29" ? "28" : day}`;
  return until <= limit;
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
