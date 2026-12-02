import { urlPath, type ApiClient } from "../shared/api/http";

export type CostedProduct = { productId: string; name: string; version: number };
export type Quote = {
  materials: { name: string; quantity: string; unit: string; unitCost: string | null; amount: string | null }[];
  stages: { name: string; minutes: string; rate: string; amount: string }[];
  method: string;
  channel: string;
  external: string;
  materialTotal: string | null;
  labor: string;
  direct: string | null;
  price: string | null;
};
export type Valuation = {
  estimatedUnitCost: string | null;
  estimateSource: string | null;
  finalTotal: string | null;
  finalUnitCost: string | null;
  provisionalValue: string;
  remainingQuantity: string;
  remainingValue: string;
  adjustment: string;
  lossValue: string;
  consumptions: {
    orderId: string;
    reportId: string;
    movementId: string;
    quantity: string;
    value: string;
    adjustment: string;
  }[];
};

const version = (productId: string, v: number | string) => urlPath("costs", "products", productId, "versions", v);
const internalOrder = (orderId: string) => urlPath("costs", "internal-orders", orderId);

export const costPaths = {
  products: "costs/products",
  stages: (productId: string, v: string) => version(productId, v) + "/stages",
  internalOrder,
};

export const simulate = (api: ApiClient, productId: string, v: string, body: unknown) =>
  api<Quote>(version(productId, v) + "/simulation", "POST", body);

export const estimateInternalCost = (api: ApiClient, orderId: string, body: unknown) =>
  api(internalOrder(orderId) + "/estimate", "PUT", body);
