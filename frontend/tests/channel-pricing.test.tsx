import React from "react";
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { useUnsavedEdits } from "../packages/app/src/ReloadGuard";
import { PriceSimulation } from "../packages/costs/src";
import { actualRate, asUnits, type Channel, type RateKey } from "../packages/costs/src/domain/pricing";
import { ApiError } from "../packages/shared/src/api/http";
import { WHOLE_BPS, percentageOf, portion } from "../packages/shared/src/format/money";
import { checkNotNull } from "./support/checkNotNull";
import { renderWithPlant } from "./support/renderWithPlant";
import { settled } from "./support/settled";

afterEach(cleanup);
const channel = {
  id: "shopee",
  name: "Shopee",
  active: true,
  rates: { commission: 2000, fixed: 400, payment: 0, tax: 1100 },
  ref: 2800,
  fixedOverride: null,
};
const unconfigured: Channel = {
  id: "ml",
  name: "Mercado Livre",
  active: false,
  ref: null,
  fixedOverride: null,
  rates: { commission: null, fixed: null, payment: null, tax: null },
};
/** A rota de resultado do back, como o SaleOutcomeTest a prova: taxas, total, líquido e margem do canal da linha. */
function outcomeOf(rows: Channel[], path: string) {
  const [route, query] = path.split("?");
  const row = checkNotNull(
    rows.find((r) => r.id === route.split("/")[4]),
    "canal da rota",
  );
  const params = new URLSearchParams(query);
  const price = Number(params.get("price"));
  const direct = params.get("direct");
  const fee = (key: RateKey) => {
    const rate = actualRate(row, key);
    if (rate === null) return null;
    return key === "fixed" ? rate : Number(portion(price, rate));
  };
  const fees = { commission: fee("commission"), fixed: fee("fixed"), payment: fee("payment"), tax: fee("tax") };
  const values = Object.values(fees);
  const total = values.includes(null) ? null : values.reduce((sum: number, v) => sum + (v ?? 0), 0);
  const net = total === null || direct === null ? null : price - Number(direct) - total;
  const margin = net === null || price === 0 ? null : Number(percentageOf(net, price));
  return { fees, total, net, margin };
}
function fixture(
  initial?: Channel[],
  canManage = true,
  canSell = true,
  down: string[] = [],
  wrap = (sheet: React.ReactElement) => sheet,
  /** As etapas em outras grafias, nas fichas da fábrica e na do produto, e as taxas já salvas. */
  spelled?: { stages: string[]; rates: Record<string, string> },
) {
  const rows: Channel[] = initial ?? [
    structuredClone(channel),
    {
      ...structuredClone(channel),
      id: "site",
      name: "Site próprio",
      ref: 1800,
      rates: { commission: 0, fixed: 0, payment: 300, tax: 1100 },
    },
  ];
  const unavailable = new Set<string>(down);
  let rates = spelled?.rates ?? {};
  let base: number | null = null;
  const api = vi.fn(async (path: string, method?: string, body?: any) => {
    if (unavailable.has(path)) throw Error("Falha de conexão");
    if (path === "costs/stage-rates") return method === "PUT" ? void (rates = { ...rates, ...body }) : rates;
    if (path === "costs/products/p/base-price") {
      if (method === "PUT" && body.price === 1) throw Error("Preço recusado");
      if (method === "PUT") base = body.price;
      return { price: base };
    }
    if (path === "costs/products") return [{ productId: "p", name: "Relógio", version: 1 }];
    if (path === "costs/stages") return spelled?.stages ?? ["Verniz da placa", "Pintura", "Corte"];
    if (path.endsWith("/stages")) return spelled?.stages ?? ["Corte"];
    if (path.endsWith("/simulation"))
      return {
        materials: [],
        stages: [],
        external: "0.00",
        materialTotal: "4.50",
        labor: "1.66",
        direct: "6.16",
        price: body.margin === "99.99" ? null : body.margin ? "26.05" : null,
        missing: [],
      };
    if (path.startsWith("costs/channels?") || path === "costs/channels") return structuredClone(rows);
    if (path.includes("/outcome?")) return outcomeOf(rows, path);
    if (method === "PATCH") {
      const id = checkNotNull(path.split("/").pop(), "canal na rota");
      let row = rows.find((r) => r.id === id);
      if (!row) {
        row = { ...structuredClone(unconfigured), id };
        rows.push(row);
      }
      const { commission, payment, tax } = { ...row.rates, ...body.rates };
      if ((commission ?? 0) + (payment ?? 0) + (tax ?? 0) > WHOLE_BPS)
        throw new ApiError(400, "Comissão, pagamento e imposto somam no máximo 100%.");
      Object.assign(row, { ...body, rates: { ...row.rates, ...body.rates } });
      return structuredClone(path.startsWith("costs/channels/") ? { ...row, ref: null, fixedOverride: null } : row);
    }
    throw Error(path);
  });
  const prepare = vi.fn();
  renderWithPlant(wrap(<PriceSimulation canManage={canManage} onPrepareSale={canSell ? prepare : undefined} />), {
    api,
  });
  return { api, prepare, rows, unavailable };
}
/** As duas seções da ficha são abas; o resto são botões. */
const sections = ["Custo do produto", "Preços por canal"];
const button = (name: string) => screen.getByRole(sections.includes(name) ? "tab" : "button", { name });
async function openProduct() {
  await screen.findByRole("option", { name: "Relógio · V1" });
  fireEvent.change(screen.getByLabelText("Produto e versão"), { target: { value: "p|1" } });
  await screen.findByLabelText("R$/hora em Corte");
  await settled();
}
test("um custo por ficha alimenta o desconto e o resultado do canal selecionado", async () => {
  const { api, prepare } = fixture();
  await openProduct();
  fireEvent.change(screen.getByLabelText("R$/hora em Corte"), { target: { value: "10" } });
  fireEvent.click(button("Calcular custo"));
  await screen.findByText("R$ 6,16");
  expect(api).not.toHaveBeenCalledWith("costs/stage-rates", "PUT", expect.anything());
  expect(api).toHaveBeenCalledWith("costs/products/p/versions/1/simulation", "POST", {
    method: "average",
    external: "0.00",
    stages: [{ name: "Corte", rate: "10" }],
  });
  fireEvent.click(button("Preços por canal"));
  fireEvent.change(await screen.findByLabelText("Canal de venda"), { target: { value: "shopee" } });
  expect(await screen.findByText("R$ 9,16")).toBeTruthy();
  expect(api).toHaveBeenCalledWith("costs/products/p/channels/shopee/outcome?price=2800&direct=616");
  fireEvent.change(screen.getByLabelText("Ajustar por"), { target: { value: "discount" } });
  fireEvent.change(screen.getByLabelText("Desconto (%)"), { target: { value: "10" } });
  expect(await screen.findByText("R$ 7,23")).toBeTruthy();
  fireEvent.click(button("Usar nesta venda"));
  expect(prepare).toHaveBeenCalledWith({
    productId: "p",
    channelId: "shopee",
    channel: "Shopee",
    unitPrice: "25.20",
    referencePrice: "28.00",
  });
});
/** Dia na fábrica, A1-34: sem o custo calculado, o resumo manda calcular o custo na aba dele, com o link que a abre. */
test("sem custo calculado, o resumo do canal leva à aba Custo do produto", async () => {
  fixture();
  await openProduct();
  await chooseChannel("site");
  const summary = screen.getByRole("region", { name: "Resumo por unidade" });
  expect(within(summary).getByText(/para estimar o resultado/).textContent).toBe(
    "Calcule o custo na aba Custo do produto para estimar o resultado.",
  );
  fireEvent.click(within(summary).getByRole("button", { name: "Abrir a aba Custo do produto" }));
  expect(screen.getByRole("tab", { selected: true }).textContent).toBe("Custo do produto");
  expect(screen.getByLabelText("R$/hora em Corte")).toBeTruthy();
  fireEvent.change(screen.getByLabelText("R$/hora em Corte"), { target: { value: "10" } });
  click("Calcular custo");
  await screen.findAllByText("R$ 6,16");
  click("Preços por canal");
  expect(within(summary).queryByRole("button", { name: "Abrir a aba Custo do produto" })).toBeNull();
  await settled();
});
/** Dia na fábrica, A1-33: o resultado negativo é prejuízo, com o destaque de alerta e o sinal antes do "R$". */
test("o resultado negativo aparece como venda com prejuízo, em destaque e com o sinal antes do R$", async () => {
  fixture();
  await openProduct();
  fireEvent.change(screen.getByLabelText("R$/hora em Corte"), { target: { value: "10" } });
  click("Calcular custo");
  await screen.findByText("R$ 6,16");
  await chooseChannel("site");
  change("Preço final (R$)", "5");
  // 5,00 − 6,16 − (3% de 5,00 + 11% de 5,00 = 0,70) = −1,86.
  const result = await screen.findByText("-R$ 1,86");
  expect(result.classList.contains("price-loss")).toBe(true);
  expect(screen.getByText("Venda com prejuízo: -37,20% de margem sobre a venda")).toBeTruthy();
  change("Preço final (R$)", "50");
  expect((await screen.findByText("R$ 36,84")).classList.contains("price-loss")).toBe(false);
  expect(screen.queryByText(/prejuízo/)).toBeNull();
  await settled();
});
/** Dia na fábrica, A1-32: o serviço externo acima do teto diz o limite e marca o campo, como os outros valores em reais. */
test("o serviço externo acima do teto diz o limite, marca o campo e não envia a simulação", async () => {
  const { api } = fixture();
  await openProduct();
  fireEvent.change(screen.getByLabelText("R$/hora em Corte"), { target: { value: "10" } });
  const external = () => screen.getByLabelText("Serviço externo por unidade (R$)");
  fireEvent.change(external(), { target: { value: "1000000000,01" } });
  fireEvent.click(button("Calcular custo"));
  expect((await screen.findByRole("alert")).textContent).toBe("Informe um valor de até R$ 1.000.000.000,00.");
  expect(external().getAttribute("aria-invalid")).toBe("true");
  expect(api).not.toHaveBeenCalledWith("costs/products/p/versions/1/simulation", "POST", expect.anything());
  fireEvent.change(external(), { target: { value: "5" } });
  expect(screen.queryByRole("alert")).toBeNull();
  expect(external().getAttribute("aria-invalid")).toBe("false");
});

