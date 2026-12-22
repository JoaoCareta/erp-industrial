import { pluralOf } from "@erp/shared/domain/plural";
import { INT_MAX } from "@erp/shared/commands/intent";
import { integerFormat } from "@erp/shared/format/quantity";
import { stageName } from "@erp/shared/navigation/routes";
import type { Execution, ExcessTo, PieceProgress, ReportData, StageReport, StepProgress } from "./execution";
import type { Card } from "./kanban";

/** As contagens de um apontamento: o lote (`quantity`, `lost`) e o excedente além dele (`excess`, `excessLost`). */
export type ReportCounts = { quantity: number; lost: number; excess: number; excessLost: number };

type ExcessOf = Partial<Pick<StageReport, "excess" | "excessLost" | "excessTo">>;

const amount = (value: string | number) => integerFormat.format(BigInt(value));

/** Concluídas e perdidas inteiras, não negativas e somando ao menos uma peça. */
const countable = (quantity: number, lost: number) =>
  [quantity, lost].every((n) => Number.isInteger(n) && n >= 0) && quantity + lost >= 1;

/**
 * O teto das peças da etapa: o saldo dela (o lote e o excedente disponíveis); na primeira, o saldo e, à parte, o excedente
 * que o lote da peça ([lot]) ainda deixa nascer.
 */
function countRefusal(available: number, extra: number, lot: number | null, kits: boolean): string {
  const counted = kits ? "unidades concluídas ou perdidas" : "peças concluídas ou perdidas";
  const whole = "Informe " + counted + " como quantidade inteira, somando até ";
  if (lot === null) return whole + Math.min(available + extra, INT_MAX) + " (saldo da etapa).";
  return whole + available + " (saldo da etapa), mais até " + lot + " de excedente (o lote da peça).";
}

/**
 * Reparte as peças digitadas entre o lote e o excedente, o lote primeiro (Decisão 1 do plano do estoque de peças): só há
 * excedente quando concluídas mais perdidas esgotam o disponível. Em toda etapa, inclusive a primeira, as concluídas completam
 * o lote antes (o kit precisa delas) e a perda que sobra é do excedente; só a perda que passa do excedente fica com o lote. Na
 * primeira, [lot] (o lote da peça) limita o excedente que nasce com o perdido dele. Devolve a recusa do servidor quando não cabe.
 * `step.kits`: o roteiro do produto conta unidades, e a recusa também (dia na fábrica, A2-22).
 */
export function splitReport(
  step: StepProgress & { kits?: boolean },
  lot: number | null,
  quantity: number,
  lost: number,
): ReportCounts | string {
  const available = Number(step.available);
  const extra = lot ?? Number(step.excess ?? 0);
  const total = quantity + lost;
  if (!countable(quantity, lost) || (!extra && total > available))
    return countRefusal(available, extra, lot, !!step.kits);
  if (total <= available) return { quantity, lost, excess: 0, excessLost: 0 };
  const lotLost = Math.max(available - quantity, 0);
  const counts = {
    quantity: available - lotLost,
    lost: lotLost,
    excess: quantity - available + lotLost,
    excessLost: lost - lotLost,
  };
  if (counts.excess + counts.excessLost <= extra) return counts;
  if (lot === null) return `Excedente acima do disponível nesta etapa (${extra}).`;
  // Dia na fábrica, A2-17: na primeira etapa, a recusa diz antes quantas a pessoa informou e quantas a etapa tem.
  return `Você informou ${amount(total)} peças, mas só há ${amount(available)} nesta etapa (e até mais ${amount(lot)} de excedente, o lote da peça).`;
}

/** O padrão do ListFormat é a conjunção longa: "a, b e c". */
const list = new Intl.ListFormat("pt-BR");

/** Onde nasce o excedente ([lot], o lote da peça na primeira etapa; nulo nas outras) e para onde ele vai. */
type ExcessBirth = { lot: number | null; last: boolean; next: string | null; choice: ExcessTo | null };

/**
 * Terceiro dia, T2-06: as peças além do saldo da primeira etapa nascem excedente, e "40 em vez de 4" não passa calado. Antes de
 * gravar, a tela diz o que fica no lote e para onde vai o excedente (o estoque, na última etapa ou por escolha; senão a etapa
 * seguinte) e pede confirmação: "Você informou 40 peças: 20 do lote e 20 de excedente para o estoque."; sem excedente que
 * nasça, nada.
 */
export function excessWarning(counts: ReportCounts | null, { lot, last, next, choice }: ExcessBirth): string {
  if (!counts || lot === null || (!counts.excess && !counts.excessLost)) return "";
  const { quantity, lost, excess, excessLost } = counts;
  const to = last || choice === "stock" ? "o estoque" : (next ?? "a próxima etapa");
  const total = quantity + lost + excess + excessLost;
  const parts = [amount(quantity + lost) + " do lote"];
  if (excess) parts.push(amount(excess) + " de excedente para " + to);
  if (excessLost) parts.push(amount(excessLost) + " de excedente " + pluralOf(excessLost, "perdida", "perdidas"));
  return "Você informou " + amount(total) + " " + pluralOf(total, "peça", "peças") + ": " + list.format(parts) + ".";
}

