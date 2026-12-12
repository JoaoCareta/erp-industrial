import { urlPath, type ApiClient } from "@erp/shared/api/http";

const lot = (id: string) => urlPath("outsourcing", id);

export const outsourcingPaths = {
  orders: "outsourcing/orders",
  summary: "outsourcing/summary",
  shipments: (q: string) => (q ? "outsourcing?q=" + encodeURIComponent(q) : "outsourcing"),
  shipment: lot,
};

export const dispatchLot = (api: ApiClient, id: string, body: unknown) => api(lot(id), "PUT", body);

export const registerReturn = (api: ApiClient, lotId: string, id: string, body: unknown) =>
  api(lot(lotId) + "/" + urlPath("returns", id), "PUT", body);

export const registerSupplement = (api: ApiClient, lotId: string, id: string, body: unknown) =>
  api(lot(lotId) + "/" + urlPath("supplements", id), "PUT", body);

export const closeLot = (api: ApiClient, lotId: string, id: string) =>
  api(lot(lotId) + "/" + urlPath("closure", id), "PUT");
