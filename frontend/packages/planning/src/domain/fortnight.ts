import { itemAt } from "@erp/shared/domain/itemAt";
import { displayRounded, signedPercent, subtract } from "@erp/shared/format/quantity";

export type FortnightArea = "materials" | "intermediateProducts" | "parts" | "products" | "bundles";
export type Source = { id: string; name: string; quantity: string };
export type FortnightTrend = { direction: "up" | "down" | "steady"; change: string; slope: string };
export type FortnightItem = {
  id: string;
  name: string;
  unit: string | null;
  daily: string[];
  total: string;
  trend: FortnightTrend;
  forecast: string | null;
  demand: string;
  free: string;
  inProduction: string | null;
  suggestion: string;
  sources: Source[];
  lines: Source[];
};
export type FortnightView = {
  asOf: string;
  expiresAt: string;
  from: string;
  until: string;
  next: string;
} & Record<FortnightArea, FortnightItem[]>;

type AreaText = { title: string; item: string; verb: string; pending: string; outflow: string; sale: boolean };

/** As cinco áreas, do que se compra ao que se monta, como a prévia aprovada. */
export const AREAS: Record<FortnightArea, AreaText> = {
  materials: {
    title: "Matéria-prima",
    item: "Material",
    verb: "Comprar",
    pending: "a comprar",
    outflow: "Usado",
    sale: false,
  },
  intermediateProducts: {
    title: "Produto intermediário",
    item: "Produto intermediário",
    verb: "Produzir",
    pending: "a produzir",
    outflow: "Usado",
    sale: false,
  },
  parts: { title: "Peça", item: "Peça", verb: "Produzir", pending: "a produzir", outflow: "Usado", sale: false },
  products: {
    title: "Produto",
    item: "Produto",
    verb: "Produzir",
    pending: "a produzir",
    outflow: "Vendido",
    sale: true,
  },
  bundles: { title: "Kit", item: "Kit", verb: "Montar", pending: "a montar", outflow: "Vendido", sale: true },
};
export const AREA_ORDER = Object.keys(AREAS) as FortnightArea[];

/** Casas de cada número da quinzena: a matéria-prima e o produto intermediário em centavos da unidade; o resto, inteiro. */
const PLACES = 2;
/** Casas da média e do ritmo por dia na explicação. */
const AVERAGE_PLACES = 1;
/** Dias da quinzena, como o `FORTNIGHT_DAYS` do back. */
export const FORTNIGHT_DAYS = 15;

/** A quantidade como a área mostra: `12,00 un` na matéria-prima e no produto intermediário, `12` no resto. */
export function amount(item: FortnightItem, quantity: string): string {
  return item.unit === null ? displayRounded(quantity, 0) : displayRounded(quantity, PLACES) + " " + item.unit;
}

const ARROWS = { up: ["↑", "subindo"], down: ["↓", "caindo"], steady: ["→", "estável"] } as const;

export function trendText(trend: Pick<FortnightTrend, "direction" | "change">) {
  const [arrow, word] = ARROWS[trend.direction];
  return { arrow, word, percent: signedPercent(trend.change) };
}

const isZero = (quantity: string) => /^-?0*(\.0*)?$/.test(quantity);

/** "Comprar 12,00 un", "Produzir 5", "Montar 15"; nulo é "Em dia". */
export function suggestionText(area: FortnightArea, item: FortnightItem): string | null {
  return isZero(item.suggestion) ? null : AREAS[area].verb + " " + amount(item, item.suggestion);
}

/** Os itens da área que pedem compra, produção ou montagem. */
export const pendingOf = (items: FortnightItem[]) => items.filter((item) => !isZero(item.suggestion));

/** "4 a comprar" ou "tudo em dia". */
export function areaCount(area: FortnightArea, items: FortnightItem[]): string {
  const pending = pendingOf(items).length;
  return pending ? pending + " " + AREAS[area].pending : "tudo em dia";
}

/** `2026-12-07` vira `07/12`. */
export function dayMonth(date: string): string {
  const [, month, day] = date.split("-");
  return day + "/" + month;
}

/** O dia seguinte a [date], no calendário (sem fuso). */
export function dayAfter(date: string): string {
  const next = new Date(date + "T00:00:00Z");
  next.setUTCDate(next.getUTCDate() + 1);
  return next.toISOString().slice(0, "aaaa-mm-dd".length);
}

const list = (sources: Source[], item: (source: Source) => string) => sources.map(item).join(", ");

/** O que o item pede às outras áreas: a cascata vista de cima. */
function children(item: FortnightItem, view: FortnightView): string {
  const asked = AREA_ORDER.flatMap((area) =>
    view[area].flatMap((child) =>
      child.sources
        .filter((s) => s.id === item.id)
        .map((s) => amount(child, s.quantity) + (child.unit === null ? " " : " de ") + child.name),
    ),
  );
  return asked.length ? " Isso pede " + asked.join(", ") + "." : "";
}