/**
 * Terceiro dia, T2-07 e Q2-04: o que o estorno faz com as peças do apontamento. O lote (concluídas e perdidas) volta à etapa; o
 * excedente volta à etapa aonde chegou, mas na primeira, onde nasceu, ele se desfaz: "O estorno devolve 20 peças à etapa,
 * desfaz o excedente de 20 peças e devolve o consumo ao estoque.". No roteiro do produto ([kits]) a contagem é em unidades, e o
 * consumo ao estoque só entra quando o apontamento baixou material ([consumed]).
 */
export function reversalText(report: ReportData, kits = false, consumed = true): string {
  const { lot, extra } = reportTotals(report);
  const units = (n: number) =>
    amount(n) + " " + (kits ? pluralOf(n, "unidade", "unidades") : pluralOf(n, "peça", "peças"));
  if (report.stepIndex > 0 || !extra) {
    const returned = [lot ? units(lot) : "", extra ? amount(extra) + " de excedente" : ""].filter(Boolean);
    return (
      "O estorno devolve " + list.format(returned) + " à etapa" + (consumed ? " e o consumo ao estoque" : "") + "."
    );
  }
  const undone = lot ? ["devolve " + units(lot) + " à etapa"] : [];
  const back = consumed ? ["devolve o consumo ao estoque"] : [];
  return "O estorno " + list.format([...undone, "desfaz o excedente de " + units(extra), ...back]) + ".";
}

/** O lote (concluídas e perdidas) e o excedente (feito e perdido) de um apontamento. */
const reportTotals = ({ quantity, lost, excess, excessLost }: ReportData) => ({
  lot: quantity + (lost ?? 0),
  extra: (excess ?? 0) + (excessLost ?? 0),
});

/**
 * Para onde o excedente da etapa pode ir: [last] é a última etapa da peça (entra pronto no estoque) e [next] o nome da etapa
 * seguinte, quando o setor a vê.
 */
export function excessRoute(piece: PieceProgress, step: StepProgress): { last: boolean; next: string | null } {
  const last = piece.includesLastStep !== false && piece.steps.at(-1)?.stepIndex === step.stepIndex;
  const next = last ? undefined : piece.steps.find((s) => s.stepIndex === step.stepIndex + 1);
  return { last, next: next ? stageName(next.name) : null };
}

/** `100` ou `100 + 5 excedente`: o lote disponível no cartão e o excedente além dele; o concluído só conta o lote. */
export function cardAmount({ step, finished }: Card): string {
  if (finished) return amount(step.completed);
  const excess = step.excess ?? "0";
  return amount(step.available) + (excess === "0" ? "" : " + " + amount(excess) + " excedente");
}

/**
 * `30 para fazer`, `100 + 5 excedente para fazer`, `1 concluída`: o [cardAmount] com a palavra (pedido do cliente, 22/12) no
 * número certo; a unidade concluída diz o nome, `19 unidades concluídas` (terceiro dia, T2-15).
 */
export function cardCount(card: Card): string {
  const { step, finished } = card;
  const done = Number(step.completed);
  if (finished && card.piece.product)
    return cardAmount(card) + " " + pluralOf(done, "unidade concluída", "unidades concluídas");
  if (finished) return cardAmount(card) + " " + pluralOf(done, "concluída", "concluídas");
  return cardAmount(card) + " para fazer";
}

/** As peças do lote que o estoque já entregou adiante da etapa e não passam por ela; sem nenhuma, zero. */
export const coveredByStock = (step: StepProgress) => Number(step.coveredByStock ?? 0);

/**
 * `150 pedidas − 120 do estoque`: de onde saiu o que há para fazer na etapa, quando o estoque cobre parte do lote (pedido do
 * cliente, 22/12). Com a etapa em andamento, a conta segue até o número do cartão: `− 10 feitas`, `− 5 não chegaram`.
 */
export function stockAccount({ piece, step, finished }: Card): string {
  const stock = coveredByStock(step);
  if (finished || !stock) return "";
  const [done, lost, away] = [step.completed, step.lost, step.withPartner].map((n) => Number(n ?? 0));
  const missing = Number(piece.total) - stock - done - lost - away - Number(step.available);
  const taken: [number, string][] = [
    [stock, "do estoque"],
    [done, pluralOf(done, "feita", "feitas")],
    [lost, pluralOf(lost, "perdida", "perdidas")],
    [away, "no terceiro"],
    [missing, pluralOf(missing, "não chegou", "não chegaram")],
  ];
  const parts = taken.filter(([count]) => count > 0).map(([count, what]) => amount(count) + " " + what);
  return [amount(piece.total) + " pedidas", ...parts].join(" − ");
}

