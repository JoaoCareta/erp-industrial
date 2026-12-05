import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { Balance, StockIntent } from "./domain/movements";

export const stockPaths = {
  materials: "stock/materials",
  material: (materialId: string) => urlPath("stock", "materials", materialId),
  products: "stock/products",
  product: (productId: string) => urlPath("stock", "products", productId),
  photo: (itemId: string) => urlPath("stock", "items", itemId, "photo"),
};

const commandPaths = { opening: "opening", receipt: "receipts", reversal: "reversals" };

/** Grava o custo unitário do inventário inicial (`35.90`) e devolve o extrato com o custo. */
export const saveOpeningCost = (api: ApiClient, materialId: string, unitCost: string) =>
  api<Balance>(stockPaths.material(materialId) + "/opening-cost", "PUT", { unitCost });

/** PUT idempotente pela chave do pedido: reenviar a mesma intenção devolve o mesmo resultado. */
export function sendStockIntent(api: ApiClient, materialId: string, unitId: string, intent: StockIntent) {
  const body = intent.kind === "reversal" ? { sourceId: intent.sourceId } : { quantity: intent.quantity, unitId };
  return api<Balance>(
    stockPaths.material(materialId) + "/" + urlPath(commandPaths[intent.kind], intent.requestId),
    "PUT",
    body,
  );
}