const focused = (label: string) => expect(document.activeElement).toBe(screen.getByLabelText(label, { exact: true }));
const change = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });
const click = (label: string) => fireEvent.click(button(label));
/** Clica no botão que envia o formulário, como a pessoa. */
const send = (form: HTMLElement) =>
  fireEvent.click(within(form).getByRole("button", { name: /^(Salvar|Adicionar e habilitar)$/ }));
async function chooseChannel(id: string) {
  click("Preços por canal");
  await screen.findByLabelText("Canal de venda");
  change("Canal de venda", id);
  await settled();
}
async function saveForm(setting: string) {
  const form = screen.getByRole("form", { name: "Editar " + setting });
  send(form);
  await waitFor(() => expect(form.isConnected).toBe(false));
  await settled();
}
test("configura taxas por unidade, habilita canais e inclui um novo com um identificador estável", async () => {
  const { rows, unavailable } = fixture([structuredClone(unconfigured), structuredClone(channel)]);
  click("Configurar canais");
  const trigger = await screen.findByRole("button", { name: "Taxas de Mercado Livre" });
  fireEvent.click(trigger);
  let form = screen.getByRole("form", { name: "Editar Taxas e imposto" });
  expect(trigger.closest(".channel-row")?.nextElementSibling).toBe(form);
  expect(document.activeElement).toBe(within(form).getByLabelText("Comissão (%)"));
  change("Comissão (%)", "101");
  send(form);
  expect(await screen.findByText("Informe um percentual de até 100%.")).toBeTruthy();
  change("Comissão (%)", "16");
  change("Taxa fixa (R$)", "4");
  change("Meio de pagamento (%)", "0");
  change("Imposto (%)", "11");
  unavailable.add("costs/channels/ml");
  send(form);
  await screen.findByText(/Não foi possível salvar/);
  unavailable.clear();
  await saveForm("Taxas e imposto");
  expect(rows[0].rates).toEqual({ commission: 1600, fixed: 400, payment: 0, tax: 1100 });
  await waitFor(() => expect(document.activeElement).toBe(button("Taxas de Mercado Livre")));
  click("Taxas de Mercado Livre");
  click("Taxas de Mercado Livre");
  unavailable.add("costs/channels/ml");
  fireEvent.click(screen.getByLabelText("Habilitar Mercado Livre"));
  await screen.findByRole("alert");
  unavailable.clear();
  fireEvent.click(screen.getByLabelText("Habilitar Mercado Livre"));
  await waitFor(() => expect(rows[0].active).toBe(true));
  click("Adicionar canal");
  form = screen.getByRole("form", { name: "Adicionar canal" });
  expect(button("Adicionar canal").nextElementSibling).toBe(form);
  change("Nome do canal", " shopee ");
  send(form);
  await screen.findByText("Já existe um canal com esse nome.");
  click("Cancelar");
  click("Adicionar canal");
  change("Nome do canal", "Loja física");
  send(screen.getByRole("form", { name: "Adicionar canal" }));
  await screen.findByText("Loja física");
  await waitFor(() => expect(document.activeElement).toBe(button("Taxas de Loja física")));
  click("Voltar à ficha");
  await openProduct();
  await chooseChannel(rows[2].id);
  expect(screen.getByRole("option", { name: "Loja física" })).toBeTruthy();
});
test("referência e taxa fixa específica pertencem ao produto; taxa em branco volta ao padrão", async () => {
  const { rows, prepare } = fixture([{ ...structuredClone(unconfigured), active: true }]);
  await openProduct();
  await chooseChannel("ml");
  click("Editar Preço de referência");
  const refForm = screen.getByRole("form", { name: "Editar Preço de referência" });
  expect(button("Editar Preço de referência").closest(".price-row")?.nextElementSibling).toBe(refForm);
  change("Preço de referência (R$)", "0");
  send(refForm);
  await screen.findByRole("alert");
  change("Preço de referência (R$)", "20");
  await saveForm("Preço de referência");
  expect(rows[0].ref).toBe(2000);
  change("Preço final (R$)", "21");
  expect(screen.getByText("Acréscimo desta venda")).toBeTruthy();
  click("Editar Taxas e imposto");
  const all = screen.getByRole("form", { name: "Editar Taxas e imposto" });
  expect(button("Editar Taxas e imposto").closest(".price-row")?.nextElementSibling).toBe(all);
  await saveForm("Taxas e imposto");
  expect(rows[0].rates.fixed).toBeNull();
  fireEvent.click(screen.getByText("Composição das taxas"));
  click("Editar Taxa fixa específica");
  change("Taxa fixa específica (R$)", "5");
  await saveForm("Taxa fixa específica");
  expect(rows[0].fixedOverride).toBe(500);
  click("Editar Taxa fixa específica");
  change("Taxa fixa específica (R$)", "");
  await saveForm("Taxa fixa específica");
  click("Editar Preço de referência");
  change("Preço de referência (R$)", "");
  await saveForm("Preço de referência");
  click("Usar nesta venda");
  expect(prepare).toHaveBeenCalledWith(expect.objectContaining({ unitPrice: "21.00", referencePrice: null }));
  click("Editar Imposto");
  click("Editar Comissão");
  expect(screen.queryByRole("form", { name: "Editar Imposto" })).toBeNull();
  click("Cancelar");
  expect(document.activeElement).toBe(button("Editar Comissão"));
});
test("cada recusa de taxa do canal diz o motivo: percentual acima de 100%, referência zero, teto e a soma do servidor", async () => {
  fixture();
  click("Configurar canais");
  fireEvent.click(await screen.findByRole("button", { name: "Taxas de Shopee" }));
  const form = screen.getByRole("form", { name: "Editar Taxas e imposto" });
  change("Comissão (%)", "60");
  change("Meio de pagamento (%)", "30");
  change("Imposto (%)", "10,01");
  send(form);
  expect((await within(form).findByRole("alert")).textContent).toBe(
    "Comissão, pagamento e imposto somam no máximo 100%.",
  );
  change("Comissão (%)", "101");
  send(form);
  expect((await within(form).findByRole("alert")).textContent).toBe("Informe um percentual de até 100%.");
  change("Comissão (%)", "1");
  change("Taxa fixa (R$)", "1000000000,01");
  send(form);
  expect((await within(form).findByRole("alert")).textContent).toBe(
    "Informe um valor de até R$\u00a01.000.000.000,00.",
  );
  click("Voltar à ficha");
  await openProduct();
  await chooseChannel("shopee");
  click("Editar Preço de referência");
  const ref = screen.getByRole("form", { name: "Editar Preço de referência" });
  change("Preço de referência (R$)", "0");
  send(ref);
  expect((await within(ref).findByRole("alert")).textContent).toBe("Informe um preço de referência maior que zero.");
  click("Cancelar");
  change("Ajustar por", "discount");
  change("Desconto (%)", "150");
  expect(screen.getByRole("alert").textContent).toBe("Informe um percentual de até 100%.");
  change("Ajustar por", "price");
  change("Preço final (R$)", "1000000000,01");
  expect(screen.getByRole("alert").textContent).toBe("Informe um valor de até R$\u00a01.000.000.000,00.");
  await settled();
});
test("a recusa marca o campo recusado como inválido, e só ele", async () => {
  const { api } = fixture();
  const invalid = (label: string) => screen.getByLabelText(label, { exact: true }).getAttribute("aria-invalid");
  click("Configurar canais");
  fireEvent.click(await screen.findByRole("button", { name: "Taxas de Shopee" }));
  const form = screen.getByRole("form", { name: "Editar Taxas e imposto" });
  change("Comissão (%)", "101");
  send(form);
  await within(form).findByRole("alert");
  expect([invalid("Comissão (%)"), invalid("Taxa fixa (R$)")]).toEqual(["true", "false"]);
  change("Comissão (%)", "1");
  change("Taxa fixa (R$)", "1000000000,01");
  send(form);
  await within(form).findByText("Informe um valor de até R$ 1.000.000.000,00.");
  expect([invalid("Comissão (%)"), invalid("Taxa fixa (R$)")]).toEqual(["false", "true"]);
  focused("Taxa fixa (R$)");
  click("Voltar à ficha");
  await openProduct();
  await chooseChannel("shopee");
  click("Editar Preço de referência");
  const ref = screen.getByRole("form", { name: "Editar Preço de referência" });
  change("Preço de referência (R$)", "0");
  send(ref);
  await within(ref).findByRole("alert");
  expect(invalid("Preço de referência (R$)")).toBe("true");
  click("Cancelar");
  change("Ajustar por", "discount");
  change("Desconto (%)", "150");
  expect(invalid("Desconto (%)")).toBe("true");
  change("Desconto (%)", "15");
  expect(invalid("Desconto (%)")).toBe("false");
  click("Custo do produto");
  change("R$/hora em Corte", "0");
  click("Calcular custo");
  await screen.findAllByText("R$ 6,16");
  click("Preços por canal");
  change("Ajustar por", "margin");
  change("Margem desejada (%)", "30");
  // O servidor recusa a margem com 400, como regra de faixa.
  const served = checkNotNull(api.getMockImplementation(), "servidor do cenário");
  api.mockImplementation(async (path, method, body) => {
    if (path.endsWith("/simulation")) throw new ApiError(400, "As deduções do canal devem ficar abaixo de 100%.");
    return served(path, method, body);
  });
  click("Calcular preço");
  await screen.findByText(/Confira a margem desejada/);
  expect(invalid("Margem desejada (%)")).toBe("true");
  await settled();
});
test("a recusa atrasada da margem anterior é ignorada: só a resposta do valor que está no campo vale", async () => {
  const { api } = fixture();
  await openProduct();
  await chooseChannel("shopee");
  click("Custo do produto");
  change("R$/hora em Corte", "0");
  click("Calcular custo");
  await screen.findAllByText("R$ 6,16");
  click("Preços por canal");
  change("Ajustar por", "margin");
  change("Margem desejada (%)", "80");
  const answer = checkNotNull(api.getMockImplementation(), "a API do fixture");
  let refuse = () => {};
  const late = new Promise<never>((_, reject) => (refuse = () => reject(new ApiError(400, "Margem impossível"))));
  api.mockImplementation((path, method, body) => (path.endsWith("/simulation") ? late : answer(path, method, body)));
  click("Calcular preço");
  change("Margem desejada (%)", "30");
  await act(async () => refuse());
  expect(screen.queryByText(/Confira a margem desejada/)).toBeNull();
  expect(screen.getByLabelText("Margem desejada (%)").getAttribute("aria-invalid")).toBe("false");
  await settled();
});
test("corrigido o valor, a recusa do editor do canal e a marca do campo saem antes de salvar de novo", async () => {
  fixture();
  const invalid = (label: string) => screen.getByLabelText(label, { exact: true }).getAttribute("aria-invalid");
  click("Configurar canais");
  fireEvent.click(await screen.findByRole("button", { name: "Taxas de Shopee" }));
  const form = screen.getByRole("form", { name: "Editar Taxas e imposto" });
  change("Comissão (%)", "101");
  send(form);
  await within(form).findByRole("alert");
  change("Comissão (%)", "10");
  expect(within(form).queryByRole("alert")).toBeNull();
  expect(invalid("Comissão (%)")).toBe("false");
  click("Cancelar");
  click("Adicionar canal");
  change("Nome do canal", "shopee");
  click("Adicionar e habilitar");
  expect(screen.getByRole("alert").textContent).toBe("Já existe um canal com esse nome.");
  change("Nome do canal", "Feira");
  expect(screen.queryByRole("alert")).toBeNull();
  click("Cancelar");
  click("Voltar à ficha");
  await openProduct();
  await chooseChannel("shopee");
  click("Editar Preço de referência");
  const ref = screen.getByRole("form", { name: "Editar Preço de referência" });
  change("Preço de referência (R$)", "0");
  send(ref);
  await within(ref).findByRole("alert");
  change("Preço de referência (R$)", "45");
  expect(within(ref).queryByRole("alert")).toBeNull();
  expect(invalid("Preço de referência (R$)")).toBe("false");
  await settled();
});
test("cadastro com resposta perdida pode ser reenviado usando o mesmo ID", async () => {
  const { api } = fixture();
  click("Configurar canais");
  await screen.findByRole("button", { name: "Adicionar canal" });
  click("Adicionar canal");
  change("Nome do canal", "Feira");
  api.mockRejectedValueOnce(Error("Conexão"));
  click("Adicionar e habilitar");
  await screen.findByText("Não foi possível adicionar o canal.");
  const first = api.mock.calls.at(-1);
  click("Adicionar e habilitar");
  await screen.findByText("Feira");
  expect(api.mock.calls.at(-1)).toEqual(first);
});
test("sugere preço pela API com base industrial integral e soma fixa sem contaminar o custo", async () => {
  const { api, unavailable } = fixture();
  await openProduct();
  await chooseChannel("shopee");
  change("Ajustar por", "margin");
  expect(screen.getByText(/Calcule o custo do produto/)).toBeTruthy();
  click("Custo do produto");
  change("R$/hora em Corte", "0");
  click("Calcular custo");
  await screen.findAllByText("R$ 6,16");
  click("Preços por canal");
  change("Margem desejada (%)", "30");
  const endpoint = "costs/products/p/versions/1/simulation";
  unavailable.add(endpoint);
  click("Calcular preço");
  await screen.findByRole("alert");
  unavailable.clear();
  click("Calcular preço");
  await screen.findByText("R$ 26,05");
  expect(api).toHaveBeenCalledWith(endpoint, "POST", {
    method: "average",
    stages: [{ name: "Corte", rate: "0" }],
    external: "0.00",
    channel: "Shopee",
    commission: "20.00",
    tax: "11.00",
    margin: "30.00",
    fixedFee: "4.00",
  });
  change("Margem desejada (%)", "99.99");
  click("Calcular preço");
  await waitFor(() => expect(button("Calcular preço")).not.toHaveProperty("disabled", true));
  expect(button("Usar nesta venda")).toHaveProperty("disabled", true);
  change("Ajustar por", "price");
  change("Preço final (R$)", "1.234");
  expect(screen.getByLabelText("Preço final (R$)")).toHaveProperty("value", "1,23");
  change("Preço final (R$)", "599,");
  expect(screen.getByLabelText("Preço final (R$)")).toHaveProperty("value", "599,");
  expect(screen.queryByText("Informe um valor válido com até duas casas decimais.")).toBeNull();
  change("Preço final (R$)", "599,9");
  expect(screen.getByLabelText("Preço final (R$)")).toHaveProperty("value", "599,9");
  change("Preço final (R$)", "0");
  await screen.findByText("Margem indisponível com preço zero.");
  change("Ajustar por", "discount");
  change("Desconto (%)", "100");
  change("Ajustar por", "price");
  expect(screen.getByLabelText("Preço final (R$)")).toHaveProperty("value", "0,00");
  await settled();
});
test("sem gestão consulta valores pendentes, sem canal habilitado e falha de leitura com recuperação", async () => {
  const { unavailable } = fixture([structuredClone(unconfigured)], false, false);
  await openProduct();
  unavailable.add("costs/channels?productId=p");
  click("Preços por canal");
  await screen.findByText("Não foi possível carregar os canais de venda.");
  unavailable.clear();
  click("Tentar novamente");
  await screen.findByText("Nenhum canal habilitado para esta unidade.");
  expect(screen.queryByRole("button", { name: "Configurar canais" })).toBeNull();
  cleanup();
  fixture([{ ...structuredClone(unconfigured), active: true }], false, false);
  await openProduct();
  await chooseChannel("ml");
  expect(screen.getAllByText("Pendente").length).toBeGreaterThan(0);
  expect(screen.queryByText("A configurar")).toBeNull();
  expect(screen.queryByRole("button", { name: "Usar nesta venda" })).toBeNull();
  change("Preço final (R$)", "10");
  expect(screen.queryByRole("button", { name: /Editar/ })).toBeNull();
  await settled();
});
test("interpreta limites decimais do contrato sem arredondar uma taxa inválida", () => {
  expect(asUnits("1000000000")).toBe(100000000000);
  expect(asUnits("1000000000.01")).toBeNull();
  expect(asUnits("100.01", 10000)).toBeNull();
  expect(asUnits("-0.01")).toBeNull();
});
test("trocar o modo preserva os centavos negociados quando o percentual exibido é aproximado", async () => {
  const { prepare } = fixture([{ ...structuredClone(channel), ref: 1000000 }]);
  await openProduct();
  await chooseChannel("shopee");
  change("Preço final (R$)", "8765.43");
  change("Ajustar por", "discount");
  expect(screen.getByLabelText("Desconto (%)")).toHaveProperty("value", "12,35");
  click("Usar nesta venda");
  expect(prepare).toHaveBeenLastCalledWith(expect.objectContaining({ unitPrice: "8765.43" }));
  change("Desconto (%)", "15");
  change("Ajustar por", "price");
  expect(screen.getByLabelText("Preço final (R$)")).toHaveProperty("value", "8500,00");
  change("Preço final (R$)", "10001");
  change("Ajustar por", "discount");
  expect(screen.getByLabelText("Desconto (%)")).toHaveProperty("value", "0");
  await settled();
});

