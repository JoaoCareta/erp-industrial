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
/** Material da ficha na simulação, com o preço gravado pela fábrica (reais por unidade de referência). */
export type SimulationMaterial = { id: string; name: string; unit: string; perKit: string; price?: string | null };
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
  stageRates: "costs/stage-rates",
  basePrice: (productId: string) => urlPath("costs", "products", productId, "base-price"),
  stages: (productId: string, v: string) => version(productId, v) + "/stages",
  materials: (productId: string, v: string) => version(productId, v) + "/materials",
  materialPrices: "costs/material-prices",
  internalOrder,
  channels: (productId?: string) => "costs/channels" + (productId ? "?productId=" + encodeURIComponent(productId) : ""),
};

/** R$/hora gravado por nome de etapa. */
export const saveStageRates = (api: ApiClient, rates: Record<string, string>) =>
  api(costPaths.stageRates, "PUT", rates);

/** Preço digitado por id de material. */
export const saveMaterialPrices = (api: ApiClient, prices: Record<string, string>) =>
  api(costPaths.materialPrices, "PUT", prices);

/** Preço base em centavos; `null` apaga. */
export const saveBasePrice = (api: ApiClient, productId: string, price: number | null) =>
  api(costPaths.basePrice(productId), "PUT", { price });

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
