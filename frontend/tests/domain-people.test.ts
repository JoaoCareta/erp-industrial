import { expect, test } from "vitest";
import {
  peopleCells,
  peopleColumns,
  peopleIn,
  peopleSectors,
  personNotes,
  type Output,
  type Person,
} from "../packages/productivity/src/domain/people";

const output = (fields: Partial<Output> = {}): Output => ({
  good: 2225,
  lost: 12,
  days: 5,
  averagePerDay: 445,
  producedMinutes: 1325,
  untimed: 0,
  measuredMinutes: 0,
  efficiency: null,
  typed: 0,
  unmeasured: 0,
  ...fields,
});

/** Cada setor com as peças boas que a pessoa fez nele; o total é a soma. */
const person = (name: string, sectors: [string | null, number][]): Person => ({
  id: "conta-" + name,
  name,
  output: output({ good: sectors.reduce((sum, [, good]) => sum + good, 0) }),
  sectors: sectors.map(([sector, good]) => ({
    sectorId: sector && sector.toLowerCase(),
    sector,
    output: output({ good }),
  })),
});

const people = [
  person("Pessoa Dois", [
    ["Corte", 100],
    ["Pintura", 60],
  ]),
  person("Pessoa Ávila", [["Pintura", 40]]),
  person("Pessoa Três", [
    ["Área externa", 7],
    ["Corte", 5],
    [null, 2],
  ]),
];

test("cada coluna sai com o número no formato da fábrica", () => {
  const cells = peopleCells(output({ days: 1 }));
  expect(cells).toEqual(["2.225", "12", "1", "445", "22 h 05"]);
  expect(peopleColumns).toEqual([
    "Funcionário",
    "Peças boas",
    "Perdas",
    "Dias com apontamento",
    "Média por dia",
    "Tempo produzido",
  ]);
});

test("o filtro lista cada setor uma vez, por nome, e não oferece o que não tem setor", () => {
  expect(peopleSectors(people)).toEqual([
    { id: "área externa", name: "Área externa" },
    { id: "corte", name: "Corte" },
    { id: "pintura", name: "Pintura" },
  ]);
  expect(peopleSectors([])).toEqual([]);
});

test("sem filtro, a linha é o total da pessoa com todos os setores dela, na ordem do servidor", () => {
  expect(peopleIn(people, "").map((row) => [row.name, row.sectors, row.output.good])).toEqual([
    ["Pessoa Dois", ["Corte", "Pintura"], 160],
    ["Pessoa Ávila", ["Pintura"], 40],
    ["Pessoa Três", ["Área externa", "Corte", "Sem setor"], 14],
  ]);
});

test("com filtro, a linha é só aquele setor, e a ordem é a do nome", () => {
  expect(peopleIn(people, "pintura").map((row) => [row.id, row.sectors, row.output.good])).toEqual([
    ["conta-Pessoa Ávila", ["Pintura"], 40],
    ["conta-Pessoa Dois", ["Pintura"], 60],
  ]);
});

test("o aviso conta as peças sem tempo na ficha, no singular e no plural", () => {
  expect(personNotes(output())).toEqual([]);
  expect(personNotes(output({ untimed: 1 }))).toEqual(["1 peça sem tempo na ficha"]);
  expect(personNotes(output({ untimed: 1200 }))).toEqual(["1.200 peças sem tempo na ficha"]);
});