/** Mais peças apontadas do que a etapa recebeu (um estorno na etapa anterior, por exemplo): o disponível fica negativo. */
export const overReported = (step: Pick<StepProgress, "available">) => step.available.startsWith("-");
export const overReportedNote = "Apontado além do recebido. Confira.";

/** `5 do estoque`: as peças que a OS recebeu do estoque nesta etapa, já contadas no disponível. */
export const fromStockNote = (step: StepProgress) =>
  !step.fromStock || step.fromStock === "0" ? "" : amount(step.fromStock) + " do estoque";

/** `4 no terceiro`: as peças do lote com terceiros nesta etapa (R1-07), já fora do disponível. */
export const partnerNote = (step: StepProgress) =>
  !step.withPartner || step.withPartner === "0" ? "" : amount(step.withPartner) + " no terceiro";

/**
 * `4 feitas no terceiro · 1 perdida no terceiro`: o que o terceiro devolveu e perdeu na etapa (R1-07) entra no concluído e no
 * perdido sem apontamento; é o que sobra do total depois dos apontamentos vivos (terceiro dia, Q2-06).
 */
export function partnerWork(step: StepProgress, reports: StageReport[]): string {
  const live = reports.filter((r) => !r.reversed);
  const done = Number(step.completed) - live.reduce((sum, r) => sum + r.quantity, 0);
  const lost = Number(step.lost ?? 0) - live.reduce((sum, r) => sum + (r.lost ?? 0), 0);
  return [
    done > 0 ? amount(done) + " " + pluralOf(done, "feita", "feitas") + " no terceiro" : "",
    lost > 0 ? amount(lost) + " " + pluralOf(lost, "perdida", "perdidas") + " no terceiro" : "",
  ]
    .filter(Boolean)
    .join(" · ");
}

/** ` + 5 excedente · segue`: o excedente concluído e o destino dele; na última etapa ele vai para o estoque. */
export function excessNote({ excess, excessTo }: ExcessOf) {
  if (!excess) return "";
  return " + " + amount(excess) + " excedente · " + (excessTo === "next" ? "segue" : "estoque");
}

/**
 * `2 + 1 excedente`, `1 excedente` ou `2`: as perdidas do lote e as do excedente; sem perdida do lote, só o excedente, sem o
 * "0 +" (dia na fábrica, A2-22).
 */
export function lostAmount({ lost = 0, excessLost }: ExcessOf & { lost?: number }): string {
  if (!excessLost) return amount(lost);
  return (lost ? amount(lost) + " + " : "") + amount(excessLost) + " excedente";
}

/**
 * `100 peças + 5 excedente · segue · 2 + 1 excedente perdidas` (`1 peça`, `1 perdida`): o apontamento, pendente ou gravado; no
 * roteiro do produto ([kits]), `10 unidades · 1 perdida` (dia na fábrica, A2-22).
 */
export function pendingCounts(data: ReportData, kits = false): string {
  const lostTotal = (data.lost ?? 0) + (data.excessLost ?? 0);
  const words = kits ? ["unidade", "unidades", "perdida", "perdidas"] : ["peça", "peças", "perdida", "perdidas"];
  const lost = lostTotal ? " · " + lostAmount(data) + " " + pluralOf(lostTotal, words[2], words[3]) : "";
  return amount(data.quantity) + " " + pluralOf(Number(data.quantity), words[0], words[1]) + excessNote(data) + lost;
}

/** O [pendingCounts] do apontamento na OS: em unidades quando ele é do roteiro do produto. */
export const reportCounts = (work: Execution, data: ReportData) =>
  pendingCounts(data, !!work.pieces.find((piece) => piece.pieceIndex === data.pieceIndex)?.product);

/** Os rótulos das contagens do apontamento: unidades no roteiro do produto (dia na fábrica, A2-22), peças nos outros. */
export const countLabels = (piece: PieceProgress) =>
  piece.product
    ? { done: "Unidades concluídas", lost: "Unidades perdidas" }
    : { done: "Peças concluídas", lost: "Peças perdidas" };

/** Os dois campos das contagens do apontamento. */
export type CountField = "pieces" | "losses";

/**
 * Os campos que a recusa das contagens ([splitReport]) aponta: o que não é inteiro não negativo; senão os preenchidos, que
 * passam do teto; sem nenhum preenchido, "Peças concluídas".
 */
export function refusedCounts(typed: Record<CountField, string>): CountField[] {
  const fields: CountField[] = ["pieces", "losses"];
  const count = (field: CountField) => Number(typed[field] || 0);
  const malformed = fields.filter((f) => !Number.isInteger(count(f)) || count(f) < 0);
  if (malformed.length) return malformed;
  const filled = fields.filter((f) => count(f) > 0);
  return filled.length ? filled : ["pieces"];
}
