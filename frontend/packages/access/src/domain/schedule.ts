import type { components } from "@erp/shared/api/schema";
import { counted } from "@erp/shared/domain/plural";
import { formatDate } from "@erp/shared/format/dates";
import { displayHours } from "@erp/shared/format/hours";
import { itemAt } from "@erp/shared/domain/itemAt";

export type Schedule = components["schemas"]["TeamSchedule"];
type Shift = components["schemas"]["TeamShift"];

/** Os dias como o servidor os numera: 1 é segunda e 7 é domingo. */
export const weekDays = ["seg", "ter", "qua", "qui", "sex", "sáb", "dom"].map((name, index) => ({
  name,
  day: index + 1,
}));
const WORK_DAYS = 5;
const WORK_WEEK = weekDays.slice(0, WORK_DAYS).map(({ day }) => day);
/** A partir de quantos dias seguidos a lista vira "seg a qua". */
const RUN_DAYS = 3;
const HOUR_MINUTES = 60;
const CLOCK_LENGTH = "07:00".length;
export const STATIONS_MAX = 999;
/** A primeira data de negócio que o servidor aceita. */
export const FIRST_DAY = "2000-01-01";
/** O intervalo cabe no dia. */
export const BREAK_MAX = 1439;

/** Uma linha de horário como está na tela; [key] é só da tela. */
export type ShiftRow = {
  key: number;
  days: number[];
  start: string;
  end: string;
  breakMinutes: number | undefined;
  breakStart: string;
};
export type ScheduleDraft = { rows: ShiftRow[]; stations: number | undefined; since: string };
export type ShiftProblem = { field: "days" | "start" | "end" | "breakMinutes" | "breakStart"; text: string };
export type ScheduleProblems = { rows: Map<number, ShiftProblem>; stations: string; since: string };

/** O horário em vigor aberto para edição: o que mudar vale desde hoje, salvo outra data em "Vale desde". */
export const draftOf = (schedule: Schedule | null | undefined, today: string): ScheduleDraft => ({
  rows: (schedule?.shifts ?? []).map((shift, key) => ({
    ...shift,
    key,
    start: clock(shift.start),
    end: clock(shift.end),
    breakStart: clock(shift.breakStart ?? ""),
  })),
  stations: schedule?.stations ?? 1,
  since: today,
});

/** A primeira linha vem com a semana de segunda a sexta; as seguintes, sem dia marcado. */
export const withRow = (draft: ScheduleDraft): ScheduleDraft => ({
  ...draft,
  rows: [
    ...draft.rows,
    {
      key: (draft.rows.at(-1)?.key ?? -1) + 1,
      days: draft.rows.length ? [] : WORK_WEEK,
      start: "",
      end: "",
      breakMinutes: undefined,
      breakStart: "",
    },
  ],
});

/** O dia marcado ou desmarcado na linha. */
export const toggledDay = (days: number[], day: number) =>
  days.includes(day) ? days.filter((other) => other !== day) : [...days, day];

/** O que impede salvar, com as frases do servidor: uma por linha, a dos postos e a da data. */
export function scheduleProblems(draft: ScheduleDraft, today: string): ScheduleProblems {
  const rows = new Map<number, ShiftProblem>();
  const taken = new Set<number>();
  for (const row of draft.rows) {
    const problem = rowProblem(row, taken);
    if (problem) rows.set(row.key, problem);
    for (const day of row.days) taken.add(day);
  }
  const stations = draft.stations === undefined ? `Informe de 1 a ${STATIONS_MAX} postos.` : "";
  const since = draft.since < FIRST_DAY || draft.since > today ? "Informe uma data entre 01/01/2000 e hoje." : "";
  return { rows, stations, since };
}

export const blocked = (problems: ScheduleProblems) =>
  problems.rows.size > 0 || !!problems.stations || !!problems.since;

function rowProblem(row: ShiftRow, taken: Set<number>): ShiftProblem | null {
  if (!row.days.length) return { field: "days", text: "Marque ao menos um dia do horário." };
  if (row.days.some((day) => taken.has(day))) return { field: "days", text: "Um dia só pode estar em um horário." };
  if (!row.start) return { field: "start", text: "Informe a hora de entrada." };
  if (!row.end) return { field: "end", text: "Informe a hora de saída." };
  if (row.end <= row.start) return { field: "end", text: "A saída vem depois da entrada." };
  if (row.breakMinutes === undefined)
    return { field: "breakMinutes", text: "Informe o intervalo em minutos; sem intervalo, informe 0." };
  if (minutesOf(row) <= 0) return { field: "breakMinutes", text: "O intervalo tem de ser menor que o turno." };
  return breakProblem(row);
}

