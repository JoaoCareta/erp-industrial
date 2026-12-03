import { isDecimal, isKey, isRecord } from "../../shared/commands/intent";

export type StockItem = { id: string; code: string; name: string };
export type StockCategory = "raw" | "subproduct" | "product";
export type StockMaterial = StockItem & {
  unitId: string;
  unitCode: string;
  canReceive: boolean;
  category: "raw" | "subproduct";
  /** Produtos cuja ficha vigente usa o subproduto. */
  parents: StockItem[];
  /** Subprodutos gerados a partir desta matéria-prima. */
  subproducts: StockItem[];
};
/** Saldo de produto acabado em kits, com os subprodutos da ficha vigente. */
export type ProductBalance = {
  physical: number;
  reserved: number;
  available: number;
  disputed: number;
  subproducts: StockItem[];
};
export type MovementKind = "opening" | "receipt" | "reversal" | "consumption" | "internal";
export type Movement = {
  requestId: string;
  kind: MovementKind;
  sourceId: string | null;
  quantity: string;
  occurredAt: string;
  orderId?: string;
  receiptId?: string;
  actorName?: string;
};
export type Balance = {
  physical: string;
  reserved: string;
  available: string;
  unitCode: string;
  movements: Movement[];
  releases?: { orderId: string; quantity: string }[];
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
};

/** Só inventário inicial e entradas manuais podem ser estornados, uma única vez. */
export function canReverse(movement: Movement, reversed: Set<string | null>): boolean {
  return (movement.kind === "opening" || movement.kind === "receipt") && !reversed.has(movement.requestId);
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
