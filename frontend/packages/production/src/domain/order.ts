import type { components } from "@erp/shared/api/schema";
import { decimalRefusal, parseDecimal } from "@erp/shared/domain/decimal";
import { orderNumber } from "@erp/shared/format/order";
import { displayQuantity, entryCovering, integerFormat } from "@erp/shared/format/quantity";
import type { Consumption, MaterialUse } from "./execution";

/** A etapa gravada antes do setor e dos parâmetros era só o nome, em texto. */
export type OrderStep = string | components["schemas"]["RouteStep"];
export const stepName = (step: OrderStep) => (typeof step === "string" ? step : step.name);

export type OutputMaterial = {
  materialId: string;
  materialCode: string;
  materialName: string;
  unitId: string;
  unitCode: string;
};
export type PublishedProduct = {
  productId: string;
  code: string;
  name: string;
  version: number;
  outputUnitCode?: string | null;
};
export type CreateOrder = { productId: string; version: number; quantity: number };
/** O maior lote de uma OS, o `Caps.KITS` do back: o campo da Nova OS para nele. */
export const LOT_MAX = 1_000_000;
/** O lote digitado como a OS o aceita: inteiro de 1 a [LOT_MAX], só algarismos; "1e3" e "2.5", que o campo numérico aceita, não. */
export const validLot = (text: string) => /^\d+$/.test(text) && Number(text) >= 1 && Number(text) <= LOT_MAX;
export type OrderStatus = "draft" | "released" | "closed";
export type OrderMaterial = { materialId: string; name: string; unitCode: string; perKit: string; required: string };
export type MaterialShortage = { materialId: string; name: string; unitCode: string; quantity: string };
/** O material diante do livre; [spared] é o que as peças livres do estoque que a OS receberia na liberação poupam. */
export type MaterialAvailability = Omit<OrderMaterial, "perKit"> & {
  available: string;
  shortage: string;
  spared?: string;
};
/** A falta com o disponível do material (só a da OS em rascunho o traz): o negativo, que a entrada cobre antes da OS. */
export type DraftShortage = MaterialShortage & { available?: string };
export type Order = CreateOrder & {
  /** Visão do setor: só o roteiro autorizado, sem materiais, conferência, custos nem encerramento. */
  partial?: boolean;
  /** Decisão do servidor sobre os custos internos; ausente, vale a concessão de custos da unidade. */
  canSeeInternalCosts?: boolean;
  id: string;
  number: number;
  productCode: string;
  productName: string;
  status: OrderStatus;
  closureReason?: string;
  closedAt?: string;
  createdAt: string;
  releasedAt: string | null;
  materials: OrderMaterial[];
  /** [inputs]: os insumos da ficha da peça; a placa do corte traz as placas por corte. */
  pieces: { name: string; perKit: number; steps: OrderStep[]; inputs?: components["schemas"]["PieceInput"][] }[];
  /** Kit de produtos (ADR 0028): os produtos acabados por unidade do kit, no lugar das peças. */
  bundleLines?: components["schemas"]["OrderBundleLine"][];
  /** Roteiro do produto, depois das peças; ausente quando a OS não tem. */
  productSteps?: OrderStep[];
  output?: OutputMaterial | null;
  /** Liberada com falta: o que a liberação "mesmo assim" não reservou. Ausente sem falta. */
  shortages?: MaterialShortage[];
  /** Unidades do lote já conferidas; só na lista das ordens, e ausente na visão do setor. */
  checked?: number;
};
export const statusLabels: Record<OrderStatus, string> = {
  draft: "Rascunho",
  released: "Liberada",
  closed: "Encerrada",
};

/** Os materiais que o disponível não cobre, com a quantidade que falta. */
export const missing = (rows: MaterialAvailability[]): DraftShortage[] =>
  rows.filter((m) => Number(m.shortage) > 0).map((m) => ({ ...m, quantity: m.shortage }));

