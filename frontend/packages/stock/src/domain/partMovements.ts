import { orderNumber } from "@erp/production";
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
  /** O servidor diz se o estorno ainda cabe: manual, não estorno nem estornado e sem levar peças já reservadas para uma OS. */
  reversible: boolean;
  /** O número da OS do movimento de sistema ou da perda que saiu dela; ausente nos outros manuais. */
  orderNumber?: number | null;
  /** No estorno, o tipo do movimento que ele desfaz. */
  originKind?: string;
};

export const moveLabels: Record<string, string> = {
  opening: "Inventário inicial",
  reserve: "Reserva",
  release: "Liberar reserva",
  assembly: "Montagem",
  assembleReserved: "Montar peças reservadas",
  loss: "Perda confirmada",
  // Só nas linhas antigas: hoje quem ajusta lança o ajuste do estoque (ADR 0055).
  gain: "Ajuste para mais",
  adjust: "Ajuste do estoque",
  reversal: "Estorno",
  excess: "Excedente da OS",
  allocate: "Reserva automática para OS",
  giveBack: "Devolução da OS",
  leftover: "Sobra da OS",
};

/**
 * O rótulo do movimento com a OS que ele envolve: "Reserva automática para OS-0012", "Excedente da OS-0019"; o rótulo que não
 * termina na OS ganha o número depois ("Estorno · OS-0003"), e o movimento sem número fica só com o rótulo. O estorno diz o que
 * desfez: "Estorno de ajuste para mais", "Estorno de excedente da OS-0019".
 */
export function moveTitle({
  kind,
  orderNumber: number,
  originKind,
}: Pick<PieceMove, "kind" | "orderNumber" | "originKind">): string {
  const undone = kind === "reversal" && originKind ? moveLabels[originKind] : undefined;
  const label = undone ? "Estorno de " + undone.charAt(0).toLowerCase() + undone.slice(1) : (moveLabels[kind] ?? kind);
  if (number == null) return label;
  const order = orderNumber(number);
  return label.endsWith(" OS") ? label.slice(0, -"OS".length) + order : label + " · " + order;
}

/**
 * O que não se escolhe: o estorno, que nasce de um movimento; os de sistema, que nascem da OS e se desfazem por ela; o ajuste do
 * estoque, que tem seção própria, e o antigo ajuste para mais, que ele substituiu.
 */
const notChosen = new Set(["reversal", "gain", "adjust", "excess", "allocate", "giveBack", "leftover"]);

/** Operações que a pessoa escolhe; o estorno nasce de um movimento existente. */
export const manualMoves = Object.entries(moveLabels)
  .filter(([kind]) => !notChosen.has(kind))
  .map(([value, label]) => ({ value, label }));

/** Fora da pronta só há inventário inicial e perda (e o estorno deles). */
const staged = new Set(["opening", "loss"]);

/** Contar o estoque é do administrador: só ele lança o inventário inicial e estorna estas operações (ADR 0054). */
const counting = new Set(["opening", "gain"]);

/** Operações da etapa escolhida (`null` é a pronta) que cabem à pessoa. */
export const movesAt = (stage: string | null, administrator: boolean) =>
  manualMoves.filter(({ value }) => (stage === null || staged.has(value)) && (administrator || !counting.has(value)));

/**
 * A tela oferece "Estornar movimento" só quando o servidor diz que o estorno cabe: ele decide pela mesma regra
 * do lançamento, inclusive a peça pronta já reservada para uma OS, que a tela não vê numa página do histórico. O inventário
 * inicial e o antigo ajuste para mais, só para o administrador.
 */
export const canReverse = (move: Pick<PieceMove, "reversible" | "kind">, administrator: boolean): boolean =>
  move.reversible && (administrator || !counting.has(move.kind));

/** Lança e estorna peças quem lança no estoque ou é administrador (ADR 0017). */
export const canMovePart = ({ actions, managed }: { actions: readonly string[]; managed?: boolean }) =>
  actions.includes(managed ? "stock.write.unit" : "stock.write") || actions.includes("admin.open");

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

/** O saldo de onde a peça sai: o livre dela e, na perda de peça guardada, a OS escolhida e quantas ela guarda. */
export type Place = { free: number; holder?: PartHolder };
export type PartHolder = { orderId: string; number: number; quantity: number };

/** Valor da opção "Livres" no campo "De onde a peça saiu"; as outras são o id da OS. */
export const FREE_PARTS = "free";

/** De onde a peça perdida pode ter saído: das livres ou de uma das OS que a guardam. */
export const lossOrigins = (free: number, holders: readonly PartHolder[]) => [
  { value: FREE_PARTS, label: "Livres (" + free + ")" },
  ...holders.map((h) => ({ value: h.orderId, label: orderNumber(h.number) + " (guarda " + h.quantity + ")" })),
];

function place(kind: string, s: Side | null, part: Place | undefined): string {
  if (s === null) return outside[kind] ?? kind;
  if (s === "free" && part?.holder) return orderNumber(part.holder.number) + " (" + part.holder.quantity + ")";
  return sides[s] + (s === "free" && part ? " (" + part.free + ")" : "");
}

/** Onde as peças estão antes da operação, mostrado ao lado do campo Operação; vazio sem operação escolhida. */
export function currentPlace(kind: string, part: Place | undefined): string {
  const flow = moveFlow[kind];
  return flow ? place(kind, flow[0], part) : "";
}

/** O que falta para a [quantity] sair das livres ou da OS escolhida; vazio quando cabe. */
function shortage({ free, holder }: Place, quantity: number): string {
  const asked = counted(quantity, "pedida", "pedidas");
  if (holder) {
    if (quantity <= holder.quantity) return "";
    const kept = counted(holder.quantity, "peça destas", "peças destas");
    return ". A " + orderNumber(holder.number) + " guarda " + kept + ", " + asked + ".";
  }
  return quantity <= free ? "" : ". Saldo livre insuficiente: " + counted(free, "livre", "livres") + ", " + asked + ".";
}

/**
 * Explica a operação antes do envio. Só o livre e o que a OS escolhida guarda são conferidos aqui: o servidor confere a reserva
 * manual, que exclui as peças separadas para OS e por isso não aparece no saldo da ficha.
 */
export function describeMove(kind: string, part: Place | undefined, quantity: number): string {
  const flow = moveFlow[kind];
  if (!flow) return "Escolha a peça e a operação para ver de onde as peças saem e para onde vão.";
  const text = "De: " + place(kind, flow[0], part) + " → Para: " + place(kind, flow[1], part);
  return flow[0] === "free" && part ? text + shortage(part, quantity) : text;
}
