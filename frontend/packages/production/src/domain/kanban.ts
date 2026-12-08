import { stageFilter } from "@erp/shared/navigation/routes";
import type { Execution, PieceProgress, StepProgress } from "./execution";

export type WorkTarget = { orderId: string; pieceIndex: number; stepIndex: number; finished?: boolean };
export type Card = { order: Execution; piece: PieceProgress; step: StepProgress; finished: boolean };
/** `product`: raia do roteiro do produto, separada da raia das peças com o mesmo nome. */
export type Lane = { name: string; cards: Card[]; finished: boolean; product?: boolean };
export const finishedLabel = "Concluído";

/** `Embalagem (produto)`: a etapa do roteiro do produto, distinta da etapa de peça com o mesmo nome. */
export const stageLabel = (name: string, product?: boolean) => (product ? name + " (produto)" : name);

/**
 * Um lote parcial ocupa várias etapas ao mesmo tempo. Cada raia mostra só as peças disponíveis nela. A raia é o roteiro
 * mais o nome; as do produto vêm depois das das peças. Com roteiro do produto (o trecho vem mesmo sem etapa visível ao
 * setor), Concluído reúne só os kits da última etapa dele; sem ele, as peças que terminaram o roteiro, como o servidor.
 */
export function lanesFor(orders: Execution[]): Lane[] {
  const routes = new Map<string, Lane>();
  const finished: Lane = { name: finishedLabel, cards: [], finished: true };
  for (const order of orders) {
    const routed = order.pieces.some((piece) => piece.product);
    for (const piece of order.pieces) {
      for (const step of piece.steps) {
        const key = stageFilter(step.name, piece.product);
        const lane = routes.get(key) ?? { name: step.name, cards: [], finished: false, product: piece.product };
        routes.set(key, lane);
        if (step.available !== "0") lane.cards.push({ order, piece, step, finished: false });
      }
      const last = piece.steps.at(-1);
      if (!!piece.product === routed && piece.includesLastStep !== false && last && last.completed !== "0")
        finished.cards.push({ order, piece, step: last, finished: true });
    }
  }
  const lanes = [...routes.values()];
  return [...lanes.filter((lane) => !lane.product), ...lanes.filter((lane) => lane.product), finished];
}

export const laneKey = (lane: Lane) => stageFilter(lane.finished ? null : lane.name, lane.product);
