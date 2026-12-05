import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { Execution } from "./domain/execution";
import type { CreateIntent, ReceiptIntent, ReportIntent } from "./domain/intents";
import type { Correction, Order } from "./domain/order";

const orders = "production-orders";
const order = (id: string) => urlPath(orders, id);

export type FinishedBalance = { received: number; remaining: number; stock: number };
export type InternalBalance = { received: number; remaining: number; lost: number; stock: number };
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
  prior: number;
  counted: number;
  actor: string;
  createdAt: string;
  resolution: string | null;
};

export const productionPaths = {
  orders,
  products: orders + "/products",
  corrections: orders + "/corrections",
  kanban: orders + "/kanban",
  reports: orders + "/reports",
  order,
  execution: (id: string) => order(id) + "/execution",
  finishedReceipts: (id: string) => order(id) + "/finished-receipts",
  receiptLines: (id: string) => order(id) + "/receipt-lines",
};

export const createOrder = (api: ApiClient, intent: CreateIntent) => api<Order>(order(intent.id), "PUT", intent.data);

export const releaseOrder = (api: ApiClient, id: string) => api<Order>(order(id) + "/release", "PUT");

export const closeOrder = (api: ApiClient, id: string, body: unknown) => api(order(id) + "/closure", "PUT", body);

export const reportStage = (api: ApiClient, intent: ReportIntent) =>
  api<Execution>(order(intent.orderId) + "/" + urlPath("reports", intent.requestId), "PUT", intent.data);

export const receiveKits = (api: ApiClient, orderId: string, intent: ReceiptIntent) =>
  api<FinishedBalance>(productionPaths.finishedReceipts(orderId) + "/" + urlPath(intent.id), "PUT", {
    quantity: intent.quantity,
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
