import { fireEvent, screen, within } from "@testing-library/react";

/** A lista das ordens sempre pede a situação e a busca; o mock responde pelo caminho, só com a página pedida (`after`). */
export function orderListPath(url: string): string {
  const [path, query] = url.split("?");
  if (!path.endsWith("production-orders") || !query) return url;
  const params = new URLSearchParams(query);
  params.delete("status");
  params.delete("q");
  return params.size ? path + "?" + params.toString() : path;
}

const table = (scope: HTMLElement) => within(scope).findByRole("table", { name: "Situação dos materiais" });

/** A linha de um material na tabela da OS ou da etapa: o texto de cada coluna, pelo nome dela. */
export async function materialRow(name: string, scope: HTMLElement = document.body) {
  const row = within(await table(scope))
    .getByText(name)
    .closest("tr");
  return Object.fromEntries(
    [...(row?.cells ?? [])].slice(1).map((cell) => [cell.dataset.label ?? "", cell.textContent]),
  );
}

/** Abre o "Ver conta" de um material e devolve de onde saem os números dele, pelo rótulo, e a nota do arredondamento. */
export async function materialAccount(name: string, scope: HTMLElement = document.body) {
  await table(scope);
  const button = within(scope).getByRole("button", { name: "Ver conta de " + name });
  fireEvent.click(button);
  const account = document.getElementById(button.getAttribute("aria-controls") ?? "");
  const lines = [...(account?.querySelectorAll("dt") ?? [])];
  return {
    values: Object.fromEntries(lines.map((dt) => [dt.textContent, dt.nextElementSibling?.textContent])),
    note: account?.querySelector("p")?.textContent ?? null,
  };
}

/** A aba da lista de ordens: "Abertas" (a que abre), "Rascunhos" ou "Encerradas". */
export async function openOrdersTab(name: string) {
  fireEvent.click(await screen.findByRole("tab", { name }));
}

/** O saldo da conferência como o servidor manda, com todos os campos: sem [totals], uma OS sem nada a conferir. */
export const receiptTotals = (totals: { received?: number; remaining?: number; [field: string]: unknown } = {}) => ({
  received: 0,
  remaining: 0,
  stock: 0,
  lost: 0,
  missing: null,
  estimateMissing: false,
  produced: totals.received ?? 0,
  checkable: totals.remaining ?? 0,
  finishedLost: 0,
  finishedLossAllowed: false,
  partnerLost: 0,
  ...totals,
});

/** Os saldos da etapa que o servidor sempre manda, zerados. */
export const idleStage = { lost: "0", excess: "0", fromStock: "0", coveredByStock: "0" };
