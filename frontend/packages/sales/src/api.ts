import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";
import type { EntryValues } from "@erp/shared/ui/EntryForm";

export type FinishedProduct = {
  productId: string;
  name: string;
  balance: {
    opening: number;
    /** O inventário inicial já foi registrado, mesmo com 0 kits. */
    opened: boolean;
    produced: number;
    sold: number;
    physical: number;
    reserved: number;
    /** Kits retidos por recontagem pendente. */
    disputed: number;
    available: number;
    returned: number;
    /** Kit de produtos (ADR 0028): separados para OS de kit, fora do disponível, e usados nas conferências, fora do físico. */
    bundleSeparated?: number;
    bundleUsed?: number;
  };
};
export type SaleStatus = "confirmed" | "shipped" | "cancelled" | "legacy";
export type Sale = {
  id: string;
  productId: string;
  date: string;
  channel: string;
  /** Vendas anteriores ao cadastro de canais têm só o nome. */
  channelId?: string | null;
  /** Preço de referência por unidade no momento da negociação. */
  referencePrice?: string | null;
  quantity: number;
  /** `null` quando a unidade oculta os preços. */
  unitPrice: string | null;
  total: string | null;
  status: SaleStatus;
  shipped: number;
  adjusted: number;
  inspected: number;
};
export type SalesChannel = { id: string; name: string };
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

export const registerOpening = (api: ApiClient, id: string, productId: string, quantity: unknown) =>
  api(urlPath("sales", "products", productId, "opening", id), "PUT", { quantity });

/** Só administrador: troca o inventário inicial já lançado, com motivo. */
export const correctOpening = (api: ApiClient, productId: string, body: EntryValues) =>
  api(urlPath("sales", "products", productId, "opening", "correction"), "PUT", body);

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

/** Estorna a inspeção lançada errada (Dia na fábrica, A1-36). */
export const reverseInspection = (api: ApiClient, ref: InspectionRef, id: string, body: EntryValues) =>
  api(
    dispatch(ref.saleId, ref.dispatchId) + "/" + urlPath("inspections", ref.inspectionId, "reversals", id),
    "PUT",
    body,
  );