test("editores ficam abaixo da linha escolhida e o preço negociado sobrevive à alteração de taxa", async () => {
  const { api } = fixture();
  await openProduct();
  fireEvent.click(button("Preços por canal"));
  fireEvent.change(await screen.findByLabelText("Canal de venda"), { target: { value: "site" } });
  fireEvent.change(screen.getByLabelText("Preço final (R$)"), { target: { value: "17" } });
  fireEvent.click(screen.getByText("Composição das taxas"));
  const edit = button("Editar Meio de pagamento");
  fireEvent.click(edit);
  const form = screen.getByRole("form", { name: "Editar Meio de pagamento" });
  expect(edit.closest(".price-row")?.nextElementSibling).toBe(form);
  fireEvent.change(within(form).getByRole("textbox"), { target: { value: "4.50" } });
  fireEvent.click(within(form).getByRole("button", { name: "Salvar" }));
  await waitFor(() => expect(api).toHaveBeenCalledWith("costs/channels/site", "PATCH", { rates: { payment: 450 } }));
  expect((screen.getByLabelText("Preço final (R$)") as HTMLInputElement).value).toBe("17");
});

const factoryRates = () => screen.findByRole("form", { name: "R$/hora das etapas" });
/** Grava o R$/hora da fábrica na lista de etapas, o único lugar que grava. */
async function saveRate(stage: string, value: string) {
  const form = await factoryRates();
  fireEvent.change(within(form).getByLabelText(`${stage} (R$/hora)`), { target: { value } });
  fireEvent.click(within(form).getByRole("button", { name: "Salvar R$/hora das etapas" }));
  await within(form).findByText("R$/hora das etapas salvo para a fábrica.");
}
const simulations = (api: ReturnType<typeof fixture>["api"]) =>
  api.mock.calls.filter(([path]) => path.endsWith("/simulation")).map(([, , body]) => body);

