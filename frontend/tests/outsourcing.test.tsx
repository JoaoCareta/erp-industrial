import React from "react";
import { act, cleanup, fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { OutsourcingPage } from "../packages/outsourcing/src";
import { ApiError } from "../packages/shared/src/api/http";
import { renderWithPlant } from "./support/renderWithPlant";
import { withoutPartners } from "./support/withoutPartners";
import { DEFAULT_TIME_ZONE, formatDate, todayIn } from "../packages/shared/src/format/dates";

const lot = {
  id: "lot",
  number: 2,
  lotNumber: 1,
  piece: "Montagem",
  partner: "Montadora",
  date: "2026-12-02",
  quantity: 3,
  unitPrice: null,
  contractUnit: "kit",
  delivered: 1,
  pending: 2,
  withPartner: 1,
  releaseOnCompletion: false,
  releasedOn: null,
  serviceOnReturned: null,
  deliveries: [{ id: "d", date: "2026-12-03", returned: 1, lost: 1, note: "Quebra" }],
  supplements: [{ id: "s", date: "2026-12-04", quantity: 1, note: "Reposição" }],
};

test("a busca recusada mostra o motivo do servidor junto do campo, e Terceiros fica de pé", async () => {
  const long = "x".repeat(101);
  const api = vi.fn(async (path: string) => {
    if (path === "outsourcing/summary") return [];
    if (path.startsWith("outsourcing?q=")) throw new ApiError(400, "Busque com até 100 caracteres.");
    return path === "outsourcing" ? { items: [], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage />, { api: withoutPartners(api), actions: ["outsourcing.write"] });
  fireEvent.change(await screen.findByLabelText("Pesquisar OS, peça ou terceiro"), { target: { value: long } });
  expect((await screen.findByRole("alert")).textContent).toBe("Busque com até 100 caracteres.");
  expect(screen.getByLabelText<HTMLInputElement>("Pesquisar OS, peça ou terceiro").value).toBe(long);
  // Dia na fábrica, R1-11: a busca recusada fica marcada, como em Compras.
  expect(screen.getByLabelText("Pesquisar OS, peça ou terceiro").getAttribute("aria-invalid")).toBe("true");
  expect(screen.getByRole("heading", { name: "Serviços de terceiros" })).toBeTruthy();
  expect(screen.getByText("Nova remessa")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
  // Só o motivo: a busca recusada não rodou, então não diz que nenhum lote foi encontrado.
  expect(screen.queryByText("Nenhum lote encontrado.")).toBeNull();
});

test("a remessa recusada depois de uma gravada tira a confirmação anterior: só fica a mensagem da última ação", async () => {
  let sent = 0;
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") {
      sent += 1;
      if (sent > 1) throw new ApiError(409, "Confira a remessa, a data e a quantidade pendente");
      return {};
    }
    if (path === "outsourcing/summary") return [];
    if (path === "outsourcing/orders") return [{ id: "os", number: 10, productName: "Vila", pieces: [], kits: true }];
    if (path.startsWith("outsourcing/")) return lot;
    return path.startsWith("outsourcing") ? { items: [], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage />, { api: withoutPartners(api), actions: ["outsourcing.write"] });
  fireEvent.click(await screen.findByText("Nova remessa"));
  const dispatch = () =>
    act(async () => {
      fireEvent.change(screen.getByLabelText("OS e serviço"), { target: { value: "os|kit" } });
      fireEvent.change(screen.getByLabelText("Terceiro", { selector: "input" }), { target: { value: "Montadora" } });
      fireEvent.change(screen.getByLabelText("Data de envio"), { target: { value: "2026-12-10" } });
      fireEvent.change(screen.getByLabelText("Quantidade enviada"), { target: { value: "1" } });
      fireEvent.change(screen.getByLabelText("Valor unitário do serviço"), { target: { value: "4,50" } });
      fireEvent.click(screen.getByRole("button", { name: "Registrar remessa" }));
    });
  await dispatch();
  expect(await screen.findByText("Remessa registrada.")).toBeTruthy();
  await dispatch();
  expect(await screen.findByText(/Confira a remessa, a data e a quantidade pendente/)).toBeTruthy();
  expect(screen.queryByText("Remessa registrada.")).toBeNull();
});

test("o lote de 1 kit diz cada número no singular", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "outsourcing/summary")
      return [{ contractUnit: "kit", lots: 1, planned: 3, delivered: 1, pending: 2, lost: 1 }];
    return path === "outsourcing" ? { items: [lot], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage />, { api: withoutPartners(api), actions: ["outsourcing.write"] });
  expect(await screen.findByText("Registrar retorno ou perda · 1 produto com o terceiro")).toBeTruthy();
  const delivered = screen.getAllByText("Entregue").map((dt) => dt.nextElementSibling?.textContent);
  expect(delivered).toEqual(["1 produto", "1 produto"]);
  expect(screen.getByText("1 produto · 1 perda")).toBeTruthy();
  expect(
    screen
      .getByText(/· Reposição$/)
      .closest("li")
      ?.querySelector("strong")?.textContent,
  ).toBe("1 produto");
});

test("a busca sem resultado diz que nenhum lote foi encontrado, mesmo com um lote aberto", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "outsourcing/summary") return [];
    if (path.startsWith("outsourcing?q=")) return { items: [], next: null };
    if (path === "outsourcing/lot") return lot;
    return path === "outsourcing" ? { items: [lot], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage lotId="lot" />, { api: withoutPartners(api), actions: ["outsourcing.write"] });
  fireEvent.change(await screen.findByLabelText("Pesquisar OS, peça ou terceiro"), { target: { value: "zzz" } });
  const list = screen.getByRole("navigation", { name: "Lotes de terceiros" });
  await vi.waitFor(() => expect(list.textContent).toContain("Nenhum lote encontrado."));
  expect(list.querySelector("button")).toBeNull();
});

