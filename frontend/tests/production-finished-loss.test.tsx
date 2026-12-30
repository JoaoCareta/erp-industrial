import React from "react";
import { act, cleanup, fireEvent, screen, within } from "@testing-library/react";
import { afterEach, expect, test } from "vitest";
import { ApiError } from "../packages/shared/src/api/http";
import { FinishedKitReceipt } from "../packages/production/src/components/FinishedKitReceipt";
import { parseReceipt } from "../packages/production/src/domain/intents";
import { receiptTotals } from "./support/production";
import { renderWithPlant } from "./support/renderWithPlant";

afterEach(() => {
  cleanup();
  sessionStorage.clear();
});

type Balance = Record<string, unknown>;

/** A OS com o roteiro do produto: 9 conferidas e 1 unidade que terminou o roteiro sem conferência (A1). */
const open: Balance = receiptTotals({ received: 9, remaining: 1, stock: 9, finishedLossAllowed: true });
const afterLoss: Balance = { ...open, remaining: 0, checkable: 0, finishedLost: 1 };

/** A conferência com o servidor de mentira: [reply] responde o PUT, e os corpos enviados ficam em [sent]. */
function receipt(
  balance: Balance,
  reply: (body: unknown) => unknown,
  props: { bundle?: boolean; closed?: boolean } = {},
) {
  const sent: unknown[] = [];
  const api = async (_path: string, method?: string, body?: unknown) => {
    if (method !== "PUT") return balance;
    sent.push(body);
    return reply(body);
  };
  renderWithPlant(<FinishedKitReceipt orderId="o-7" canReceive {...props} />, { api, actions: ["production.receive"] });
  return sent;
}

const row = async (label: string) =>
  (await screen.findByText(label, { selector: "dt" })).nextElementSibling?.textContent;

async function type(label: string, value: string) {
  await act(async () => {
    fireEvent.change(screen.getByLabelText(label), { target: { value } });
  });
}

async function press(name: string) {
  const button = await screen.findByRole("button", { name });
  await act(async () => {
    fireEvent.click(button);
  });
}

/**
 * A1, opção 2: na OS com o roteiro do produto, a conferência aponta as unidades perdidas depois dele. Só a perda (0 conferidas)
 * entra, "Por conferir" zera e a linha "Perdidas depois do roteiro" aparece; na OS de kit, os produtos voltam ao estoque.
 */
test("a conferência aponta a perda depois do roteiro e os totais mostram a linha dela", async () => {
  const sent = receipt(open, () => afterLoss, { bundle: true });
  await press("Conferir produtos");
  expect(screen.getByLabelText("Unidades conferidas").getAttribute("min")).toBe("0");
  expect(screen.getByLabelText("Unidades perdidas").getAttribute("max")).toBe("1");
  expect(screen.queryByText("Perdidas depois do roteiro")).toBeNull();
  await type("Unidades conferidas", "0");
  await type("Unidades perdidas", "1");
  await press("Confirmar entrada");
  expect(
    await screen.findByText("Perda apontada de 1 unidade. Os produtos dela voltaram ao estoque de acabados."),
  ).toBeTruthy();
  expect(sent).toEqual([{ quantity: 0, lost: 1 }]);
  expect(await row("Por conferir")).toBe("0");
  expect(await row("Perdidas depois do roteiro")).toBe("1");
  const bar = screen.getByRole("progressbar", { name: "Unidades conferidas no lote" });
  expect([bar.getAttribute("value"), bar.getAttribute("max")]).toEqual(["9", "10"]);
}, 10_000);

/** A1: conferidas e perdidas na mesma chave dizem as duas partes; na OS comum, sem a frase dos produtos do kit. */
test("a conferência com conferidas e perdidas diz as duas partes", async () => {
  const two = { ...open, received: 7, remaining: 3, checkable: 3 };
  const sent = receipt(two, () => ({ ...two, received: 9, remaining: 0, checkable: 0, finishedLost: 1 }));
  await press("Conferir produtos");
  await type("Unidades conferidas", "2");
  await type("Unidades perdidas", "1");
  await press("Confirmar entrada");
  expect(await screen.findByText("Entrada confirmada: 2 conferidas · 1 perdida.")).toBeTruthy();
  expect(sent).toEqual([{ quantity: 2, lost: 1 }]);
});

/** A1: conferidas e perdidas cabem juntas no "Por conferir"; a soma acima dele, ou zero, diz a frase e não envia. */
test("conferidas e perdidas cabem juntas no Por conferir", async () => {
  const sent = receipt({ ...open, remaining: 2, checkable: 2 }, () => afterLoss);
  await press("Conferir produtos");
  await type("Unidades conferidas", "2");
  await type("Unidades perdidas", "1");
  const alert = await screen.findByRole("alert");
  expect(alert.textContent).toBe("A conferência cabe até 2 unidades: é o que está em «Por conferir».");
  expect(screen.getByLabelText("Unidades perdidas").getAttribute("aria-invalid")).toBe("true");
  await press("Confirmar entrada");
  await type("Unidades conferidas", "0");
  await type("Unidades perdidas", "0");
  expect((await screen.findByRole("alert")).textContent).toBe("Informe ao menos 1 unidade, conferida ou perdida.");
  await press("Confirmar entrada");
  await type("Unidades perdidas", "1.5");
  expect((await screen.findByRole("alert")).textContent).toBe("Informe um número inteiro de 0 a 2 unidades.");
  expect(sent).toEqual([]);
});

