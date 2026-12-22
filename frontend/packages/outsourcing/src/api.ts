import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { LotFilter } from "./domain/lots";
import type { StatementFilter } from "./domain/statement";

const lot = (id: string) => urlPath("outsourcing", id);

/** Os filtros na consulta; o campo vazio (todos os terceiros, data aberta, todas as situações) fica de fora. */
function filtered(path: string, filter: Partial<StatementFilter> | LotFilter) {
  const params = new URLSearchParams(Object.entries(filter).filter(([, value]) => value !== ""));
  return params.size ? path + "?" + params : path;
}

export const outsourcingPaths = {
  orders: "outsourcing/orders",
  summary: "outsourcing/summary",
  shipments: (filter: LotFilter) => filtered("outsourcing", filter),
  shipment: lot,
  partners: "outsourcing/partners",
  statement: ({ by, from, until }: StatementFilter) => filtered("outsourcing/statement", { by, from, until }),
  partnerLots: (filter: StatementFilter) => filtered("outsourcing", filter),
};

export const dispatchLot = (api: ApiClient, id: string, body: unknown) => api(lot(id), "PUT", body);

export const registerReturn = (api: ApiClient, lotId: string, id: string, body: unknown) =>
  api(lot(lotId) + "/" + urlPath("returns", id), "PUT", body);

export const registerSupplement = (api: ApiClient, lotId: string, id: string, body: unknown) =>
  api(lot(lotId) + "/" + urlPath("supplements", id), "PUT", body);

export const closeLot = (api: ApiClient, lotId: string, id: string) =>
  api(lot(lotId) + "/" + urlPath("closure", id), "PUT");
