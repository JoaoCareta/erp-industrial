import { randomUUID } from "node:crypto";
import { expect, test, type Page } from "@playwright/test";
import { addCatalogItem, loginToFactory } from "./catalog";
import { checkNotNull } from "../tests/support/checkNotNull";

test("um administrador cadastra outro administrador, que entra, e revoga seu perfil", async ({ page, browser }) => {
  test.slow();
  const login = "teste-" + randomUUID();
  const initial = "Temporaria-" + randomUUID();
  const personal = "Pessoal-" + randomUUID();
  const name = "Administradora de teste " + login.slice(-8);
  const renamed = "edicao." + login.slice(-8);
  const detail = page.locator(".ua-detail");
  async function reopenRenamedPerson() {
    await page.reload();
    await page.getByRole("button", { name: "Permissões", exact: true }).click();
    await page.getByRole("navigation", { name: "Pessoas" }).getByRole("button").filter({ hasText: renamed }).click();
    await expect(detail.getByRole("heading", { name: renamed, exact: true })).toBeVisible();
  }
  await page.goto("/");
  await page.locator("#username").fill("admin");
  await page.locator("#password").fill("demo-industrial");
  await page.locator("#kc-login").click();
  await page.getByRole("button", { name: "Permissões", exact: true }).click();
  await expect(page.locator(".ua-effective dd").first()).toBeVisible();
  const columns = await page.locator(".ua-effective dd").evaluateAll((cells) =>
    cells.map((cell) => ({
      icon: cell.querySelector("svg")?.getBoundingClientRect().left,
      label: cell.querySelector("span")?.getBoundingClientRect().left,
    })),
  );
  expect(columns.length).toBeGreaterThan(1);
  expect(columns[0].icon).toBeDefined();
  expect(columns[0].label).toBeGreaterThan(checkNotNull(columns[0].icon, "ícone da primeira coluna"));
  expect(columns.every((cell) => cell.icon === columns[0].icon && cell.label === columns[0].label)).toBeTruthy();
  await page.getByRole("button", { name: "Cadastrar usuário", exact: true }).click();
  await page.getByLabel("Nome", { exact: true }).fill(name);
  await page.getByLabel("Login", { exact: true }).fill(login);
  await page.getByLabel(/Senha temporária/).fill(initial);
  await page.getByLabel("Tipo de acesso").selectOption("admin");
  await page.getByRole("button", { name: "Salvar usuário", exact: true }).click();
  await expect(detail.getByRole("heading", { name, exact: true })).toBeVisible();
  await detail.getByRole("button", { name: "Editar usuário" }).click();
  const editName = page.getByLabel("Nome", { exact: true });
  const saveChanges = page.getByRole("button", { name: "Salvar alterações", exact: true });
  await editName.fill("   ");
  await saveChanges.click();
  await expect(page.getByText("Informe o nome do usuário. Use até 128 caracteres.", { exact: true })).toBeInViewport();
  await editName.fill(renamed);
  await page.getByLabel("Tipo de acesso").selectOption("custom");
  await page.route("**/user-administration/people/*", (route) => route.fulfill({ status: 503 }), { times: 1 });
  await saveChanges.click();
  const error = page.getByRole("alert");
  await expect(error).toContainText("O servidor não confirmou a operação.");
  await expect(error).toBeFocused();
  await expect(error).toBeInViewport();
  await expect(editName).toHaveValue(renamed);
  await page.getByLabel("Tipo de acesso").selectOption("admin");
  await saveChanges.click();
  await expect(page.getByText("Alterações confirmadas.", { exact: true })).toBeInViewport();
  await expect(detail.getByRole("heading", { name: renamed, exact: true })).toBeVisible();
  await reopenRenamedPerson();
  await expect(detail.getByText(login + " · Administrador", { exact: true })).toBeVisible();
  const other = await browser.newPage({ baseURL: process.env.WEB_ORIGIN || "http://localhost:18081" });
  try {
    await other.goto("/");
    await other.locator("#username").fill(login);
    await other.locator("#password").fill(initial);
    await other.locator("#kc-login").click();
    await other.locator("#password-new").fill(personal);
    await other.locator("#password-confirm").fill(personal);
    await other.locator('button[type="submit"], input[type="submit"]').first().click();
    await other.getByRole("button", { name: "Permissões", exact: true }).click();
    await expect(other.getByRole("button", { name: "Cadastrar usuário", exact: true })).toBeVisible();
    const operatorSession = await other.evaluate(() => performance.timeOrigin);
    await page.getByRole("button", { name: "Editar usuário", exact: true }).click();
    const role = page.getByLabel("Tipo de acesso");
    await expect(role).toHaveValue("admin");
    await role.selectOption("custom");
    await saveChanges.click();
    await expect(error).toContainText(
      "Só a própria pessoa larga o papel de administrador. Peça a ela ou exclua a conta dela.",
    );
    await expect(role).toHaveAttribute("aria-invalid", "true");
    // O papel sai pela mão da própria titular.
    await other.bringToFront();
    const people = other.getByRole("navigation", { name: "Pessoas" });
    await people.getByRole("button").filter({ hasText: renamed }).click();
    await expect(other.locator(".ua-detail").getByRole("heading", { name: renamed, exact: true })).toBeVisible();
    await other.getByRole("button", { name: "Editar usuário", exact: true }).click();
    await other.getByLabel("Tipo de acesso").selectOption("custom");
    await other.getByRole("button", { name: "Salvar alterações", exact: true }).click();
    await expect(other.getByRole("heading", { name: "Nenhum módulo liberado" })).toBeVisible({ timeout: 20000 });
    await expect(other.getByRole("button", { name: "Permissões", exact: true })).toHaveCount(0);
    expect(await other.evaluate(() => performance.timeOrigin)).toBe(operatorSession);
    await reopenRenamedPerson();
    await expect(detail.getByText(login + " · Sem perfil", { exact: true })).toBeVisible();

    await other.getByRole("button", { name: "Sair", exact: true }).click();
    await expect(other.locator("#username")).toBeVisible();
    await page.getByRole("button", { name: "Editar usuário", exact: true }).click();
    const replacement = "Temporaria-" + randomUUID();
    await page.getByLabel(/Senha temporária/).fill(replacement);
    await page.getByRole("button", { name: "Salvar alterações", exact: true }).click();
    await expect(page.getByRole("button", { name: "Editar usuário", exact: true })).toBeVisible();
    await other.locator("#username").fill(login);
    await other.locator("#password").fill(personal);
    await other.locator("#kc-login").click();
    await expect(other.getByText("Nome de usuário ou senha inválida.", { exact: true })).toBeVisible();
    await other.locator("#password").fill(replacement);
    await other.locator("#kc-login").click();
    await expect(other.locator("#password-new")).toBeVisible();
  } finally {
    await other.close();
  }
});

