import { urlPath, type ApiClient } from "@erp/shared/api/http";

const sheet = (productId: string, version: string) => urlPath("planning", "products", productId, "versions", version);

export type WeeklyMaterial = {
  materialId: string;
  name: string;
  unit: string;
  physical: string;
  reserved: string;
  available: string;
  consumed: string;
  reorder: boolean;
};
export type WeeklySnapshot = { asOf: string; expiresAt?: string | null; rows: WeeklyMaterial[] };
export type ReplenishmentResult = {
  consumed: string;
  physical: string;
  available: string;
  unit: string;
  reorder: boolean;
};

export const planningPaths = {
  products: "planning/products",
  movements: "planning/movements",
  weekly: "planning/weekly",
  stockMaterials: "stock/materials",
  capacity: (productId: string, version: string) => sheet(productId, version) + "/capacity",
  orders: (productId: string, version: string) => sheet(productId, version) + "/orders",
  replenishment: (query: URLSearchParams) => "planning/replenishment?" + query,
};

export const movePieces = (api: ApiClient, id: string, body: unknown) =>
  api(urlPath("planning", "movements", id), "PUT", body);

export const separate = (api: ApiClient, orderId: string, id: string, quantity: number) =>
  api(urlPath("planning", "orders", orderId, "separations", id), "PUT", { quantity });

export const cancelSeparation = (api: ApiClient, orderId: string, separationId: string) =>
  api(urlPath("planning", "orders", orderId, "separations", separationId, "cancellation"), "PUT");
