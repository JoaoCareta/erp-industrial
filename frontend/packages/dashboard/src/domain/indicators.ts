import { formatCents, money, totalCents } from "@erp/shared/format/money";
import type { Action } from "@erp/shared/session/PlantSession";
import { counted, pluralOf } from "@erp/shared/domain/plural";
import { displayInteger } from "@erp/shared/format/quantity";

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
  { kind: "finished", label: "Produtos conferidos líquidos", action: "production.read" },
  { kind: "sale", label: "Produtos vendidos", action: "sales.read" },
  { kind: "purchase", label: "Compras líquidas (R$)", action: "purchases.read" },
];

/** Compras somam centavos; os demais grupos somam quantidades inteiras. */
export function eventTotal(kind: string, rows: ShiftEvent[]): string {
  if (kind === "purchase") return formatCents(totalCents(rows.map((e) => e.quantity)));
  return rows.reduce((sum, e) => sum + BigInt(e.quantity), 0n).toLocaleString("pt-BR");
}

/** Unidades contadas do movimento, no singular e no plural; as demais (`OS`) não mudam. */
const countedUnits = new Map([
  ["kits", ["unidade", "unidades"]],
  ["peças", ["peça", "peças"]],
]);

/**
 * A quantidade do movimento como a tela mostra: a compra em reais (`R$ 3,00`); as demais, o número com milhar e a unidade
 * no singular só para uma (`1 unidade`, `-1 unidade`, `1.200 unidades`), presa ao número por um espaço que não quebra
 * (a linha estreita não deixa o número numa linha e a unidade na outra). A chave `kits` vem do back.
 */
export function eventAmount({ quantity, unit }: ShiftEvent): string {
  if (unit === "R$") return money(quantity);
  const [one, many] = countedUnits.get(unit) ?? [unit, unit];
  return displayInteger(quantity) + "\u00a0" + pluralOf(Math.abs(Number(quantity)), one, many);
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
