import { pluralOf } from "@erp/shared/domain/plural";
import { money } from "@erp/shared/format/money";
import { displayInteger, displayQuantity, kits } from "@erp/shared/format/quantity";
import type { PartStockRow, StockProduct } from "../api";
import type { StockMaterial } from "./movements";
import { partStageLabel } from "./partStages";

/** Uma quantidade já escrita com a unidade; [short]: abaixo de zero. */
export type BalanceCell = { label: string; text: string; short?: boolean };
/** Uma linha da tabela de saldos; [id] é o item que ela abre, repetido nas linhas das etapas da peça. */
export type BalanceRow = { key: string; id: string; code: string; title: string; cells: BalanceCell[] };

export const NOT_OPENED = "Sem inventário inicial";
const NOTHING = "—";

type Amounts = Pick<StockMaterial, "opened"> & Record<"physical" | "reserved" | "available", string | number>;

/** Físico, reservado e disponível; sem inventário inicial, o zero não é um saldo contado e a célula diz isso. */
export function balanceCells(item: Amounts, show: (amount: string) => string): BalanceCell[] {
  const cell = (label: string, amount: string | number, missing: string) => {
    const text = String(amount);
    return { label, text: item.opened || Number(text) ? show(text) : missing, short: text.startsWith("-") };
  };
  return [
    cell("Físico", item.physical, NOT_OPENED),
    cell("Reservado", item.reserved, NOTHING),
    cell("Disponível", item.available, NOTHING),
  ];
}

const materialRow = (item: StockMaterial): BalanceRow => ({
  key: item.id,
  id: item.id,
  code: item.code,
  title: item.name,
  cells: balanceCells(item, (amount) => displayQuantity(amount, item.unitCode)),
});

export const productCells = (item: Amounts) => balanceCells(item, (amount) => kits(Number(amount)));

const isShort = (row: BalanceRow) => row.cells.some((cell) => cell.short);
/** O negativo pede ação: vem antes dos demais, sem mudar a ordem de cada grupo. */
const negativeFirst = <T>(items: T[], short: (item: T) => boolean) => [
  ...items.filter(short),
  ...items.filter((item) => !short(item)),
];

export const materialRows = (items: StockMaterial[]) => negativeFirst(items.map(materialRow), isShort);

export const productRows = (items: StockProduct[]) =>
  negativeFirst(
    items.map((item) => ({ key: item.id, id: item.id, code: item.code, title: item.name, cells: productCells(item) })),
    isShort,
  );

/** `1 peça`, `1.200 peças`. */
export const pieces = (count: number) => displayInteger(count) + " " + pluralOf(count, "peça", "peças");

type PartAmounts = { physical: number; reserved: number; free: number };
export const partCells = (part: PartAmounts): BalanceCell[] => [
  { label: "Em estoque", text: pieces(part.physical), short: part.physical < 0 },
  { label: "Reservadas", text: pieces(part.reserved) },
  { label: "Livres", text: pieces(part.free), short: part.free < 0 },
];

const costCell = (cost: string | null) => ({ label: "Custo médio", text: cost === null ? "sem custo" : money(cost) });

/**
 * A peça pronta e uma linha por etapa em que ela parou. O servidor manda o custo médio só a quem vê custos
 * (`stock.data.costs`): sem nenhum custo na lista, a coluna some em vez de dizer "sem custo" a quem não pode ver.
 */
export function partRows(items: PartStockRow[]): BalanceRow[] {
  const costs = items.some((row) => [row, ...row.stages].some((at) => at.averageCost !== null));
  const cells = (at: PartAmounts & { averageCost: string | null }) => [
    ...partCells(at),
    ...(costs ? [costCell(at.averageCost)] : []),
  ];
  return negativeFirst(items, (row) => row.physical < 0 || row.free < 0).flatMap((row) => [
    { key: row.partId, id: row.partId, code: row.code, title: row.name, cells: cells(row) },
    ...row.stages.map((stage) => ({
      key: row.partId + " " + stage.stage,
      id: row.partId,
      code: "",
      title: partStageLabel(row.name, stage.stage),
      cells: cells(stage),
    })),
  ]);
}

/** Produtos cuja ficha vigente usa alguma peça da lista, sem repetir, em ordem de nome. */
export function productsOf(rows: PartStockRow[]) {
  const names = new Map<string, string>();
  for (const row of rows) for (const use of row.usedIn) names.set(use.productId, use.productName);
  return [...names].sort((a, b) => a[1].localeCompare(b[1], "pt-BR"));
}

/** Os itens com [query] no código ou no nome. */
export function found<T extends { code: string; name: string }>(items: T[], query: string): T[] {
  const needle = query.trim().toLocaleLowerCase("pt-BR");
  return items.filter((item) => (item.code + " " + item.name).toLocaleLowerCase("pt-BR").includes(needle));
}
