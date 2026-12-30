import { readdirSync, readFileSync } from "node:fs";
import { resolve } from "node:path";
import { act, fireEvent, render, renderHook, waitFor } from "@testing-library/react";
import { describe, expect, test, vi } from "vitest";
import { actionLabels } from "../packages/access/src/domain/actionLabels";
import { fromSearch, toSearch, useRoute } from "../packages/app/src/navigation";
import { ApiError, apiUrl, createHttpClient, unansweredText } from "../packages/shared/src/api/http";
import { withSignals } from "../packages/shared/src/api/signals";
import { forgetAllCommands, useIdempotentCommand } from "../packages/shared/src/commands/useIdempotentCommand";
import {
  decimalRefusal,
  hasExtraPlaces,
  JsonDecimal,
  parseDecimal,
  parsePositiveDecimal,
  SHEET_QUANTITY_DIGITS,
  SHEET_QUANTITY_REFUSAL,
  TYPED_DECIMALS_REFUSAL,
  typedDecimal,
  typedNumber,
} from "../packages/shared/src/domain/decimal";
import { minutesEach, timeName } from "../packages/shared/src/domain/parameters";
import { isCalculated, priceInUseText, priceSavedText } from "../packages/shared/src/domain/priceInUse";
import { currentWeek, formatTime, isoWeek, todayIn, withinYear } from "../packages/shared/src/format/dates";
import { workedTime } from "../packages/shared/src/format/hours";
import { money, moneyText } from "../packages/shared/src/format/money";
import { displayQuantity, entryCovering, kits } from "../packages/shared/src/format/quantity";
import { useRead } from "../packages/shared/src/reads/useRead";
import { usePagedRead } from "../packages/shared/src/reads/usePagedRead";
import { useLiveRefresh } from "../packages/shared/src/reads/useLiveRefresh";
import { routes, type Route } from "../packages/shared/src/navigation/routes";
import { checkNotNull } from "./support/checkNotNull";
import { quiet } from "../packages/shared/src/ui/forms";
import { keyed } from "../packages/shared/src/ui/keyed";
import { settled } from "./support/settled";

