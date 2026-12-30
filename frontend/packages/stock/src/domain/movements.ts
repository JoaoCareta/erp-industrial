import { isDecimal, isKey, isRecord } from "@erp/shared/commands/intent";
import type { PriceInUse } from "@erp/shared/domain/priceInUse";
import { formatDate } from "@erp/shared/format/dates";

export type StockItem = { id: string; code: string; name: string };
export type StockCategory = "raw" | "intermediateProduct" | "product" | "part";
/** A ficha vigente que usa o material: a do produto intermediário, a da peça ou a do produto. */
export type UsedIn = StockItem & { kind: "intermediateProduct" | "part" | "product" | "bundle" };
export type StockMaterial = StockItem & {
  unitId: string;
  unitCode: string;
  canReceive: boolean;
  /** Falso: nunca teve lançamento nesta fábrica, e o zero não é um saldo contado. */
  opened: boolean;
  physical: string;
  reserved: string;
  available: string;
  category: "raw" | "intermediateProduct";
  /** Produtos intermediários, peças e produtos cuja ficha vigente usa o material. */
  usedIn: UsedIn[];
};
/** Saldo de produto acabado em kits, com os produtos intermediários da ficha vigente. */
export type ProductBalance = {
  physical: number;
  reserved: number;
  available: number;
  disputed: number;
  /** Kit de produtos (ADR 0028): separados para OS de kit, fora do disponível, e usados nas conferências, fora do físico. */
  bundleSeparated?: number;
  bundleUsed?: number;
  intermediateProducts: StockItem[];
};
export type MovementKind = "opening" | "receipt" | "reversal" | "consumption" | "internal" | "return";
/** A compra de uma entrada: [id] abre a compra em Compras; [date] é a data da compra, não a do lançamento. */
export type PurchaseOrigin = { id: string; supplier: string; date: string };
export type Movement = {
  requestId: string;
  kind: MovementKind;
  sourceId: string | null;
  quantity: string;
  occurredAt: string;
  orderId?: string;
  /** O número da OS de [orderId], para a tela dizer OS-0001. */
  orderNumber?: number | null;
  /** A compra que gerou a entrada; nula na entrada manual. */
  purchase?: PurchaseOrigin | null;
  /** No estorno, a compra da entrada que ele desfaz, em qualquer página. */
  sourcePurchase?: PurchaseOrigin | null;
  receiptId?: string;
  actorName?: string;
  /** Já estornado, mesmo que o estorno esteja em outra página do extrato. */
  reversed?: boolean;
  /** Tipo e instante da origem de um estorno, para o rótulo em qualquer página. */
  sourceKind?: MovementKind | null;
  sourceAt?: string | null;
};
export type Balance = {
  physical: string;
  reserved: string;
  available: string;
  unitCode: string;
  /** Uma página do extrato, do mais recente para o mais antigo; `next` pede a anterior. */
  movements: Movement[];
  /** Já houve lançamento do material na fábrica, mesmo fora desta página. */
  opened: boolean;
  next: string | null;
  /** Uma página das reservas liberadas; `releasesNext` pede a seguinte. */
  releases?: { orderId: string; quantity: string; number?: number | null }[];
  releasesNext?: string | null;
  /** Preço em uso da matéria-prima em Compras, só para leitura e presente só quando `showsCosts`. */
  priceInUse?: PriceInUse | null;
  /** O físico ao preço em uso, só com `showsCosts`; nulo sem preço. */
  stockValue?: string | null;
  showsCosts?: boolean;
};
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
};

/**
 * Só inventário inicial e entradas manuais podem ser estornados, uma única vez; a entrada que veio de compra se estorna em
 * Compras.
 */
export function canReverse(movement: Movement): boolean {
  return (movement.kind === "opening" || movement.kind === "receipt") && !movement.reversed && !movement.purchase;
}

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
