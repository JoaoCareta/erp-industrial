/** Valores comerciais chegam como texto decimal. Preserva cada centavo, inclusive além do inteiro seguro. */
export function minorUnits(value: string): bigint {
  const [whole, fraction = ""] = value.replace(/^-/, "").split(".");
  const units = BigInt(whole) * 100n + BigInt(fraction.padEnd(2, "0").slice(0, 2));
  return value.startsWith("-") ? -units : units;
}

export function formatCents(units: bigint): string {
  const absolute = units < 0n ? -units : units;
  return (
    (units < 0n ? "-" : "") + (absolute / 100n).toLocaleString("pt-BR") + "," + String(absolute % 100n).padStart(2, "0")
  );
}

/** `R$ 1.234,50`. */
export function money(value: string): string {
  return "R$ " + formatCents(minorUnits(value));
}

/** Texto de um campo em reais: ponto vira vírgula, só dígitos e uma vírgula, no máximo duas casas. */
export function moneyText(raw: string): string {
  const [whole, ...rest] = raw
    .replaceAll(".", ",")
    .replace(/[^\d,]/g, "")
    .split(",");
  return rest.length ? whole + "," + rest.join("").slice(0, 2) : whole;
}

/** Rascunho de um campo em reais enquanto se digita: `10,` vira `10.` e a vírgula final continua na tela. */
export const moneyDraft = (text: string) => text.replace(",", ".");

/** Campo em reais (`10,5`) para o decimal da API (`10.5`). O inverso é `moneyText`. */
export const moneyValue = (text: string) => text.replace(/,$/, "").replace(",", ".");