describe("decimal", () => {
  test("aceita vírgula, devolve o texto canônico e respeita 12 inteiros e 2 casas (ADR 0016)", () => {
    expect(parseDecimal(" 1,25 ")).toBe("1.25");
    expect(parseDecimal("999999999999.99")).toBe("999999999999.99");
    for (const bad of ["", "1.", ".5", "-1", "1e3", "1.125", "1000000000000"]) expect(parseDecimal(bad)).toBeNull();
  });
  test("positivo exige um dígito diferente de zero", () => {
    expect(parsePositiveDecimal("0,01")).toBe("0.01");
    expect(parsePositiveDecimal("0.00")).toBeNull();
  });
  test("o número bem formado com mais de 2 casas recebe a mesma recusa do servidor", () => {
    expect(TYPED_DECIMALS_REFUSAL).toBe("Informe no máximo 2 casas decimais.");
    for (const extra of ["0,125", " 1.0001 ", "-0.125"]) expect(hasExtraPlaces(extra)).toBe(true);
    for (const fine of ["0,12", "1", "abc", "1,", "1e-7"]) expect(hasExtraPlaces(fine)).toBe(false);
    expect(decimalRefusal("0,125", "Informe uma quantidade")).toBe(TYPED_DECIMALS_REFUSAL);
    expect(decimalRefusal("abc", "Informe uma quantidade")).toBe("Informe uma quantidade");
  });
  test("o valor salvo ou calculado com mais casas abre no campo arredondado meio para cima", () => {
    const cases = [
      ["0.125", "0.13"],
      ["0.124", "0.12"],
      ["0.083333", "0.08"],
      ["0.995", "1"],
      ["10.004", "10"],
      ["0.001", "0"],
      ["-0.125", "-0.13"],
      ["1.5", "1.5"],
      ["7", "7"],
    ];
    for (const [saved, field] of cases) expect(typedDecimal(saved)).toBe(field);
    expect(typedNumber(0.666667)).toBe(0.67);
    expect(typedNumber(undefined)).toBeUndefined();
  });
  /** ADR 0018: 1 GL de tinta rende 270 placas, 0,0037 GL por placa; a quinta casa tem a recusa do servidor. */
  test("a quantidade de matéria-prima da ficha aceita quatro casas e recusa a quinta", () => {
    expect(SHEET_QUANTITY_DIGITS).toBe(4);
    expect(SHEET_QUANTITY_REFUSAL).toBe("Informe no máximo 4 casas decimais.");
    expect(parsePositiveDecimal("0,0037", SHEET_QUANTITY_DIGITS)).toBe("0.0037");
    expect(parsePositiveDecimal("0,00375", SHEET_QUANTITY_DIGITS)).toBeNull();
    expect(parsePositiveDecimal("0,0037")).toBeNull();
    expect(hasExtraPlaces("0,0037", SHEET_QUANTITY_DIGITS)).toBe(false);
    expect(decimalRefusal("0,00375", "Informe uma quantidade", SHEET_QUANTITY_DIGITS)).toBe(SHEET_QUANTITY_REFUSAL);
    expect(decimalRefusal("0,0037", "Informe uma quantidade")).toBe(TYPED_DECIMALS_REFUSAL);
    expect(typedDecimal(String(1 / 270), SHEET_QUANTITY_DIGITS)).toBe("0.0037");
    expect(typedDecimal("0.083333", SHEET_QUANTITY_DIGITS)).toBe("0.0833");
    expect(typedDecimal("0.12500", SHEET_QUANTITY_DIGITS)).toBe("0.125");
    expect(typedDecimal("0.99995", SHEET_QUANTITY_DIGITS)).toBe("1");
    expect(typedNumber(0.00375, SHEET_QUANTITY_DIGITS)).toBe(0.0038);
    expect(new JsonDecimal("0.0037").text).toBe("0.0037");
    expect(() => new JsonDecimal("0.00375")).toThrow("Decimal inválido: 0.00375");
    expect(moneyText("0.00375", SHEET_QUANTITY_DIGITS)).toBe("0,0037");
    expect(moneyText("0.00375")).toBe("0,00");
  });
});

/** Terceiro dia, Q1-05: o "-" só é mantido onde o campo pede (o canal, que recusa o negativo com frase); o padrão o corta. */
test("o texto em reais corta o sinal de menos, a não ser que o campo peça para mantê-lo na frente", () => {
  expect(moneyText("-5")).toBe("5");
  expect(moneyText("-5", 2, true)).toBe("-5");
  expect(moneyText("  -0,5", 2, true)).toBe("-0,5");
  expect(moneyText("5-", 2, true)).toBe("5");
  expect(moneyText("-", 2, true)).toBe("-");
  expect(moneyText("-1.234", 2, true)).toBe("-1,23");
  // A segunda vírgula sai, e os dígitos seguem.
  expect(moneyText("1,2,3")).toBe("1,23");
});

describe("preço em uso", () => {
  test("mostra reais por unidade e a origem: a compra, na data dela, ou o digitado, no dia em que foi digitado", () => {
    const price = { unitPrice: "1234.5", source: "purchase", date: "2026-12-05" } as const;
    expect(priceInUseText(price, "PL")).toBe("R$\u00a01.234,50 por PL · compra de 05/12/2026");
    expect(priceInUseText({ ...price, source: "typed", date: "2026-12-07" }, "KG")).toBe(
      "R$\u00a01.234,50 por KG · digitado em 07/12/2026",
    );
  });
  test("o produto intermediário com ficha publicada não tem preço em Compras: o custo é calculado pela ficha", () => {
    const calculated = { unitPrice: null, source: "calculated", date: null } as const;
    expect(priceInUseText(calculated, "PL")).toBe("custo calculado pela ficha publicada do produto intermediário");
    expect(isCalculated(calculated)).toBe(true);
    expect(isCalculated({ unitPrice: "1.00", source: "typed", date: "2026-12-07" })).toBe(false);
    expect(isCalculated(null)).toBe(false);
  });
  test("sem compra nem preço digitado, diz que não há preço", () => {
    expect(priceInUseText(null, "PL")).toBe("sem preço");
    expect(priceInUseText(undefined, "PL")).toBe("sem preço");
  });
  test("ao salvar, diz quando a compra continua valendo no lugar do preço digitado", () => {
    expect(priceSavedText({ unitPrice: "11.00", source: "typed", date: "2026-12-08" })).toBe("Preço salvo.");
    expect(priceSavedText({ unitPrice: "13.00", source: "purchase", date: "2026-12-07" })).toBe(
      "Preço salvo, mas a compra de 07/12/2026 continua valendo.",
    );
  });
});

