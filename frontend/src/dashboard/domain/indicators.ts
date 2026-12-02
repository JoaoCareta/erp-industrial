import { formatCents, minorUnits } from "../../shared/format/money";
import type { Action } from "../../shared/session/PlantSession";
import { counted } from "../../shared/domain/plural";

export type ShiftEvent = {
  kind: string;
  sourceId: string;
  recordId: string;
  orderId: string | null;
  label: string;
  date: string;
  quantity: string;
  unit: string;
};

/** Grupos de movimentos do período, cada um visível só com a leitura correspondente. */
export const eventGroups: { kind: string; label: string; action: Action }[] = [
  { kind: "order", label: "Ordens criadas", action: "production.read" },
  { kind: "stage", label: "Peças apontadas nas etapas", action: "production.read" },
  { kind: "finished", label: "Kits conferidos líquidos", action: "production.read" },
  { kind: "sale", label: "Kits vendidos", action: "sales.read" },
  { kind: "purchase", label: "Compras líquidas (R$)", action: "purchases.read" },
];

/** Compras somam centavos; os demais grupos somam quantidades inteiras. */
export function eventTotal(kind: string, rows: ShiftEvent[]): string {
  if (kind === "purchase") return formatCents(rows.reduce((sum, e) => sum + minorUnits(e.quantity), 0n));
  return rows.reduce((sum, e) => sum + BigInt(e.quantity), 0n).toLocaleString("pt-BR");
}

const partColors = new Map([
  ["branca", "white"],
  ["branco", "white"],
  ["dourada", "gold"],
  ["dourado", "gold"],
  ["verde", "green"],
]);

/** Cor decorativa quando o nome do componente contém uma palavra de cor inteira. */
export function partColor(name: string): string | undefined {
  for (const word of name.toLocaleLowerCase("pt-BR").split(/[^\p{L}\p{N}]+/u)) {
    const color = partColors.get(word);
    if (color) return color;
  }
  return undefined;
}

/** A planilha identifica a montagem final com um nome entre colchetes na ficha publicada. */
export const isFinalAssembly = (name: string) => /^\s*\[\s*montagem\s+final\s*\]\s*$/iu.test(name);

/** `3 peças`, `1 peça`: unidades de serviço com plural simples. */
export const plural = (count: number, unit: string) => counted(count, unit, unit + "s");
