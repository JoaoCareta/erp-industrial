/** Casas de todo decimal digitado: dinheiro, tempo, peso, quantidade (ADR 0016), o `Limits.TYPED_SCALE` do back. */
const TYPED_DIGITS = 2;

/** O menor passo de um campo numérico digitado, para o `step` e o `min` do `<input type="number">`. */
export const TYPED_STEP = 0.01;

/** A recusa do decimal com mais de duas casas, com o texto do kernel (`TYPED_DECIMALS_REFUSAL`). */
export const TYPED_DECIMALS_REFUSAL = "Informe no máximo 2 casas decimais";

/** O mesmo formato que o backend aceita no que se digita: até 12 dígitos inteiros e 2 casas. */
export const DECIMAL = /^\d{1,12}(?:\.\d{1,2})?$/;

/** Número bem formado, com qualquer número de casas e sinal opcional. */
const NUMBER = /^-?\d{1,12}\.\d+$/;

const canonical = (input: string) => input.trim().replace(",", ".");

/** Aceita vírgula ou ponto e devolve o texto canônico, ou `null` quando o formato é inválido. */
export function parseDecimal(input: string): string | null {
  const text = canonical(input);
  return DECIMAL.test(text) ? text : null;
}

/** Decimal válido e maior que zero, sem conversão para ponto flutuante. */
export function parsePositiveDecimal(input: string): string | null {
  const text = parseDecimal(input);
  return text !== null && /[1-9]/.test(text) ? text : null;
}

/** O número digitado está bem formado, mas tem mais de duas casas. */
export const hasExtraPlaces = (input: string) => {
  const text = canonical(input);
  return NUMBER.test(text) && text.split(".")[1].length > TYPED_DIGITS;
};

/** A recusa de um decimal fora do formato: a de casas a mais, como a do servidor, ou [otherwise]. */
export const decimalRefusal = (input: string, otherwise: string) =>
  hasExtraPlaces(input) ? TYPED_DECIMALS_REFUSAL : otherwise;

/**
 * O valor salvo ou calculado como ele abre num campo digitado: meio para cima a duas casas (ADR 0016), sem passar por ponto
 * flutuante, e sem zeros à direita: `0.125` vira `0.13`, `10.004` vira `10`.
 */
export function typedDecimal(text: string): string {
  const negative = text.startsWith("-");
  const [whole, fraction = ""] = text.replace(/^-/, "").split(".");
  if (fraction.length <= TYPED_DIGITS) return text;
  const units = BigInt(whole + fraction.slice(0, TYPED_DIGITS)) + (fraction[TYPED_DIGITS] >= "5" ? 1n : 0n);
  const digits = units.toString().padStart(TYPED_DIGITS + 1, "0");
  const cents = digits.slice(-TYPED_DIGITS);
  const kept = cents.endsWith("0") ? cents.slice(0, 1) : cents;
  const rounded = digits.slice(0, -TYPED_DIGITS) + (kept === "0" ? "" : "." + kept);
  return (negative && rounded !== "0" ? "-" : "") + rounded;
}

/**
 * Decimal que o contrato declara como número JSON. O cliente HTTP grava os dígitos como estão,
 * então `0.1` chega ao `BigDecimal` do servidor sem erro de arredondamento.
 */
export class JsonDecimal {
  constructor(readonly text: string) {
    if (!DECIMAL.test(text)) throw new Error("Decimal inválido: " + text);
  }
}

/**
 * Converte um número lido do contrato para o texto editável.
 * ponytail: `String(n)` é exato até 15 dígitos significativos; leitura com texto-fonte (JSON.parse com contexto) quando houver ficha maior.
 */
export const decimalFromNumber: (value: number) => string = String;

/** O número salvo como ele abre num campo numérico digitado, pelo [typedDecimal]; ausente continua ausente. */
export const typedNumber = <T extends number | null | undefined>(value: T): T =>
  (typeof value === "number" ? Number(typedDecimal(decimalFromNumber(value))) : value) as T;