describe("datas no fuso da fábrica", () => {
  const lateNight = new Date("2026-11-29T02:30:00Z");
  test("o dia civil depende do fuso, não do navegador", () => {
    expect(todayIn("America/Sao_Paulo", lateNight)).toBe("2026-11-28");
    expect(todayIn("Asia/Tokyo", lateNight)).toBe("2026-11-29");
  });
  /** Início e fim da tarefa: "Em andamento desde 08:12"; o início de outro dia leva o dia junto. */
  test("a hora sai no fuso da fábrica, com o dia e o mês quando pedido", () => {
    expect(formatTime("2026-12-17T11:12:00Z", "America/Sao_Paulo")).toBe("08:12");
    expect(formatTime(lateNight.toISOString(), "Asia/Tokyo")).toBe("11:30");
    expect(formatTime("2026-12-16T19:10:00Z", "America/Sao_Paulo", true)).toBe("16/12, 16:10");
  });
  test("a semana vai do domingo até hoje no calendário da unidade", () => {
    expect(currentWeek("America/Sao_Paulo", lateNight)).toEqual({ from: "2026-11-22", until: "2026-11-28" });
    expect(currentWeek("Asia/Tokyo", lateNight)).toEqual({ from: "2026-11-29", until: "2026-11-29" });
  });
  test("semana ISO pertence ao ano da quinta-feira", () => {
    expect(isoWeek("2021-01-03")).toBe("53/2020");
    expect(isoWeek("2024-12-30")).toBe("1/2025");
    expect(isoWeek("2026-11-27")).toBe("48/2026");
  });
  test("período de consulta vai até 1 ano", () => {
    expect([withinYear("2025-03-10", "2026-03-10"), withinYear("2025-03-10", "2026-03-11")]).toEqual([true, false]);
    expect([withinYear("2024-02-29", "2025-02-28"), withinYear("2024-02-29", "2025-03-01")]).toEqual([true, false]);
  });
});

/**
 * A tela proibida que a estação troca pela primeira liberada: o efeito que redireciona pode rodar depois de um clique no
 * menu; aí a tela clicada fica, e o endereço também.
 */
test("o redirecionamento atrasado não desfaz a tela que o menu abriu", () => {
  const view = renderHook(() => useRoute());
  const team: Route = { page: "team" };
  act(() => view.result.current.navigate({ page: "orders" }));
  act(() => view.result.current.replace(team, { page: "kanban" }));
  expect(view.result.current.route).toEqual({ page: "orders" });
  expect(window.location.search).toBe("?page=orders");
  act(() => view.result.current.replace({ page: "orders" }, { page: "kanban" }));
  expect(view.result.current.route).toEqual({ page: "kanban", orderId: undefined, stage: undefined });
  expect(window.location.search).toBe("?page=kanban");
});

test("dinheiro preserva centavos além do inteiro seguro", () => {
  expect(money("12.5")).toBe("R$\u00a012,50");
  expect(money("-0.05")).toBe("-R$\u00a00,05");
  expect(money("90071992547409.99")).toBe("R$\u00a090.071.992.547.409,99");
});

/** A entrada que cobre a falta soma antes o negativo do livre, em milionésimos, e arredonda para cima. */
test("a entrada que cobre a falta soma o estoque negativo", () => {
  expect(entryCovering("2", "-2")).toBe(4);
  expect(entryCovering("3.5", "6")).toBe(4);
  expect(entryCovering("0.7", "-0.3")).toBe(1);
  expect(entryCovering("10")).toBe(10);
  expect(entryCovering("0.000001", "-1.999999")).toBe(2);
});

