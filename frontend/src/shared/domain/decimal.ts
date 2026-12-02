/** O mesmo formato que o backend aceita em quantidades e valores: até 12 dígitos inteiros e 6 casas. */
export const DECIMAL = /^\d{1,12}(?:\.\d{1,6})?$/;

/** Aceita vírgula ou ponto e devolve o texto canônico, ou `null` quando o formato é inválido. */
export function parseDecimal(input: string): string | null {
  const text = input.trim().replace(",", ".");
  return DECIMAL.test(text) ? text : null;
}

/** Decimal válido e maior que zero, sem conversão para ponto flutuante. */
export function parsePositiveDecimal(input: string): string | null {
  const text = parseDecimal(input);
  return text !== null && /[1-9]/.test(text) ? text : null;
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
export function decimalFromNumber(value: number): string {
  return String(value);
}