/** A1, validação: as conferidas em branco valem 0 com a perda, e o envio sem nada diz a frase da tela, sem a bolha do navegador. */
test("as conferidas em branco valem zero e o envio vazio diz a frase da tela", async () => {
  const sent = receipt(open, () => afterLoss);
  await press("Conferir produtos");
  expect(screen.getByLabelText("Unidades conferidas").hasAttribute("required")).toBe(false);
  await press("Confirmar entrada");
  expect((await screen.findByRole("alert")).textContent).toBe("Informe ao menos 1 unidade, conferida ou perdida.");
  await type("Unidades perdidas", "1");
  await press("Confirmar entrada");
  expect(await screen.findByText("Perda apontada de 1 unidade.")).toBeTruthy();
  expect(sent).toEqual([{ quantity: 0, lost: 1 }]);
});

/** A1: a perda sem resposta fica pendente com os dois números, e o reenvio repete o mesmo corpo. */
test("a perda sem resposta reenvia as conferidas e as perdidas", async () => {
  let calls = 0;
  const sent = receipt(open, () => {
    if (++calls === 1) throw new Error("offline");
    return afterLoss;
  });
  await press("Conferir produtos");
  await type("Unidades conferidas", "0");
  await type("Unidades perdidas", "1");
  await press("Confirmar entrada");
  await screen.findByText("Reenvie a mesma conferência para confirmar a entrada.");
  const fields = ["Unidades conferidas", "Unidades perdidas"].map((label) => screen.getByLabelText(label));
  expect(fields.map((f) => [(f as HTMLInputElement).value, (f as HTMLInputElement).disabled])).toEqual([
    ["0", true],
    ["1", true],
  ]);
  await press("Reenviar conferência");
  expect(await screen.findByText("Perda apontada de 1 unidade.")).toBeTruthy();
  expect(sent).toEqual([
    { quantity: 0, lost: 1 },
    { quantity: 0, lost: 1 },
  ]);
});

/** A1: a recusa da perda diz a frase do servidor. */
test("a perda recusada diz a frase do servidor", async () => {
  const phrase = "A perda passa do que terminou o roteiro sem conferência: ela tem 1 unidade para conferir.";
  receipt(open, () => {
    throw new ApiError(409, phrase);
  });
  await press("Conferir produtos");
  await type("Unidades conferidas", "0");
  await type("Unidades perdidas", "1");
  await press("Confirmar entrada");
  expect(await screen.findByText("Perda recusada. " + phrase)).toBeTruthy();
});

/** A1, decisão 1: sem o roteiro do produto, o formulário fica como era, sem "Unidades perdidas". */
test("sem o roteiro do produto a conferência não tem o campo da perda", async () => {
  receipt({ ...open, finishedLossAllowed: false }, () => open);
  await press("Conferir produtos");
  expect(screen.queryByLabelText("Unidades perdidas")).toBeNull();
  expect(screen.getByLabelText("Unidades conferidas").getAttribute("min")).toBe("1");
});

/** A1, decisão 8: a OS encerrada separa a perda depois do roteiro do produzido e não recebido. */
test("a OS encerrada separa a perda depois do roteiro do produzido e não recebido", async () => {
  receipt({ ...afterLoss, received: 8, produced: 10, finishedLost: 1, remaining: 0 }, () => open, { closed: true });
  const panel = await screen.findByRole("region", { name: "Conferência de acabados" });
  expect((await within(panel).findByText("Produzidas e não recebidas")).nextElementSibling?.textContent).toBe("1");
  expect(within(panel).getByText("Perdidas depois do roteiro").nextElementSibling?.textContent).toBe("1");
  expect(within(panel).getByText("Unidades não produzidas").nextElementSibling?.textContent).toBe("0");
});

/** Achado 8 do manual: a unidade perdida no terceiro aparece no resumo, com a OS aberta ou encerrada. */
test.each([false, true])("o resumo da OS mostra a unidade perdida no terceiro (encerrada: %s)", async (closed) => {
  const totals = { ...open, received: 2, produced: 2, remaining: 0, checkable: 0, partnerLost: 1 };
  receipt(totals, () => open, { closed });
  const panel = await screen.findByRole("region", { name: "Conferência de acabados" });
  expect((await within(panel).findByText("Perdidas no terceiro")).nextElementSibling?.textContent).toBe("1");
  expect(within(panel).getByLabelText<HTMLProgressElement>("Unidades conferidas no lote").max).toBe(2);
  if (closed) expect(within(panel).getByText("Unidades não produzidas").nextElementSibling?.textContent).toBe("0");
});

/** A1: a intenção guardada traz a perda só quando há; sem ela, a conferência pede ao menos 1 unidade, como antes. */
test("a intenção da conferência guarda a perda", () => {
  expect(parseReceipt({ id: "o-1", quantity: 0, lost: 1 })).toStrictEqual({ id: "o-1", quantity: 0, lost: 1 });
  expect(parseReceipt({ id: "o-1", quantity: 2, lost: 1 })).toStrictEqual({ id: "o-1", quantity: 2, lost: 1 });
  expect(parseReceipt({ id: "o-1", quantity: 0, lost: 0 })).toBeNull();
  expect(parseReceipt({ id: "o-1", quantity: 1, lost: -1 })).toBeNull();
  expect(parseReceipt({ id: "o-1", quantity: 1 })).toStrictEqual({ id: "o-1", quantity: 1 });
});