/**
 * A falta gravada na liberação com o disponível de agora ([rows]): o estoque negativo segue no aviso e somado ao atalho da OS de
 * produto intermediário, como no rascunho (terceiro dia, T2-10).
 */
export const releasedShortages = (
  shortages: MaterialShortage[],
  rows: MaterialAvailability[] | "error" | null,
): DraftShortage[] =>
  shortages.map((s) => ({
    ...s,
    available: Array.isArray(rows) ? rows.find((r) => r.materialId === s.materialId)?.available : undefined,
  }));

/** A unidade de uma quantidade; o produto do kit na prévia da Nova OS vem sem código e se conta em unidades. */
export const unitOf = (quantity: string, unitCode: string) => unitCode || lotUnit({ quantity: Number(quantity) });

/** "4 PL de Placa branca pintada, 100 CX de Caixa". */
export const shortageText = (items: MaterialShortage[]) =>
  items.map((m) => displayQuantity(m.quantity, unitOf(m.quantity, m.unitCode)) + " de " + m.name).join(", ");

/** Unidade do lote: o intermediário produzido ou unidades (também na visão parcial do setor); no singular para 1. */
export function lotUnit(order: { output?: { unitCode: string } | null; partial?: boolean; quantity?: number }) {
  if (order.output) return order.output.unitCode;
  return order.quantity === 1 ? "unidade" : "unidades";
}

/** A unidade do "por" da OS: a do intermediário produzido ou a unidade do produto (`Por PL`, `1 por unidade`). */
export const perUnit = (order: { output?: { unitCode: string } | null }) => order.output?.unitCode ?? "unidade";

/**
 * Produtos com ficha publicada. O seletor mostra o nome da versão mais recente; o comando guarda a
 * versão escolhida.
 */
export function publishedChoices(published: PublishedProduct[], productId: string) {
  const byVersion = [...published].sort((a, b) => a.version - b.version);
  const products = [...new Map(byVersion.map((p) => [p.productId, p])).values()];
  const revisions = byVersion.filter((p) => p.productId === productId).reverse();
  return { products, revisions };
}

/** Produto e quantidade com que a Nova OS abre (composição, 6.3). */
export type OrderStart = { productId: string; quantity: number };

/** A Nova OS aberta por [start] escolhe a última versão da ficha; produto sem ficha publicada abre em branco. */
export function initialChoice(published: PublishedProduct[], start?: OrderStart) {
  const latest = start && publishedChoices(published, start.productId).revisions[0];
  return latest && start
    ? { productId: latest.productId, version: String(latest.version), quantity: String(start.quantity) }
    : { productId: "", version: "", quantity: "" };
}

/** Composição, 6.3: a falta de um produto intermediário com ficha publicada vira a OS dele, pela quantidade que falta inteira para cima. */
export function intermediateProductOrders(items: DraftShortage[], published: PublishedProduct[]) {
  const producible = new Set(published.filter((p) => p.outputUnitCode).map((p) => p.productId));
  return items
    .filter((m) => producible.has(m.materialId))
    .map((m) => ({ ...m, lot: entryCovering(m.quantity, m.available) }));
}

export type OpenOrder = components["schemas"]["OpenOrder"];

/**
 * A OS aberta do produto intermediário na faixa de falta, com o que ainda entrega (dia na fábrica, R2-05): "Já há OS-0003 em andamento,
 * que ainda entrega 2 PL" ou "Já há OS-0004 de 2 PL em rascunho".
 */
export const openOrderText = (open: OpenOrder, unitCode: string) =>
  "Já há " +
  orderNumber(open.number) +
  (open.status === "released"
    ? " em andamento, que ainda entrega " + integerFormat.format(open.remaining) + " " + unitCode
    : " de " + integerFormat.format(open.quantity) + " " + unitCode + " em rascunho");