/** Terceiro dia, T2-04: os kits com separador de milhar, como o resto do sistema mostra os números. */
test("os kits aparecem com separador de milhar", () => {
  expect(kits(1)).toBe("1 unidade");
  expect(kits(20)).toBe("20 unidades");
  expect(kits(1000000)).toBe("1.000.000 unidades");
});

describe("rotas na URL", () => {
  const samples: Route[] = [
    { page: "planning", productId: "vila", version: 2 },
    { page: "sales", saleId: "s", dispatchId: "d" },
    { page: "kanban", stage: "#finished" },
    { page: "order", orderId: "os/1" },
    { page: "stock", materialId: "mdf" },
    { page: "access", tab: "teams" },
    routes.engineeringSheet("bundle", "ninja"),
    { page: "newOrder", productId: "pintada", quantity: 4 },
  ];
  test.each(samples)("ida e volta de %o", (route) => {
    expect(fromSearch(toSearch(route))).toMatchObject(route);
  });
  test("parâmetros inválidos caem na página-base", () => {
    expect(fromSearch("?page=planning&productId=vila&version=0")).toEqual({ page: "planning" });
    expect(fromSearch("?page=order")).toEqual({ page: "orders" });
    expect(fromSearch("?page=access&tab=outra")).toEqual({ page: "access" });
    expect(fromSearch("?page=engineering&sheet=outra&itemId=ninja")).toEqual({ page: "engineering" });
    expect(fromSearch("?page=newOrder&productId=pintada&quantity=0")).toEqual({ page: "newOrder" });
    expect(fromSearch("?page=newOrder&quantity=4")).toEqual({ page: "newOrder" });
    expect(fromSearch("?page=toString")).toEqual({ page: "dashboard" });
    expect(fromSearch("")).toEqual({ page: "dashboard" });
  });
});

describe("comando idempotente", () => {
  const parse = (raw: unknown) => (typeof raw === "string" ? raw : null);
  test("resposta perdida mantém a intenção; recusa a descarta; clique duplo envia uma vez", async () => {
    const { result, rerender } = renderHook(() => useIdempotentCommand("key", parse));
    let outcome = await act(() => result.current.submit("a", () => Promise.reject(Error("rede"))));
    expect(outcome.status).toBe("unconfirmed");
    expect(result.current.pending).toBe("a");
    rerender();
    expect(renderHook(() => useIdempotentCommand("key", parse)).result.current.pending).toBe("a");
    outcome = await act(() =>
      result.current.submit("a", () => Promise.reject(new ApiError(409, "Saldo insuficiente."))),
    );
    expect(outcome).toMatchObject({ status: "refused", error: { serverMessage: "Saldo insuficiente." } });
    expect(sessionStorage.getItem("key")).toBeNull();
    let calls = 0;
    const slow = () => new Promise((done) => setTimeout(() => done(++calls), 5));
    const both = await act(() => Promise.all([result.current.submit("b", slow), result.current.submit("b", slow)]));
    expect(both.map((o) => o.status)).toEqual(["confirmed", "busy"]);
    expect(calls).toBe(1);
    expect(result.current.pending).toBeNull();
  });
  test("sair apaga os comandos guardados e preserva o resto da aba", () => {
    sessionStorage.setItem('erp.command.["a"]', "1");
    sessionStorage.setItem('erp.command.["b"]', "2");
    // O envio sem resposta de um formulário comum: preço, fornecedor e quantidade.
    sessionStorage.setItem('erp.entry.["c"]', "4");
    sessionStorage.setItem("outra", "3");
    forgetAllCommands();
    expect(Object.keys(sessionStorage)).toEqual(["outra"]);
    sessionStorage.clear();
  });
  /** Armazenamento cheio: sem a chave guardada nada é enviado, e o formulário continua utilizável. */
  test("sem espaço para guardar a chave, nada é enviado, a tela diz por quê e a trava se solta", async () => {
    const { result } = renderHook(() => useIdempotentCommand("full", parse));
    const send = vi.fn().mockResolvedValue("ok");
    const full = vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new DOMException("cheio", "QuotaExceededError");
    });
    const outcome = await act(() => result.current.submit("a", send).catch((error: unknown) => error));
    expect(outcome).toMatchObject({
      status: "refused",
      error: { serverMessage: "Nada foi enviado: o navegador está sem espaço. Feche a aba e abra o sistema de novo." },
    });
    expect(send).not.toHaveBeenCalled();
    expect(result.current).toMatchObject({ pending: null, busy: false });
    full.mockRestore();
    expect(await act(() => result.current.submit("a", send))).toEqual({ status: "confirmed", result: "ok" });
  });
  test("a intenção fica codificada no armazenamento e a gravada sem codificar ainda é lida", async () => {
    const { result } = renderHook(() => useIdempotentCommand("coded", parse));
    await act(() => result.current.submit('<a "b">', () => Promise.reject(Error("rede"))));
    expect(sessionStorage.getItem("coded")).toBe(encodeURIComponent(JSON.stringify('<a "b">')));
    sessionStorage.setItem("legacy", JSON.stringify("antiga"));
    expect(renderHook(() => useIdempotentCommand("legacy", parse)).result.current.pending).toBe("antiga");
    sessionStorage.clear();
  });
  test("intenção fora do formato não chega ao armazenamento nem ao servidor", async () => {
    const { result } = renderHook(() => useIdempotentCommand("odd", parse));
    const send = vi.fn();
    const outcome = await act(() => result.current.submit(42 as unknown as string, send));
    expect(outcome).toMatchObject({ status: "refused", error: { status: 400 } });
    expect(send).not.toHaveBeenCalled();
    expect(sessionStorage.getItem("odd")).toBeNull();
  });
});

