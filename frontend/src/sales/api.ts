import { urlPath, type ApiClient } from "../shared/api/http";
import type { EntryValues } from "../shared/ui/EntryForm";

export type FinishedProduct = {
  productId: string;
  name: string;
  balance: {
    opening: number;
    produced: number;
    sold: number;
    physical: number;
    reserved: number;
    available: number;
    returned: number;
  };
};
export type SaleStatus = "confirmed" | "shipped" | "cancelled" | "legacy";
export type Sale = {
  id: string;
  productId: string;
  date: string;
  channel: string;
  quantity: number;
  unitPrice: string;
  total: string;
  status: SaleStatus;
  shipped: number;
  adjusted: number;
  inspected: number;
};
export type Dispatch = { id: string; date: string; quantity: number; adjusted: number; inspected: number };

const sale = (id: string) => urlPath("sales", id);
const dispatch = (saleId: string, dispatchId: string) => sale(saleId) + "/" + urlPath("dispatches", dispatchId);

export const salesPaths = {
  products: "sales/products",
  sales: "sales",
  dispatches: (saleId: string) => sale(saleId) + "/dispatches",
};

export const registerSale = (api: ApiClient, id: string, body: EntryValues) => api(sale(id), "PUT", body);

export const registerOpening = (api: ApiClient, id: string, productId: string, quantity: unknown) =>
  api(urlPath("sales", "products", productId, "opening", id), "PUT", { quantity });

export const ship = (api: ApiClient, saleId: string, id: string, body: EntryValues) =>
  api(dispatch(saleId, id), "PUT", body);

export const cancelSale = (api: ApiClient, saleId: string, body: EntryValues) =>
  api(sale(saleId) + "/cancellation", "PUT", body);

export type DispatchRef = { saleId: string; dispatchId: string };

export const adjust = (api: ApiClient, ref: DispatchRef, id: string, body: EntryValues) =>
  api(dispatch(ref.saleId, ref.dispatchId) + "/" + urlPath("adjustments", id), "PUT", body);

export const inspect = (api: ApiClient, ref: DispatchRef, id: string, body: EntryValues) =>
  api(dispatch(ref.saleId, ref.dispatchId) + "/" + urlPath("inspections", id), "PUT", body);
