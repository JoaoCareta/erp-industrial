import type { components } from "@erp/shared/api/schema";
import { displayQuantity } from "@erp/shared/format/quantity";

export type StepParameter = components["schemas"]["StepParameter"];

/** Campos da etapa liberados pelo perfil (`fields`) e se o setor pode apontá-la (`canReport`). */
export type StepProgress = {
  stepIndex: number;
  name: string;
  completed: string;
  available: string;
  canReport?: boolean;
  fields?: { label: string; value: string }[];
  /** Setor gravado na etapa; omitido na etapa antiga, que resolve o setor pelo nome. */
  sectorId?: string;
  parameters?: StepParameter[];
};
/** `includesLastStep: false`: o setor vê só parte do roteiro, então a peça não entra em Concluído. */
export type PieceProgress = {
  pieceIndex: number;
  name: string;
  total: string;
  includesLastStep?: boolean;
  /** Roteiro do produto: vem por último, com o nome do produto e o lote em kits como total. */
  product?: boolean;
  steps: StepProgress[];
};
export type MaterialUse = {
  materialId: string;
  name: string;
  unitCode: string;
  initial: string;
  consumed: string;
  remaining: string;
  /** Composição, 7.4: a baixa automática dos insumos das peças e os ajustes do operador, em separado. */
  automatic?: string;
  adjusted?: string;
};
export type Consumption = { materialId: string; quantity: string };
export type ReportData = {
  pieceIndex: number;
  stepIndex: number;
  quantity: number;
  consumption: Consumption | null;
  /** Só vai ao servidor quando há perda: peças perdidas saem da etapa e não seguem no roteiro. */
  lost?: number;
};
/** O apontamento gravado traz o consumo real de cada material que ele baixou (Economia). */
export type StageReport = Omit<ReportData, "consumption"> & {
  consumption: Consumption[];
  requestId: string;
  actor?: string;
  occurredAt: string;
};
export type Execution = {
  orderId: string;
  number: number;
  productName: string;
  quantity: number;
  version: number;
  /** Visão parcial do setor: sem os materiais da ordem. */
  partial?: boolean;
  pieces: PieceProgress[];
  materials: MaterialUse[];
  reports: StageReport[];
};

/** Dígitos do número da OS, com zeros à esquerda. */
const ORDER_DIGITS = 4;

/** `OS-0007`: o número sequencial da OS na unidade. */
export const orderNumber = (number: number) => "OS-" + String(number).padStart(ORDER_DIGITS, "0");

/** Peças no lote: por kit vezes kits, em inteiro exato. */
export const piecesInLot = (perKit: number | string, kits: number) => BigInt(perKit) * BigInt(kits);

/** Percentual concluído da etapa, truncado. */
export function stepPercent(completed: string, planned: string): number {
  return Number((BigInt(completed) * 100n) / BigInt(planned));
}

/** `Chapa MDF · 1,5 PL`: o material consumido no apontamento, na unidade da reserva. */
export function consumptionLabel(materials: MaterialUse[], consumed: Consumption): string {
  const material = materials.find((item) => item.materialId === consumed.materialId);
  return material ? material.name + " · " + displayQuantity(consumed.quantity, material.unitCode) : "";
}

/** Previsto para o cartão: o valor por kit vezes as unidades do cartão, divididas pelas peças por kit (produto: 1). */
const forCard = (perKitValue: number, cardQuantity: number, perKit: number) => (perKitValue * cardQuantity) / perKit;

/** Material previsto para as unidades do cartão; nome e unidade do material vêm de `Execution.materials`. */
export const plannedMaterial = (param: StepParameter, cardQuantity: number, perKit: number): number =>
  forCard(param.quantity ?? 0, cardQuantity, perKit);

/** Minutos previstos para as unidades do cartão. */
export const plannedMinutes = (param: StepParameter, cardQuantity: number, perKit: number): number =>
  forCard(param.minutes ?? 0, cardQuantity, perKit);

/** Peças da peça por kit; o roteiro do produto anda em kits, e a OS sem kits conta 1. */
export const perKitOf = (piece: PieceProgress, kits: number) =>
  piece.product || !kits ? 1 : Number(piece.total) / kits;