test("toda ação operacional do catálogo do banco tem rótulo", () => {
  const dir = resolve(__dirname, "../../platform/access/src/main/resources/db/platform");
  const catalog = readdirSync(dir)
    .map((file) => readFileSync(resolve(dir, file), "utf8"))
    .flatMap((sql) => [...sql.matchAll(/insert into operational_action\(action\) values([^;]*);/gi)])
    .flatMap((match) => [...match[1].matchAll(/'([a-z]+\.[a-z]+)'/g)].map((m) => m[1]));
  expect(catalog).toContain("dashboard.management");
  expect(catalog.filter((action) => !actionLabels[action])).toEqual([]);
});

test("refresh mantém o valor na tela até a nova leitura; reload volta a consultar", async () => {
  let answer = "v1";
  let release = () => {};
  const api = <T,>() =>
    new Promise<T>((done) => {
      const value = answer;
      release = () => done(value as T);
    });
  const { result } = renderHook(() => useRead<string>(api, "path"));
  act(() => release());
  await waitFor(() => expect(result.current.value).toBe("v1"));
  answer = "v2";
  act(() => result.current.refresh());
  expect(result.current.value).toBe("v1");
  act(() => release());
  await waitFor(() => expect(result.current.value).toBe("v2"));
  act(() => result.current.reload());
  expect(result.current.value).toBeNull();
});

test("a leitura recusada com o motivo do servidor guarda o motivo; a lista paginada fica de pé, vazia e com o aviso", async () => {
  const refuse = (status: number, message?: string) => () => Promise.reject(new ApiError(status, message));
  const filter = renderHook(() => useRead<string>(refuse(400, "Busque com até 100 caracteres."), "path"));
  await waitFor(() => expect(filter.result.current.value).toBe("error"));
  expect(filter.result.current.refusal).toBe("Busque com até 100 caracteres.");
  for (const [status, message] of [
    [500, "Falha"],
    [403, "Acesso negado"],
    [400, undefined],
  ] as const) {
    const other = renderHook(() => useRead<string>(refuse(status, message), "path"));
    await waitFor(() => expect(other.result.current.value).toBe("error"));
    expect(other.result.current.refusal).toBeNull();
  }
  const paged = renderHook(() => usePagedRead<string>(refuse(400, "Confira o período."), "list"));
  await waitFor(() => expect(paged.result.current.items).toEqual([]));
  const nav = render(<>{paged.result.current.nav}</>);
  expect(nav.getByRole("alert").textContent).toBe("Confira o período.");
  const failed = renderHook(() => usePagedRead<string>(refuse(503), "list"));
  await waitFor(() => expect(failed.result.current.items).toBe("error"));
});