async function paintOrder(page: Page, authorization: string) {
  const id = randomUUID();
  const suffix = id.slice(0, 8);
  const name = "Placa de pintura " + suffix;
  const hidden = "Peça de corte " + suffix;
  const headers = { authorization };
  const request = page.request;
  const productId = await addCatalogItem(request, authorization, "product", {
    code: "AC-" + suffix,
    name: "Kit " + suffix,
  });
  const painted = await addCatalogItem(request, authorization, "part", { code: "PT-" + suffix, name });
  const cut = await addCatalogItem(request, authorization, "part", { code: "CT-" + suffix, name: hidden });
  const unit = "/api/units/eduk";
  const drafts = unit + "/products/" + productId + "/drafts";
  const draft = await request.post(drafts, {
    headers,
    data: {
      pieces: [
        { partId: painted, quantity: 1, steps: ["Pintura"] },
        { partId: cut, quantity: 1, steps: ["Corte"] },
      ],
      materials: [],
    },
  });
  expect(draft.ok()).toBe(true);
  expect(
    (
      await request.post(drafts + "/" + (await draft.json()).id + "/publication", { headers, data: { revision: 1 } })
    ).ok(),
  ).toBe(true);
  const channel = "Canal " + suffix;
  expect(
    (await request.patch(unit + "/costs/channels/" + id, { headers, data: { name: channel, active: true } })).ok(),
  ).toBe(true);
  expect(
    (
      await request.patch(unit + "/costs/products/" + productId + "/channels/" + id, { headers, data: { ref: 5590 } })
    ).ok(),
  ).toBe(true);
  const path = unit + "/production-orders/" + id;
  expect((await request.put(path, { headers, data: { productId, version: 1, quantity: 1 } })).ok()).toBe(true);
  const response = await request.put(path + "/release", { headers });
  expect(response.ok()).toBe(true);
  const number = "OS-" + String((await response.json()).number).padStart(4, "0");
  return { id, name, hidden, card: number + " · " + name + " · Pintura", label: "Preço de referência · " + channel };
}

