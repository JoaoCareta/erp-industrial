import { urlPath, type ApiClient } from "../shared/api/http";
import type { Balance, StockIntent } from "./domain/movements";

export const stockPaths = {
  materials: "stock/materials",
  material: (materialId: string) => urlPath("stock", "materials", materialId),
};

const commandPaths = { opening: "opening", receipt: "receipts", reversal: "reversals" };

/** PUT idempotente pela chave do pedido: reenviar a mesma intenção devolve o mesmo resultado. */
export function sendStockIntent(api: ApiClient, materialId: string, intent: StockIntent): Promise<Balance> {
  const body =
    intent.kind === "reversal" ? { sourceId: intent.sourceId } : { quantity: intent.quantity, unitId: intent.unitId };
  return api<Balance>(
    stockPaths.material(materialId) + "/" + urlPath(commandPaths[intent.kind], intent.requestId),
    "PUT",
    body,
  );
}