test("a mensagem do domínio vem só do corpo do contrato; o corpo padrão do servidor usa o texto da tela", async () => {
  const api = createHttpClient({ token: () => Promise.resolve("t"), onAccessLost: () => {} });
  const reply = (status: number, body: unknown) =>
    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(new Response(JSON.stringify(body), { status }));
  reply(409, { error: "Saldo insuficiente." });
  await expect(api("x")).rejects.toMatchObject({ status: 409, message: "Saldo insuficiente." });
  reply(403, { timestamp: "2026-12-02T13:25:09Z", status: 403, error: "Forbidden", path: "/api/me/context" });
  await expect(api("x")).rejects.toMatchObject({ status: 403, message: "Acesso negado.", serverMessage: undefined });
});

/** Achado 6 do manual: a resposta que não chega vira falha depois do limite, e a tela oferece "Tentar novamente". */
test("a leitura sem resposta falha no limite; a gravação e a leitura que a tela largou, não", async () => {
  const limit = new AbortController();
  const timeout = vi.spyOn(AbortSignal, "timeout").mockReturnValue(limit.signal);
  const fetch = vi.spyOn(globalThis, "fetch").mockImplementation(
    (_, init) =>
      new Promise((_resolve, reject) => {
        init?.signal?.addEventListener("abort", () => reject(init.signal?.reason));
      }),
  );
  const api = createHttpClient({ token: () => Promise.resolve("t"), onAccessLost: () => {} });
  const late = api("x");
  const { result } = renderHook(() => useRead(api, "y"));
  await waitFor(() => expect(fetch).toHaveBeenCalledTimes(2));
  expect(timeout).toHaveBeenCalledWith(30_000);
  const refused = expect(late).rejects.toMatchObject({
    status: 503,
    message: "O servidor demorou a responder. Tente novamente.",
  });
  await act(async () => limit.abort(new DOMException("tempo", "TimeoutError")));
  await refused;
  await waitFor(() => expect(result.current.value).toBe("error"));
  // O limite da gravação é só o da espera do login: depois do envio, nenhum.
  timeout.mockReturnValue(new AbortController().signal);
  void api("z", "POST", {});
  await waitFor(() => expect(fetch).toHaveBeenCalledTimes(3));
  expect(fetch.mock.lastCall?.[1]?.signal).toBeUndefined();
  await settled();
});

