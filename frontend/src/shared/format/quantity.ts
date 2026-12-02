/** Formata decimais do banco sem perder precisão em ponto flutuante: `1234.50` vira `1.234,5 PL`. */
export function displayQuantity(quantity: string, unit: string): string {
  const [whole, decimals = ""] = quantity.split(".");
  const fraction = decimals.replace(/0+$/, "");
  const integer = whole.replace(/\B(?=(\d{3})+(?!\d))/g, ".");
  return integer + (fraction ? "," + fraction : "") + " " + unit;
}

export const integerFormat = new Intl.NumberFormat("pt-BR");

/** Inteiros grandes chegam como texto para não perder as últimas unidades. */
export function displayInteger(value: string | number | bigint): string {
  return integerFormat.format(typeof value === "string" ? BigInt(value) : value);
}

/** `1 kit`, `2 kits`. */
export function kits(count: number): string {
  return count + (count === 1 ? " kit" : " kits");
}
