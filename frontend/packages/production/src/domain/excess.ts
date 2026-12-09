import { INT_MAX } from "@erp/shared/commands/intent";
import { integerFormat } from "@erp/shared/format/quantity";
import type { PieceProgress, ReportData, StageReport, StepProgress } from "./execution";
import type { Card } from "./kanban";

/** As contagens de um apontamento: o lote (`quantity`, `lost`) e o excedente além dele (`excess`, `excessLost`). */
export type ReportCounts = { quantity: number; lost: number; excess: number; excessLost: number };

type ExcessOf = Partial<Pick<StageReport, "excess" | "excessLost" | "excessTo">>;

/** Concluídas e perdidas inteiras, não negativas e somando ao menos uma peça. */
const countable = (quantity: number, lost: number) =>
  [quantity, lost].every((n) => Number.isInteger(n) && n >= 0) && quantity + lost >= 1;

/**
 * Reparte as peças digitadas entre o lote e o excedente, o lote primeiro (Decisão 1 do plano do estoque de peças): só há
 * excedente quando concluídas mais perdidas esgotam o disponível. Fora da primeira etapa as concluídas completam o lote antes
 * (o kit precisa delas) e a perda que sobra é do excedente; na primeira, [lot] (o lote da peça) limita o excedente que nasce, e
 * a perda é do lote, porque ali não há excedente para perder. Devolve a recusa do servidor quando não cabe.
 */
export function splitReport(
  step: StepProgress,
  lot: number | null,
  quantity: number,
  lost: number,
): ReportCounts | string {
  const available = Number(step.available);
  const extra = lot ?? Number(step.excess ?? 0);
  const total = quantity + lost;
  if (!countable(quantity, lost) || (!extra && total > available))
    return (
      "Informe peças concluídas ou perdidas como quantidade inteira, somando até " +
      Math.min(available + extra, INT_MAX) +
      " (saldo da etapa)."
    );
  if (total <= available) return { quantity, lost, excess: 0, excessLost: 0 };
  const lotLost = lot === null ? Math.max(available - quantity, 0) : Math.min(lost, available);
  const counts = {
    quantity: available - lotLost,
    lost: lotLost,
    excess: quantity - available + lotLost,
    excessLost: lost - lotLost,
  };
  if (lot === null)
    return counts.excess + counts.excessLost > extra ? `Excedente acima do disponível nesta etapa (${extra})` : counts;
  if (counts.excessLost) return "Não há excedente para perder nesta etapa";
  return counts.excess > lot ? `Excedente acima do lote da peça (${lot})` : counts;
}

/**
 * Para onde o excedente da etapa pode ir: [last] é a última etapa da peça (entra pronto no estoque) e [next] o nome da etapa
 * seguinte, quando o setor a vê.
 */
export function excessRoute(piece: PieceProgress, step: StepProgress): { last: boolean; next: string | null } {
  const last = piece.includesLastStep !== false && piece.steps.at(-1)?.stepIndex === step.stepIndex;
  const next = last ? undefined : piece.steps.find((s) => s.stepIndex === step.stepIndex + 1);
  return { last, next: next?.name ?? null };
}

const amount = (value: string | number) => integerFormat.format(BigInt(value));

/** `100` ou `100 + 5 excedente`: o lote disponível no cartão e o excedente além dele; o concluído só conta o lote. */
export function cardAmount({ step, finished }: Card): string {
  if (finished) return amount(step.completed);
  const excess = step.excess ?? "0";
  return amount(step.available) + (excess === "0" ? "" : " + " + amount(excess) + " excedente");
}

/** `5 do estoque`: as peças que a OS recebeu do estoque nesta etapa, já contadas no disponível. */
export const fromStockNote = (step: StepProgress) =>
  !step.fromStock || step.fromStock === "0" ? "" : amount(step.fromStock) + " do estoque";

/** ` + 5 excedente · segue`: o excedente concluído e o destino dele; na última etapa ele vai para o estoque. */
export function excessNote({ excess, excessTo }: ExcessOf) {
  if (!excess) return "";
  return " + " + amount(excess) + " excedente · " + (excessTo === "next" ? "segue" : "estoque");
}

/** ` + 1 excedente`: o excedente perdido, ao lado das perdidas do lote. */
export const lostNote = ({ excessLost }: ExcessOf) => (excessLost ? " + " + amount(excessLost) + " excedente" : "");

/** `100 peças + 5 excedente · segue · 2 + 1 excedente perdidas`: o apontamento pendente, como foi guardado. */
export function pendingCounts(data: ReportData): string {
  const lost = data.lost || data.excessLost ? " · " + amount(data.lost ?? 0) + lostNote(data) + " perdidas" : "";
  return amount(data.quantity) + " peças" + excessNote(data) + lost;
}
