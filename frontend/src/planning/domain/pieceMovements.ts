export type PieceMove = {
  id: string;
  partId: string;
  kind: string;
  quantity: number;
  reason: string;
  origin: string | null;
};

export const moveLabels: Record<string, string> = {
  opening: "Inventário inicial",
  reserve: "Reserva",
  release: "Liberar reserva",
  assembly: "Montagem",
  assembleReserved: "Montar peças reservadas",
  loss: "Perda confirmada",
  reversal: "Estorno",
};

/** Operações que a pessoa escolhe; o estorno nasce de um movimento existente. */
export const manualMoves = Object.entries(moveLabels)
  .filter(([kind]) => kind !== "reversal")
  .map(([value, label]) => ({ value, label }));

/** Um movimento é estornado uma única vez, e estornos não são estornados. */
export function canReverse(move: PieceMove, all: PieceMove[]): boolean {
  return move.kind !== "reversal" && !all.some((row) => row.origin === move.id);
}
