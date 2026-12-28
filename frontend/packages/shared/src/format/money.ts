/** Pontos-base no todo: 10.000 pontos são 100%. Taxas de canal trafegam em pontos-base. */
export const WHOLE_BPS = 10_000;
const WHOLE = BigInt(WHOLE_BPS);
/** O teto de um preço ou custo unitário, em centavos: o `Caps.UNIT_PRICE` do back, R$ 1 bilhão. */
export const UNIT_PRICE_CENTS = 100_000_000_000;
/** O valor em reais (texto canônico) acima do teto do preço unitário do back. */
export const aboveUnitPrice = (value: string) => minorUnits(value) > BigInt(UNIT_PRICE_CENTS);
/** Casas dos centavos. */
export const CENT_DIGITS = 2;
/** A metade do divisor, no arredondamento ao mais próximo. */
const HALVES = 2n;

/** Divide arredondando ao mais próximo, a metade exata para cima (como o `HALF_UP` do back), para quocientes positivos. */
const rounded = (numerator: bigint, denominator: bigint) => (numerator + denominator / HALVES) / denominator;

/** Valores comerciais chegam como texto decimal. Preserva cada centavo, inclusive além do inteiro seguro. */
export function minorUnits(value: string): bigint {
  const [whole = "", fraction = ""] = value.replace(/^-/, "").split(".");
  const units = BigInt(whole) * 100n + BigInt(fraction.padEnd(CENT_DIGITS, "0").slice(0, CENT_DIGITS));
  return value.startsWith("-") ? -units : units;
}

export function formatCents(units: bigint): string {
  const absolute = units < 0n ? -units : units;
  return (
    (units < 0n ? "-" : "") +
    (absolute / 100n).toLocaleString("pt-BR") +
    "," +
    String(absolute % 100n).padStart(CENT_DIGITS, "0")
  );
}

/** Centavos como o decimal da API: `1250` vira `12.50`. */
export const centsDecimal = (cents: number) => (cents / 100).toFixed(CENT_DIGITS);

/** Taxas em pontos-base, somadas, como o percentual decimal da API: `2000` e `500` viram `25.00`. */
export const bpsDecimal = (...bps: readonly number[]) => centsDecimal(bps.reduce((sum, rate) => sum + rate, 0));

/** A soma, em centavos, de valores em reais vindos da API. */
export const totalCents = (values: readonly string[]) => values.reduce((sum, value) => sum + minorUnits(value), 0n);

/** Casas com que [lineCents] lê quantidade e custo: as 12 do custo médio gravado (`UNIT_COST_SCALE`), como o servidor. */
const LINE_PLACES = 12;
const LINE_SCALE = BigInt("1" + "0".repeat(LINE_PLACES));
/** O decimal canônico em milionésimos, sem ponto flutuante. */
const lineUnits = (value: string) => {
  const [whole = "", fraction = ""] = value.split(".");
  return BigInt(whole) * LINE_SCALE + BigInt(fraction.padEnd(LINE_PLACES, "0").slice(0, LINE_PLACES));
};

/** `quantidade × custo unitário` em centavos, a metade para cima: o valor de uma linha de material. */
export const lineCents = (quantity: string, unitCost: string) =>
  rounded(lineUnits(quantity) * lineUnits(unitCost), (LINE_SCALE * LINE_SCALE) / 100n);

/**
 * O [total] em reais mais o valor de cada linha ([lineCents]), como o decimal da API, sem separador de milhar: o custo do
 * encerramento do intermediário com a perda digitada (dia na fábrica, A2-24).
 */
export function plusLines(total: string, lines: readonly { quantity: string; unitCost: string }[]): string {
  const units = lines.reduce((sum, line) => sum + lineCents(line.quantity, line.unitCost), minorUnits(total));
  return String(units / 100n) + "." + String(units % 100n).padStart(CENT_DIGITS, "0");
}

/** O valor de [units] unidades a [unitPrice] cada, em centavos. */
export const priceOf = (unitPrice: string, units: number) => minorUnits(unitPrice) * BigInt(units);

/** O que sobra de [cents] depois de cada uma das [fees], em centavos. */
export const netOf = (cents: number | bigint, fees: readonly bigint[]) =>
  fees.reduce((rest, fee) => rest - fee, BigInt(cents));

/** O símbolo do real, com espaço que não quebra: o "R$" não fica no fim de uma linha e o valor no começo da outra. */
const CURRENCY = "R$\u00a0";

/** Centavos como a tela os mostra: `R$ 1.234,50`; o negativo leva o sinal antes do símbolo, `-R$ 24,62`. */
export function currency(cents: number | bigint): string {
  const units = BigInt(cents);
  return units < 0n ? "-" + CURRENCY + formatCents(-units) : CURRENCY + formatCents(units);
}

/** `R$ 1.234,50`, com o negativo como em [currency]. */
export const money = (value: string) => currency(minorUnits(value));

/** Pontos-base como a tela os mostra: `15,50%`. */
export const percent = (bps: number | bigint) => formatCents(BigInt(bps)) + "%";

/** A parte [bps] de [cents], arredondada ao centavo mais próximo, inclusive meio centavo exato (como o back). */
export function portion(cents: number | bigint, bps: number): bigint {
  return rounded(BigInt(cents) * BigInt(bps), WHOLE);
}

/** Percentual, em pontos-base, de [amount] sobre uma base positiva, inclusive resultados negativos. */
export function percentageOf(amount: number | bigint, basis: number): bigint {
  const value = BigInt(amount);
  const share = rounded((value < 0n ? -value : value) * WHOLE, BigInt(basis));
  return value < 0n ? -share : share;
}

/** Quanto [price] fica abaixo de [reference], em centavos; negativo quando fica acima. */
export const discountCents = (reference: number, price: number) => reference - price;

/** O desconto de [price] sobre [reference], em pontos-base. */
export const discountOf = (reference: number, price: number) =>
  percentageOf(discountCents(reference, price), reference);

/** [cents] com desconto de [bps] pontos-base, arredondado ao centavo como o `portion`. */
export const discounted = (cents: number, bps: number) => portion(cents, WHOLE_BPS - bps);

/**
 * Texto de um campo em reais: ponto vira vírgula, só dígitos e uma vírgula, no máximo [places] casas (duas; quatro na
 * quantidade de matéria-prima da ficha, ADR 0018). O "-" é cortado em todo campo, menos nos que pedem [keepSign] e
 * recusam o negativo com a frase (os do canal de venda, Terceiro dia, Q1-05).
 */
export function moneyText(raw: string, places = CENT_DIGITS, keepSign = false): string {
  const sign = keepSign && raw.trimStart().startsWith("-") ? "-" : "";
  const [whole, ...rest] = raw
    .replaceAll(".", ",")
    .replace(/[^\d,]/g, "")
    .split(",");
  return sign + (rest.length ? whole + "," + rest.join("").slice(0, places) : whole);
}

/** Rascunho de um campo em reais enquanto se digita: `10,` vira `10.` e a vírgula final continua na tela. */
export const moneyDraft = (text: string) => text.replace(",", ".");

/** Campo em reais (`10,5`) para o decimal da API (`10.5`). O inverso é `moneyText`. */
export const moneyValue = (text: string) => text.replace(/,$/, "").replace(",", ".");
