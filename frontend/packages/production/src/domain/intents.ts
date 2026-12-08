import { isDecimal, isInteger, isKey, isRecord, isText } from "@erp/shared/commands/intent";
import type { ReportData } from "./execution";
import type { CreateOrder } from "./order";

const PRODUCT_NAME_MAX = 512;
const UNIT_MAX = 32;

/* Só os campos aceitos por cada comando voltam do armazenamento, com textos e quantidades limitados. */

export type CreateIntent = { id: string; data: CreateOrder; productName: string; unit?: string };
export type ReportIntent = { orderId: string; requestId: string; data: ReportData };
export type ReceiptIntent = { id: string; quantity: number };

export function parseCreate(raw: unknown): CreateIntent | null {
  if (!isRecord(raw) || !isKey(raw.id) || !isText(raw.productName, PRODUCT_NAME_MAX) || !isRecord(raw.data))
    return null;
  const { productId, version, quantity } = raw.data;
  if (!isKey(productId) || !isInteger(version, 1) || !isInteger(quantity, 1)) return null;
  const unit = isText(raw.unit, UNIT_MAX) ? raw.unit : undefined;
  return { id: raw.id, productName: raw.productName, unit, data: { productId, version, quantity } };
}

function parseConsumption(raw: unknown): ReportData["consumption"] | undefined {
  if (raw === null) return null;
  // Composição, 7.3: o ajuste guarda o sinal da sobra.
  return isRecord(raw) &&
    isKey(raw.materialId) &&
    typeof raw.quantity === "string" &&
    isDecimal(raw.quantity.replace(/^-/, ""))
    ? { materialId: raw.materialId, quantity: raw.quantity }
    : undefined;
}

/** Concluídas e perdidas inteiras, somando ao menos uma peça. */
function parseCounts(quantity: unknown, lost: unknown = 0) {
  return isInteger(quantity, 0) && isInteger(lost, 0) && quantity + lost >= 1 ? { quantity, lost } : null;
}

export function parseReport(raw: unknown): ReportIntent | null {
  if (!isRecord(raw) || !isKey(raw.orderId) || !isKey(raw.requestId) || !isRecord(raw.data)) return null;
  const { pieceIndex, stepIndex } = raw.data;
  const consumption = parseConsumption(raw.data.consumption);
  const counts = parseCounts(raw.data.quantity, raw.data.lost);
  if (!isInteger(pieceIndex, 0) || !isInteger(stepIndex, 0) || !counts || consumption === undefined) return null;
  const { quantity, lost } = counts;
  const data = { pieceIndex, stepIndex, quantity, consumption };
  return { orderId: raw.orderId, requestId: raw.requestId, data: lost ? { ...data, lost } : data };
}

export function parseReceipt(raw: unknown): ReceiptIntent | null {
  return isRecord(raw) && isKey(raw.id) && isInteger(raw.quantity, 1) ? { id: raw.id, quantity: raw.quantity } : null;
}
