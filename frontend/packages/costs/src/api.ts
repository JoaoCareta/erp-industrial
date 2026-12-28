import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";
import { minorUnits } from "@erp/shared/format/money";
import type { Channel, ChannelPatch, CostFields } from "./domain/pricing";
import type { MissingCost } from "./domain/unitCost";

/** `visibleFields` ausente: a unidade não restringe campos financeiros. */
export type CostedProduct = { productId: string; name: string; version: number; visibleFields?: CostFields };
/** O produto intermediário com ficha publicada ([calculated]) entra pelo custo calculado; [missing] diz o que falta a esse custo. */
export type Quote = {
  materials: {
    name: string;
    quantity: string;
    unit: string;
    unitCost: string | null;
    amount: string | null;
    calculated: boolean;
  }[];
  stages: { name: string; minutes: string; rate: string; amount: string }[];
  method: string;
  channel: string;
  external: string;
  materialTotal: string | null;
  labor: string;
  direct: string | null;
  price: string | null;
  missing: MissingCost[];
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
  /** Sem estimativa: o custo calculado da ficha do produto intermediário produzido (composição, 6.2). */
  suggestion?: { unitCost: string; source: string } | null;
  consumptions: {
    orderId: string;
    orderNumber: number;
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
  /** As etapas de todas as fichas vigentes (kit, peça e produto intermediário), para o R$/hora de cada uma. */
  allStages: "costs/stages",
  basePrice: (productId: string) => urlPath("costs", "products", productId, "base-price"),
  stages: (productId: string, v: string) => version(productId, v) + "/stages",
  internalOrder,
  /** Custo por unidade calculado da ficha do item; com `draft`, o do rascunho salvo. */
  itemCost: (itemId: string, method: string, draft?: string) =>
    urlPath("costs", "items", itemId) + "?method=" + method + (draft ? "&draft=" + encodeURIComponent(draft) : ""),
  channels: (productId?: string) => "costs/channels" + (productId ? "?productId=" + encodeURIComponent(productId) : ""),
};

/** R$/hora gravado por nome de etapa. */
export const saveStageRates = (api: ApiClient, rates: Record<string, string>) =>
  api(costPaths.stageRates, "PUT", rates);

/** Preço base em centavos; `null` apaga. */
export const saveBasePrice = (api: ApiClient, productId: string, price: number | null) =>
  api(costPaths.basePrice(productId), "PUT", { price });

export const simulate = (api: ApiClient, productId: string, v: string, body: unknown) =>
  api<Quote>(version(productId, v) + "/simulation", "POST", body);

export const estimateInternalCost = (api: ApiClient, orderId: string, body: unknown) =>
  api(internalOrder(orderId) + "/estimate", "PUT", body);

/** Só administrador, com a OS aberta e já estimada: troca a estimativa, com motivo. */
export const correctInternalEstimate = (api: ApiClient, orderId: string, body: unknown) =>
  api(internalOrder(orderId) + "/estimate/correction", "PUT", body);

/** Uma unidade vendida: cada taxa, o total e o líquido em centavos, a margem em pontos-base; nulo é o indisponível. */
export type SaleOutcome = components["schemas"]["SaleOutcome"];

/** O back calcula taxas, líquido e margem da unidade vendida por `price` centavos, com o custo direto, quando há. */
export const saleOutcome = (
  api: ApiClient,
  productId: string,
  channelId: string,
  sale: { price: number; direct: string | null },
) =>
  api<SaleOutcome>(
    urlPath("costs", "products", productId, "channels", channelId, "outcome") +
      "?price=" +
      sale.price +
      (sale.direct === null ? "" : "&direct=" + minorUnits(sale.direct)),
  );

/** Padrões da unidade em `costs/channels/{id}`; referência e taxa fixa do produto em `costs/products/{id}/channels/{id}`. */
export const saveChannel = (api: ApiClient, id: string, patch: ChannelPatch, productId?: string) =>
  api<Channel>(
    productId === undefined
      ? urlPath("costs", "channels", id)
      : urlPath("costs", "products", productId, "channels", id),
    "PATCH",
    patch,
  );