/** Auditoria de UI, item 56: com o R$/hora da fábrica completo, o custo já vem calculado ao escolher o produto. */
test("com o R$/hora da fábrica salvo, o custo aparece assim que o produto é escolhido", async () => {
  const { api } = fixture();
  await saveRate("Corte", "12.345");
  await openProduct();
  expect(screen.getByLabelText<HTMLInputElement>("R$/hora em Corte").value).toBe("12,34");
  const summary = within(checkNotNull(screen.getByText("Custo direto por unidade").closest("section"), "resumo"));
  expect(await summary.findByText("R$ 6,16")).toBeTruthy();
  expect(summary.getByText("R$ 4,50")).toBeTruthy();
  expect(summary.getByText("R$ 1,66")).toBeTruthy();
  expect(simulations(api)).toEqual([
    { method: "average", external: "0.00", stages: [{ name: "Corte", rate: "12.34" }] },
  ]);
});

test("sem o R$/hora de uma etapa o custo não é pedido, e Calcular custo diz o que falta em cada campo", async () => {
  const { api } = fixture();
  await openProduct();
  expect(screen.getByText("Preencha o R$/hora de cada etapa para ver o custo.")).toBeTruthy();
  change("Serviço externo por unidade (R$)", "");
  click("Calcular custo");
  expect(screen.getAllByRole("alert").map((alert) => alert.textContent)).toEqual([
    "Informe o R$/hora.",
    "Informe o valor; sem serviço externo, use zero.",
  ]);
  expect(screen.getByLabelText("R$/hora em Corte").getAttribute("aria-invalid")).toBe("true");
  focused("R$/hora em Corte");
  expect(simulations(api)).toEqual([]);
});

