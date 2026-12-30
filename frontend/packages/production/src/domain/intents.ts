import { isDecimal, isInteger, isKey, isRecord, isText } from "@erp/shared/commands/intent";
import { numberLimits } from "@erp/shared/domain/numberLimits";
import { textLimits } from "@erp/shared/domain/textLimits";
import type { ReportCounts } from "./excess";
import type { Consumption, ExcessTo, ReportData } from "./execution";
import type { CreateOrder } from "./order";

/* Só os campos aceitos por cada comando voltam do armazenamento, com textos e quantidades limitados. */

export type CreateIntent = { id: string; data: CreateOrder; productName: string; unit?: string };
export type ReportIntent = { orderId: string; requestId: string; data: ReportData };
/** A conferência de unidades; [lost] são as perdidas depois do roteiro do produto, só quando há. */
export type ReceiptIntent = { id: string; quantity: number; lost?: number };

export function parseCreate(raw: unknown): CreateIntent | null {
  if (!isRecord(raw) || !isKey(raw.id) || !isText(raw.productName, textLimits.name) || !isRecord(raw.data)) return null;
  const { productId, version, quantity } = raw.data;
  if (!isKey(productId) || !isInteger(version, 1) || !isInteger(quantity, 1)) return null;
  const unit = isText(raw.unit, textLimits.code) ? raw.unit : undefined;
  return { id: raw.id, productName: raw.productName, unit, data: { productId, version, quantity } };
}

/** Um item da lista do consumo real: material e quantidade não negativa com até duas casas. */
function parseUse(raw: unknown): Consumption | undefined {
  return isRecord(raw) && isKey(raw.materialId) && isDecimal(raw.quantity)
    ? { materialId: raw.materialId, quantity: raw.quantity }
    : undefined;
}

/**
 * A lista do consumo real (Economia), sem material repetido. O objeto único e o nulo vêm da intenção guardada antes da lista e
 * voltam como estavam: o objeto é o ajuste com sinal, que o servidor ainda entende.
 */
function parseConsumption(raw: unknown): ReportData["consumption"] | undefined {
  if (raw === null) return null;
  if (Array.isArray(raw)) {
    const uses = raw.map(parseUse).filter((use) => use !== undefined);
    const distinct = new Set(uses.map((use) => use.materialId)).size;
    return uses.length === raw.length && distinct === uses.length ? uses : undefined;
  }
  return isRecord(raw) &&
    isKey(raw.materialId) &&
    typeof raw.quantity === "string" &&
    isDecimal(raw.quantity.replace(/^-/, ""))
    ? { materialId: raw.materialId, quantity: raw.quantity }
    : undefined;
}

/** Concluídas e perdidas do lote e do excedente, inteiras e somando ao menos uma peça; os zeros opcionais não voltam. */
function parseCounts({ quantity, lost = 0, excess = 0, excessLost = 0 }: Record<string, unknown>) {
  const optional = { lost, excess, excessLost };
  const all = [quantity, ...Object.values(optional)];
  if (!all.every((n) => isInteger(n, 0)) || (all as number[]).reduce((sum, n) => sum + n, 0) < 1) return null;
  const given = Object.entries(optional).filter(([, n]) => n) as [string, number][];
  return { quantity: quantity as number, ...(Object.fromEntries(given) as Omit<ReportCounts, "quantity">) };
}

const destinations: unknown[] = ["next", "stock"] satisfies ExcessTo[];

/**
 * O fim do corpo, na ordem do envio: o destino do excedente e o tempo informado de quem não iniciou (de 1 min a 99 h 59), que
 * o pendente reenvia igual; nulo se algum é inválido.
 */
function parseTail({ excessTo, minutes }: Record<string, unknown>): Pick<ReportData, "excessTo" | "minutes"> | null {
  const destination = excessTo === undefined || destinations.includes(excessTo);
  const time = minutes === undefined || isInteger(minutes, 1, numberLimits.workedMinutes);
  if (!destination || !time) return null;
  return {
    ...(excessTo ? { excessTo: excessTo as ExcessTo } : {}),
    ...(minutes === undefined ? {} : { minutes: minutes as number }),
  };
}

export function parseReport(raw: unknown): ReportIntent | null {
  if (!isRecord(raw) || !isKey(raw.orderId) || !isKey(raw.requestId) || !isRecord(raw.data)) return null;
  const { pieceIndex, stepIndex } = raw.data;
  const consumption = parseConsumption(raw.data.consumption);
  const counts = parseCounts(raw.data);
  const tail = parseTail(raw.data);
  if (!isInteger(pieceIndex, 0) || !isInteger(stepIndex, 0) || !counts || consumption === undefined || !tail)
    return null;
  // A mesma ordem dos campos do envio: o reenvio repete o corpo byte a byte.
  const { quantity, ...extra } = counts;
  return {
    orderId: raw.orderId,
    requestId: raw.requestId,
    data: { pieceIndex, stepIndex, quantity, consumption, ...extra, ...tail },
  };
}

/** Conferidas e perdidas inteiras e somando ao menos uma unidade; a perda só volta quando há, e o reenvio repete o corpo. */
export function parseReceipt(raw: unknown): ReceiptIntent | null {
  if (!isRecord(raw) || !isKey(raw.id)) return null;
  const { quantity, lost = 0 } = raw;
  if (!isInteger(quantity, 0) || !isInteger(lost, 0) || quantity + lost < 1) return null;
  return lost ? { id: raw.id, quantity, lost } : { id: raw.id, quantity };
}
