import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";

const sheet = (productId: string, version: string) => urlPath("planning", "products", productId, "versions", version);

export type ReplenishmentResult = components["schemas"]["Restock"];

export const planningPaths = {
  products: "planning/products",
  fortnight: "planning/fortnight",
  stockMaterials: "stock/materials",
  capacity: (productId: string, version: string) => sheet(productId, version) + "/capacity",
  orders: (productId: string, version: string) => sheet(productId, version) + "/orders",
  replenishment: (query: URLSearchParams) => "planning/replenishment?" + query,
};

export const separate = (api: ApiClient, orderId: string, id: string, quantity: number) =>
  api(urlPath("planning", "orders", orderId, "separations", id), "PUT", { quantity });

export const cancelSeparation = (api: ApiClient, orderId: string, separationId: string) =>
  api(urlPath("planning", "orders", orderId, "separations", separationId, "cancellation"), "PUT");
