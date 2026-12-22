import { counted, pluralOf } from "@erp/shared/domain/plural";
import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { displayInteger } from "@erp/shared/format/quantity";
import { lost, unitOf, type Shipment } from "./lots";

/** Lotes, enviadas (com os complementos), devolvidas e perdas são do período; `open` é o que falta entregar hoje. */
export type UnitMovement = { lots: number; sent: number; returned: number; lost: number; open: number };
/** Peças e kits nunca se somam; a unidade sem lote no período nem em aberto vem `null`. `payable` é `null` sem ver preços. */
export type PartnerTotals = {
  lots: number;
  openLots: number;
  pieces: UnitMovement | null;
  kits: UnitMovement | null;
  payable: string | null;
};
export type Statement = { partners: { partner: string; totals: PartnerTotals }[]; total: PartnerTotals };

/** `partner` vazio são todos; `by` é o dia que o período conta, o da liberação ou o do envio. As datas podem ficar vazias. */
export type StatementFilter = { partner: string; by: "release" | "dispatch"; from: string; until: string };

/** O resumo abre com todos os terceiros e o que foi liberado do primeiro dia do mês até hoje. */
export const openingFilter = (today: string): StatementFilter => ({
  partner: "",
  by: "release",
  from: today.replace(/\d\d$/, "01"),
  until: today,
});

/** O mesmo terceiro para o servidor: sem contar maiúscula nem acento. */
export const samePartner = (a: string, b: string) => a.localeCompare(b, "pt-BR", { sensitivity: "base" }) === 0;

/**
 * Coluna da tabela. `group` é o cabeçalho de cima; `narrow`, o rótulo na lista da tela estreita, com a unidade; `text`, a
 * coluna de texto, à esquerda.
 */
export type Column = { label: string; group?: string; narrow?: string; text?: true };

const pieces: Column[] = [
  { group: "Peças", label: "Enviadas", narrow: "Peças enviadas" },
  { group: "Peças", label: "Devolvidas", narrow: "Peças devolvidas" },
  { group: "Peças", label: "Perdas", narrow: "Peças perdidas" },
];
const kits: Column[] = [
  { group: "Produtos", label: "Enviados", narrow: "Produtos enviados" },
  { group: "Produtos", label: "Devolvidos", narrow: "Produtos devolvidos" },
  { group: "Produtos", label: "Perdas", narrow: "Produtos perdidos" },
];
const open = (group: string): Column => ({ group, label: "Em aberto hoje", narrow: group + " em aberto hoje" });
const priced = (shown: boolean, ...labels: string[]): Column[] => (shown ? labels.map((label) => ({ label })) : []);

/** Os grupos de colunas à vista: o que não tem número nenhum na tabela fica de fora, em vez de só traços. */
export type Shown = { pieces: boolean; kits: boolean };
const when = <T>(shown: boolean, ...cells: T[]): T[] => (shown ? cells : []);

/** No resumo, a unidade aparece com lote no período ou em aberto; na tabela de lotes, só com lote no período. */
export const shownPartners = ({ pieces, kits }: PartnerTotals): Shown => ({
  pieces: pieces !== null,
  kits: kits !== null,
});
export const shownLots = ({ pieces, kits }: PartnerTotals): Shown => ({
  pieces: !!pieces?.lots,
  kits: !!kits?.lots,
});

export const partnerColumns = (prices: boolean, shown: Shown): Column[] => [
  { label: "Terceiro" },
  { label: "Lotes no período" },
  ...when(shown.pieces, ...pieces, open("Peças")),
  ...when(shown.kits, ...kits, open("Produtos")),
  ...priced(prices, "A pagar"),
];

export const lotColumns = (prices: boolean, shown: Shown): Column[] => [
  { label: "Lote e OS" },
  { label: "Serviço", text: true },
  { label: "Enviado em", text: true },
  { label: "Liberado em", text: true },
  ...when(shown.pieces, ...pieces),
  ...when(shown.kits, ...kits),
  ...priced(prices, "Valor unitário", "A pagar"),
];

const NONE = "—";
const noMovement = pieces.map(() => NONE);
const numbers = (...values: number[]) => values.map((n) => displayInteger(n));
/** Sem lote daquela unidade no período, as três colunas dela ficam com o traço. */
const inPeriod = (unit: UnitMovement | null) =>
  unit && unit.lots > 0 ? numbers(unit.sent, unit.returned, unit.lost) : noMovement;
const openNow = (unit: UnitMovement | null) => (unit ? numbers(unit.open) : [NONE]);
const amount = (value: string | null) => (value === null ? [] : [money(value)]);

/** As células de um terceiro, ou do total, depois do nome. */
export const partnerCells = (totals: PartnerTotals, shown: Shown): string[] => [
  displayInteger(totals.lots),
  ...when(shown.pieces, ...inPeriod(totals.pieces), ...openNow(totals.pieces)),
  ...when(shown.kits, ...inPeriod(totals.kits), ...openNow(totals.kits)),
  ...amount(totals.payable),
];

/** O total de um terceiro no pé da tabela de lotes dele: sem serviço, datas nem valor unitário. */
export const lotTotalCells = ({ pieces, kits, payable }: PartnerTotals, shown: Shown): string[] => [
  "",
  "",
  "",
  ...when(shown.pieces, ...inPeriod(pieces)),
  ...when(shown.kits, ...inPeriod(kits)),
  ...(payable === null ? [] : ["", money(payable)]),
];

/** Só o lote liberado tem valor a pagar; o contrato antigo paga conforme devolve, e o valor dele fica no detalhe do lote. */
function payableText(lot: Shipment, service: string): string {
  if (lot.releasedOn) return money(service);
  return lot.releaseOnCompletion ? "Ainda não liberado" : "Serviço sobre peças devolvidas";
}

/** As células de um lote depois do número dele. */
export function lotCells(lot: Shipment, shown: Shown): string[] {
  const sent = lot.supplements.reduce((sum, s) => sum + s.quantity, lot.quantity);
  const moved = numbers(sent, lot.delivered, lost(lot));
  const kit = lot.contractUnit === "kit";
  return [
    lot.piece,
    formatDate(lot.date),
    lot.releasedOn ? formatDate(lot.releasedOn) : NONE,
    ...when(shown.pieces, ...(kit ? noMovement : moved)),
    ...when(shown.kits, ...(kit ? moved : noMovement)),
    ...(lot.unitPrice === null || lot.serviceOnReturned === null
      ? []
      : [money(lot.unitPrice), payableText(lot, lot.serviceOnReturned)]),
  ];
}

/** O que está em aberto hoje com um terceiro, fora do que a tabela manda pagar; nulo sem nada em aberto. */
export function openText({ openLots, pieces, kits, payable }: PartnerTotals): string | null {
  if (openLots === 0) return null;
  const left = [
    { unit: "piece" as const, count: pieces?.open ?? 0 },
    { unit: "kit" as const, count: kits?.open ?? 0 },
  ]
    .filter(({ count }) => count > 0)
    .map(({ unit, count }) => displayInteger(count) + " " + unitOf(unit, count));
  const waiting = counted(
    openLots,
    "lote deste terceiro ainda não foi liberado",
    "lotes deste terceiro ainda não foram liberados",
  );
  const outside = " e não " + pluralOf(openLots, "entra", "entram") + " no total a pagar";
  return waiting + (payable === null ? "" : outside) + ": " + left.join(" e ") + " a entregar.";
}

/** A tabela vazia diz qual dia o período conta. */
export const emptyText = (by: StatementFilter["by"]) =>
  by === "release" ? "Nenhum lote liberado no período." : "Nenhum lote enviado no período.";
