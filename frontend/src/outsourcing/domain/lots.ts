import { formatCents, minorUnits } from "../../shared/format/money";

export type SourceOrder = { id: string; number: number; productName: string; pieces: { name: string }[] };
export type ContractUnit = "piece" | "kit";
export type Shipment = {
  id: string;
  number: number;
  lotNumber: number;
  piece: string;
  partner: string;
  date: string;
  quantity: number;
  unitPrice: string;
  contractUnit: ContractUnit;
  delivered: number;
  pending: number;
  withPartner: number;
  releaseOnCompletion: boolean;
  releasedOn: string | null;
  serviceOnReturned: string;
  deliveries: { id: string; date: string; returned: number; lost: number; note: string }[];
  supplements: { id: string; date: string; quantity: number; note: string }[];
};

export const unitLabels: Record<ContractUnit, string> = { piece: "peças", kit: "kits" };

/**
 * Serviço da remessa: `orderId|kit` para montagem por kit ou `orderId|índice` para uma peça.
 * O valor volta ao servidor como `contractUnit` ou `pieceIndex`.
 */
export function serviceOptions(orders: SourceOrder[], label: (number: number) => string) {
  return orders.flatMap((o) => {
    const order = label(o.number) + " · " + o.productName;
    return [
      { value: o.id + "|kit", label: order + " · Montagem por kit" },
      ...o.pieces.map((p, i) => ({ value: o.id + "|" + i, label: order + " · " + p.name + " por peça" })),
    ];
  });
}

export function serviceOf(choice: string): { orderId: string; contractUnit?: "kit"; pieceIndex?: number } {
  const [orderId, index] = choice.split("|");
  return index === "kit" ? { orderId, contractUnit: "kit" } : { orderId, pieceIndex: Number(index) };
}

export function totals(lots: Shipment[]) {
  return {
    planned: lots.reduce((n, s) => n + s.quantity, 0),
    delivered: lots.reduce((n, s) => n + s.delivered, 0),
    pending: lots.reduce((n, s) => n + s.pending, 0),
  };
}

export function completion(lot: Shipment): string {
  return ((100 * lot.delivered) / lot.quantity).toLocaleString("pt-BR", { maximumFractionDigits: 1 });
}

/** Pagamento: valor integral liberado na conclusão, ou serviço pago sobre as peças devolvidas. */
export function paymentText(lot: Shipment): string {
  if (lot.releasedOn)
    return "R$ " + formatCents(minorUnits(lot.unitPrice) * BigInt(lot.quantity)) + " liberados em " + lot.releasedOn;
  if (lot.releaseOnCompletion) return "A liberação aguarda a conclusão do lote.";
  return "Serviço sobre peças devolvidas · R$ " + formatCents(minorUnits(lot.serviceOnReturned));
}
