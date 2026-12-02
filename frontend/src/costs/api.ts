import { urlPath, type ApiClient } from "../shared/api/http";
import type { Channel, ChannelPatch, CostFields } from "./domain/pricing";

/** `visibleFields` ausente: a unidade não restringe campos financeiros. */
export type CostedProduct = { productId: string; name: string; version: number; visibleFields?: CostFields };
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
  channels: (productId?: string) => "costs/channels" + (productId ? "?productId=" + encodeURIComponent(productId) : ""),
};

export const simulate = (api: ApiClient, productId: string, v: string, body: unknown) =>
  api<Quote>(version(productId, v) + "/simulation", "POST", body);

export const estimateInternalCost = (api: ApiClient, orderId: string, body: unknown) =>
  api(internalOrder(orderId) + "/estimate", "PUT", body);

/** Padrões da unidade em `costs/channels/{id}`; referência e taxa fixa do produto em `costs/products/{id}/channels/{id}`. */
export const saveChannel = (api: ApiClient, id: string, patch: ChannelPatch, productId?: string) =>
  api<Channel>(
    productId === undefined
      ? urlPath("costs", "channels", id)
      : urlPath("costs", "products", productId, "channels", id),
    "PATCH",
    patch,
  );
