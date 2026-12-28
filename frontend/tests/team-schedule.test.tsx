import React from "react";
import { cleanup, fireEvent, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import { UserAdministration } from "../packages/access/src";
import type { Schedule } from "../packages/access/src/domain/schedule";
import { checkNotNull } from "./support/checkNotNull";
import { renderWithPlant } from "./support/renderWithPlant";
import { settled } from "./support/settled";

/** Terça-feira, 15/12/2026, ao meio-dia na fábrica. */
beforeEach(() => void vi.useFakeTimers({ now: new Date("2026-12-15T15:00:00Z"), toFake: ["Date"] }));
afterEach(() => {
  vi.useRealTimers();
  cleanup();
});

const laser: Schedule = {
  since: "2026-12-07",
  stations: 1,
  shifts: [
    { days: [1, 2, 3, 4], start: "06:00:00", end: "14:30:00", breakMinutes: 30, breakStart: "10:00:00" },
    { days: [5], start: "06:00:00", end: "13:30:00", breakMinutes: 30, breakStart: "10:00:00" },
  ],
};

/** A lista de equipes com uma equipe só, com [schedule], aberta em "Editar equipe". */
async function edit(schedule: Schedule | null) {
  const team = { id: "t1", name: "Laser", sectorId: "s1", revision: 2, rights: [], memberIds: [], memberNames: [] };
  const directory = {
    capabilities: ["teams.write"],
    people: [],
    teams: [{ ...team, schedule }],
    profiles: [],
    sectors: [{ id: "s1", name: "Corte a Laser", productionStep: true, parameters: [] }],
    modules: [],
  };
  const api = vi.fn((path: string, method = "GET", body?: unknown) => {
    if (path.startsWith("user-administration/people")) return Promise.resolve({ items: [], next: null });
    return Promise.resolve(method === "GET" ? directory : { ...team, body });
  });
  renderWithPlant(<UserAdministration />, { api, timeZone: "America/Sao_Paulo" });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  const card = checkNotNull(screen.getByRole("heading", { name: "Laser" }).closest("section"), "cartão da equipe");
  const shown = Array.from(card.querySelectorAll(".ua-hours"), (line) => line.textContent);
  fireEvent.click(screen.getByRole("button", { name: "Editar equipe" }));
  await screen.findByText("Nenhuma pessoa encontrada.");
  const sent = () => api.mock.calls.filter(([, method]) => method === "PUT").map(([, , body]) => body);
  return { shown, sent };
}

const add = () => fireEvent.click(screen.getByRole("button", { name: "Adicionar horário" }));
const save = async () => {
  fireEvent.click(screen.getByRole("button", { name: "Salvar equipe" }));
  await settled();
};
const row = (index: number) => within(screen.getByRole("group", { name: "Horário " + index }));
const type = (field: HTMLElement, value: string) => fireEvent.change(field, { target: { value } });
function fill(index: number, [start, end, rest, breakStart = "11:30"]: [string, string, string, string?]) {
  type(row(index).getByLabelText("Entrada"), start);
  type(row(index).getByLabelText("Saída"), end);
  type(row(index).getByLabelText("Intervalo (min)"), rest);
  type(row(index).getByLabelText("Início do intervalo"), breakStart);
}

test("das 7h às 17h com 90 minutos de intervalo: a tela soma 42 h 30 e envia o horário desde hoje", async () => {
  const { shown, sent } = await edit(null);
  expect(shown).toEqual(["Sem horário cadastrado"]);
  add();
  fill(1, ["07:00", "17:00", "90"]);
  expect(screen.getByText("42 h 30 por semana · 1 posto")).toBeTruthy();
  type(screen.getByLabelText("Postos ao mesmo tempo"), "2");
  expect(screen.getByText("85 h por semana · 2 postos")).toBeTruthy();
  await save();
  expect(sent()).toEqual([
    expect.objectContaining({
      schedule: {
        since: "2026-12-15",
        stations: 2,
        shifts: [{ days: [1, 2, 3, 4, 5], start: "07:00", end: "17:00", breakMinutes: 90, breakStart: "11:30" }],
      },
    }),
  ]);
  await settled();
});

test("das 7h às 17h com intervalo das 11h30: envia breakStart; sem o início, a tela recusa no campo", async () => {
  const { sent } = await edit(null);
  add();
  fill(1, ["07:00", "17:00", "90", ""]);
  await save();
  expect(screen.getByRole("alert").textContent).toBe("Informe o início do intervalo.");
  expect(document.activeElement).toBe(row(1).getByLabelText("Início do intervalo"));
  expect(sent()).toEqual([]);
  type(row(1).getByLabelText("Início do intervalo"), "16:00");
  expect(screen.getByRole("alert").textContent).toBe("O intervalo fica dentro do turno.");
  type(row(1).getByLabelText("Início do intervalo"), "11:30");
  await save();
  expect(sent()).toEqual([
    expect.objectContaining({
      schedule: expect.objectContaining({ shifts: [expect.objectContaining({ breakStart: "11:30" })] }),
    }),
  ]);
  await settled();
});

test("o cartão mostra as horas, os postos e os dias, e salvar sem mexer no bloco não envia horário", async () => {
  const { shown, sent } = await edit(laser);
  expect(shown).toEqual(["39 h por semana · 1 posto", "seg a qui 06:00 às 14:30 · sex 06:00 às 13:30"]);
  expect(screen.getByText(/O atual vale desde 07\/12\/2026\./)).toBeTruthy();
  type(screen.getByLabelText("Nome da equipe"), "Laser 1º turno");
  await save();
  expect(sent()).toHaveLength(1);
  expect((sent()[0] as { schedule?: Schedule }).schedule).toBeUndefined();
  await settled();
});

test("mudar a data corrige as semanas já apontadas, com o mesmo horário", async () => {
  const { sent } = await edit(laser);
  type(screen.getByLabelText("Vale desde"), "2026-11-30");
  await save();
  expect(sent()[0]).toMatchObject({ schedule: { since: "2026-11-30", stations: 1 } });
  await settled();
});

test("remover as linhas tira o horário de hoje em diante; a linha aberta e fechada numa equipe sem horário não envia", async () => {
  const { sent } = await edit(laser);
  fireEvent.click(row(2).getByRole("button", { name: "Remover horário 2" }));
  fireEvent.click(row(1).getByRole("button", { name: "Remover horário 1" }));
  expect(screen.getByText("Sem horário, a equipe deixa de contar horas na data abaixo.")).toBeTruthy();
  expect(screen.queryByLabelText("Postos ao mesmo tempo")).toBeNull();
  await save();
  expect(sent()[0]).toMatchObject({ schedule: { since: "2026-12-15", shifts: [] } });
  cleanup();

  const other = await edit(null);
  add();
  fireEvent.click(row(1).getByRole("button", { name: "Remover horário 1" }));
  expect(screen.queryByLabelText("Vale desde")).toBeNull();
  await save();
  expect((other.sent()[0] as { schedule?: Schedule }).schedule).toBeUndefined();
  await settled();
});

test("o horário recusado marca o campo, leva o foco a ele e não vai ao servidor", async () => {
  const { sent } = await edit(null);
  add();
  fill(1, ["17:00", "07:00", "90"]);
  expect(screen.queryByRole("alert")).toBeNull();
  await save();
  expect(screen.getByRole("alert").textContent).toBe("A saída vem depois da entrada.");
  expect(document.activeElement).toBe(row(1).getByLabelText("Saída"));
  fill(1, ["07:00", "17:00", "600"]);
  expect(screen.getByRole("alert").textContent).toBe("O intervalo tem de ser menor que o turno.");
  expect(row(1).getByLabelText("Intervalo (min)").getAttribute("aria-invalid")).toBe("true");
  fill(1, ["07:00", "17:00", "90"]);
  add();
  fill(2, ["07:00", "12:00", "0"]);
  fireEvent.click(row(2).getByLabelText("sex"));
  expect(screen.getByRole("alert").textContent).toBe("Um dia só pode estar em um horário.");
  await save();
  expect(document.activeElement).toBe(row(2).getByLabelText("seg"));
  fireEvent.click(row(2).getByLabelText("sex"));
  fireEvent.click(row(2).getByLabelText("sáb"));
  type(screen.getByLabelText("Vale desde"), "2026-12-16");
  expect(screen.getByRole("alert").textContent).toBe("Informe uma data entre 01/01/2000 e hoje.");
  type(screen.getByLabelText("Vale desde"), "2026-12-01");
  type(screen.getByLabelText("Postos ao mesmo tempo"), "");
  expect(screen.getByRole("alert").textContent).toBe("Informe de 1 a 999 postos.");
  await save();
  expect(document.activeElement).toBe(screen.getByLabelText("Postos ao mesmo tempo"));
  expect(sent()).toEqual([]);
  type(screen.getByLabelText("Postos ao mesmo tempo"), "1");
  await save();
  expect(sent()).toHaveLength(1);
  await settled();
});
