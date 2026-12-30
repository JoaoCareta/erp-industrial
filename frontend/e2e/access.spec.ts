import { resolve } from "node:path";
import { execFileSync } from "node:child_process";
import { test, expect, type Page } from "@playwright/test";
import { checkNotNull } from "../tests/support/checkNotNull";
async function login(page: Page, user: string) {
  await page.goto("/");
  await expect(page.getByRole("heading", { name: "Acessar estação", exact: true })).toBeVisible();
  await page.locator("#username").fill(user);
  await page.locator("#password").fill("demo-industrial");
  await page.locator("#kc-login").click();
}

async function checkModuleHeader(page: Page) {
  const labels = [
    "Painel do turno",
    "Kanban",
    "Ordens de produção",
    "Estoque",
    "Planejamento",
    "Compras",
    "Vendas",
    "Terceiros",
    "Custos e preços",
    "Engenharia",
    "Produtividade",
    "Pessoas do setor",
    "Permissões",
  ];
  const menu = page.getByRole("navigation", { name: "Menu principal" });
  const buttons = menu.getByRole("button");
  const banner = page.getByRole("banner");
  await expect(buttons).toHaveCount(labels.length);
  // Na tela estreita o menu vira o botão com o nome da tela aberta; depois de aberto, continua aberto nas outras larguras.
  await page.setViewportSize({ width: 320, height: 800 });
  await expect(menu).toBeHidden();
  await page.getByRole("button", { name: /^Menu · /, expanded: false }).click();
  // Na CI a letra é mais larga que a Segoe UI do Windows, em que a linha única começa em 1340 px (base.css).
  for (const width of [320, 736, 1680]) {
    await page.setViewportSize({ width, height: 800 });
    await expect(menu).toBeVisible();
    const [context, logout, navigation, content] = (
      await Promise.all([
        banner.locator(".station-context").boundingBox(),
        banner.getByRole("button", { name: "Sair" }).boundingBox(),
        menu.boundingBox(),
        page.getByRole("main").boundingBox(),
      ])
    ).map((box) => checkNotNull(box, "caixa do cabeçalho"));
    expect(Math.abs(context.y + context.height / 2 - logout.y - logout.height / 2)).toBeLessThanOrEqual(1);
    expect(logout.x).toBeGreaterThan(context.x + context.width);
    expect(logout.x + logout.width).toBeGreaterThan(width * 0.9);
    expect(navigation.y).toBeGreaterThanOrEqual(Math.max(context.y + context.height, logout.y + logout.height));
    expect(navigation.y + navigation.height).toBeLessThanOrEqual(content.y);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);

    const modules = await buttons.evaluateAll((nodes) =>
      nodes.map((button) => {
        const range = document.createRange();
        range.selectNodeContents(button);
        const textBoxes = Array.from(range.getClientRects()).filter((box) => box.width > 0 && box.height > 0);
        const { top, left, right } = button.getBoundingClientRect();
        const lines = new Set(textBoxes.map((box) => Math.round(box.y))).size;
        return { label: (button as HTMLButtonElement).innerText, top, left, right, lines };
      }),
    );
    expect(modules.map((module) => module.label)).toEqual(labels);
    for (const module of modules) {
      expect(module.lines, module.label).toBe(1);
      expect(module.left, module.label).toBeGreaterThanOrEqual(0);
      expect(module.right, module.label).toBeLessThanOrEqual(width);
    }
    const rows = new Set(modules.map((module) => module.top));
    if (width === 1680) expect(rows.size).toBe(1);
    else expect(rows.size).toBeGreaterThan(1);
  }
}

