import { urlPath, type ApiClient } from "../shared/api/http";

export const outsourcingPaths = { orders: "outsourcing/orders", shipments: "outsourcing" };

const lot = (id: string) => urlPath("outsourcing", id);

export const dispatchLot = (api: ApiClient, id: string, body: unknown) => api(lot(id), "PUT", body);

export const registerReturn = (api: ApiClient, lotId: string, id: string, body: unknown) =>
  api(lot(lotId) + "/" + urlPath("returns", id), "PUT", body);

export const registerSupplement = (api: ApiClient, lotId: string, id: string, body: unknown) =>
  api(lot(lotId) + "/" + urlPath("supplements", id), "PUT", body);
