import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";
import type { Balance, StockIntent } from "./domain/movements";

export const stockPaths = {
  materials: "stock/materials",
  material: (materialId: string) => urlPath("stock", "materials", materialId),
  products: "stock/products",
  product: (productId: string) => urlPath("stock", "products", productId),
  parts: "stock/parts",
  part: (partId: string) => urlPath("stock", "parts", partId),
  photo: (itemId: string) => urlPath("stock", "items", itemId, "photo"),
};

const commandPaths = { opening: "opening", receipt: "receipts", reversal: "reversals" };

/** PUT idempotente pela chave do pedido: reenviar a mesma intenção devolve o mesmo resultado. */
export function sendStockIntent(api: ApiClient, materialId: string, unitId: string, intent: StockIntent) {
  const body = intent.kind === "reversal" ? { sourceId: intent.sourceId } : { quantity: intent.quantity, unitId };
  return api<Balance>(
    stockPaths.material(materialId) + "/" + urlPath(commandPaths[intent.kind], intent.requestId),
    "PUT",
    body,
  );
}

export type StockProduct = components["schemas"]["InventoryListedProduct"];
export type PartStockRow = components["schemas"]["PartStockRow"];
export type PartDetail = components["schemas"]["PartDetail"];
export type PartEntry = components["schemas"]["PartEntry"];
export type PartMoveBody = components["schemas"]["PartMoveInput"];

/** PUT idempotente pela chave do pedido; devolve o saldo e o histórico atualizados da peça. */
export const movePart = (api: ApiClient, partId: string, key: string, body: PartMoveBody) =>
  api<PartDetail>(urlPath("stock", "parts", partId, "movements", key), "PUT", body);

/** O inventário inicial do produto acabado, uma vez por produto; a rota é de Vendas, dona do saldo de acabados. */
export const registerOpening = (api: ApiClient, productId: string, id: string, quantity: unknown) =>
  api(urlPath("sales", "products", productId, "opening", id), "PUT", { quantity });

export type StockAdjustmentBody =
  | components["schemas"]["MaterialAdjustmentInput"]
  | components["schemas"]["PartAdjustmentInput"]
  | components["schemas"]["ProductAdjustmentInput"];

/** O ajuste do administrador no saldo de [path], o caminho do material, da peça ou do produto em `stockPaths` (ADR 0055). */
export const adjustStock = (api: ApiClient, path: string, key: string, body: StockAdjustmentBody) =>
  api(path + "/" + urlPath("adjustments", key), "PUT", body);
