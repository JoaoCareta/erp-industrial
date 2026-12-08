import { test, expect } from "@playwright/test";
test("publica V1 e V2 e preserva a composição e o roteiro", async ({ page }) => {
  await page.goto("/");
  await page.locator("#username").fill("admin");
  await page.locator("#password").fill("demo-industrial");
  await page.locator("#kc-login").click();
  const click = (name: string) => page.getByRole("button", { name, exact: true }).click();
  const field = (label: string) =>
    ["Tipo", "Produto pai", "Família do material", "Unidade de referência"].includes(label)
      ? page.getByRole("combobox", { name: label, exact: true })
      : page.getByLabel(label, { exact: true });
  for (const reducedMotion of ["reduce", "no-preference"] as const) {
    await page.emulateMedia({ reducedMotion });
    await click("Engenharia");
    const module = page.getByRole("main");
    await expect(module.getByRole("heading", { name: "Engenharia", level: 1 })).toBeVisible();
    await click("Novo");
    const catalog = page.locator(".catalog-panel");
    await expect(catalog.getByLabel("Código", { exact: true })).toBeVisible();
    for (const surface of [module, catalog]) {
      if (reducedMotion === "reduce") {
        await expect(surface).toHaveCSS("animation-name", "none");
      } else {
        await expect(surface).not.toHaveCSS("animation-name", "none");
      }
    }
    if (reducedMotion === "reduce") {
      await click("Fechar cadastros");
      await click("Equipe");
    }
  }
  for (const [kind, code, name] of [
    ["category", "MAD", "Madeira"],
    ["unit", "PL", "Placa"],
    ["material", "MDF", "Painel"],
    ["part", "RO", "Roda"],
    ["part", "BA", "Base"],
    ["product", "K1", "Kit"],
  ]) {
    await field("Tipo").selectOption(kind);
    await field("Código").fill(code);
    await field("Descrição").fill(name);
    if (kind === "unit") await field("Dimensão").fill("contagem");
    if (kind === "material") {
      await field("Família do material").selectOption({ label: "Madeira" });
      await field("Unidade de referência").selectOption({ label: "Placa" });
    }
    await click("Salvar cadastro");
    if (kind !== "product") await expect(page.getByRole("button", { name: code + " · " + name })).toBeVisible();
  }
  await field("Produto pai").selectOption({ label: "Kit" });
  for (const [name, qty, steps, line] of [
    ["Roda", "2", "corte,pintura", "Peça 1"],
    ["Base", "1", "montagem", "Peça 2"],
  ]) {
    if (name !== "Roda") await click("Adicionar item");
    await field("Peça do kit").last().fill(name);
    await click(name === "Roda" ? "RO · Roda" : "BA · Base");
    await field("Quantidade por kit").last().fill(qty);
    for (const step of steps.split(","))
      await page
        .getByRole("group", { name: line, exact: true })
        .getByRole("checkbox", { name: new RegExp("^" + step + "$", "i") })
        .check();
  }
  await click("Adicionar item");
  await page.getByLabel("Tipo de item").last().selectOption("material");
  await field("Matéria-prima do produto").fill("MDF");
  await click("MDF · Painel");
  await field("Quantidade por produto").fill("0.5");
  await click("Publicar ficha");
  await click("Consultar V1");
  await expect(page.getByText("Roda · 2 por kit · corte → pintura")).toBeVisible();
  await click("Editar composição");
  await click("Adicionar item");
  const addedType = page.getByRole("combobox", { name: "Tipo de item" }).last();
  await expect(addedType).toHaveValue("part");
  await expect(addedType).toBeFocused();
  await expect(addedType).toBeInViewport();
  await click("Novo");
  await field("Código").fill("DESCARTAR");
  await click("Cancelar cadastro");
  await expect(addedType).toHaveValue("part");
  await click("Cancelar edição");
  await expect(page.getByText("Painel · 0,5 PL")).toBeVisible();
  await click("Editar composição");
  await expect(page.getByRole("combobox", { name: "Tipo de item" })).toHaveCount(3);
  await field("Quantidade por kit").first().fill("4");
  await page
    .getByRole("checkbox", { name: /^lixamento$/i })
    .first()
    .check();
  const routes = page.getByRole("list", { name: "Prévia do roteiro" });
  const route = routes.first();
  // A alça do cartão é o nome da etapa na legenda; o ⠿ do CSS entra no nome acessível, não no texto.
  const chipIn = (list: typeof route, name: string) => list.locator("legend").getByText(name, { exact: true });
  const chip = (name: string) => chipIn(route, name);
  await chip("pintura").dragTo(chip("lixamento"));
  await expect(route.locator("legend")).toHaveText(["corte", "pintura", "lixamento"]);
  await chip("lixamento").dragTo(chip("pintura"));
  await expect(route.locator("legend")).toHaveText(["corte", "lixamento", "pintura"]);
  // Cada etapa tem um cartão: o setor que a executa, os parâmetros e a exclusão.
  const card = (list: typeof route, name: string) => chipIn(list, name).locator("xpath=ancestor::fieldset[1]");
  await expect(card(route, "corte").getByRole("combobox", { name: "Setor", exact: true })).toHaveValue("corte");
  await expect(card(route, "lixamento").getByRole("combobox", { name: "Setor", exact: true })).toHaveValue("");
  await card(route, "lixamento")
    .getByRole("combobox", { name: "Setor", exact: true })
    .selectOption({ label: "Pintura" });
  const baseRoute = routes.nth(1);
  const newStep = (index: number, name: string) =>
    test.step("inclui a etapa " + name, async () => {
      await page.getByLabel("Nova etapa", { exact: true }).nth(index).fill(name);
      await page.getByRole("button", { name: "Incluir etapa", exact: true }).nth(index).click();
    });
  await newStep(1, "Furaçao errada");
  await card(baseRoute, "Furaçao errada").getByRole("button", { name: "Excluir etapa", exact: true }).click();
  await expect(card(baseRoute, "Furaçao errada")).toHaveCount(0);
  await expect(page.getByText("Furaçao errada")).toHaveCount(0);
  await newStep(1, "Furação");
  const drilling = card(baseRoute, "Furação");
  await drilling.getByRole("combobox", { name: "Setor", exact: true }).selectOption({ label: "Montagem" });
  await drilling.getByRole("button", { name: "Incluir parâmetro", exact: true }).click();
  await drilling.getByLabel("Nome do parâmetro", { exact: true }).fill("Furar");
  await drilling.getByLabel("Minutos por kit", { exact: true }).fill("2");
  await drilling.getByRole("button", { name: "Incluir parâmetro", exact: true }).click();
  await drilling
    .getByRole("combobox", { name: "Tipo do parâmetro", exact: true })
    .last()
    .selectOption({ label: "Informativo" });
  await drilling.getByLabel("Nome do parâmetro", { exact: true }).last().fill("Broca");
  await drilling.getByLabel("Valor", { exact: true }).fill("6 mm");
  // O roteiro do produto vem depois das peças, uma vez por kit, com material da etapa somado ao consumo.
  const productRoute = page.getByRole("group", { name: "Roteiro do produto", exact: true });
  await newStep(2, "Embalagem");
  const packing = card(productRoute.getByRole("list", { name: "Prévia do roteiro" }), "Embalagem");
  await packing.getByRole("combobox", { name: "Setor", exact: true }).selectOption({ label: "Montagem" });
  await packing.getByRole("button", { name: "Incluir parâmetro", exact: true }).click();
  await packing.getByRole("combobox", { name: "Tipo do parâmetro", exact: true }).selectOption({ label: "Material" });
  await packing.getByLabel("Nome do parâmetro", { exact: true }).fill("Filme");
  await packing.getByLabel("Material da etapa", { exact: true }).fill("MDF");
  await packing.getByRole("button", { name: "MDF · Painel", exact: true }).click();
  await packing.getByLabel("Quantidade do material por kit", { exact: true }).fill("0.25");
  await field("Quantidade por produto").fill("0.75");
  await click("Publicar ficha");
  await click("Consultar V2");
  await expect(page.getByText("Roda · 4 por kit · corte → lixamento → pintura")).toBeVisible();
  await expect(page.getByText("Base · 1 por kit · montagem → Furação")).toBeVisible();
  await expect(page.getByText("Roteiro do produto · Embalagem")).toBeVisible();
  await expect(page.getByText("Painel · 1 PL")).toBeVisible();
  await click("Consultar V1");
  await expect(page.getByText("Painel · 0,5 PL")).toBeVisible();
  await expect(page.getByText("Base · 1 por kit · montagem", { exact: true })).toBeVisible();
  await expect(page.locator(".published-sheet").getByText(/^Roteiro do produto/)).toHaveCount(0);
  await page.getByText("Prévia de materiais", { exact: true }).click();
  const csv = {
    name: "materiais.csv",
    mimeType: "text/csv",
    buffer: Buffer.from("código,descrição,unidade\nMDF,Painel,PL\nNOVA,Nova,PL"),
  };
  const writes: string[] = [];
  page.on("request", (req) => {
    if (req.url().includes("/api/") && req.method() !== "GET") writes.push(req.method());
  });
  for (let attempt = 0; attempt < 2; attempt++) {
    const reads = page.waitForResponse((res) => res.url().endsWith("/catalog/material") && res.ok());
    await page.getByLabel(/Arquivo CSV/).setInputFiles(csv);
    await reads;
    await expect(page.getByRole("row", { name: "2 MDF Painel PL Confere" })).toBeVisible();
    await expect(page.getByRole("row", { name: "3 NOVA Nova PL Material novo" })).toBeVisible();
  }
  expect(writes).toEqual([]);
});
