import { counted } from "@erp/shared/domain/plural";

export type PieceMove = {
  id: string;
  partId: string;
  kind: string;
  quantity: number;
  reason: string;
  origin: string | null;
  /** O servidor diz se já existe estorno deste movimento. */
  reversed: boolean;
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
export function canReverse(move: Pick<PieceMove, "kind" | "reversed">): boolean {
  return move.kind !== "reversal" && !move.reversed;
}

type Side = "free" | "reserved";
const sides: Record<Side, string> = { free: "Livre", reserved: "Reservado" };
/** De onde as peças saem e para onde vão em cada operação; `null` é fora do saldo da peça. */
export const moveFlow: Record<string, [Side | null, Side | null]> = {
  opening: [null, "free"],
  reserve: ["free", "reserved"],
  release: ["reserved", "free"],
  assembly: ["free", null],
  assembleReserved: ["reserved", null],
  loss: ["free", null],
};
const outside: Record<string, string> = {
  opening: "Inventário inicial",
  assembly: "Consumo na montagem",
  assembleReserved: "Consumo na montagem",
  loss: "Baixa por perda",
};

function place(kind: string, s: Side | null, part: { free: number } | undefined): string {
  if (s === null) return outside[kind];
  return sides[s] + (s === "free" && part ? " (" + part.free + ")" : "");
}

/** Onde as peças estão antes da operação, mostrado ao lado do campo Operação; vazio sem operação escolhida. */
export function currentPlace(kind: string, part: { free: number } | undefined): string {
  const flow = moveFlow[kind];
  return flow ? place(kind, flow[0], part) : "";
}

/**
 * Explica a operação antes do envio. Só o livre é conferido aqui: o servidor confere a reserva manual, que exclui as
 * peças separadas para OS e por isso não aparece no saldo da ficha.
 */
export function describeMove(kind: string, part: { free: number } | undefined, quantity: number): string {
  const flow = moveFlow[kind];
  if (!flow) return "Escolha a peça e a operação para ver de onde as peças saem e para onde vão.";
  const text = "De: " + place(kind, flow[0], part) + " → Para: " + place(kind, flow[1], part);
  if (flow[0] === "free" && part && quantity > part.free)
    return (
      text +
      ". Saldo livre insuficiente: " +
      counted(part.free, "livre", "livres") +
      ", " +
      counted(quantity, "pedida", "pedidas") +
      "."
    );
  return text;
}
