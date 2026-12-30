import type { components } from "@erp/shared/api/schema";
import { isDecimal, isKey, isRecord } from "@erp/shared/commands/intent";
import { formatDate } from "@erp/shared/format/dates";
import { displayInteger } from "@erp/shared/format/quantity";

export type StockItem = components["schemas"]["StockItemReference"];
export type StockCategory = "raw" | "intermediateProduct" | "product" | "part";
/** A ficha vigente que usa o material: a do produto intermediário, a da peça ou a do produto. */
export type UsedIn = components["schemas"]["UsedIn"];
export type StockMaterial = components["schemas"]["InventoryMaterial"];
/** Saldo de produto acabado em unidades, com os produtos intermediários da ficha vigente e os ajustes do estoque. */
export type ProductBalance = components["schemas"]["InventoryProductBalance"];
export type MovementKind = Movement["kind"];
/** A compra de uma entrada: [id] abre a compra em Compras; [date] é a data da compra, não a do lançamento. */
export type PurchaseOrigin = components["schemas"]["StockPurchaseOrigin"];
export type Movement = components["schemas"]["StockMovement"];
export type Balance = components["schemas"]["StockStatement"];
/** A unidade da entrada é a do material na hora do envio: nada que veio do servidor fica guardado na aba. */
export type Operation = { kind: "opening" | "receipt"; quantity: string } | { kind: "reversal"; sourceId: string };
export type StockIntent = Operation & { requestId: string };

export const movementTitles: Record<MovementKind, string> = {
  opening: "Inventário inicial",
  receipt: "Entrada",
  reversal: "Estorno",
  consumption: "Consumo da produção",
  internal: "Produção interna",
  return: "Devolução de apontamento",
  adjustment: "Ajuste do estoque",
};

/**
 * Só inventário inicial e entradas manuais podem ser estornados, uma única vez, e o inventário só pelo administrador
 * (ADR 0054); o ajuste do estoque se corrige com outro ajuste (ADR 0055), e a entrada que veio de compra se estorna em Compras.
 */
export function canReverse(movement: Movement, administrator: boolean): boolean {
  const reversible = movement.kind === "receipt" || (movement.kind === "opening" && administrator);
  return reversible && !movement.reversed && !movement.purchase;
}

/** De quanto para quanto o administrador ajustou, como o motivo que a peça guarda no histórico dela. */
export const adjustmentRange = ({ previous, target }: { previous: number; target: number }) =>
  "De " + displayInteger(previous) + " para " + displayInteger(target);

/** "Compra · Ferragens Silva · 09/12/2026": a entrada que veio de compra, com a data da compra. */
export const purchaseLabel = (purchase: PurchaseOrigin) =>
  "Compra · " + purchase.supplier + " · " + formatDate(purchase.date);

/**
 * Rótulo de cada movimento da página e da origem de cada estorno, que pode estar em outra página. A entrada de uma compra é
 * a compra, com o fornecedor e a data dela, como no extrato.
 */
export function originLabels(movements: Movement[], formatDate: (instant: string) => string): Map<string, string> {
  const labels = new Map<string, string>();
  for (const m of movements) {
    labels.set(
      m.requestId,
      m.purchase ? purchaseLabel(m.purchase) : movementTitles[m.kind] + " · " + formatDate(m.occurredAt),
    );
    if (m.sourceId && m.sourcePurchase) labels.set(m.sourceId, purchaseLabel(m.sourcePurchase));
    if (m.sourceId && m.sourceKind && m.sourceAt && !labels.has(m.sourceId))
      labels.set(m.sourceId, movementTitles[m.sourceKind] + " · " + formatDate(m.sourceAt));
  }
  return labels;
}

export function parseStockIntent(raw: unknown): StockIntent | null {
  if (!isRecord(raw) || !isKey(raw.requestId)) return null;
  if (raw.kind === "reversal")
    return isKey(raw.sourceId) ? { kind: "reversal", sourceId: raw.sourceId, requestId: raw.requestId } : null;
  if ((raw.kind === "opening" || raw.kind === "receipt") && isDecimal(raw.quantity))
    return { kind: raw.kind, quantity: raw.quantity, requestId: raw.requestId };
  return null;
}

export const STOCK_READ_ERROR = "Não foi possível consultar o estoque.";