/**
 * A conta da sugestão e o que ela pede abaixo; o item em dia diz [upToDate]. Fora da matéria-prima, a OS produz unidades
 * inteiras, e a falta quebrada sobe ao inteiro: "Produzir 10,00 PL: faltam 9,30 PL, e a OS produz unidades inteiras."
 */
function actionLine(area: FortnightArea, item: FortnightItem, view: FortnightView, upToDate: string): string {
  const action = suggestionText(area, item);
  if (!action) return upToDate;
  const missing = subtract(item.demand, item.free, item.inProduction ?? "0");
  const shown = item.unit === null ? displayRounded(missing, PLACES) : amount(item, missing);
  const rounded = area !== "materials" && !isZero(subtract(item.suggestion, missing));
  return action + (rounded ? `: faltam ${shown}, e a OS produz unidades inteiras` : "") + "." + children(item, view);
}

/** "subindo 0,22 por dia", "caindo 0,22 por dia" ou "sem variação". */
function pace(slope: string): string {
  if (isZero(slope)) return "sem variação";
  const word = slope.startsWith("-") ? "caindo" : "subindo";
  return `${word} ${displayRounded(slope.replace(/^-/, ""), PLACES)} por dia`;
}

/** "Os kits a montar pedem mais 30 (30 para montar 15 Kit Ninja)."; nada quando nenhum kit leva o produto. */
function forKits(item: FortnightItem, view: FortnightView): string[] {
  if (!item.sources.length) return [];
  const each = list(item.sources, (s) => {
    const kits = view.bundles.find((b) => b.id === s.id)?.suggestion ?? "0";
    return `${amount(item, s.quantity)} para montar ${displayRounded(kits, 0)} ${s.name}`;
  });
  return [`Os kits a montar pedem mais ${amount(item, kitDemand(item))} (${each}).`];
}

/** A venda, a tendência e a conta de quem é vendido: produto e kit. */
function saleLines(area: FortnightArea, item: FortnightItem, view: FortnightView): string[] {
  const average = displayRounded(item.total, AVERAGE_PLACES, FORTNIGHT_DAYS);
  const sold = `${dayMonth(view.from)} a ${dayMonth(view.until)}`;
  const coming = `${dayMonth(dayAfter(view.until))} a ${dayMonth(view.next)}`;
  const held = area === "bundles" ? "em montagem" : "em produção nas OS abertas";
  return [
    `Vendeu ${amount(item, item.total)} de ${sold}, média de ${average} por dia, ${pace(item.trend.slope)}.`,
    `Se a tendência se mantiver, vende ${amount(item, item.forecast ?? "0")} de ${coming}.`,
    ...forKits(item, view),
    `Precisa de ${amount(item, item.demand)}. Tem ${amount(item, item.free)} livres e ` +
      `${amount(item, item.inProduction ?? "0")} ${held}.`,
    actionLine(area, item, view, "Em dia: o livre e o que está a caminho cobrem a quinzena."),
  ];
}

/** O que o kit pede do produto: a soma das linhas de kit. */
export function kitDemand(item: FortnightItem): string {
  return item.sources.reduce((sum, s) => (BigInt(sum) + BigInt(itemAt(s.quantity.split("."), 0))).toString(), "0");
}

/** A conta de quem é pedido pelas fichas: matéria-prima, produto intermediário e peça. */
function sheetLines(area: FortnightArea, item: FortnightItem, view: FortnightView): string[] {
  const asked = item.sources.length
    ? "O que vai ser produzido na quinzena pede " +
      amount(item, item.demand) +
      ": " +
      list(item.sources, (s) => amount(item, s.quantity) + " para " + s.name) +
      "."
    : "Nada do que vai ser produzido na quinzena pede " + item.name + ".";
  const held = item.inProduction === null ? "" : " e " + amount(item, item.inProduction) + " em produção";
  return [
    asked,
    "Tem " + amount(item, item.free) + " livres" + held + ".",
    actionLine(area, item, view, "Em dia: o livre cobre o que as fichas pedem."),
    "O uso dos últimos 15 dias (" + amount(item, item.total) + ") aparece só como referência: a conta vem das fichas.",
  ];
}

export function whyTitle(area: FortnightArea, item: FortnightItem): string {
  const action = suggestionText(area, item);
  if (!action) return "Por que " + item.name + " está em dia?";
  return (
    "Por que " +
    action.charAt(0).toLocaleLowerCase("pt-BR") +
    action.slice(1) +
    (item.unit === null ? " " : " de ") +
    item.name +
    "?"
  );
}

/** As linhas do "Por que", na ordem da conta. */
export function whyLines(area: FortnightArea, item: FortnightItem, view: FortnightView): string[] {
  return AREAS[area].sale ? saleLines(area, item, view) : sheetLines(area, item, view);
}
