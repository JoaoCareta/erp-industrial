import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { PriceInUse, SavedPrice } from "@erp/shared/domain/priceInUse";

export type PurchaseMaterial = { id: string; name: string; unitId: string; unitCode: string; canReceive: boolean };
export type Purchase = {
  id: string;
  materialId: string;
  date: string;
  supplier: string;
  quantity: string;
  /** Ausente quando o perfil não libera os valores. */
  amount?: string | null;
  /** O valor total pela quantidade, em reais; ausente como o [amount]. */
  unitPrice?: string | null;
  reversed: boolean;
};
export type PurchaseSummary = {
  quantity: string;
  amount: string | null;
  last: string | null;
  average: string | null;
  /** O preço em uso, independente do período; nulo sem o campo de preços ou sem compra nem preço digitado. */
  priceInUse?: PriceInUse | null;
};
export type PurchaseFilter = { material: string; supplier: string; from: string; until: string };

export const purchasePaths = {
  materials: "purchases/materials",
  /** Histórico paginado, já filtrado no servidor. [selected] restringe à compra aberta por link. */
  purchases: ({ material, supplier, from, until }: PurchaseFilter, selected: string) => {
    const params = new URLSearchParams();
    if (selected) params.set("id", selected);
    if (material) params.set("materialId", material);
    if (supplier) params.set("supplier", supplier);
    if (from) params.set("from", from);
    if (until) params.set("until", until);
    return params.size ? "purchases?" + params : "purchases";
  },
  summary: ({ material, supplier, from, until }: PurchaseFilter) => {
    const params = new URLSearchParams({ materialId: material, supplier });
    if (from) params.set("from", from);
    if (until) params.set("until", until);
    return "purchases/summary?" + params;
  },
};

export const registerPurchase = (api: ApiClient, id: string, body: unknown) =>
  api(urlPath("purchases", id), "PUT", body);

export const reversePurchase = (api: ApiClient, id: string) => api(urlPath("purchases", id, "reversal"), "PUT");

/** Grava o preço por unidade digitado (`12.5`) e devolve o preço em uso. */
export const saveMaterialPrice = (api: ApiClient, materialId: string, unitPrice: string) =>
  api<SavedPrice>(urlPath("purchases", "prices", materialId), "PUT", { unitPrice });
