import { formatDate, formatDateTime } from "@erp/shared/format/dates";
import { kits } from "@erp/shared/format/quantity";
import type { Dispatch, Sale, SaleStatus } from "../api";

export const statuses: Record<SaleStatus, string> = {
  confirmed: "Confirmada",
  shipped: "Expedida",
  cancelled: "Cancelada",
  legacy: "Venda histórica",
};

/** A venda confirmada que já teve remessa diz quanto saiu: "Expedida em parte (6 de 10)" (Dia na fábrica, A1-40). */
export const saleStatus = (sale: Pick<Sale, "status" | "shipped" | "quantity">) =>
  sale.status === "confirmed" && sale.shipped > 0
    ? "Expedida em parte (" + sale.shipped + " de " + sale.quantity + ")"
    : statuses[sale.status];

/**
 * A remessa pela data e pela hora do registro, para separar duas do mesmo dia: "11/12/2026 14:40 · 3 unidades". A
 * lançada com data anterior diz quando foi registrada; a gravada antes da hora existir fica só com a data.
 */
export function shipmentLabel(dispatch: Dispatch, timeZone: string): string {
  const day = formatDate(dispatch.date);
  if (!dispatch.recordedAt) return day + " · " + kits(dispatch.quantity);
  const recorded = formatDateTime(dispatch.recordedAt, timeZone).replace(", ", " ");
  return recorded.startsWith(day + " ")
    ? recorded + " · " + kits(dispatch.quantity)
    : day + " · " + kits(dispatch.quantity) + " · registrada em " + recorded;
}
