import { displayRounded } from "@erp/shared/format/quantity";
import { unitOf } from "./order";

/** As casas usadas de uma quantidade do servidor, sem os zeros à direita: `1.500` tem uma. */
function places(quantity: string): number {
  const decimals = quantity.split(".")[1] ?? "";
  let used = decimals.length;
  while (used > 0 && decimals[used - 1] === "0") used--;
  return used;
}

/**
 * O formato de uma linha da tabela: todos os números com as casas do que mais tem, para a vírgula alinhar sem esconder
 * nada (0,0037 ao lado de 2 vira 2,0000).
 */
export function aligned(quantities: (string | null | undefined)[], unitCode: string) {
  const most = Math.max(0, ...quantities.map((quantity) => (quantity ? places(quantity) : 0)));
  return (quantity: string) => displayRounded(quantity, most) + " " + unitOf(quantity, unitCode);
}

/** A quantidade não é zero. */
export const some = (quantity: string | null | undefined) => !!quantity && /[1-9]/.test(quantity);