for (const kind of ["nova", "existente"] as const) {
  test(
    "a sessão da conta " + kind + " acompanha concessão, retirada do preço e revogação do Kanban",
    async ({ page, browser }) => {
      test.slow();
      const authorization = await loginToFactory(page);
      const order = await paintOrder(page, authorization);
      const login = kind === "nova" ? "pintura-" + randomUUID() : "operador";
      const password = kind === "nova" ? "Temporaria-" + randomUUID() : "demo-industrial";
      const adminButton = (name: string) => page.getByRole("button", { name, exact: true });
      // As caixas por módulo ficam num bloco que abre recolhido a cada edição.
      const openAdjustments = () => page.getByText(/^Ajustar acessos deste usuário/).click();
      await adminButton("Permissões").click();
      if (kind === "nova") {
        await adminButton("Cadastrar usuário").click();
        await page.getByLabel("Nome", { exact: true }).fill("Operadora " + randomUUID().slice(0, 8));
        await page.getByLabel("Login", { exact: true }).fill(login);
        await page.getByLabel("Senha temporária").fill(password);
        await adminButton("Salvar usuário").click();
      } else {
        await page.getByRole("navigation", { name: "Pessoas" }).getByRole("button", { name: /Bia/ }).click();
        await adminButton("Editar usuário").click();
        await expect(page.getByLabel("Login", { exact: true })).toHaveValue("");
        await page.getByLabel("Nome", { exact: true }).fill("Bia da pintura");
        await adminButton("Salvar alterações").click();
        await expect(page.getByRole("heading", { name: "Bia da pintura", exact: true })).toBeVisible();
        await adminButton("Editar usuário").click();
        await page.getByLabel("Nome", { exact: true }).fill("Bia");
        await openAdjustments();
        await page.getByLabel("Kanban · Consultar", { exact: true }).uncheck();
        await adminButton("Salvar alterações").click();
      }
      await expect(adminButton("Editar usuário")).toBeVisible();
      const operator = await browser.newPage({ baseURL: process.env.WEB_ORIGIN || "http://localhost:18081" });
      try {
        const loginContext = operator.waitForRequest((r) => new URL(r.url()).pathname === "/api/me/context");
        await operator.goto("/");
        await operator.locator("#username").fill(login);
        await operator.locator("#password").fill(password);
        await operator.locator("#kc-login").click();
        if (kind === "nova") {
          const personal = "Pessoal-" + randomUUID();
          await operator.locator("#password-new").fill(personal);
          await operator.locator("#password-confirm").fill(personal);
          await operator.locator('button[type="submit"], input[type="submit"]').first().click();
        }
        const original = (await (await loginContext).allHeaders()).authorization;
        expect(Boolean(original)).toBe(true);
        const doc = await operator.evaluate(() => performance.timeOrigin);
        const read = () =>
          operator.request.get("/api/units/eduk/production-orders/kanban", { headers: { authorization: original } });
        const boardButton = operator.getByRole("button", { name: "Kanban", exact: true });
        const title = operator.getByRole("heading", { name: "Kanban de produção", exact: true });
        await expect(operator.getByRole("heading", { name: "Nenhum módulo liberado", exact: true })).toBeVisible();
        expect((await read()).status()).toBe(403);
        await expect(boardButton).toHaveCount(0);
        async function grant(open: "allow" | "deny", price: "allow" | "deny") {
          await page.bringToFront();
          await adminButton("Editar usuário").click();
          await openAdjustments();
          await page.getByLabel("Aplicar aos registros de").selectOption("pintura");
          await page.getByLabel("Kanban · Consultar", { exact: true }).setChecked(open === "allow");
          await page.getByLabel("Kanban · Preços e valores comerciais", { exact: true }).setChecked(price === "allow");
          await adminButton("Salvar alterações").click();
          await expect(adminButton("Editar usuário")).toBeVisible();
          await operator.bringToFront();
        }
        await grant("allow", "allow");
        await expect
          .poll(async () => (await boardButton.count()) + (await title.count()), { timeout: 20000 })
          .toBeGreaterThan(0);
        if (!(await title.isVisible())) await boardButton.click();
        const card = operator.getByRole("button", { name: order.card, exact: true });
        await expect(card).toContainText("R$ 55,90");
        await expect(operator.getByText(order.hidden, { exact: true })).toHaveCount(0);
        async function record() {
          const response = await read();
          expect(response.status()).toBe(200);
          type Row = {
            orderId: string;
            pieces: { name: string; steps: { fields?: { label: string; value: string }[] }[] }[];
          };
          const row = ((await response.json()) as Row[]).find((r) => r.orderId === order.id);
          expect(row?.pieces.map((p) => p.name)).toEqual([order.name]);
          return checkNotNull(row, "linha da ordem").pieces[0].steps[0].fields || [];
        }
        expect(await record()).toContainEqual({ label: order.label, value: "R$ 55,90" });
        await grant("allow", "deny");
        await expect(card).not.toContainText("55,90", { timeout: 20000 });
        await expect(card).toBeVisible();
        expect(await record()).not.toContainEqual(expect.objectContaining({ label: order.label }));
        await grant("deny", "deny");
        await expect(card).toHaveCount(0, { timeout: 20000 });
        await expect(title).toHaveCount(0);
        await expect(boardButton).toHaveCount(0);
        expect((await read()).status()).toBe(403);
        expect(await operator.evaluate(() => performance.timeOrigin)).toBe(doc);
      } finally {
        await operator.close();
      }
    },
  );
}
