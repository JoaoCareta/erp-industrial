/** Casas de todo decimal digitado: dinheiro, tempo, peso, quantidade (ADR 0016), o `Limits.TYPED_SCALE` do back. */
const TYPED_DIGITS = 2;

/** A recusa do decimal com mais de duas casas, com o texto do kernel (`TYPED_DECIMALS_REFUSAL`) e o ponto final da recusa (R1-11). */
export const TYPED_DECIMALS_REFUSAL = "Informe no máximo 2 casas decimais.";

/**
 * Casas da quantidade de matéria-prima digitada numa ficha, a exceção às duas (ADR 0018): o `Limits.SHEET_QUANTITY_SCALE`
 * do back. 1 GL de tinta rende 270 placas, 0,0037 GL por placa.
 */
export const SHEET_QUANTITY_DIGITS = 4;

/** A recusa da quantidade de matéria-prima da ficha com mais de quatro casas, com o texto do kernel (`SHEET_QUANTITY_REFUSAL`). */
export const SHEET_QUANTITY_REFUSAL = "Informe no máximo 4 casas decimais.";

/** A recusa de casas a mais em [places]: a da quantidade de matéria-prima da ficha ou a de todo o resto. */
const placesRefusal = (places: number) =>
  places === SHEET_QUANTITY_DIGITS ? SHEET_QUANTITY_REFUSAL : TYPED_DECIMALS_REFUSAL;

/** Até 12 dígitos inteiros e [places] casas. */
const decimalFormat = (places: number) => new RegExp(String.raw`^\d{1,12}(?:\.\d{1,${places}})?$`);

/** O mesmo formato que o backend aceita no que se digita: até 12 dígitos inteiros e 2 casas. */
export const DECIMAL = decimalFormat(TYPED_DIGITS);

/** Número bem formado, com qualquer número de casas e sinal opcional. */
const NUMBER = /^-?\d{1,12}\.\d+$/;

const canonical = (input: string) => input.trim().replace(",", ".");

/** Aceita vírgula ou ponto e devolve o texto canônico com até [places] casas, ou `null` quando o formato é inválido. */
export function parseDecimal(input: string, places = TYPED_DIGITS): string | null {
  const text = canonical(input);
  return decimalFormat(places).test(text) ? text : null;
}

/** Decimal válido e maior que zero, sem conversão para ponto flutuante. */
export function parsePositiveDecimal(input: string, places = TYPED_DIGITS): string | null {
  const text = parseDecimal(input, places);
  return text !== null && /[1-9]/.test(text) ? text : null;
}

/** O número digitado está bem formado, mas tem mais de [places] casas. */
export const hasExtraPlaces = (input: string, places = TYPED_DIGITS) => {
  const text = canonical(input);
  return NUMBER.test(text) && (text.split(".")[1] ?? "").length > places;
};

/** A recusa de um decimal fora do formato: a de casas a mais, como a do servidor, ou [otherwise]. */
export const decimalRefusal = (input: string, otherwise: string, places = TYPED_DIGITS) =>
  hasExtraPlaces(input, places) ? placesRefusal(places) : otherwise;

/**
 * O valor salvo ou calculado como ele abre num campo digitado: meio para cima a [places] casas (ADR 0016; quatro na
 * quantidade de matéria-prima da ficha, ADR 0018), sem passar por ponto flutuante, e sem zeros à direita: `0.125` vira
 * `0.13`, `10.004` vira `10`.
 */
export function typedDecimal(text: string, places = TYPED_DIGITS): string {
  const negative = text.startsWith("-");
  const [whole = "", fraction = ""] = text.replace(/^-/, "").split(".");
  if (fraction.length <= places) return text;
  const units = BigInt(whole + fraction.slice(0, places)) + (fraction.charAt(places) >= "5" ? 1n : 0n);
  const digits = units.toString().padStart(places + 1, "0");
  const rest = digits.slice(-places);
  let end = places;
  while (end > 0 && rest[end - 1] === "0") end--;
  const kept = rest.slice(0, end);
  const rounded = digits.slice(0, -places) + (kept ? "." + kept : "");
  return (negative && rounded !== "0" ? "-" : "") + rounded;
}

/** Os números de cada quantidade de matéria-prima da ficha: até 12 inteiros e quatro casas (ADR 0018). */
const SHEET_QUANTITY = decimalFormat(SHEET_QUANTITY_DIGITS);

/**
 * Quantidade de matéria-prima da ficha que o contrato declara como número JSON. O cliente HTTP grava os dígitos como estão,
 * então `0.1` chega ao `BigDecimal` do servidor sem erro de arredondamento.
 */
export class JsonDecimal {
  constructor(readonly text: string) {
    if (!SHEET_QUANTITY.test(text)) throw new Error("Decimal inválido: " + text);
  }
}

/**
 * Converte um número lido do contrato para o texto editável.
 * ponytail: `String(n)` é exato até 15 dígitos significativos; leitura com texto-fonte (JSON.parse com contexto) quando houver ficha maior.
 */
export const decimalFromNumber: (value: number) => string = String;

/** O número salvo como ele abre num campo numérico digitado, pelo [typedDecimal]; ausente continua ausente. */
export const typedNumber = <T extends number | null | undefined>(value: T, places = TYPED_DIGITS): T =>
  (typeof value === "number" ? Number(typedDecimal(decimalFromNumber(value), places)) : value) as T;