/** A renovação do login presa ou caída: a leitura falha no limite; a gravação diz que nada foi enviado e guarda a chave. */
test("a espera pelo login tem limite: a leitura falha e a gravação, antes do envio, diz que nada foi enviado", async () => {
  const limits: AbortController[] = [];
  vi.spyOn(AbortSignal, "timeout").mockImplementation(() => {
    limits.push(new AbortController());
    return checkNotNull(limits.at(-1), "limite").signal;
  });
  const fetch = vi.spyOn(globalThis, "fetch");
  const onAccessLost = vi.fn();
  const stuck = createHttpClient({ token: () => new Promise(() => {}), onAccessLost });
  const late = [stuck("x"), stuck("x", "POST", {})];
  const expired = Promise.allSettled(late);
  for (const limit of limits) limit.abort(new DOMException("tempo", "TimeoutError"));
  const [read, write] = (await expired) as PromiseRejectedResult[];
  expect(read.reason).toMatchObject({ status: 503, message: "O servidor demorou a responder. Tente novamente." });
  const unsent = "Sem conexão com o servidor: nada foi enviado agora. Tente de novo.";
  expect(write.reason).toMatchObject({ status: 503, message: unsent });
  const down = createHttpClient({ token: () => Promise.reject(new Error("rede")), onAccessLost });
  await expect(down("x")).rejects.toMatchObject({ status: 503, message: "Sem conexão com o servidor." });
  const { result } = renderHook(() => useIdempotentCommand("unsent", (raw) => raw as string));
  const outcome = await act(() => result.current.submit("a", () => down("x", "POST", {})));
  expect(outcome).toMatchObject({ status: "unconfirmed", error: { message: unsent } });
  expect(unansweredText((outcome as { error: unknown }).error, "Reenvie.")).toBe(unsent);
  expect(unansweredText(new Error("rede"), "Reenvie.")).toBe("Reenvie.");
  expect(result.current.pending).toBe("a");
  expect(onAccessLost).not.toHaveBeenCalled();
  const ended = createHttpClient({ token: () => Promise.reject(new ApiError(401)), onAccessLost });
  await expect(ended("x")).rejects.toMatchObject({ status: 401 });
  expect(onAccessLost).toHaveBeenCalledExactlyOnceWith("x");
  expect(fetch).not.toHaveBeenCalled();
});

test("os sinais juntos param no primeiro que parar e soltam os ouvintes no fim", async () => {
  const [screen, limit] = [new AbortController(), new AbortController()];
  const freed = vi.spyOn(screen.signal, "removeEventListener");
  let seen: AbortSignal | undefined;
  await withSignals([screen.signal, limit.signal], async (signal) => {
    seen = signal;
    expect(signal.aborted).toBe(false);
    limit.abort("limite");
    expect(signal.reason).toBe("limite");
  });
  expect(freed).toHaveBeenCalledOnce();
  await withSignals([limit.signal, undefined], async (signal) => expect(signal.reason).toBe("limite"));
  screen.abort("tela");
  expect(seen?.reason).toBe("limite");
});

test("o pedido nunca sai de /api/ na própria origem", async () => {
  expect(apiUrl("units/a/sales?from=1..2")).toBe("/api/units/a/sales?from=1..2");
  for (const path of ["units/a/../../auth", "../x", "units/%2e%2e/x"]) expect(() => apiUrl(path)).toThrow(ApiError);
  const fetch = vi.spyOn(globalThis, "fetch");
  const api = createHttpClient({ token: () => Promise.resolve("t"), onAccessLost: () => {} });
  await expect(api("../auth")).rejects.toMatchObject({ status: 400 });
  expect(fetch).not.toHaveBeenCalled();
});

describe("formatos e chaves", () => {
  test("quantidade agrupa milhares e corta zeros finais", () => {
    expect(displayQuantity("1234567.500", "PL")).toBe("1.234.567,5 PL");
    expect(displayQuantity("-1234.000", "CX")).toBe("-1.234 CX");
    expect(displayQuantity("123", "kit")).toBe("123 kit");
    expect(displayQuantity("0.0", "kg")).toBe("0 kg");
  });

  test("chave pelo conteúdo numera as repetições", () => {
    expect(keyed(["Corte", "Dobra", "Corte"], (s) => s).map((k) => k.key)).toEqual(["Corte", "Dobra", "Corte\n2"]);
  });
});

/** Revalidação: o campo que a tela recusa (`aria-invalid="true"`) tem a borda de erro em todas as telas, numa regra só. */
test("o campo recusado tem a borda de erro do base.css, sem regra repetida nos contextos", () => {
  const css = (file: string) => readFileSync(resolve(__dirname, "../packages", file), "utf8").replace(/\s+/g, " ");
  expect(css("shared/src/ui/base.css")).toContain(
    ':is(input, select, textarea)[aria-invalid="true"] { border-color: var(--danger); }',
  );
  expect(css("shared/src/ui/base.css")).toContain(".field-refusal {");
  for (const file of ["costs/src/costs.css", "engineering/src/engineering.css"]) {
    expect(css(file)).not.toContain("aria-invalid");
    expect(css(file)).not.toContain(".field-refusal");
  }
});

