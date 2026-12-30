import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";
import type { EntryValues } from "@erp/shared/ui/EntryForm";

export type FinishedProduct = components["schemas"]["ProductBalance"];
export type SaleStatus = Sale["status"];
export type Sale = components["schemas"]["Sale"];
export type SalesChannel = components["schemas"]["SalesChannelOption"];
export type ProductChannelTerms = components["schemas"]["ProductChannelTerms"];
export type SaleChannelTerms = components["schemas"]["SaleChannelTerms"];
export type Dispatch = components["schemas"]["SaleDispatch"];
export type Inspection = components["schemas"]["SaleInspection"];

const sale = (id: string) => urlPath("sales", id);
const dispatch = (saleId: string, dispatchId: string) => sale(saleId) + "/" + urlPath("dispatches", dispatchId);

export const salesPaths = {
  products: "sales/products",
  /** Histórico paginado; [q] busca no servidor por produto, canal ou data. */
  sales: (q: string) => (q ? "sales?q=" + encodeURIComponent(q) : "sales"),
  sale: (saleId: string) => sale(saleId),
  /** Canais habilitados para novas vendas. */
  channels: "sales/channels",
  /** Preço sugerido e taxas de cada produto por canal habilitado. */
  terms: "sales/channel-terms",
  dispatches: (saleId: string) => sale(saleId) + "/dispatches",
};

export const registerSale = (api: ApiClient, id: string, body: EntryValues) => api(sale(id), "PUT", body);

export const ship = (api: ApiClient, saleId: string, id: string, body: EntryValues) =>
  api(dispatch(saleId, id), "PUT", body);

export const cancelSale = (api: ApiClient, saleId: string, body: EntryValues) =>
  api(sale(saleId) + "/cancellation", "PUT", body);

export type DispatchRef = { saleId: string; dispatchId: string };

export const adjust = (api: ApiClient, ref: DispatchRef, id: string, body: EntryValues) =>
  api(dispatch(ref.saleId, ref.dispatchId) + "/" + urlPath("adjustments", id), "PUT", body);

export const inspect = (api: ApiClient, ref: DispatchRef, id: string, body: EntryValues) =>
  api(dispatch(ref.saleId, ref.dispatchId) + "/" + urlPath("inspections", id), "PUT", body);

export type InspectionRef = DispatchRef & { inspectionId: string };

/** Estorna a inspeção lançada errada. */
export const reverseInspection = (api: ApiClient, ref: InspectionRef, id: string, body: EntryValues) =>
  api(
    dispatch(ref.saleId, ref.dispatchId) + "/" + urlPath("inspections", ref.inspectionId, "reversals", id),
    "PUT",
    body,
  );
