import { isDecimal, isInteger, isKey, isRecord, isText } from "../../shared/commands/intent";
import type { ReportData } from "./execution";
import type { CreateOrder } from "./order";

/* Só os campos aceitos por cada comando voltam do armazenamento, com textos e quantidades limitados. */

export type CreateIntent = { id: string; data: CreateOrder; productName: string; unit?: string };
export type ReportIntent = { orderId: string; requestId: string; data: ReportData };
export type ReceiptIntent = { id: string; quantity: number };

export function parseCreate(raw: unknown): CreateIntent | null {
  if (!isRecord(raw) || !isKey(raw.id) || !isText(raw.productName, 512) || !isRecord(raw.data)) return null;
  const { productId, version, quantity } = raw.data;
  if (!isKey(productId) || !isInteger(version, 1) || !isInteger(quantity, 1)) return null;
  const unit = isText(raw.unit, 32) ? raw.unit : undefined;
  return { id: raw.id, productName: raw.productName, unit, data: { productId, version, quantity } };
}

function parseConsumption(raw: unknown): ReportData["consumption"] | undefined {
  if (raw === null) return null;
  return isRecord(raw) && isKey(raw.materialId) && isDecimal(raw.quantity)
    ? { materialId: raw.materialId, quantity: raw.quantity }
    : undefined;
}

export function parseReport(raw: unknown): ReportIntent | null {
  if (!isRecord(raw) || !isKey(raw.orderId) || !isKey(raw.requestId) || !isRecord(raw.data)) return null;
  const { pieceIndex, stepIndex, quantity } = raw.data;
  const consumption = parseConsumption(raw.data.consumption);
  if (!isInteger(pieceIndex, 0) || !isInteger(stepIndex, 0) || !isInteger(quantity, 1) || consumption === undefined)
    return null;
  return { orderId: raw.orderId, requestId: raw.requestId, data: { pieceIndex, stepIndex, quantity, consumption } };
}

export function parseReceipt(raw: unknown): ReceiptIntent | null {
  return isRecord(raw) && isKey(raw.id) && isInteger(raw.quantity, 1) ? { id: raw.id, quantity: raw.quantity } : null;
}
