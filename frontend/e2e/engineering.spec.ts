import { test, expect } from "@playwright/test";
import { loginToFactory, sheetLine, stepCard, stepSectors } from "./catalog";

/**
 * Composição, 4.8: o produto leva as peças pela ficha publicada delas e o item direto. A V1 congela a ficha da Roda; a
 * Roda republicada com outro roteiro entra só na V2, e a V1 continua com o roteiro de antes (ADR 0004).
 */
test("publica V1 e V2 pelas fichas das peças e preserva a composição e o roteiro de cada versão", async ({ page }) => {
  const headers = { authorization: await loginToFactory(page) };
  // O setor da embalagem cadastra o material Filme: o cartão da etapa dele mostra a busca e a quantidade por kit. A
  // Engenharia lê os setores ao abrir, então o setor vem antes.
  await stepSectors(page.request, headers.authorization, ["Filmagem"], [{ kind: "material", name: "Filme" }]);
  const click = (name: string) => page.getByRole("button", { name, exact: true }).click();
  const field = (label: string) =>
    ["Tipo", "Dimensão", "Família do material", "Unidade de referência"].includes(label)
      ? page.getByRole("combobox", { name: label, exact: true })
      : page.getByLabel(label, { exact: true });
  for (const reducedMotion of ["reduce", "no-preference"] as const) {
    await page.emulateMedia({ reducedMotion });
    await click("Engenharia");
    const module = page.getByRole("main");
    await expect(module.getByRole("heading", { name: "Engenharia", level: 1 })).toBeVisible();
    await click("Cadastros");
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
      await click("Cancelar cadastro");
      await click("Pessoas do setor");
    }
  }
  for (const [kind, code, name] of [
    ["category", "MAD", "Madeira"],
    ["unit", "PL", "Placa"],
    ["material", "MDF", "Painel"],
    ["part", "RO", "Roda"],
    ["part", "BA", "Base"],
  ]) {
    await field("Tipo").selectOption(kind);
    await field("Código").fill(code);
    await field("Descrição").fill(name);
    if (kind === "unit") await field("Dimensão").selectOption("contagem");
    if (kind === "material") {
      await field("Família do material").selectOption({ label: "Madeira" });
      await field("Unidade de referência").selectOption({ label: "Placa" });
    }
    await click("Salvar cadastro");
    await expect(page.getByRole("button", { name: code + " · " + name })).toBeVisible();
  }
  await click("Cancelar cadastro");
  // A ficha de cada peça: 0,25 PL de Painel por peça e o roteiro dela.
  const unit = "/api/units/eduk";
  const catalog = async (kind: string, code: string) => {
    const items: { id: string; value: { code: string; unitId?: string } }[] = await (
      await page.request.get(unit + "/catalog/" + kind, { headers })
    ).json();
    const item = items.find((i) => i.value.code === code);
    expect(item, code).toBeTruthy();
    return item as { id: string; value: { unitId?: string } };
  };
  const board = await catalog("material", "MDF");
  const publishPart = async (code: string, steps: string[]) => {
    const part = (await catalog("part", code)).id;
    const input = { materialId: board.id, unitId: board.value.unitId, perPiece: 0.25 };
    const draft = await page.request.post(unit + "/parts/" + part + "/drafts", {
      headers,
      data: { inputs: [input], steps },
    });
    expect(draft.ok(), await draft.text()).toBe(true);
    const { id, revision } = await draft.json();
    const published = await page.request.post(unit + "/parts/" + part + "/drafts/" + id + "/publication", {
      headers,
      data: { revision },
    });
    expect(published.ok(), await published.text()).toBe(true);
  };
  // A ficha da peça só publica com o setor de cada etapa: o lixamento da Roda V2 ganha o setor dele.
  await stepSectors(page.request, headers.authorization, ["lixamento"]);
  await publishPart("RO", ["corte", "pintura"]);
  await publishPart("BA", ["montagem"]);
  // O produto cadastrado por "Novo produto" fecha os cadastros e abre a primeira ficha dele.
  await click("Novo produto");
  await expect(field("Tipo")).toHaveValue("product");
  await field("Código").fill("K1");
  await field("Descrição").fill("Kit");
  await click("Salvar cadastro");
  await expect(page.getByRole("combobox", { name: "Produto", exact: true })).toHaveValue("K1 · Kit");
  for (const [name, qty] of [
    ["Roda", "2"],
    ["Base", "1"],
  ]) {
    if (name !== "Roda") await click("Adicionar item");
    await field("Peça do produto").last().fill(name);
    await click(name === "Roda" ? "RO · Roda" : "BA · Base");
    await field("Quantidade por unidade").last().fill(qty);
  }
  // A peça segue a ficha publicada dela: a linha não tem roteiro; só o roteiro do produto pede etapa.
  await expect(page.getByLabel("Nova etapa")).toHaveCount(1);
  await expect(
    page.getByRole("group", { name: "Roteiro do produto", exact: true }).getByLabel("Nova etapa"),
  ).toHaveCount(1);
  await click("Adicionar item");
  await page.getByLabel("Tipo de item").last().selectOption("material");
  await field("Item direto").fill("MDF");
  await click("MDF · Painel");
  await field("Quantidade por unidade").last().fill("0.5");
  await click("Salvar rascunho");
  // 2 Rodas × 0,25 + 1 Base × 0,25 + 0,5 direto.
  const calculated = page.getByRole("region", { name: "Materiais do produto (calculado)" });
  await expect(calculated.getByRole("row", { name: "MDF · Painel 1,25 PL" })).toBeVisible();
  const minutes = page.getByRole("region", { name: "Minutos por etapa (calculado)" });
  await expect(minutes.getByRole("cell", { name: "Montagem", exact: true })).toBeVisible();
  await click("Publicar ficha");
  await click("Consultar V1");
  await expect(sheetLine(page, "Roda")).toHaveText(["Roda", "2", "Corte → Pintura", "V1"]);
  await publishPart("RO", ["corte", "lixamento", "pintura"]);
  await click("Editar composição");
  await click("Adicionar item");
  const addedType = page.getByRole("combobox", { name: "Tipo de item" }).last();
  await expect(addedType).toHaveValue("part");
  await expect(addedType).toBeFocused();
  await expect(addedType).toBeInViewport();
  await click("Novo produto");
  await field("Código").fill("DESCARTAR");
  await click("Cancelar cadastro");
  await expect(addedType).toHaveValue("part");
  await click("Cancelar edição");
  await expect(sheetLine(page, "Painel")).toHaveText(["Painel", "0,5 PL", "—", "—"]);
  await click("Editar composição");
  await expect(page.getByRole("combobox", { name: "Tipo de item" })).toHaveCount(3);
  await field("Quantidade por unidade").first().fill("4");
  // O roteiro do produto vem depois das peças, uma vez por kit, com material da etapa somado ao consumo.
  const productRoute = page.getByRole("group", { name: "Roteiro do produto", exact: true });
  await productRoute.getByLabel("Nova etapa", { exact: true }).fill("Embalagem");
  await productRoute.getByRole("button", { name: "Incluir etapa", exact: true }).click();
  const packing = stepCard(page, "Embalagem", productRoute);
  await packing.getByRole("combobox", { name: "Setor", exact: true }).selectOption({ label: "Filmagem" });
  await packing.getByLabel("Filme", { exact: true }).fill("MDF");
  await packing.getByRole("button", { name: "MDF · Painel", exact: true }).click();
  await packing.getByLabel("Quantidade de Filme por unidade", { exact: true }).fill("0.25");
  await field("Quantidade por unidade").last().fill("0.75");
  await click("Publicar ficha");
  await click("Consultar V2");
  await expect(sheetLine(page, "Roda")).toHaveText(["Roda", "4", "Corte → Lixamento → Pintura", "V2"]);
  await expect(page.getByText("Roteiro do produto · Embalagem")).toBeVisible();
  // 0,75 direto + 0,25 da etapa Embalagem.
  await expect(sheetLine(page, "Painel")).toHaveText(["Painel", "1 PL", "—", "—"]);
  await click("Consultar V1");
  await expect(sheetLine(page, "Roda")).toHaveText(["Roda", "2", "Corte → Pintura", "V1"]);
  await expect(sheetLine(page, "Painel")).toHaveText(["Painel", "0,5 PL", "—", "—"]);
  await expect(sheetLine(page, "Base")).toHaveText(["Base", "1", "Montagem", "V1"]);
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