/** Item 56: a conta segue a digitação, uma vez só quando ela para; a resposta atrasada de um valor antigo não volta. */
test("mudar um valor recalcula sozinho e ignora a resposta do valor anterior", async () => {
  const { api } = fixture();
  await openProduct();
  const answer = checkNotNull(api.getMockImplementation(), "a API do fixture");
  let finish = () => {};
  const quote = await answer("costs/products/p/versions/1/simulation", "POST", {});
  const late = new Promise<typeof quote>(
    (resolve) => (finish = () => resolve(Object.assign({}, quote, { direct: "99.00" }))),
  );
  api.mockImplementation((path, method, body) =>
    path.endsWith("/simulation") && body.stages[0].rate === "10" ? late : answer(path, method, body),
  );
  change("R$/hora em Corte", "1");
  change("R$/hora em Corte", "10");
  expect(screen.getByText("Calculando…")).toBeTruthy();
  await waitFor(() => expect(simulations(api)).toHaveLength(1), { timeout: 2000 });
  change("R$/hora em Corte", "20");
  await act(async () => finish());
  expect(screen.queryByText("R$ 99,00")).toBeNull();
  expect(await screen.findByText("R$ 6,16", undefined, { timeout: 2000 })).toBeTruthy();
  expect(simulations(api).map((body) => body.stages[0].rate)).toEqual(["10", "20"]);
});