/** O que falta de fato do produto intermediário: o [lot] da falta menos o que as OS abertas dele ainda entregam (R2-05). */
export const stillMissing = (lot: number, open: OpenOrder[]) => open.reduce((rest, o) => rest - o.remaining, lot);

/** O material está com o estoque negativo, que a entrada cobre antes de chegar à OS (só a OS em rascunho traz o disponível). */
export const isNegative = (m: DraftShortage): m is DraftShortage & { available: string } =>
  (m.available ?? "").startsWith("-");

/** Título da etapa de liberação conforme o estado da OS e o início da execução. */
export function releaseHeading(order: Order, started: boolean): string {
  if (order.status === "closed") return "OS encerrada";
  if (started) return "Em andamento";
  if (order.status === "released" && order.shortages?.length) return "Reserva com falta";
  if (order.status === "released") return order.materials.length ? "Reserva confirmada" : "OS liberada";
  return "Aguardando liberação";
}

export function releaseText(order: Order): string | undefined {
  if (order.partial) return "Roteiro do setor autorizado para esta ordem.";
  if (order.status === "closed") return order.closureReason;
  if (!order.materials.length) return "A liberação desta OS mantém os saldos de estoque.";
  if (order.status === "released" && order.shortages?.length)
    return "Liberada com falta: " + shortageText(order.shortages) + ".";
  if (order.status === "released")
    return `Acompanhe os saldos de material e as etapas ${order.bundleLines?.length ? "do kit" : "das peças"} desta OS.`;
  return "A liberação reserva os materiais da ficha para este lote e mantém o saldo físico.";
}

/** Economia, Excesso e Economia líquida da OS, por material e etapa; o R$ vem nulo sem `orders.data.costs` (Economia). */
export type ConsumptionSummary = components["schemas"]["ConsumptionSummary"];
export type MaterialUsage = components["schemas"]["MaterialUsage"];
export type StepUsage = components["schemas"]["StepUsage"];

/** Casas das quantidades que o servidor manda, as do razão (`Limits.LEDGER_SCALE`). */
const LEDGER_DIGITS = 6;
const scaled = (text: string) => {
  const [whole, fraction = ""] = text.replace(/^-/, "").split(".");
  const units = BigInt(whole + fraction.padEnd(LEDGER_DIGITS, "0").slice(0, LEDGER_DIGITS));
  return text.startsWith("-") ? -units : units;
};

/**
 * A nota do insumo com rendimento, reservado por ciclo inteiro (composição, 7.1; ADR 0022): o "Necessário para a OS" passa de
 * "por unidade × unidades" (0,75 × 20 = 15, reserva 16) e a tela diz por quê. Nos outros, nada.
 */
export function cutRounding(order: Pick<Order, "pieces" | "quantity">, material: OrderMaterial): string | undefined {
  const uses = order.pieces.flatMap((piece) => piece.inputs ?? []).filter((i) => i.materialId === material.materialId);
  const [cycle, ...others] = new Set(uses.flatMap((input) => input.platesPerCut ?? []));
  if (!cycle || scaled(material.required) <= scaled(material.perKit) * BigInt(order.quantity)) return undefined;
  if (others.length) return "Necessário arredondado para ciclos inteiros de cada peça.";
  return `Necessário arredondado: sai de ${cycle} em ${cycle} ${material.unitCode}.`;
}

/** `real − previsto` de uma quantidade do servidor, em decimal exato, sem zeros à direita. */
export function quantityDifference(actual: string, planned: string): string {
  const units = scaled(actual) - scaled(planned);
  const digits = (units < 0n ? -units : units).toString().padStart(LEDGER_DIGITS + 1, "0");
  let end = digits.length;
  while (end > digits.length - LEDGER_DIGITS && digits[end - 1] === "0") end--;
  const fraction = digits.slice(-LEDGER_DIGITS, end);
  return (units < 0n ? "-" : "") + digits.slice(0, -LEDGER_DIGITS) + (fraction ? "." + fraction : "");
}

