import { randomUUID } from "node:crypto";
import { expect as patient, test } from "@playwright/test";
import { addCatalogItem, loginToFactory, publishSheet, stepSectors } from "./catalog";

const unit = "/api/units/eduk";
/**
 * A tela faz três leituras juntas, e no Docker do Windows uma resposta às vezes fica presa no repasse da porta (dentro da rede do
 * Docker, nenhuma em 3.600): a espera cobre a releitura de 10 s do AppShell, que a solta.
 */
const expect = patient.configure({ timeout: 15_000 });
test.setTimeout(90_000);

/**
 * ADR 0021: com um posto de 8 h hoje, as 120 peças de 3 min do setor são 6 h, 75%. A máquina cadastrada nele para 2 h na
 * preventiva e as mesmas 6 h viram 100% de 6 h; o estorno devolve as horas e a data da preventiva. ADR 0024: as 120 peças
 * são de quem apontou.
 */
test("o horário e o apontamento dão a porcentagem, e a manutenção desconta as horas da máquina parada", async ({
  page,
}) => {
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const sector = "Corte " + suffix;
  const machine = "Laser " + suffix;
  const productId = await addCatalogItem(page.request, authorization, "product", {
    code: "PV-" + suffix,
    name: "Vila",
  });
  const partId = await addCatalogItem(page.request, authorization, "part", { code: "PC-" + suffix, name: "Chassi" });
  await stepSectors(page.request, authorization, [sector]);
  const administration = await (await page.request.get(unit + "/user-administration", { headers })).json();
  const sectorId = (administration.sectors as { id: string; name: string }[]).find((s) => s.name === sector)?.id;
  const step = { name: sector, sectorId, parameters: [{ kind: "time", name: "Tempo", minutes: "3" }] };
  const pieces = [{ partId, quantity: 1, steps: [step] }];
  await publishSheet(page.request, authorization, "/products/" + productId, { pieces, materials: [] });
  const order = unit + "/production-orders/" + randomUUID();
  await expect(await page.request.put(order, { headers, data: { productId, version: 1, quantity: 120 } })).toBeOK();
  await expect(await page.request.put(order + "/release", { headers })).toBeOK();
  const report = { pieceIndex: 0, stepIndex: 0, quantity: 120, consumption: null, minutes: 30 };
  await expect(await page.request.put(order + "/reports/" + randomUUID(), { headers, data: report })).toBeOK();

  const button = (label: string) => page.getByRole("button", { name: label, exact: true });
  await button("Produtividade").click();
  const until = page.getByLabel("Fim do período", { exact: true });
  const today = (await (await page.request.get(unit + "/productivity/machines", { headers })).json()).today as string;
  await until.fill(today);
  await page.getByLabel("Início do período", { exact: true }).fill(today);
  const row = page.getByRole("row").filter({ hasText: sector });
  // Sem horário, o setor só tem o que produziu, e o aviso acima da tabela leva ao cadastro.
  await expect(row.first().getByRole("cell")).toHaveText([sector, "120", "0", "—", "—", "—", "6 h", "—"]);
  await expect(page.getByText(/^\d+ setor(es)? sem horário: sem ele não há horas nem produtividade\.$/)).toBeVisible();

  // O horário entra pela tela da equipe: todos os dias, das 7h às 16h com 1 h de almoço.
  await button("Cadastrar horários").click();
  await page.getByRole("tab", { name: "Equipes e setores", exact: true }).click();
  await button("Criar equipe").click();
  await page.getByLabel("Nome da equipe", { exact: true }).fill("Turno " + suffix);
  await page.getByRole("combobox", { name: "Setor", exact: true }).selectOption({ label: sector });
  await button("Adicionar horário").click();
  const shift = page.getByRole("group", { name: "Horário 1" });
  // `all()` não espera: sem os sete dias na tela, o laço marcaria menos.
  await expect(shift.getByRole("checkbox")).toHaveCount(7);
  for (const day of await shift.getByRole("checkbox").all()) await day.check();
  await shift.getByLabel("Entrada", { exact: true }).fill("07:00");
  await shift.getByLabel("Saída", { exact: true }).fill("16:00");
  await shift.getByLabel("Intervalo (min)", { exact: true }).fill("60");
  await shift.getByLabel("Início do intervalo", { exact: true }).fill("11:30");
  // A ficha já mostra "56 h por semana" antes de salvar: sair da tela sem a resposta deixaria a conta sem o horário.
  const saved = page.waitForResponse((res) => res.request().method() === "POST" && res.url().endsWith("/teams"));
  await button("Salvar equipe").click();
  expect((await saved).ok()).toBe(true);
  await expect(page.getByText("56 h por semana", { exact: false }).first()).toBeVisible();

  await button("Produtividade").click();
  await until.fill(today);
  await page.getByLabel("Início do período", { exact: true }).fill(today);
  const percent = (value: string) => expect(row.first().getByText(value, { exact: true })).toBeVisible();
  await percent("75%");
  await expect(page.getByText("Hoje ainda está em andamento", { exact: false })).toBeVisible();

  // O filtro deixa só o setor do teste: a conta também aponta em outras jornadas.
  await page.getByRole("combobox", { name: "Setor", exact: true }).selectOption({ label: sector });
  const person = page.getByRole("row").filter({ has: button("Administrador") });
  await expect(person.getByRole("cell")).toHaveText([
    "Administrador" + sector + "1 tempo informado",
    "120",
    "0",
    "1",
    "120",
    "6 h",
    "30 min",
    "1.200%",
  ]);
  await button("Administrador").click();
  await expect(page.getByRole("heading", { name: "Administrador · apontamentos do período" })).toBeFocused();
  const reported = page.getByRole("row").filter({ hasText: "Chassi" }).getByRole("cell");
  await expect(reported).toHaveText([/^\d\d\//, "Chassi", sector, "120", "0", "—", "30 min · informado"]);

  const view = (label: string) => page.getByRole("tab", { name: label, exact: true }).click();
  await view("Manutenção das máquinas");
  await page.getByText("Cadastrar máquina ou preventiva", { exact: true }).click();
  const form = (label: string) => page.locator("form").filter({ has: button(label) });
  await form("Cadastrar máquina").getByLabel("Nome da máquina", { exact: true }).fill(machine);
  await form("Cadastrar máquina").getByLabel("Setor", { exact: true }).selectOption({ label: sector });
  await button("Cadastrar máquina").click();
  await expect(page.getByText("Máquina cadastrada.", { exact: true })).toBeVisible();
  const option = machine + " · " + sector;
  await form("Cadastrar preventiva").getByLabel("Máquina", { exact: true }).selectOption({ label: option });
  await form("Cadastrar preventiva").getByLabel("Serviço", { exact: true }).fill("Limpeza das lentes");
  await form("Cadastrar preventiva").getByLabel("Repete a cada (dias)", { exact: true }).fill("7");
  await form("Cadastrar preventiva").getByLabel("Última vez feita", { exact: true }).fill("2026-01-01");
  await button("Cadastrar preventiva").click();
  const upkeep = page.getByRole("row").filter({ hasText: machine }).filter({ hasText: "a cada 7 dias" });
  await expect(upkeep).toContainText("Vencida há");

  // Um botão amarelo por vez: um no cadastro, e abrir o registro recolhe o cadastro.
  const accented = () =>
    page.locator(".productivity-actions button[type=submit]").evaluateAll((buttons) => {
      const accent = document.createElement("i");
      accent.style.color = "var(--accent)";
      document.body.append(accent);
      const { color } = getComputedStyle(accent);
      accent.remove();
      return buttons
        .filter((button) => button.checkVisibility() && getComputedStyle(button).backgroundColor === color)
        .map((button) => button.textContent);
    });
  await expect.poll(accented).toEqual(["Cadastrar máquina"]);
  await page.locator("summary").getByText("Registrar manutenção", { exact: true }).click();
  await expect.poll(accented).toEqual(["Registrar manutenção"]);
  await form("Registrar manutenção").getByLabel("Máquina", { exact: true }).selectOption({ label: option });
  await form("Registrar manutenção")
    .getByLabel("Serviço", { exact: true })
    .selectOption({ label: "Limpeza das lentes (preventiva)" });
  await form("Registrar manutenção").getByLabel("Tempo parada (min)", { exact: true }).fill("120");
  await form("Registrar manutenção").getByLabel("O que foi feito", { exact: true }).fill("Lentes limpas");
  await button("Registrar manutenção").click();
  await expect(page.getByText("Manutenção registrada.")).toBeVisible();
  await expect(upkeep).toContainText("Em 7 dias");
  await view("Produtividade");
  await percent("100%");

  await view("Manutenção das máquinas");
  await button("Estornar Limpeza das lentes (preventiva) de " + machine).click();
  await page.getByRole("dialog").getByRole("button", { name: "Estornar manutenção", exact: true }).click();
  await expect(upkeep).toContainText("Vencida há");
  await expect(page.getByRole("row").filter({ hasText: machine }).filter({ hasText: "Lentes limpas" })).toContainText(
    "Estornada",
  );
  await view("Produtividade");
  await percent("75%");

  await page.setViewportSize({ width: 390, height: 844 });
  for (const label of ["Produtividade", "Manutenção das máquinas"]) {
    await view(label);
    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    );
    expect(overflow, label).toBeLessThanOrEqual(0);
  }
});
