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
  /** Quem registrou; ausente para quem não vê os nomes no Estoque. */
  actorName?: string | null;
};
export type PurchaseSummary = {
  quantity: string;
  amount: string | null;
  last: string | null;
  average: string | null;
  /** O preço em uso, independente do período; nulo sem o campo de preços ou sem compra nem preço digitado. */
  priceInUse?: PriceInUse | null;
};
/** As compras que contam no estoque, as estornadas ou, vazio, todas. */
export type PurchaseState = "" | "valid" | "reversed";
export type PurchaseFilter = { material: string; supplier: string; from: string; until: string; state: PurchaseState };

export const purchasePaths = {
  materials: "purchases/materials",
  /** Histórico paginado, já filtrado no servidor. [selected] restringe à compra aberta por link. */
  purchases: ({ material, supplier, from, until, state }: PurchaseFilter, selected: string) => {
    const params = new URLSearchParams();
    if (selected) params.set("id", selected);
    if (material) params.set("materialId", material);
    if (supplier) params.set("supplier", supplier);
    if (from) params.set("from", from);
    if (until) params.set("until", until);
    if (state) params.set("state", state);
    return params.size ? "purchases?" + params : "purchases";
  },
  /** O resumo soma só as compras válidas: a situação filtrada na lista não o muda. */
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

/** Grava o preço por unidade digitado (`12.5`), na unidade que a tela mostra, e devolve o preço em uso. */
export const saveMaterialPrice = (api: ApiClient, materialId: string, unitId: string, unitPrice: string) =>
  api<SavedPrice>(urlPath("purchases", "prices", materialId), "PUT", { unitId, unitPrice });