/**
 * Pedido do usuário (U1, 11/12/2026): o botão fica ao lado do último campo, na linha dos campos e não na dos rótulos; a
 * recusa de cada campo fica na terceira linha da grade e não o desalinha.
 */
test("Salvar R$/hora das etapas fica na linha dos campos, ao lado do último", async () => {
  fixture();
  const form = await factoryRates();
  const save = within(form).getByRole("button", { name: "Salvar R$/hora das etapas" });
  const row = checkNotNull(save.closest(".cost-fields"), "linha dos campos");
  const labels = within(form).getAllByLabelText(/\(R\$\/hora\)$/);
  expect(labels.every((input) => row.contains(input))).toBe(true);
  const last = checkNotNull(labels.at(-1), "último campo").closest(".cost-fields > div");
  expect(last?.nextElementSibling).toBe(save.parentElement);
});

/** Auditoria de UI, item 57: no produto o valor só refaz a conta; o link leva ao único lugar que grava. */
test("Alterar para a fábrica abre o R$/hora das etapas, e o produto não grava a taxa", async () => {
  const { api } = fixture();
  await openProduct();
  const block = checkNotNull((await factoryRates()).closest("details"), "bloco do R$/hora");
  expect(block.open).toBe(false);
  expect(screen.queryByRole("button", { name: "Salvar R$/hora" })).toBeNull();
  change("R$/hora em Corte", "10");
  click("Alterar para a fábrica");
  expect(block.open).toBe(true);
  expect(document.activeElement).toBe(block.querySelector("summary"));
  await screen.findByText("R$ 6,16", undefined, { timeout: 2000 });
  expect(api).not.toHaveBeenCalledWith("costs/stage-rates", "PUT", expect.anything());
});

/**
 * O R$/hora salvo na lista de etapas da fábrica volta na hora ao custo do produto aberto, e o custo é refeito com ele: a
 * tela nunca mostra um custo que não bate com os campos.
 */
test("o R$/hora salvo em R$/hora das etapas aparece na hora no custo do produto e refaz o custo", async () => {
  const { api } = fixture();
  await openProduct();
  change("R$/hora em Corte", "10");
  click("Calcular custo");
  await screen.findByText("R$ 6,16");
  await saveRate("Corte", "20");
  await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>("R$/hora em Corte").value).toBe("20"));
  await waitFor(() => expect(simulations(api).at(-1).stages).toEqual([{ name: "Corte", rate: "20" }]));
  expect(await screen.findByText("R$ 6,16")).toBeTruthy();
});

/** A conta é só um teste: o que se digitou nela não faz a tela perguntar por informação não salva. */
test("o valor testado no custo do produto não fica como informação não salva", async () => {
  const guard = { pending: () => false };
  function Guarded({ children }: Readonly<{ children: React.ReactNode }>) {
    const edits = useUnsavedEdits();
    guard.pending = edits.pending;
    return <main {...edits.watch}>{children}</main>;
  }
  fixture(undefined, true, true, [], (sheet) => <Guarded>{sheet}</Guarded>);
  await openProduct();
  change("R$/hora em Corte", "12");
  await screen.findByText("R$ 6,16", undefined, { timeout: 2000 });
  expect(guard.pending()).toBe(false);
});

test("o R$/hora acima do teto para na tela com o campo marcado, e a recusa do servidor vem com o motivo dele", async () => {
  const { api } = fixture();
  await openProduct();
  const puts = () => api.mock.calls.filter(([path, method]) => path === "costs/stage-rates" && method === "PUT");
  const form = await factoryRates();
  const listed = (stage = "Corte") => within(form).getByLabelText(stage + " (R$/hora)");
  const save = () => fireEvent.click(within(form).getByRole("button", { name: "Salvar R$/hora das etapas" }));
  const cap = "Informe um valor de até R$ 1.000.000.000,00.";
  // Cada etapa recusada diz o motivo sob o próprio campo, todas de uma vez.
  for (const stage of ["Corte", "Pintura"]) fireEvent.change(listed(stage), { target: { value: "99999999999999" } });
  save();
  expect(await within(form).findAllByText(cap)).toHaveLength(2);
  expect(document.activeElement).toBe(listed());
  expect([listed(), listed("Pintura")].map((input) => input.getAttribute("aria-invalid"))).toEqual(["true", "true"]);
  expect(puts()).toEqual([]);
  // Corrigido o valor, a recusa e a marca saem antes de salvar de novo.
  fireEvent.change(listed("Pintura"), { target: { value: "" } });
  fireEvent.change(listed(), { target: { value: "20" } });
  expect(within(form).queryByText(cap)).toBeNull();
  expect(listed().getAttribute("aria-invalid")).toBe("false");
  const answer = checkNotNull(api.getMockImplementation(), "a API do fixture");
  const reason = "Informe o R$/hora de Corte com até duas casas decimais";
  api.mockImplementation(async (path, method, body) => {
    if (path === "costs/stage-rates" && method === "PUT") throw new ApiError(400, reason);
    return answer(path, method, body);
  });
  save();
  expect(await within(form).findByText(reason)).toBeTruthy();
  expect(listed().getAttribute("aria-invalid")).toBe("true");
  // Com várias etapas o servidor não diz qual: o motivo fica embaixo do formulário e nenhum campo é marcado.
  fireEvent.change(listed("Pintura"), { target: { value: "30" } });
  save();
  expect((await within(form).findByRole("alert")).textContent).toBe(reason);
  expect(listed().getAttribute("aria-invalid")).toBe("false");
});

test("quem só simula calcula o custo sem salvar o R$/hora da fábrica", async () => {
  const { api } = fixture(undefined, false);
  await openProduct();
  fireEvent.change(screen.getByLabelText("R$/hora em Corte"), { target: { value: "10" } });
  fireEvent.click(button("Calcular custo"));
  await screen.findByText("R$ 6,16");
  expect(screen.queryByRole("button", { name: "Salvar R$/hora" })).toBeNull();
  expect(screen.queryByRole("form", { name: "R$/hora das etapas" })).toBeNull();
  expect(api).not.toHaveBeenCalledWith("costs/stage-rates", "PUT", expect.anything());
});