test("setor e suspensão com o mesmo token", async ({ page, browser }) => {
  test.slow(); // Two interactive sign-ins and an external database update share this test's budget.
  const req = page.waitForRequest((r) => r.url().endsWith("/api/units/eduk/sectors/corte/team"));
  await login(page, "lider");

  const headers = await (await req).allHeaders();
  await expect(page.getByText("Ana", { exact: true })).toBeVisible();
  await expect(page.getByRole("banner").locator('dt:text-is("Unidade") + dd')).toHaveText("Mundo Eduk");
  await expect(page.getByRole("button", { name: "Pessoas do setor", exact: true })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Atualizar equipe" })).toHaveCount(0);
  const member = page.getByRole("table", { name: "Pessoas do setor" }).getByRole("row").filter({ hasText: "Ana" });
  await expect(member.getByText("A", { exact: true })).toBeVisible();
  await expect(member.getByRole("cell", { name: "Líder", exact: true })).toBeVisible();
  const foreign = await page.request.get("/api/units/eduk/sectors/pintura/team", {
    headers: { authorization: headers.authorization },
  });
  expect(foreign.status()).toBe(403);
  const admin = await browser.newPage({
    baseURL: process.env.WEB_ORIGIN || "http://localhost:18081",
  });
  await login(admin, "admin");
  await admin.getByRole("button", { name: "Pessoas do setor", exact: true }).click();
  const sector = admin.getByRole("combobox", { name: "Setor", exact: true });
  await expect(sector).toHaveCSS("width", "210px");
  // A busca e o botão ao lado ficam na linha do campo Setor, com a mesma altura.
  const field = checkNotNull(await sector.boundingBox(), "caixa do Setor");
  for (const beside of [
    admin.getByRole("searchbox", { name: "Pessoa", exact: true }),
    admin.getByRole("button", { name: "Gerenciar equipes", exact: true }),
  ]) {
    const box = checkNotNull(await beside.boundingBox(), "caixa ao lado do Setor");
    expect(Math.abs(box.y - field.y)).toBeLessThanOrEqual(1);
    expect(Math.abs(box.height - field.height)).toBeLessThanOrEqual(1);
    expect(box.x).toBeGreaterThanOrEqual(field.x + field.width);
  }
  await sector.selectOption("corte");
  await expect(admin.getByText("Ana", { exact: true })).toBeVisible();
  await expect(admin.getByRole("navigation", { name: "Menu principal" })).toBeVisible();
  await expect(admin.getByRole("button", { name: "Acessos" })).toHaveCount(0);
  await expect(admin.locator("html")).toHaveCSS("color-scheme", "dark");
  await checkModuleHeader(admin);
  // Simulate an external account suspension in the disposable verification database.
  const project = process.env.ERP_VERIFY_PROJECT;
  if (!project || !/^erp-check-[a-f0-9]{32}$/.test(project)) throw Error("Use scripts/verify.ps1");
  execFileSync(
    "docker",
    [
      "compose",
      "-p",
      project,
      "exec",
      "-T",
      "db",
      "sh",
      "-c",
      'MYSQL_PWD="$MARIADB_PASSWORD" exec mariadb --user="$MARIADB_USER" "$MARIADB_DATABASE"',
    ],
    {
      cwd: resolve(".."),
      input: "UPDATE account SET active = FALSE WHERE subject = '00000000-0000-4000-8000-000000000001';",
    },
  );
  expect(
    (
      await page.request.get("/api/units/eduk/sectors/corte/team", {
        headers: { authorization: headers.authorization },
      })
    ).status(),
  ).toBe(403);
  await page.evaluate(() => window.dispatchEvent(new Event("focus")));
  // O AppShell relê o contexto no foco e, de todo modo, a cada 10 s. No Docker do Windows, a resposta do foco às vezes
  // fica retida no repasse da porta (o nginx já respondeu 403 e a API está ociosa); a releitura seguinte resolve.
  await expect(page.getByText("Acesso negado")).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText("Ana", { exact: true })).toHaveCount(0);
  await admin.close();
});
test("o Financeiro abre em outra aba e a tela aberta continua", async ({ page, context }) => {
  const financeUrl = "https://financeiro.example/";
  await context.route(financeUrl, (route) =>
    route.fulfill({ contentType: "text/html", body: "<title>Financeiro de exemplo</title>" }),
  );
  // A demonstração não tem o endereço cadastrado: ele entra na resposta do servidor, como a de um cliente que o tem.
  await page.route("**/api/me/context", async (route) => {
    const response = await route.fetch();
    const body = (await response.json()) as { units: object[] };
    await route.fulfill({ response, json: { ...body, units: body.units.map((unit) => ({ ...unit, financeUrl })) } });
  });
  await login(page, "admin");
  await page.getByRole("button", { name: "Compras", exact: true }).click();
  const menu = page.getByRole("navigation", { name: "Menu principal" });
  const link = menu
    .getByRole("group", { name: "Comercial" })
    .getByRole("link", { name: "Financeiro (abre em nova aba)" });
  await link.focus();
  const popup = page.waitForEvent("popup");
  await page.keyboard.press("Enter");
  const finance = await popup;
  await expect(finance).toHaveURL(financeUrl);
  await expect(finance).toHaveTitle("Financeiro de exemplo");
  await finance.close();
  await expect(menu.getByRole("button", { name: "Compras", exact: true })).toHaveAttribute("aria-current", "page");
  // No celular, o item fica no menu recolhido, com a altura do toque e sem alargar a página.
  await page.setViewportSize({ width: 320, height: 800 });
  await expect(link).toBeHidden();
  await page.getByRole("button", { name: "Menu · Compras", expanded: false }).click();
  const box = checkNotNull(await link.boundingBox(), "caixa do Financeiro");
  expect(box.height).toBeGreaterThanOrEqual(44);
  expect(box.x + box.width).toBeLessThanOrEqual(320);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("funcionário sem concessão", async ({ page }) => {
  await login(page, "operador");
  await expect(page.getByRole("heading", { name: "Nenhuma unidade liberada" })).toBeVisible();
});

test("regional escolhe e retoma a unidade", async ({ page }) => {
  await login(page, "regional");
  // A primeira escolha é um botão por unidade; depois, a troca fica no cabeçalho e abre a primeira tela da outra.
  await page.getByRole("button", { name: /Birigui/ }).click();
  const select = page.getByLabel("Trocar unidade");
  await expect(select).toHaveValue("birigui");
  const team = page.getByRole("button", { name: "Pessoas do setor", exact: true });
  await team.click();
  await expect(page.getByText("Líder Birigui", { exact: true })).toBeVisible();
  await select.selectOption("aracatuba");
  await team.click();
  await expect(page.getByText("Líder Araçatuba", { exact: true })).toBeVisible();
  await expect(page.getByText("Líder Birigui", { exact: true })).toHaveCount(0);
  await page.reload();
  await expect(select).toHaveValue("aracatuba");
  await expect(page.getByText("Líder Araçatuba", { exact: true })).toBeVisible();
});

test("troca de operador no mesmo posto", async ({ page }) => {
  await login(page, "regional");
  await page.getByRole("button", { name: /Araçatuba/ }).click();
  await page.getByRole("button", { name: "Pessoas do setor", exact: true }).click();
  const previousMember = page.getByText("Líder Araçatuba", { exact: true });
  await expect(previousMember).toBeVisible();
  await page.getByRole("button", { name: "Sair" }).click();
  await expect(page.locator("#username")).toBeVisible();
  const contextRequest = page.waitForRequest((r) => r.url().endsWith("/api/me/context"));
  await page.locator("#username").fill("operador");
  await page.locator("#password").fill("demo-industrial");
  await page.locator("#kc-login").click();
  const operator = await (await contextRequest).allHeaders();
  const blocked = page.getByRole("heading", { name: "Nenhuma unidade liberada" });
  await expect(blocked).toBeVisible();
  await page.goBack();
  // Voltar passa de novo pelo Keycloak, que devolve ao ERP com o código na URL, e pela consulta do cliente: o goto só
  // depois do estado final (o ERP sem o código, já bloqueado), ou ele aborta a navegação que ainda corre.
  await page.waitForURL((url) => !url.pathname.startsWith("/auth/") && !url.href.includes("code="));
  await expect(blocked).toBeVisible();
  await expect(previousMember).toHaveCount(0);
  await page.goto("/");
  // A tela consulta o cliente antes do Keycloak: recarregar só depois que ela assentar, ou o reload aborta o redirecionamento.
  await expect(blocked).toBeVisible();
  await page.reload();
  await expect(blocked).toBeVisible();
  await expect(previousMember).toHaveCount(0);
  const response = await page.request.get("/api/units/aracatuba/sectors/corte/team", {
    headers: { authorization: operator.authorization },
  });
  expect(response.status()).toBe(403);
  expect(await response.text()).not.toContain("Líder Araçatuba");
});
