import { displayQuantity } from "@erp/shared/format/quantity";

/** Campos da etapa liberados pelo perfil (`fields`) e se o setor pode apontá-la (`canReport`). */
export type StepProgress = {
  stepIndex: number;
  name: string;
  completed: string;
  available: string;
  canReport?: boolean;
  fields?: { label: string; value: string }[];
};
/** `includesLastStep: false`: o setor vê só parte do roteiro, então a peça não entra em Concluído. */
export type PieceProgress = {
  pieceIndex: number;
  name: string;
  total: string;
  includesLastStep?: boolean;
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
export type StageReport = ReportData & { requestId: string; actor?: string; occurredAt: string };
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
