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
  const civil = (date: Date) => date.toISOString().slice(0, 10);
  return { from: civil(start), until: civil(end) };
}

/** Semana ISO `semana/ano`. A semana pertence ao ano da sua quinta-feira. */
export function isoWeek(date: string): string {
  const thursday = new Date(date + "T00:00:00Z");
  const weekday = thursday.getUTCDay() || 7;
  thursday.setUTCDate(thursday.getUTCDate() + 4 - weekday);
  const year = thursday.getUTCFullYear();
  const firstDay = new Date(Date.UTC(year, 0, 1));
  const week = 1 + Math.floor((thursday.getTime() - firstDay.getTime()) / (7 * 86400000));
  return week + "/" + year;
}

/** Data civil `2026-12-01` como a interface mostra: `01/12/2026`. Outros textos passam sem mudança. */
export function formatDate(civil: string): string {
  const [year, month, day] = civil.split("-");
  return day && /^\d{4}-\d{2}-\d{2}$/.test(civil) ? day + "/" + month + "/" + year : civil;
}