/** Com intervalo, o início é obrigatório e o intervalo cabe entre a entrada e a saída. */
function breakProblem({ start, end, breakStart, breakMinutes }: ShiftRow): ShiftProblem | null {
  if (!breakMinutes) return null;
  if (!breakStart) return { field: "breakStart", text: "Informe o início do intervalo." };
  const fits = minuteOf(breakStart) >= minuteOf(start) && minuteOf(breakStart) + breakMinutes <= minuteOf(end);
  return fits ? null : { field: "breakStart", text: "O intervalo fica dentro do turno." };
}

/** O horário a enviar; só se chama sem problemas ([blocked]). */
export const scheduleOf = (draft: ScheduleDraft): Schedule => ({
  since: draft.since,
  stations: draft.stations ?? 1,
  shifts: draft.rows.map(shiftOf),
});

const inOrder = (days: number[]) => [...days].sort((a, b) => a - b);
const shiftOf = ({ days, start, end, breakMinutes, breakStart }: ShiftRow): Shift => ({
  days: inOrder(days),
  start,
  end,
  breakMinutes: breakMinutes ?? 0,
  ...(breakMinutes ? { breakStart } : {}),
});

const clock = (time: string) => time.slice(0, CLOCK_LENGTH);
const minuteOf = (time: string) => {
  const [hours = 0, minutes = 0] = time.split(":").map(Number);
  return hours * HOUR_MINUTES + minutes;
};
const minutesOf = (shift: Pick<ShiftRow, "start" | "end" | "breakMinutes">) =>
  minuteOf(shift.end) - minuteOf(shift.start) - (shift.breakMinutes ?? 0);

/** `seg a sex`, `seg, qua e sex`, `sáb`: três ou mais dias seguidos viram "de ponta a ponta". */
export function dayList(days: number[]): string {
  const sorted = inOrder(days);
  const names = sorted.map((day) => itemAt(weekDays, day - 1).name);
  const [first, last] = [names[0], names.at(-1)];
  const span = Math.max(...sorted) - Math.min(...sorted) + 1;
  if (sorted.length >= RUN_DAYS && span === sorted.length) return `${first} a ${last}`;
  return names.length > 1 ? `${names.slice(0, -1).join(", ")} e ${last}` : (first ?? "");
}

/** `seg a sex 07:00 às 17:00`. */
const shiftText = (shift: Shift) => `${dayList(shift.days)} ${clock(shift.start)} às ${clock(shift.end)}`;

/** O horário no cartão da equipe, em duas linhas: as horas da semana com os postos, e os dias. */
export function scheduleSummary(schedule: Schedule | null | undefined): string[] {
  if (!schedule?.shifts.length) return ["Sem horário cadastrado"];
  const { shifts, stations } = schedule;
  const week = stations * shifts.reduce((sum, shift) => sum + shift.days.length * minutesOf(shift), 0);
  return [
    `${displayHours(week)} por semana · ${counted(stations, "posto", "postos")}`,
    shifts.map(shiftText).join(" · "),
  ];
}

/** A linha da trilha (`2026-12-07|1|12345 07:00 17:00 90 11:30,6 07:00 12:00 0`) por extenso. */
export function scheduleHistory(text: string): string {
  const [since = "", stations, list] = text.split("|");
  const from = "desde " + formatDate(since);
  if (!list) return "sem horário " + from;
  const shifts = list.split(",").map((shift) => {
    const [days = "", start = "", end = "", rest, breakStart] = shift.split(" ");
    const hours = shiftText({ days: Array.from(days, Number), start, end, breakMinutes: 0 });
    if (rest === "0") return hours + " sem intervalo";
    return hours + ` com ${rest} min de intervalo` + (breakStart ? ` às ${breakStart}` : "");
  });
  return `${shifts.join(", ")}, ${counted(Number(stations), "posto", "postos")}, ${from}`;
}