test("o retorno antes do envio ou acima do que está com o terceiro é recusado no campo, com a data e o limite", async () => {
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") throw new Error("não envia");
    if (path === "outsourcing/summary") return [];
    return path === "outsourcing" ? { items: [lot], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage />, { api: withoutPartners(api), actions: ["outsourcing.write"] });
  const date = await screen.findByLabelText<HTMLInputElement>("Data do retorno");
  expect(date.min).toBe("2026-12-02");
  const send = (day: string, returned: string, lost: string) =>
    act(async () => {
      fireEvent.change(date, { target: { value: day } });
      fireEvent.change(screen.getByLabelText("Devolvidas"), { target: { value: returned } });
      fireEvent.change(screen.getByLabelText("Perda confirmada"), { target: { value: lost } });
      fireEvent.change(screen.getByLabelText("Observação"), { target: { value: "Conferido" } });
      // O clique passa pela validação do navegador, que barra a data antes do mínimo: a recusa sai da tela (Terceiro dia, T1-11).
      fireEvent.click(screen.getByRole("button", { name: "Registrar retorno ou perda" }));
    });
  await send("2026-12-01", "1", "0");
  expect(screen.getByText("A data do retorno não pode ser anterior à data do envio (02/12/2026).")).toBeTruthy();
  expect(date.getAttribute("aria-invalid")).toBe("true");
  await send("2026-12-05", "1", "1");
  expect(screen.getByText("Devolvidas e perdas passam do que está com o terceiro: até 1 produto.")).toBeTruthy();
  expect(screen.getByLabelText("Devolvidas").getAttribute("aria-invalid")).toBe("true");
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
});

test("a data do retorno vazia ou futura diz o porquê e marca o campo, sem a bolha do navegador", async () => {
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") throw new Error("não envia");
    if (path === "outsourcing/summary") return [];
    return path === "outsourcing" ? { items: [lot], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage />, { api: withoutPartners(api), actions: ["outsourcing.write"] });
  const date = await screen.findByLabelText<HTMLInputElement>("Data do retorno");
  fireEvent.change(screen.getByLabelText("Devolvidas"), { target: { value: "1" } });
  fireEvent.change(screen.getByLabelText("Perda confirmada"), { target: { value: "0" } });
  fireEvent.change(screen.getByLabelText("Observação"), { target: { value: "Conferido" } });
  const attempt = async (value: string, text: string) => {
    await act(async () => {
      fireEvent.change(date, { target: { value } });
      // O clique passa pela validação do navegador, que barra a data vazia ou fora da faixa: a recusa sai da tela (Terceiro dia, Q1-08).
      fireEvent.click(screen.getByRole("button", { name: "Registrar retorno ou perda" }));
    });
    expect(screen.getByText(text)).toBeTruthy();
    expect(date.getAttribute("aria-invalid")).toBe("true");
  };
  await attempt("", "Data do retorno: informe uma data.");
  await attempt("2099-01-01", "Data do retorno: informe uma data até " + formatDate(todayIn(DEFAULT_TIME_ZONE)) + ".");
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
});

