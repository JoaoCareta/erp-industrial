import type { components } from "@erp/shared/api/schema";
import { formatDate } from "@erp/shared/format/dates";
import { currency, money, priceOf } from "@erp/shared/format/money";
import { pluralOf } from "@erp/shared/domain/plural";
import { shareOf } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { atMost, firstOf, notBefore } from "@erp/shared/ui/entryValues";

/**
 * `registered`: a peça da OS está ligada a uma peça cadastrada; sem vínculo, não vai a terceiros. `steps`: as etapas da peça
 * na OS, uma das quais o terceiro faz (Dia na fábrica, R1-07). `kits`: a OS produz kits; a de produto intermediário não, e só manda
 * peças (A1-42). `productSteps`: as etapas do produto na OS, uma das quais, ou todas, o terceiro faz (achado 9 do manual).
 */
export type SourceOrder = {
  id: string;
  number: number;
  productName: string;
  pieces: { name: string; registered: boolean; steps: string[] }[];
  kits: boolean;
  productSteps: string[];
};
export type ContractUnit = "piece" | "kit";
/** `open`: nada voltou; `partial`: voltou parte e ainda há pendente; `closed`: completo, liberado ou encerrado com a perda. */
export type LotState = "open" | "partial" | "closed";
export const stateLabels: Record<LotState, string> = { open: "Em aberto", partial: "Parcial", closed: "Encerrado" };

/** A lista de lotes: `state` são as situações separadas por vírgula, como o servidor as recebe; vazio são todas. */
export type LotFilter = { q: string; state: string };
/** Os lotes que ainda têm o que receber: é com eles que a tela abre. */
export const OPEN_LOTS = "open,partial";
export type Shipment = {
  id: string;
  state: LotState;
  number: number;
  lotNumber: number;
  piece: string;
  partner: string;
  date: string;
  quantity: number;
  /** Valores ficam `null` quando o perfil não libera os custos. */
  unitPrice: string | null;
  contractUnit: ContractUnit;
  delivered: number;
  pending: number;
  withPartner: number;
  releaseOnCompletion: boolean;
  releasedOn: string | null;
  serviceOnReturned: string | null;
  deliveries: { id: string; date: string; returned: number; lost: number; note: string }[];
  supplements: { id: string; date: string; quantity: number; note: string }[];
  /** Quem mandou o lote; ausente para quem não vê os nomes nas ordens de produção. */
  actorName?: string | null;
};

const unitWords: Record<ContractUnit, readonly [string, string]> = {
  piece: ["peça", "peças"],
  kit: ["produto", "produtos"],
};

/** A unidade do contrato na concordância com [count]: `1 produto`, `2 peças`. */
export const unitOf = (unit: ContractUnit, count: number) => pluralOf(count, ...unitWords[unit]);

/**
 * As remessas por produto da OS: todas as etapas dele (a unidade volta pronta) e cada etapa (ela volta à etapa seguinte da
 * fábrica); sem etapas do produto, só a montagem (achado 9 do manual, decisão de 22/12/2026).
 */
function productOptions(order: SourceOrder, label: string) {
  if (!order.kits) return [];
  const whole = order.productSteps.length ? "Todas as etapas do produto" : "Montagem do produto";
  return [
    { value: order.id + "|kit", label: label + " · " + whole },
    ...order.productSteps.map((step, s) => ({
      value: [order.id, "kit", s].join("|"),
      label: label + " · " + step + " por produto",
    })),
  ];
}

/**
 * Serviço da remessa: `orderId|kit` para todas as etapas do produto, `orderId|kit|etapa` para uma delas ou `orderId|peça|etapa`
 * para a etapa de uma peça que o terceiro faz (R1-07). O valor volta ao servidor como `contractUnit` ou `pieceIndex` e
 * `stepIndex`.
 */
export function serviceOptions(orders: SourceOrder[], label: (number: number) => string) {
  return orders.flatMap((o) => {
    const order = label(o.number) + " · " + o.productName;
    return [
      ...productOptions(o, order),
      ...o.pieces.flatMap((p, i) =>
        p.registered
          ? p.steps.map((step, s) => ({
              value: [o.id, i, s].join("|"),
              label: order + " · " + p.name + " · " + step + " por peça",
            }))
          : [],
      ),
    ];
  });
}

/** A ficha em que a peça da OS se liga ao cadastro: a do kit ou a do produto que a OS faz. */
export function sheetOfOrder(order: Pick<components["schemas"]["ProductionOrder"], "productId" | "bundleLines">) {
  return routes.engineeringSheet(order.bundleLines?.length ? "bundle" : "product", order.productId);
}

/** As OS com peça sem vínculo com o cadastro. A de produto intermediário fica de fora: a ficha dele não tem esse vínculo (achado 10). */
export const unlinkedOrders = (orders: SourceOrder[]) =>
  orders.filter((o) => o.kits && o.pieces.some((p) => !p.registered));

