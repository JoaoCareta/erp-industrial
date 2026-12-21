import { expect, test } from "@playwright/test";
import { loginToFactory } from "./catalog";
import { checkNotNull } from "../tests/support/checkNotNull";

test("alinha o cálculo industrial aos campos e permite a quebra de linha no celular", async ({ page }) => {
  await page.route("**/costs/products", (route) =>
    route.fulfill({
      json: [{ productId: "kit", name: "Kit", version: 1 }],
    }),
  );
  await page.route("**/costs/products/kit/versions/1/stages", (route) => route.fulfill({ json: ["Etiquetagem"] }));
  await loginToFactory(page);
  await page.getByRole("button", { name: "Custos e preços" }).click();
  await page.getByLabel("Produto e versão").selectOption("kit|1");
  const submit = page.getByRole("button", { name: "Calcular custo" });
  const external = page.getByLabel("Serviço externo por unidade (R$)");
  for (const width of [1440, 360]) {
    await page.setViewportSize({ width, height: 800 });
    await submit.scrollIntoViewIfNeeded();
    const field = checkNotNull(await external.boundingBox(), "caixa do campo");
    const button = checkNotNull(await submit.boundingBox(), "caixa do botão");
    const aligned = Math.abs(button.y + button.height - field.y - field.height) <= 1;
    expect(width === 1440 ? aligned : aligned || button.y >= field.y + field.height).toBe(true);
    expect(button.x).toBeGreaterThanOrEqual(0);
    expect(button.x + button.width).toBeLessThanOrEqual(width);
  }
});

test("abre o editor imediatamente após a taxa acionada e devolve o foco ao fechar", async ({ page }) => {
  const channel = {
    id: "ml",
    name: "Mercado Livre",
    active: true,
    ref: 5300,
    fixedOverride: null,
    rates: {
      commission: null as number | null,
      fixed: null as number | null,
      payment: null as number | null,
      tax: null as number | null,
    },
  };
  await page.route("**/costs/products", (route) =>
    route.fulfill({ json: [{ productId: "kit", name: "Kit", version: 1 }] }),
  );
  await page.route("**/costs/products/kit/versions/1/stages", (route) => route.fulfill({ json: [] }));
  await page.route(
    (url) => url.pathname.endsWith("/costs/channels"),
    (route) => route.fulfill({ json: [channel] }),
  );
  await page.route("**/costs/channels/ml", (route) => {
    Object.assign(channel.rates, route.request().postDataJSON().rates);
    return route.fulfill({ json: { ...channel, ref: null } });
  });
  // O resultado da venda vem do back (SaleOutcomeTest): cada taxa sobre o preço, com as taxas gravadas do canal.
  await page.route(
    (url) => url.pathname.endsWith("/costs/products/kit/channels/ml/outcome"),
    (route) => {
      const price = Number(new URL(route.request().url()).searchParams.get("price"));
      const share = (bps: number | null) => (bps === null ? null : Math.round((price * bps) / 10_000));
      const { commission, fixed, payment, tax } = channel.rates;
      const fees = { commission: share(commission), fixed, payment: share(payment), tax: share(tax) };
      return route.fulfill({ json: { fees, total: null, net: null, margin: null } });
    },
  );
  await loginToFactory(page);
  await page.getByRole("button", { name: "Custos e preços" }).click();
  await page.getByLabel("Produto e versão").selectOption("kit|1");
  await page.getByRole("button", { name: "Preços por canal" }).click();
  await page.getByLabel("Canal de venda").selectOption("ml");
  await page.getByText("Composição das taxas", { exact: true }).click();
  for (const width of [360, 1024]) {
    await page.setViewportSize({ width, height: 800 });
    for (const name of [
      "Taxas e imposto",
      "Comissão",
      "Taxa fixa",
      "Meio de pagamento",
      "Imposto",
      "Preço de referência",
    ]) {
      const trigger = page.getByRole("button", { name: "Editar " + name, exact: true });
      await trigger.click();
      const form = page.getByRole("form", { name: "Editar " + name, exact: true });
      await expect(form).toBeVisible();
      await expect(form.locator("input").first()).toBeFocused();
      expect(
        await trigger.evaluate(
          (button) => button.closest(".price-row")?.nextElementSibling?.id === button.getAttribute("aria-controls"),
        ),
      ).toBe(true);
    }
    await page.getByRole("button", { name: "Cancelar", exact: true }).click();
    await expect(page.getByRole("button", { name: "Editar Preço de referência" })).toBeFocused();
  }
  const trigger = page.getByRole("button", { name: "Editar Comissão", exact: true });
  await trigger.click();
  await page.getByLabel("Comissão (%)", { exact: true }).fill("15");
  await page.getByRole("button", { name: "Salvar", exact: true }).click();
  await expect(trigger).toBeFocused();
  await expect(page.getByText("15,00% · R$ 7,95")).toBeVisible();
});