/** Revalidação R3AN04: o nome longo sem espaço quebra na memória do custo, sem esticar a página no celular. */
test("a memória do custo quebra o nome longo dentro da caixa", () => {
  const css = readFileSync(resolve(__dirname, "../packages/costs/src/costs.css"), "utf8").replace(/\s+/g, " ");
  expect(css).toContain(".cost-columns section, .cost-config, .quote-memory { overflow-wrap: anywhere; }");
});

/** Revalidação (item 7): nenhuma tabela parte palavra; toda tabela da tela rola na própria caixa, sem esticar a página. */
test("toda tabela rola na própria caixa e a célula não parte palavra", () => {
  const packages = resolve(__dirname, "../packages");
  const flat = (file: string) => readFileSync(resolve(packages, file), "utf8").replace(/\s+/g, " ");
  expect(flat("shared/src/ui/base.css")).toContain(
    "td, th { text-align: left; padding: 0.65rem; border-bottom: 1px solid var(--edge); overflow-wrap: normal; }",
  );
  expect(flat("shared/src/ui/base.css")).toContain(
    ".table-scroll { position: relative; max-width: 100%; overflow-x: auto; }",
  );
  const boxes = /table-scroll|industrial-table|shift-table-scroll|ua-history|print-routing|component-table/;
  const tables = readdirSync(packages, { recursive: true, encoding: "utf8" })
    .filter((file) => file.endsWith(".tsx") && !file.includes("node_modules"))
    .filter((file) => flat(file).includes("<table"));
  // A maioria das telas usa a DataTable; as que sobram têm cabeçalho em grupos, linha que abre ou folha impressa.
  expect(tables.length).toBeGreaterThan(5);
  expect(tables.filter((file) => !boxes.test(flat(file)))).toEqual([]);
});

test("o nome do Tempo perde a unidade escrita no cadastro do setor, e só ela", () => {
  expect(timeName("Tempo (min por peça)")).toBe("Tempo");
  expect(timeName("Secagem (minutos) ")).toBe("Secagem");
  expect(timeName("Secagem (forno)")).toBe("Secagem (forno)");
  expect(timeName("(min)")).toBe("(min)");
});

test("os minutos do Tempo valem pelo a cada: vazio, por uma unidade só", () => {
  expect(minutesEach({ minutes: 57, every: 98 })).toBe(57 / 98);
  expect(minutesEach({ minutes: 2.5 })).toBe(2.5);
  expect(minutesEach({ minutes: 2.5, every: null })).toBe(2.5);
  expect(minutesEach({ every: 98 })).toBe(0);
});

/** Terceiro dia, Q2-05 (ADR 0019): com a frase na tela, a bolha do navegador não abre; sem ela, o navegador decide. */
test("quiet cala a bolha do navegador só quando a tela já mostra a frase do campo", () => {
  const field = (refused: boolean) => {
    const { container } = render(<input type="number" max="3" defaultValue="9" onInvalid={quiet(refused)} />);
    return checkNotNull(container.querySelector("input"), "campo");
  };
  const shown = field(true);
  expect(fireEvent(shown, new Event("invalid", { cancelable: true }))).toBe(false);
  expect(document.activeElement).toBe(shown);
  const silent = field(false);
  expect(fireEvent(silent, new Event("invalid", { cancelable: true }))).toBe(true);
});

test("o tempo trabalhado: o zero é 0 min; o resto segue o displayHours", () => {
  expect(workedTime(0)).toBe("0 min");
  expect(workedTime(45)).toBe("45 min");
  expect(workedTime(85)).toBe("1 h 25");
});

test("voltar à aba dispara o foco e a visibilidade, e relê uma vez só", () => {
  const view = renderHook(() => useLiveRefresh());
  act(() => {
    document.dispatchEvent(new Event("visibilitychange"));
    window.dispatchEvent(new Event("focus"));
  });
  expect(view.result.current.revision).toBe(1);
  act(() => {
    window.dispatchEvent(new Event("focus"));
  });
  expect(view.result.current.revision).toBe(2);
  view.unmount();
});