/** Peças das OS sem vínculo com o cadastro, fora das escolhas da remessa. */
export function unregisteredPieces(orders: SourceOrder[], label: (number: number) => string) {
  return orders.flatMap((o) => o.pieces.filter((p) => !p.registered).map((p) => label(o.number) + " · " + p.name));
}

/**
 * O retorno não vem antes do envio nem passa do que está com o terceiro, como o servidor recusa (A1-42); o servidor ainda
 * confere o saldo de cada dia no retorno retroativo.
 */
export const returnCheck = (lot: Shipment) =>
  firstOf(notBefore("date", "do retorno", lot.date, "do envio"), (values) =>
    Number(values.returned) + Number(values.lost) > lot.withPartner
      ? {
          name: "returned",
          text:
            "Devolvidas e perdas passam do que está com o terceiro: até " +
            lot.withPartner +
            " " +
            unitOf(lot.contractUnit, lot.withPartner) +
            ".",
        }
      : null,
  );

/**
 * O complemento não vem antes do envio nem passa das perdas ainda a repor ([remaining]), como o servidor recusa; o servidor
 * ainda confere as perdas a repor na data do complemento retroativo (Terceiro dia, T1-11).
 */
export const supplementCheck = (lot: Shipment, remaining: number) =>
  firstOf(
    notBefore("date", "do complemento", lot.date, "do envio"),
    atMost(
      "quantity",
      remaining,
      (n) => "O complemento passa das perdas a repor: até " + n + " " + unitOf(lot.contractUnit, n) + ".",
    ),
  );

export function serviceOf(choice: string): {
  orderId: string;
  contractUnit?: "kit";
  pieceIndex?: number;
  stepIndex?: number;
} {
  const [orderId = "", index, step] = choice.split("|");
  const stepIndex = step === undefined ? {} : { stepIndex: Number(step) };
  return index === "kit"
    ? { orderId, contractUnit: "kit", ...stepIndex }
    : { orderId, pieceIndex: Number(index), ...stepIndex };
}

/** Totais de uma unidade de contrato somando todos os lotes da fábrica (servidor). */
export type LotSummary = {
  contractUnit: string;
  lots: number;
  planned: number;
  delivered: number;
  pending: number;
  lost: number;
};

/** Peças perdidas pelo terceiro, somadas dos retornos registrados. */
export function lost(lot: Shipment): number {
  return lot.deliveries.reduce((n, d) => n + d.lost, 0);
}

/** "Falta voltar 2 de 3 produtos"; sem pendente, nada. */
export const pendingText = (lot: Shipment) =>
  lot.pending > 0
    ? "Falta voltar " + lot.pending + " de " + lot.quantity + " " + unitOf(lot.contractUnit, lot.quantity)
    : null;

export function completion(lot: Shipment): string {
  return shareOf(lot.delivered, lot.quantity);
}

/** O lote liberado antes de voltar tudo: encerrado com a perda (Terceiro dia, Q1-11). */
const closedWithLoss = (lot: Shipment) => lot.releasedOn !== null && lot.delivered < lot.quantity;

/**
 * "Encerrar com a perda" vale para o lote por conclusão ainda aberto em que nada está com o terceiro e ao menos uma peça voltou
 * (Terceiro dia, Q1-11); é a regra de `ExternalLot.closeWithLoss`, que o servidor confere.
 */
export const canCloseWithLoss = (lot: Shipment) =>
  lot.releaseOnCompletion &&
  lot.releasedOn === null &&
  lot.withPartner === 0 &&
  lot.delivered > 0 &&
  lot.delivered < lot.quantity;

/** O que a confirmação diz: o que volta, o valor liberado (quando visível) e o que não volta e deixa de poder voltar. */
export function closingText(lot: Shipment): string {
  const unit = (n: number) => n + " " + unitOf(lot.contractUnit, n);
  const value = lot.serviceOnReturned == null ? "" : " · " + money(lot.serviceOnReturned);
  return (
    "O lote será liberado pelo que voltou: " +
    unit(lot.delivered) +
    value +
    ". " +
    (lot.pending === 1 ? "Não voltou " : "Não voltaram ") +
    unit(lot.pending) +
    ", e a reposição não virá. Depois de encerrar, o lote não recebe retorno nem complemento."
  );
}

/** Pagamento: valor integral liberado na conclusão, ou serviço pago sobre as peças devolvidas. Sem valor visível, só a data. */
export function paymentText(lot: Shipment): string | null {
  if (lot.releasedOn) {
    const paid = closedWithLoss(lot);
    const units = paid ? lot.delivered : lot.quantity;
    const amount = lot.unitPrice == null ? null : priceOf(lot.unitPrice, units);
    const when = " em " + formatDate(lot.releasedOn);
    if (amount === null) return paid ? "Encerrado com a perda: serviço liberado" + when : "Serviço liberado" + when;
    return (paid ? "Encerrado com a perda: " : "") + currency(amount) + " liberados" + when;
  }
  if (lot.releaseOnCompletion) return "A liberação aguarda a conclusão do lote.";
  if (lot.serviceOnReturned == null) return null;
  return "Serviço sobre peças devolvidas · " + money(lot.serviceOnReturned);
}