/** Revisão 2: o R$/hora de cada etapa das fichas vigentes num lugar só, também a do produto intermediário que nenhum kit usa. */
test("R$/hora das etapas lista todas as etapas e salva só as preenchidas que mudaram", async () => {
  const { api } = fixture();
  const form = await screen.findByRole("form", { name: "R$/hora das etapas" });
  const fields = await within(form).findAllByRole("textbox");
  expect(fields.map((f) => f.closest("label")?.textContent)).toEqual([
    "Corte (R$/hora)",
    "Pintura (R$/hora)",
    "Verniz da placa (R$/hora)",
  ]);
  fireEvent.change(within(form).getByLabelText("Verniz da placa (R$/hora)"), { target: { value: "15,5" } });
  fireEvent.click(within(form).getByRole("button", { name: "Salvar R$/hora das etapas" }));
  await within(form).findByText("R$/hora das etapas salvo para a fábrica.");
  expect(api).toHaveBeenCalledWith("costs/stage-rates", "PUT", { "Verniz da placa": "15.5" });
  fireEvent.click(within(form).getByRole("button", { name: "Salvar R$/hora das etapas" }));
  await within(form).findByText("Nenhum R$/hora alterado.");
  expect(api.mock.calls.filter(([path, method]) => path === "costs/stage-rates" && method === "PUT")).toHaveLength(1);
});

const spelled = (stages: string[], rates: Record<string, string>) =>
  fixture(undefined, true, true, [], undefined, { stages, rates });
const rateFields = async () =>
  (await within(await factoryRates()).findAllByRole<HTMLInputElement>("textbox")).map((field) => [
    field.closest("label")?.textContent,
    field.value,
  ]);

/** Auditoria de UI, item 21: "pintura" e "Pintura" são a mesma etapa, e o R$/hora dela é um só. */
test("etapas que só diferem na maiúscula têm um R$/hora só, gravado em todas as grafias", async () => {
  const { api } = spelled(["Pintura", "corte", "pintura"], { Pintura: "20.00" });
  expect(await rateFields()).toEqual([
    ["Corte (R$/hora)", ""],
    ["Pintura (R$/hora)", "20,00"],
  ]);
  await saveRate("Pintura", "25");
  await waitFor(() => expect(api).toHaveBeenCalledWith("costs/stage-rates", "PUT", { pintura: "25", Pintura: "25" }));
});

test("as grafias com R$/hora diferente ficam em campos separados até a pessoa igualar os valores", async () => {
  const { api } = spelled(["Pintura", "pintura"], { Pintura: "20.00", pintura: "30.00" });
  expect(await rateFields()).toEqual([
    ["pintura (R$/hora)", "30,00"],
    ["Pintura (R$/hora)", "20,00"],
  ]);
  await saveRate("pintura", "20");
  await waitFor(() => expect(api).toHaveBeenCalledWith("costs/stage-rates", "PUT", { pintura: "20" }));
  await waitFor(async () => expect(await rateFields()).toEqual([["Pintura (R$/hora)", "20"]]));
});

test("a grafia sem valor não escolhe entre dois valores salvos em outras grafias", async () => {
  spelled(["PINTURA"], { Pintura: "20.00", pintura: "30.00" });
  expect(await rateFields()).toEqual([["PINTURA (R$/hora)", ""]]);
});

test("no custo do produto, as grafias da etapa são uma linha só e a conta recebe todas", async () => {
  const { api } = spelled(["Corte", "corte"], { corte: "20.00" });
  await openProduct();
  expect(screen.getByLabelText<HTMLInputElement>("R$/hora em Corte").value).toBe("20,00");
  await waitFor(() =>
    expect(simulations(api).at(-1).stages).toEqual([
      { name: "Corte", rate: "20.00" },
      { name: "corte", rate: "20.00" },
    ]),
  );
});

/** Auditoria de UI, item 21: sem produto, o bloco fechado divide a linha com Configurar canais; aberto, vai para baixo. */
test("sem produto escolhido, R$/hora das etapas vem logo depois de Configurar canais", async () => {
  fixture();
  const block = checkNotNull((await factoryRates()).closest("details"), "bloco do R$/hora");
  const empty = checkNotNull(block.previousElementSibling, "ficha vazia");
  expect(empty.matches("div:empty")).toBe(true);
  expect(empty.previousElementSibling).toBe(button("Configurar canais"));
  await openProduct();
  expect(block.previousElementSibling?.matches("div:empty")).toBe(false);
});

test("R$/hora das etapas sem leitura tenta de novo e avisa quando não salva", async () => {
  const { unavailable } = fixture(undefined, true, true, ["costs/stages"]);
  await screen.findByText("Não foi possível carregar o R$/hora das etapas.");
  unavailable.clear();
  fireEvent.click(button("Tentar novamente"));
  const form = await screen.findByRole("form", { name: "R$/hora das etapas" });
  unavailable.add("costs/stage-rates");
  fireEvent.change(within(form).getByLabelText("Corte (R$/hora)"), { target: { value: "12" } });
  fireEvent.click(within(form).getByRole("button", { name: "Salvar R$/hora das etapas" }));
  expect((await within(form).findByRole("alert")).textContent).toMatch(/Não foi possível salvar o R\$\/hora/);
});

