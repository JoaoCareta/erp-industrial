import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { expect, test } from "vitest";
import {
  blocked,
  dayList,
  draftOf,
  scheduleHistory,
  scheduleOf,
  scheduleProblems,
  scheduleSummary,
  withRow,
  type Schedule,
  type ShiftRow,
} from "../packages/access/src/domain/schedule";
import { historyFields } from "../packages/access/src/domain/historyFields";
import { displayHours } from "../packages/shared/src/format/hours";

const TODAY = "2026-12-15";
const factory: Schedule = {
  since: "2026-12-07",
  stations: 1,
  shifts: [{ days: [1, 2, 3, 4, 5], start: "07:00:00", end: "17:00:00", breakMinutes: 90, breakStart: "11:30:00" }],
};
const row = (change: Partial<ShiftRow> = {}): ShiftRow => ({
  key: 0,
  days: [1, 2],
  start: "07:00",
  end: "17:00",
  breakMinutes: 90,
  breakStart: "11:30",
  ...change,
});
const problem = (...rows: ShiftRow[]) => scheduleProblems({ rows, stations: 1, since: TODAY }, TODAY).rows;

test("as horas saem como a fábrica fala", () => {
  expect([0, 45, 60, 2340, 2550, 2549.6, 90_000].map(displayHours)).toEqual([
    "0 h",
    "45 min",
    "1 h",
    "39 h",
    "42 h 30",
    "42 h 30",
    "1.500 h",
  ]);
});

test("das 7h às 17h com 90 minutos, de segunda a sexta, dá 42 h 30 por semana", () => {
  expect(scheduleSummary(factory)).toEqual(["42 h 30 por semana · 1 posto", "seg a sex 07:00 às 17:00"]);
  expect(scheduleSummary({ ...factory, stations: 3 })[0]).toBe("127 h 30 por semana · 3 postos");
});

test("dois horários na semana somam, e o encerrado não conta", () => {
  const [long, short] = [
    { days: [1, 2, 3, 4], start: "06:00:00", end: "14:30:00", breakMinutes: 30 },
    { days: [5], start: "06:00:00", end: "13:30:00", breakMinutes: 30 },
  ];
  expect(scheduleSummary({ ...factory, shifts: [long, short] })).toEqual([
    "39 h por semana · 1 posto",
    "seg a qui 06:00 às 14:30 · sex 06:00 às 13:30",
  ]);
  expect(scheduleSummary({ ...factory, shifts: [] })).toEqual(["Sem horário cadastrado"]);
  expect(scheduleSummary(null)).toEqual(["Sem horário cadastrado"]);
});

test("os dias saem em sequência ou um a um", () => {
  expect([[6], [6, 7], [5, 1, 3], [1, 2, 3], [1, 2, 3, 4, 5, 6, 7], [1, 2, 4]].map(dayList)).toEqual([
    "sáb",
    "sáb e dom",
    "seg, qua e sex",
    "seg a qua",
    "seg a dom",
    "seg, ter e qui",
  ]);
});

test("o horário em vigor abre para edição valendo desde hoje e volta igual", () => {
  const draft = draftOf(factory, TODAY);
  expect(draft.rows[0]).toEqual(row({ days: [1, 2, 3, 4, 5] }));
  expect(blocked(scheduleProblems(draft, TODAY))).toBe(false);
  expect(scheduleOf(draft)).toEqual({
    since: TODAY,
    stations: 1,
    shifts: [{ days: [1, 2, 3, 4, 5], start: "07:00", end: "17:00", breakMinutes: 90, breakStart: "11:30" }],
  });
});

test("a primeira linha nova vem de segunda a sexta, e a segunda sem dia", () => {
  const first = withRow(draftOf(null, TODAY));
  expect(first.rows).toEqual([
    row({ days: [1, 2, 3, 4, 5], start: "", end: "", breakMinutes: undefined, breakStart: "" }),
  ]);
  const second = withRow(first).rows[1];
  expect([second.key, second.days]).toEqual([1, []]);
});

