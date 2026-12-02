import { stageFilter } from "../../shared/navigation/routes";
import type { Execution, PieceProgress, StepProgress } from "./execution";

export type WorkTarget = { orderId: string; pieceIndex: number; stepIndex: number; finished?: boolean };
export type Card = { order: Execution; piece: PieceProgress; step: StepProgress; finished: boolean };
export type Lane = { name: string; cards: Card[]; finished: boolean };
export const finishedLabel = "Concluído";

/** Um lote parcial ocupa várias etapas ao mesmo tempo. Cada raia mostra só as peças disponíveis nela. */
export function lanesFor(orders: Execution[]): Lane[] {
  const routes = new Map<string, Lane>();
  const finished: Lane = { name: finishedLabel, cards: [], finished: true };
  for (const order of orders) {
    for (const piece of order.pieces) {
      for (const step of piece.steps) {
        const lane = routes.get(step.name) ?? { name: step.name, cards: [], finished: false };
        routes.set(step.name, lane);
        if (step.available !== "0") lane.cards.push({ order, piece, step, finished: false });
      }
      const last = piece.steps[piece.steps.length - 1];
      if (last.completed !== "0") finished.cards.push({ order, piece, step: last, finished: true });
    }
  }
  return [...routes.values(), finished];
}

export const laneKey = (lane: Lane) => stageFilter(lane.finished ? null : lane.name);

/** Etapa do cartão escolhido. Uma etapa que sumiu da OS aparece vazia, sem saldo para apontar. */
export function stepOf(work: Execution, target: WorkTarget): StepProgress {
  const piece = work.pieces.find((p) => p.pieceIndex === target.pieceIndex);
  const step = piece?.steps.find((s) => s.stepIndex === target.stepIndex);
  return step ?? { stepIndex: target.stepIndex, name: "", completed: "0", available: "0" };
}