test("o complemento acima das perdas a repor diz o limite e marca o campo, sem a bolha do navegador", async () => {
  const open = { ...lot, releaseOnCompletion: true, pending: 2, withPartner: 1 };
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") throw new Error("não envia");
    if (path === "outsourcing/summary") return [];
    if (path === "outsourcing/orders") return [];
    if (path.startsWith("outsourcing/")) return open;
    return path === "outsourcing" ? { items: [open], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage lotId="lot" />, { api: withoutPartners(api), actions: ["outsourcing.write"] });
  const quantity = await screen.findByLabelText("Quantidade de reposição");
  await act(async () => {
    fireEvent.change(screen.getByLabelText("Data do complemento"), { target: { value: "2026-12-05" } });
    fireEvent.change(quantity, { target: { value: "2" } });
    fireEvent.change(screen.getByLabelText("Motivo do complemento"), { target: { value: "Quebra" } });
    fireEvent.click(screen.getByRole("button", { name: "Registrar complemento", hidden: true }));
  });
  expect(screen.getByText("O complemento passa das perdas a repor: até 1 produto.")).toBeTruthy();
  expect(quantity.getAttribute("aria-invalid")).toBe("true");
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
});

test("cada registro deixa uma confirmação só: a remessa não repete a do formulário e o complemento tira a do retorno", async () => {
  const open = {
    ...lot,
    contractUnit: "piece",
    releaseOnCompletion: true,
    withPartner: 2,
    pending: 3,
    supplements: [],
  };
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") return {};
    if (path === "outsourcing/summary") return [];
    if (path === "outsourcing/orders") return [{ id: "os", number: 10, productName: "Vila", pieces: [], kits: true }];
    if (path.startsWith("outsourcing/")) return open;
    return path === "outsourcing" ? { items: [open], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage lotId="lot" />, { api: withoutPartners(api), actions: ["outsourcing.write"] });
  const fill = (values: Record<string, string>) => {
    for (const [label, value] of Object.entries(values))
      fireEvent.change(screen.getByLabelText(label), { target: { value } });
  };
  fireEvent.click(await screen.findByText("Nova remessa"));
  await act(async () => {
    fill({ "OS e serviço": "os|kit", "Data de envio": "2026-12-10" });
    fireEvent.change(screen.getByLabelText("Terceiro", { selector: "input" }), { target: { value: "Montadora" } });
    fill({ "Quantidade enviada": "1", "Valor unitário do serviço": "4,50" });
    fireEvent.click(screen.getByRole("button", { name: "Registrar remessa" }));
  });
  expect(await screen.findAllByText("Remessa registrada.")).toHaveLength(1);
  expect(screen.queryByText("Registro confirmado.")).toBeNull();
  await act(async () => {
    fill({ "Data do retorno": "2026-12-05", Devolvidas: "1", "Perda confirmada": "0", Observação: "Parcial" });
    fireEvent.click(screen.getByRole("button", { name: "Registrar retorno ou perda" }));
  });
  expect(await screen.findByText("Retorno do lote 1 registrado.")).toBeTruthy();
  expect(screen.queryByText("Remessa registrada.")).toBeNull();
  fireEvent.click(screen.getByText("Repor perdas do lote 1"));
  await act(async () => {
    fill({ "Data do complemento": "2026-12-06", "Quantidade de reposição": "1", "Motivo do complemento": "Reposição" });
    fireEvent.click(screen.getByRole("button", { name: "Registrar complemento" }));
  });
  expect(await screen.findByText("Complemento do lote 1 registrado.")).toBeTruthy();
  expect(screen.queryByText("Retorno do lote 1 registrado.")).toBeNull();
  expect(screen.queryByText("Registro confirmado.")).toBeNull();
});

/** Terceiro dia, Q1-11: 5 kits a R$ 0,80, 4 voltaram e 1 se perdeu; nada com o terceiro e a reposição não vem. */
const withLoss = {
  ...lot,
  quantity: 5,
  unitPrice: "0.80",
  delivered: 4,
  pending: 1,
  withPartner: 0,
  releaseOnCompletion: true,
  serviceOnReturned: "3.20",
  deliveries: [
    { id: "d1", date: "2026-12-03", returned: 3, lost: 1, note: "Quebra" },
    { id: "d2", date: "2026-12-04", returned: 1, lost: 0, note: "Última" },
  ],
  supplements: [],
};

