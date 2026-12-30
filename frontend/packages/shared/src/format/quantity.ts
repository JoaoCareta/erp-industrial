/** Dígitos por grupo de milhar. */
const GROUP = 3;

/** Formata decimais do banco sem perder precisão em ponto flutuante: `1234.50` vira `1.234,5 PL`. */
export function displayQuantity(quantity: string, unit: string): string {
  const [whole = "", decimals = ""] = quantity.split(".");
  let end = decimals.length;
  while (end > 0 && decimals[end - 1] === "0") end--;
  const fraction = decimals.slice(0, end);
  return groupThousands(whole) + (fraction ? "," + fraction : "") + " " + unit;
}

/** `-1234567` vira `-1.234.567`: um ponto a cada três dígitos, contados da direita. */
function groupThousands(whole: string): string {
  const sign = whole.startsWith("-") ? "-" : "";
  const digits = whole.slice(sign.length);
  const groups: string[] = [];
  for (let end = digits.length; end > 0; end -= GROUP) groups.unshift(digits.slice(Math.max(0, end - GROUP), end));
  return sign + groups.join(".");
}

export const integerFormat = new Intl.NumberFormat("pt-BR");

/** Percentual de [part] em [whole], com no máximo uma casa e sem o `%`: `33,3`. */
export const shareOf = (part: number, whole: number) =>
  ((100 * part) / whole).toLocaleString("pt-BR", { maximumFractionDigits: 1 });

/** Inteiros grandes chegam como texto para não perder as últimas unidades. */
export function displayInteger(value: string | number | bigint): string {
  return integerFormat.format(typeof value === "string" ? BigInt(value) : value);
}

/** Uma unidade do saldo do estoque em milionésimos: as seis casas do `Quantity` do back. */
const LEDGER_UNIT = 1_000_000n;
const LEDGER_DIGITS = 6;

/** O decimal do estoque em milionésimos, sem ponto flutuante: `-2.5` vira `-2500000n`. */
function ledgerUnits(value: string): bigint {
  const [whole = "", fraction = ""] = value.replace(/^-/, "").split(".");
  const units = BigInt(whole) * LEDGER_UNIT + BigInt(fraction.padEnd(LEDGER_DIGITS, "0").slice(0, LEDGER_DIGITS));
  return value.startsWith("-") ? -units : units;
}

/** [total] menos cada uma das [parts], exato, com as seis casas do estoque: (`13.3`, `0`, `4`) vira `9.300000`. */
export function subtract(total: string, ...parts: string[]): string {
  const units = parts.reduce((left, part) => left - ledgerUnits(part), ledgerUnits(total));
  const abs = (units < 0n ? -units : units).toString().padStart(LEDGER_DIGITS + 1, "0");
  return (units < 0n ? "-" : "") + abs.slice(0, -LEDGER_DIGITS) + "." + abs.slice(-LEDGER_DIGITS);
}

/** Potência de dez de cada casa decimal. */
const DECIMAL_BASE = 10n;

/** [units] milionésimos divididos por [step], meia para cima, no valor absoluto. */
function roundedSteps(units: bigint, step: bigint): bigint {
  const abs = units < 0n ? -units : units;
  return (abs + (step >> 1n)) / step;
}

/** [quantity] ÷ [divisor] com [places] casas (até seis), meia para cima, sem ponto flutuante: (`84`, 1, 15) vira `5,6`. */
export function displayRounded(quantity: string, places: number, divisor = 1): string {
  const units = ledgerUnits(quantity);
  const steps = roundedSteps(units, (LEDGER_UNIT / DECIMAL_BASE ** BigInt(places)) * BigInt(divisor));
  const digits = steps.toString().padStart(places + 1, "0");
  const cut = digits.length - places;
  const sign = units < 0n && steps > 0n ? "-" : "";
  return sign + groupThousands(digits.slice(0, cut)) + (places ? "," + digits.slice(cut) : "");
}

/** A variação em fração como percentual inteiro com sinal: `0.276786` vira `+28%`; `-0.35`, `−35%`; `-0.001`, `+0%`. */
export function signedPercent(fraction: string): string {
  const units = ledgerUnits(fraction);
  const whole = roundedSteps(units, LEDGER_UNIT / 100n);
  return (units < 0n && whole > 0n ? "−" : "+") + whole.toString() + "%";
}

/**
 * A entrada inteira que cobre a [shortage] e, antes dela, o negativo do livre [available], arredondada para cima: falta de
 * 2 com o livre em -2 pede 4; falta de 3,5 com o livre em 6 pede 4.
 */
export function entryCovering(shortage: string, available = "0"): number {
  const free = ledgerUnits(available);
  const needed = ledgerUnits(shortage) + (free < 0n ? -free : 0n);
  return Number((needed + LEDGER_UNIT - 1n) / LEDGER_UNIT);
}

/** O teto de unidades de produto acabado num lançamento, como o `Caps.KITS` do back. */
export const KITS_MAX = 1_000_000;

/** A faixa de unidades de um lançamento, para o aviso do campo. */
export const KITS_RANGE = "Informe de 1 a " + displayInteger(KITS_MAX) + " unidades.";

/** Unidades de produto acabado: `1 unidade`, `-1 unidade`, `2 unidades`, `1.000.000 unidades`. */
export function kits(count: number): string {
  return displayInteger(count) + (Math.abs(count) === 1 ? " unidade" : " unidades");
}
