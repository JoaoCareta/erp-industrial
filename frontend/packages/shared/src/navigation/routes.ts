/**
 * Telas endereçáveis por URL. Os contextos navegam por estes objetos tipados, nunca por rótulos
 * em português nem por identificadores compostos em texto.
 */
export type Route =
  | { page: "team" }
  | { page: "access" }
  | { page: "dashboard" }
  | { page: "productivity" }
  | { page: "costs" }
  | { page: "planning"; productId?: string; version?: number }
  | { page: "outsourcing"; lotId?: string }
  | { page: "purchases"; purchaseId?: string }
  | { page: "sales"; saleId?: string; dispatchId?: string }
  | { page: "engineering" }
  | { page: "stock"; materialId?: string }
  | { page: "kanban"; orderId?: string; stage?: string }
  | { page: "orders" }
  | { page: "newOrder"; productId?: string; quantity?: number }
  | { page: "order"; orderId: string };

export type Page = Route["page"];
export type Navigate = (route: Route) => void;

export const routes = {
  stockMaterial: (materialId: string): Route => ({ page: "stock", materialId }),
  planningSheet: (productId: string, version: number): Route => ({ page: "planning", productId, version }),
  outsourcingLot: (lotId: string): Route => ({ page: "outsourcing", lotId }),
  purchase: (purchaseId: string): Route => ({ page: "purchases", purchaseId }),
  sale: (saleId: string, dispatchId?: string): Route =>
    dispatchId ? { page: "sales", saleId, dispatchId } : { page: "sales", saleId },
  order: (orderId: string): Route => ({ page: "order", orderId }),
  /** Composição, 6.3: a Nova OS já com o produto (a última versão da ficha) e a quantidade. */
  newOrder: (productId: string, quantity: number): Route => ({ page: "newOrder", productId, quantity }),
  kanban: (filter: { orderId?: string; stage?: string }): Route => ({ page: "kanban", ...filter }),
};

/** `Embalagem (produto)`: a etapa do roteiro do produto, distinta da etapa de peça com o mesmo nome. */
export const stageLabel = (name: string, product?: boolean) => (product ? name + " (produto)" : name);

/**
 * Os nomes livres do roteiro podem começar com `#`, inclusive uma etapa chamada `#finished`: o nome escapado começa com
 * `##`. A etapa do roteiro do produto (`product`) leva `#product:` antes do nome, separada da etapa de peça.
 */
export function stageFilter(stage: string | null, product?: boolean): string {
  if (stage === null) return "#finished";
  if (product) return "#product:" + stage;
  return stage.startsWith("#") ? "#" + stage : stage;
}