/**
 * O fim de cada material na OS encerrada: a perda do encerramento (a linha sem etapa do Consumo) e o que voltou ao estoque,
 * o reservado menos o consumo apontado e a perda, nunca abaixo de zero (o consumo além da reserva saiu do livre).
 */
export function closedMaterial(material: MaterialUse, summary: ConsumptionSummary | null) {
  const usage = summary?.materials.find((m) => m.materialId === material.materialId);
  const loss = usage?.steps.find((step) => step.pieceIndex === null)?.actual ?? "0";
  const returned = quantityDifference(quantityDifference(material.initial, material.consumed), loss);
  return { loss, returned: returned.startsWith("-") ? "0" : returned };
}

/** Um material na conferência do encerramento: o previsto, o já baixado, a sobra que volta ao livre e a perda digitada. */
export type ClosureRow = Pick<MaterialUse, "materialId" | "name" | "unitCode"> & {
  /** Nulo no material reservado sem apontamento: o resumo não o traz. */
  planned: string | null;
  actual: string;
  leftover: string;
  loss: string;
};

/**
 * A conferência abre sem perda, com cada material reservado da OS: o previsto dos apontamentos (nulo no material sem
 * apontamento), o já baixado e a sobra, que é a reserva restante e nunca fica negativa.
 */
export function closureDefaults(summary: ConsumptionSummary, materials: MaterialUse[]): ClosureRow[] {
  return materials.map(({ materialId, name, unitCode, consumed, remaining }) => ({
    materialId,
    name,
    unitCode,
    planned: summary.materials.find((m) => m.materialId === materialId)?.planned ?? null,
    actual: consumed,
    leftover: remaining.startsWith("-") ? "0" : remaining,
    loss: "",
  }));
}

/** A perda de cada material com valor maior que zero, para o encerramento; o vazio e o zero não perdem nada. */
export function closureLosses(rows: { materialId: string; loss: string }[]): Consumption[] | string {
  const losses: Consumption[] = [];
  for (const { materialId, loss } of rows) {
    if (loss.trim() === "") continue;
    const quantity = parseDecimal(loss);
    if (quantity === null) return decimalRefusal(loss, "Informe a perda de cada material com até duas casas decimais.");
    if (/[1-9]/.test(quantity)) losses.push({ materialId, quantity });
  }
  return losses;
}

/**
 * O saldo de cada material que a perda digitada deixa negativo: o disponível ([rows]) mais a sobra da OS, que volta ao livre,
 * menos a perda. A perda vazia ou fora do formato não avisa.
 */
export function closureNegatives(lines: ClosureRow[], rows: MaterialAvailability[]) {
  return lines.flatMap(({ materialId, name, unitCode, leftover, loss }) => {
    const [typed, free] = [parseDecimal(loss), rows.find((row) => row.materialId === materialId)?.available];
    if (!typed || !free || !/[1-9]/.test(typed)) return [];
    const balance = quantityDifference(free, quantityDifference(typed, leftover));
    return balance.startsWith("-") ? [{ materialId, name, balance: displayQuantity(balance, unitCode) }] : [];
  });
}

/**
 * A sobra que volta ao livre depois da perda digitada: o servidor baixa a perda da reserva primeiro, então é
 * `max(sobra − perda, 0)`; a perda vazia ou fora do formato não desconta nada.
 */
export function closureLeftover(leftover: string, loss: string): string {
  const typed = parseDecimal(loss);
  if (typed === null) return leftover;
  const rest = quantityDifference(leftover, typed);
  return rest.startsWith("-") ? "0" : rest;
}

/** Conferido de total; a OS na visão do setor não traz o conferido, e a coluna sai quando nenhuma traz a OS inteira. */
export const progressText = ({ checked, quantity }: Order) =>
  checked === undefined ? "—" : integerFormat.format(checked) + " de " + integerFormat.format(quantity);
