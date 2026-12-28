import { stageFilter } from "@erp/shared/navigation/routes";
import { itemAt } from "@erp/shared/domain/itemAt";
export { stageLabel } from "@erp/shared/navigation/routes";
import type { Execution, PieceProgress, StepProgress } from "./execution";

export type WorkTarget = { orderId: string; pieceIndex: number; stepIndex: number; finished?: boolean };
export type Card = { order: Execution; piece: PieceProgress; step: StepProgress; finished: boolean };
/** `product`: raia do roteiro do produto, separada da raia das peças com o mesmo nome. */
export type Lane = { name: string; cards: Card[]; finished: boolean; product?: boolean };
export const finishedLabel = "Concluído";

/**
 * As etapas na ordem dos roteiros: cada uma depois das que vêm antes dela em algum roteiro e, entre as livres, a lida
 * primeiro. Roteiros que se contradizem (A antes de B num, B antes de A noutro) seguem a ordem de leitura.
 */
export function routeOrder(routes: string[][]): string[] {
  const before = new Map<string, Set<string>>();
  for (const route of routes)
    route.forEach((step, i) => {
      const prior = before.get(step) ?? new Set<string>();
      const previous = route[i - 1];
      if (previous !== undefined && previous !== step) prior.add(previous);
      before.set(step, prior);
    });
  const placed: string[] = [];
  const pending = [...before.keys()];
  while (pending.length > 0) {
    const free = pending.findIndex((step) => [...(before.get(step) ?? [])].every((prior) => placed.includes(prior)));
    placed.push(...pending.splice(Math.max(free, 0), 1));
  }
  return placed;
}

/** "pintura" e "Pintura" são a mesma etapa: só o apontamento e os links usam o nome gravado de cada cartão. */
const sameCase = (key: string) => key.toLocaleLowerCase("pt-BR");

/**
 * Um lote parcial ocupa várias etapas ao mesmo tempo. Cada raia mostra só as peças disponíveis nela, do lote ou do
 * excedente, ou com terceiros nela (R1-07), e a etapa com início aberto, mesmo sem peças: quem iniciou ainda o cancela. A raia é o roteiro mais o nome, na ordem dos roteiros ([routeOrder]); as do produto vêm depois das das peças. Com roteiro do produto (o trecho vem mesmo sem etapa visível ao
 * setor), Concluído reúne só os kits da última etapa dele; sem ele, as peças que terminaram o roteiro, como o servidor.
 */
export function lanesFor(orders: Execution[]): Lane[] {
  const routes = new Map<string, Lane>();
  const finished: Lane = { name: finishedLabel, cards: [], finished: true };
  const sequences: string[][] = [];
  for (const order of orders) {
    const routed = order.pieces.some((piece) => piece.product);
    for (const piece of order.pieces) {
      const keys = piece.steps.map((step) => sameCase(stageFilter(step.name, piece.product)));
      sequences.push(keys);
      for (const [i, step] of piece.steps.entries()) {
        const key = itemAt(keys, i);
        const lane = routes.get(key) ?? { name: step.name, cards: [], finished: false, product: piece.product };
        routes.set(key, lane);
        const counts = [step.available, step.excess, step.withPartner];
        if (counts.some((count) => (count ?? "0") !== "0") || step.starts?.length)
          lane.cards.push({ order, piece, step, finished: false });
      }
      const last = piece.steps.at(-1);
      if (!!piece.product === routed && piece.includesLastStep !== false && last && last.completed !== "0")
        finished.cards.push({ order, piece, step: last, finished: true });
    }
  }
  const lanes = routeOrder(sequences).flatMap((key) => routes.get(key) ?? []);
  return [...lanes.filter((lane) => !lane.product), ...lanes.filter((lane) => lane.product), finished];
}

/** A identidade do cartão no quadro: a peça da OS numa etapa, ou no Concluído. */
export const cardKey = ({ orderId, pieceIndex, stepIndex, finished }: WorkTarget) =>
  [orderId, pieceIndex, stepIndex, finished ? "done" : "step"].join("/");

export const targetOf = ({ order, piece, step, finished }: Card): WorkTarget => ({
  orderId: order.orderId,
  pieceIndex: piece.pieceIndex,
  stepIndex: step.stepIndex,
  finished,
});

/**
 * O caminho das peças apontadas em [from]: até o cartão da próxima etapa da mesma peça ou, na última, o do Concluído. O
 * cartão apontado some quando esvazia; a raia dele fica.
 */
export function journey(lanes: Lane[], from: WorkTarget): { card: string; to: string; lane: string } | undefined {
  const next = lanes
    .flatMap((lane) => lane.cards)
    .filter(({ order, piece }) => order.orderId === from.orderId && piece.pieceIndex === from.pieceIndex)
    .filter(({ step, finished }) => finished || step.stepIndex > from.stepIndex)
    .sort((a, b) => Number(a.finished) - Number(b.finished) || a.step.stepIndex - b.step.stepIndex)
    .at(0);
  const left = next?.piece.steps.find((step) => step.stepIndex === from.stepIndex);
  if (!next || !left) return undefined;
  const lane = chosenLane(lanes, stageFilter(left.name, next.piece.product));
  return { card: cardKey(from), to: cardKey(targetOf(next)), lane };
}

export const laneKey = (lane: Lane) => stageFilter(lane.finished ? null : lane.name, lane.product);

/** A chave da raia que o filtro [stage] pede, em qualquer das grafias da etapa; sem raia dela, o próprio filtro. */
export function chosenLane(lanes: Lane[], stage: string): string {
  const lane = lanes.find((candidate) => sameCase(laneKey(candidate)) === sameCase(stage));
  return lane ? laneKey(lane) : stage;
}