test("a recusa marca o campo: preço base zero ou acima do teto e nome do canal vazio ou repetido", async () => {
  fixture();
  await openProduct();
  const base = () => screen.getByLabelText("Preço base por unidade (R$)");
  for (const [typed, text] of [
    ["0", "Informe um preço maior que zero."],
    ["99999999999999", "Informe um valor de até R$\u00a01.000.000.000,00."],
  ]) {
    fireEvent.change(base(), { target: { value: typed } });
    click("Salvar preço base");
    expect((await screen.findByRole("alert")).textContent).toBe(text);
    expect(base().getAttribute("aria-invalid")).toBe("true");
    focused("Preço base por unidade (R$)");
  }
  click("Configurar canais");
  await screen.findByRole("button", { name: "Adicionar canal" });
  click("Adicionar canal");
  const name = () => screen.getByLabelText("Nome do canal");
  // Dia na fábrica, A1-31: o nome igual só no acento ("Shópee") é o mesmo canal, como no servidor (`Text.key`).
  for (const [typed, text] of [
    ["   ", "Informe o nome do canal."],
    ["Shopee", "Já existe um canal com esse nome."],
    ["Shópee", "Já existe um canal com esse nome."],
  ]) {
    change("Nome do canal", typed);
    button("Adicionar e habilitar").focus();
    click("Adicionar e habilitar");
    expect(screen.getByRole("alert").textContent).toBe(text);
    focused("Nome do canal");
    expect(name().getAttribute("aria-invalid")).toBe("true");
  }
});
/** Terceiro dia, Q1-04: o nome do canal não é cortado em silêncio aos 70 caracteres, e o vazio dá a frase, não a bolha. */
test("o nome do canal acima de 70 caracteres fica inteiro: a frase diz o limite, o campo fica marcado e nada é enviado", async () => {
  const { api } = fixture();
  await openProduct();
  click("Configurar canais");
  await screen.findByRole("button", { name: "Adicionar canal" });
  click("Adicionar canal");
  const name = () => screen.getByLabelText<HTMLInputElement>("Nome do canal");
  const patches = () => api.mock.calls.filter(([, method]) => method === "PATCH");
  const refusal = "Informe um nome de até 70 caracteres.";
  change("Nome do canal", "x".repeat(130));
  expect(name().value).toHaveLength(130);
  expect(name().getAttribute("maxlength")).toBeNull();
  expect(screen.getByRole("alert").textContent).toBe(refusal);
  expect(name().getAttribute("aria-invalid")).toBe("true");
  click("Adicionar e habilitar");
  expect(patches()).toHaveLength(0);
  change("Nome do canal", "x".repeat(71));
  expect(screen.getByRole("alert").textContent).toBe(refusal);
  change("Nome do canal", "x".repeat(70));
  expect(screen.queryByRole("alert")).toBeNull();
  expect(name().getAttribute("aria-invalid")).toBe("false");
  click("Adicionar e habilitar");
  await waitFor(() => expect(patches()).toHaveLength(1));
});
test("o nome do canal vazio dá a frase da tela, sem a bolha do navegador", async () => {
  const { api } = fixture();
  await openProduct();
  click("Configurar canais");
  await screen.findByRole("button", { name: "Adicionar canal" });
  click("Adicionar canal");
  const name = screen.getByLabelText<HTMLInputElement>("Nome do canal");
  // Sem o `required` do navegador o campo vazio é válido para ele, e quem recusa é a tela.
  expect(name.validity.valid).toBe(true);
  click("Adicionar e habilitar");
  expect(screen.getByRole("alert").textContent).toBe("Informe o nome do canal.");
  expect(name.getAttribute("aria-invalid")).toBe("true");
  expect(api).not.toHaveBeenCalledWith(expect.stringMatching(/^costs\/channels\//), "PATCH", expect.anything());
});
/** Terceiro dia, Q1-05: o campo do canal mantém o "-" digitado e recusa o negativo com a frase, sem a bolha do navegador. */
test("a taxa negativa no canal mostra o sinal digitado e recusa com a frase, marcando o campo e sem enviar", async () => {
  const { api } = fixture();
  await openProduct();
  click("Configurar canais");
  fireEvent.click(await screen.findByRole("button", { name: "Taxas de Shopee" }));
  const form = screen.getByRole("form", { name: "Editar Taxas e imposto" });
  const commission = () => screen.getByLabelText<HTMLInputElement>("Comissão (%)", { exact: true });
  const patches = () => api.mock.calls.filter(([, method]) => method === "PATCH");
  change("Comissão (%)", "-5");
  expect(commission().value).toBe("-5");
  send(form);
  expect((await within(form).findByRole("alert")).textContent).toBe("Informe um percentual sem o sinal de menos.");
  expect(commission().getAttribute("aria-invalid")).toBe("true");
  expect(patches()).toHaveLength(0);
  change("Comissão (%)", "5");
  expect(within(form).queryByRole("alert")).toBeNull();
  expect(commission().getAttribute("aria-invalid")).toBe("false");
  // O clique no botão passa pela validação do navegador: o `pattern` do campo não barra o "-" com bolha.
  change("Taxa fixa (R$)", "-1");
  click("Salvar");
  expect((await within(form).findByRole("alert")).textContent).toBe("Informe um valor sem o sinal de menos.");
  expect(screen.getByLabelText("Taxa fixa (R$)", { exact: true }).getAttribute("aria-invalid")).toBe("true");
  expect(patches()).toHaveLength(0);
});
test("o nome que o servidor recusa por repetido (outro canal gravado agora) diz o motivo e marca o campo", async () => {
  const { api } = fixture();
  await openProduct();
  click("Configurar canais");
  await screen.findByRole("button", { name: "Adicionar canal" });
  click("Adicionar canal");
  api.mockRejectedValueOnce(new ApiError(409, "Nome de canal já cadastrado"));
  change("Nome do canal", "Feira");
  click("Adicionar e habilitar");
  expect((await screen.findByRole("alert")).textContent).toBe("Já existe um canal com esse nome.");
  expect(screen.getByLabelText("Nome do canal").getAttribute("aria-invalid")).toBe("true");
});
test("corrigido o preço base, a recusa e a marca do campo saem antes de salvar de novo", async () => {
  fixture();
  await openProduct();
  const base = () => screen.getByLabelText("Preço base por unidade (R$)");
  fireEvent.change(base(), { target: { value: "0" } });
  click("Salvar preço base");
  await screen.findByText("Informe um preço maior que zero.");
  fireEvent.change(base(), { target: { value: "49,90" } });
  expect(screen.queryByText("Informe um preço maior que zero.")).toBeNull();
  expect(base().getAttribute("aria-invalid")).toBe("false");
});
test("o preço base salvo no custo volta preenchido, avisa o resultado e pode ser apagado", async () => {
  const { api } = fixture();
  await openProduct();
  const field = (await screen.findByLabelText("Preço base por unidade (R$)")) as HTMLInputElement;
  fireEvent.change(field, { target: { value: "0" } });
  click("Salvar preço base");
  expect((await screen.findByRole("alert")).textContent).toMatch(/maior que zero/);
  fireEvent.change(field, { target: { value: "0.01" } });
  click("Salvar preço base");
  expect((await screen.findByRole("alert")).textContent).toBe("Preço recusado");
  fireEvent.change(field, { target: { value: "35.9" } });
  click("Salvar preço base");
  expect(await screen.findByText("Preço base salvo.")).toBeTruthy();
  expect(api).toHaveBeenCalledWith("costs/products/p/base-price", "PUT", { price: 3590 });
  const reloaded = (await screen.findByLabelText("Preço base por unidade (R$)")) as HTMLInputElement;
  expect(reloaded.value).toBe("35,90");
  fireEvent.change(reloaded, { target: { value: "" } });
  click("Salvar preço base");
  expect(await screen.findByText("Preço base removido.")).toBeTruthy();
  expect(api).toHaveBeenCalledWith("costs/products/p/base-price", "PUT", { price: null });
});