const closing = (shown: object, writes = true) => {
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") return { ...shown, pending: 0, releasedOn: "2026-12-12" };
    if (path === "outsourcing/summary") return [];
    if (path === "outsourcing/orders") return [];
    if (path.startsWith("outsourcing/")) return shown;
    return path === "outsourcing" ? { items: [shown], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage lotId="lot" />, {
    api: withoutPartners(api),
    actions: writes ? ["outsourcing.write"] : [],
  });
  return api;
};

test("encerrar com a perda: confirma dizendo o valor das devolvidas e envia o encerramento do lote", async () => {
  const api = closing(withLoss);
  fireEvent.click(await screen.findByRole("button", { name: "Encerrar com a perda" }));
  expect(screen.getByRole("heading", { name: "Encerrar o lote 1 com a perda?", hidden: true })).toBeTruthy();
  expect(screen.getByText(/O lote será liberado pelo que voltou: 4 produtos · R\$ 3,20\./)).toBeTruthy();
  expect(screen.getByText(/Não voltou 1 produto, e a reposição não virá/)).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Manter lote aberto", hidden: true }));
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
  fireEvent.click(screen.getByRole("button", { name: "Encerrar com a perda" }));
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Confirmar encerramento", hidden: true }));
  });
  expect(api).toHaveBeenCalledWith(expect.stringMatching(/^outsourcing\/lot\/closure\/[0-9a-f-]{36}$/), "PUT");
  expect(await screen.findByText("Lote 1 encerrado com a perda.")).toBeTruthy();
});

test("encerrar com a perda só aparece com a regra valendo e a permissão de escrita", async () => {
  const hidden = [
    { shown: { ...withLoss, withPartner: 1 }, writes: true },
    { shown: { ...withLoss, delivered: 0, deliveries: [], serviceOnReturned: "0.00" }, writes: true },
    { shown: { ...withLoss, releasedOn: "2026-12-12", pending: 0 }, writes: true },
    { shown: { ...withLoss, releaseOnCompletion: false }, writes: true },
    { shown: { ...withLoss, delivered: 5 }, writes: true },
    { shown: withLoss, writes: false },
  ];
  for (const { shown, writes } of hidden) {
    closing(shown, writes);
    expect(await screen.findByText("Detalhe do lote")).toBeTruthy();
    await vi.waitFor(() => expect(screen.getByText("Entregas recebidas")).toBeTruthy());
    expect(screen.queryByRole("button", { name: "Encerrar com a perda" })).toBeNull();
    cleanup();
  }
});

test("encerrar com a perda recusado pelo servidor mostra o motivo, e o lote encerrado diz o valor liberado", async () => {
  const refused = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") throw new ApiError(409, "Lote encerrado");
    if (path === "outsourcing/summary") return [];
    if (path === "outsourcing/orders") return [];
    if (path.startsWith("outsourcing/")) return withLoss;
    return path === "outsourcing" ? { items: [withLoss], next: null } : [];
  });
  renderWithPlant(<OutsourcingPage lotId="lot" />, { api: withoutPartners(refused), actions: ["outsourcing.write"] });
  fireEvent.click(await screen.findByRole("button", { name: "Encerrar com a perda" }));
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Confirmar encerramento", hidden: true }));
  });
  expect(await screen.findByText("Encerramento recusado. Lote encerrado.")).toBeTruthy();
  cleanup();
  closing({ ...withLoss, pending: 0, releasedOn: "2026-12-12" });
  expect(await screen.findByText("Encerrado com a perda: R$ 3,20 liberados em 12/12/2026")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Encerrar com a perda" })).toBeNull();
  expect(screen.queryByText("Repor perdas do lote 1")).toBeNull();
  cleanup();
  // Sem permissão de valores, o lote diz só que o serviço foi liberado.
  closing({ ...withLoss, pending: 0, releasedOn: "2026-12-12", unitPrice: null, serviceOnReturned: null });
  expect(await screen.findByText("Encerrado com a perda: serviço liberado em 12/12/2026")).toBeTruthy();
});