test.each<[string, Partial<ShiftRow>, string, string]>([
  ["sem dia", { days: [] }, "days", "Marque ao menos um dia do horário."],
  ["sem entrada", { start: "" }, "start", "Informe a hora de entrada."],
  ["sem saída", { end: "" }, "end", "Informe a hora de saída."],
  ["saída na entrada", { end: "07:00" }, "end", "A saída vem depois da entrada."],
  ["virando a noite", { start: "22:00", end: "06:00" }, "end", "A saída vem depois da entrada."],
  [
    "sem intervalo",
    { breakMinutes: undefined },
    "breakMinutes",
    "Informe o intervalo em minutos; sem intervalo, informe 0.",
  ],
  ["intervalo do turno todo", { breakMinutes: 600 }, "breakMinutes", "O intervalo tem de ser menor que o turno."],
  ["sem o início do intervalo", { breakStart: "" }, "breakStart", "Informe o início do intervalo."],
  ["intervalo antes da entrada", { breakStart: "06:59" }, "breakStart", "O intervalo fica dentro do turno."],
  ["intervalo passando da saída", { breakStart: "15:31" }, "breakStart", "O intervalo fica dentro do turno."],
])("horário %s é recusado com o motivo no campo", (_, change, field, text) => {
  expect(problem(row(change)).get(0)).toEqual({ field, text });
});

/** A mesma tabela que o servidor confere (`TeamScheduleTest`): o que um lado aceita, o outro aceita. */
test("a tela aceita os horários que o servidor aceita", () => {
  const file = "../../platform/plant/src/test/resources/schedule-cases.json";
  const table = JSON.parse(readFileSync(resolve(import.meta.dirname, file), "utf8")) as {
    today: string;
    cases: { name: string; accepted: boolean; since?: string; shifts: Partial<ShiftRow>[] }[];
  };
  const accepted = table.cases.map(({ name, since = table.today, shifts }) => {
    const rows = shifts.map((shift, key) => row({ ...shift, key }));
    return [name, !blocked(scheduleProblems({ rows, stations: 1, since }, table.today))];
  });
  expect(accepted).toEqual(table.cases.map((expected) => [expected.name, expected.accepted]));
});

test("um dia só pode estar em um horário, e a frase fica na linha que o repete", () => {
  const problems = problem(row(), row({ key: 1, days: [2, 3] }), row({ key: 2, days: [4] }));
  expect([...problems]).toEqual([[1, { field: "days", text: "Um dia só pode estar em um horário." }]]);
});

test("postos em branco e data futura ou vazia impedem salvar", () => {
  const draft = { rows: [row()], stations: undefined, since: "2026-12-16" };
  const problems = scheduleProblems(draft, TODAY);
  expect([problems.stations, problems.since]).toEqual([
    "Informe de 1 a 999 postos.",
    "Informe uma data entre 01/01/2000 e hoje.",
  ]);
  expect(blocked(problems)).toBe(true);
  for (const since of ["", "1999-12-31"])
    expect(scheduleProblems({ ...draft, since }, TODAY).since).toBe("Informe uma data entre 01/01/2000 e hoje.");
  expect(scheduleProblems({ ...draft, since: TODAY }, TODAY).since).toBe("");
});

test("o intervalo cabe justo no começo e no fim do turno, e sem intervalo o início não conta", () => {
  for (const breakStart of ["07:00", "15:30"]) expect(problem(row({ breakStart })).size).toBe(0);
  expect(problem(row({ breakMinutes: 0, breakStart: "" })).size).toBe(0);
  expect(scheduleOf({ rows: [row({ breakMinutes: 0, breakStart: "" })], stations: 1, since: TODAY }).shifts[0]).toEqual(
    {
      days: [1, 2],
      start: "07:00",
      end: "17:00",
      breakMinutes: 0,
    },
  );
});

test("o Histórico de acessos lê o horário com 4 e com 5 partes", () => {
  expect(scheduleHistory("2026-12-07|1|12345 07:00 17:00 90")).toBe(
    "seg a sex 07:00 às 17:00 com 90 min de intervalo, 1 posto, desde 07/12/2026",
  );
  expect(scheduleHistory("2026-12-07|1|12345 07:00 17:00 90 11:30")).toBe(
    "seg a sex 07:00 às 17:00 com 90 min de intervalo às 11:30, 1 posto, desde 07/12/2026",
  );
});

test("o Histórico de acessos escreve a troca do horário por extenso", () => {
  expect(scheduleHistory("2026-12-07|2|12345 07:00 17:00 90,6 07:00 12:00 0")).toBe(
    "seg a sex 07:00 às 17:00 com 90 min de intervalo, sáb 07:00 às 12:00 sem intervalo, 2 postos, desde 07/12/2026",
  );
  expect(historyFields("schedule= → 2026-12-07|1|12345 07:00 17:00 90")).toBe(
    "Horário: (vazio) → seg a sex 07:00 às 17:00 com 90 min de intervalo, 1 posto, desde 07/12/2026",
  );
  expect(historyFields("schedule=2026-12-07|1|1 07:00 17:00 0 → 2026-12-15|1|")).toBe(
    "Horário: seg 07:00 às 17:00 sem intervalo, 1 posto, desde 07/12/2026 → sem horário desde 15/12/2026",
  );
});
