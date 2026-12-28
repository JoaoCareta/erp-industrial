import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { Execution } from "./domain/execution";
import type { CreateIntent, ReceiptIntent, ReportIntent } from "./domain/intents";
import type { Correction } from "./domain/corrections";
import type { Order, OrderStatus } from "./domain/order";

const orders = "production-orders";
const order = (id: string) => urlPath(orders, id);

/**
 * [missing]: os kits que a divergência aberta da OS ainda espera no saldo; nulo sem divergência aberta (A2-27). [lost]: os kits
 * perdidos no roteiro do produto, fora do que falta conferir (R2-02). [produced]: o que o roteiro terminou (R2-09).
 * [checkable]: o "Por conferir", os kits que a conferência interna aceita agora (T2-09, T2-12); sem ele, o que falta do lote.
 */
export type FinishedBalance = {
  received: number;
  remaining: number;
  stock: number;
  lost?: number;
  missing?: number | null;
  produced?: number | null;
  checkable?: number;
  /** As unidades perdidas depois do roteiro do produto; só a OS com [finishedLossAllowed] as aponta (A1). */
  finishedLost?: number;
  finishedLossAllowed?: boolean;
  /** As unidades que se perderam no terceiro que as montou (achado 8 do manual). */
  partnerLost?: number;
};
/** [estimateMissing]: a OS aberta ainda não tem a estimativa de custo que a conferência exige (dia na fábrica, A2-20). */
export type InternalBalance = {
  received: number;
  remaining: number;
  lost: number;
  stock: number;
  estimateMissing?: boolean;
};
export type ReceiptLine = {
  id: string;
  quantity: number;
  effective: number;
  revision: number;
  lost: number;
  actor: string;
  receivedAt: string;
};
export type Adjustment = Correction & {
  receiptId?: string;
  revision?: number;
  prior: number;
  counted: number;
  actor: string;
  createdAt: string;
  resolution: string | null;
};

export const productionPaths = {
  /** As ordens de uma situação; [search]: o número da OS ou parte do nome do produto. */
  list: (status: OrderStatus, search: string) =>
    orders + "?" + new URLSearchParams({ status, ...(search ? { q: search } : {}) }).toString(),
  products: orders + "/products",
  corrections: orders + "/corrections",
  kanban: orders + "/kanban",
  reports: orders + "/reports",
  order,
  execution: (id: string) => order(id) + "/execution",
  finishedReceipts: (id: string) => order(id) + "/finished-receipts",
  receiptLines: (id: string) => order(id) + "/receipt-lines",
  /** Necessário, disponível e falta de cada material da OS (composição, 5.4). */
  materials: (id: string) => order(id) + "/materials",
  /** As OS da ficha na separação do Planejamento, com o que cada uma já separou. */
  separations: (productId: string, version: number) =>
    urlPath("planning", "products", productId, "versions", String(version), "orders"),
  /** Economia, Excesso e Economia líquida da OS, por material e etapa (Economia). */
  consumption: (id: string) => order(id) + "/consumption",
  /** O custo que o encerramento do intermediário calcula e o custo médio dos materiais (dia na fábrica, A2-24). */
  closureCost: (id: string) => order(id) + "/closure-cost",
  /** O previsto exato de concluídas e perdidas na etapa, com o excedente, pela conta da baixa automática (Economia). */
  plannedMaterials: (
    id: string,
    at: { pieceIndex: number; stepIndex: number; quantity: number; lost: number; excess?: number; excessLost?: number },
  ) =>
    order(id) +
    "/planned-materials?" +
    new URLSearchParams(Object.entries(at).map(([k, v]) => [k, String(v)])).toString(),
  /** As OS abertas do produto intermediário, de que a faixa de falta avisa antes de oferecer outra (dia na fábrica, A2-14). */
  open: (productId: string) => orders + "/open?" + new URLSearchParams({ productId }).toString(),
  /** O mesmo aviso antes de criar a OS, pela versão e pelo lote escolhidos. */
  preview: (productId: string, version: number, quantity: string) =>
    orders + "/materials?" + new URLSearchParams({ productId, version: String(version), quantity }).toString(),
};

export const createOrder = (api: ApiClient, intent: CreateIntent) => api<Order>(order(intent.id), "PUT", intent.data);

/** Com [withShortage], "Liberar mesmo assim": o servidor reserva o disponível de cada material e grava a falta na OS. */
export const releaseOrder = (api: ApiClient, id: string, withShortage = false) =>
  api<Order>(order(id) + "/release", "PUT", withShortage ? { withShortage } : undefined);

export const closeOrder = (api: ApiClient, id: string, body: unknown) => api(order(id) + "/closure", "PUT", body);

export const reportStage = (api: ApiClient, intent: ReportIntent) =>
  api<Execution>(order(intent.orderId) + "/" + urlPath("reports", intent.requestId), "PUT", intent.data);

/** Início e fim da tarefa: inicia a etapa para a própria conta; [requestId] é a chave do início, que o cancelamento usa. */
export const startStage = (
  api: ApiClient,
  orderId: string,
  requestId: string,
  at: { pieceIndex: number; stepIndex: number },
) =>
  api<Execution>(order(orderId) + "/" + urlPath("stage-starts", requestId), "PUT", {
    pieceIndex: at.pieceIndex,
    stepIndex: at.stepIndex,
  });

/** Cancela o próprio início [startId], antes do apontamento. */
export const cancelStart = (api: ApiClient, orderId: string, startId: string) =>
  api<Execution>(order(orderId) + "/" + urlPath("stage-starts", startId), "DELETE");

/** Estorno do apontamento [reportId] (Economia): devolve as peças à etapa e o consumo ao estoque; [requestId] o torna repetível. */
export const reverseReport = (api: ApiClient, orderId: string, requestId: string, reportId: string) =>
  api<Execution>(order(orderId) + "/" + urlPath("report-reversals", requestId), "PUT", { reportId });

/** O administrador corrige o tempo do apontamento [reportId] para [minutes]; [requestId] torna a tentativa repetível. */
export const correctWorked = (
  api: ApiClient,
  orderId: string,
  correction: { requestId: string; reportId: string; minutes: number },
) =>
  api(order(orderId) + "/" + urlPath("worked-corrections", correction.requestId), "PUT", {
    reportId: correction.reportId,
    minutes: correction.minutes,
  });

export const receiveKits = (api: ApiClient, orderId: string, intent: ReceiptIntent) =>
  api<FinishedBalance>(productionPaths.finishedReceipts(orderId) + "/" + urlPath(intent.id), "PUT", {
    quantity: intent.quantity,
    ...(intent.lost ? { lost: intent.lost } : {}),
  });

export const receiveIntermediate = (
  api: ApiClient,
  orderId: string,
  id: string,
  body: { quantity: number; lost: number },
) => api(productionPaths.finishedReceipts(orderId) + "/" + urlPath(id), "PUT", body);

export const recount = (api: ApiClient, orderId: string, id: string, body: unknown) =>
  api(order(orderId) + "/" + urlPath("corrections", id), "PUT", body);

export const resolveCorrection = (api: ApiClient, orderId: string, id: string, body: unknown) =>
  api(order(orderId) + "/" + urlPath("corrections", id, "resolution"), "PUT", body);
