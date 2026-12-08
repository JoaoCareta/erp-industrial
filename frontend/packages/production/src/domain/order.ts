import type { components } from "@erp/shared/api/schema";

/** A etapa gravada antes do setor e dos parâmetros era só o nome, em texto. */
export type OrderStep = string | components["schemas"]["RouteStep"];
export const stepName = (step: OrderStep) => (typeof step === "string" ? step : step.name);

export type OutputMaterial = {
  materialId: string;
  materialCode: string;
  materialName: string;
  unitId: string;
  unitCode: string;
};
export type PublishedProduct = {
  productId: string;
  code: string;
  name: string;
  version: number;
  outputUnitCode?: string | null;
};
export type CreateOrder = { productId: string; version: number; quantity: number };
export type OrderStatus = "draft" | "released" | "closed";
export type OrderMaterial = { materialId: string; name: string; unitCode: string; perKit: string; required: string };
export type Order = CreateOrder & {
  /** Visão do setor: só o roteiro autorizado, sem materiais, conferência, custos nem encerramento. */
  partial?: boolean;
  /** Decisão do servidor sobre os custos internos; ausente, vale a concessão de custos da unidade. */
  canSeeInternalCosts?: boolean;
  id: string;
  number: number;
  productCode: string;
  productName: string;
  status: OrderStatus;
  closureReason?: string;
  closedAt?: string;
  createdAt: string;
  releasedAt: string | null;
  materials: OrderMaterial[];
  pieces: { name: string; perKit: number; steps: OrderStep[] }[];
  /** Roteiro do produto, depois das peças; ausente quando a OS não tem. */
  productSteps?: OrderStep[];
  output?: OutputMaterial | null;
};
export type Correction = { id: string; orderId: string; state: string; reason: string };

export const statusLabels: Record<OrderStatus, string> = {
  draft: "Rascunho",
  released: "Liberada",
  closed: "Encerrada",
};

/** Unidade do lote: o intermediário produzido, kits ou, na visão parcial do setor, unidades. */
export const lotUnit = (order: { output?: { unitCode: string } | null; partial?: boolean }) =>
  order.output?.unitCode ?? (order.partial ? "unidades" : "kits");

/**
 * Produtos com ficha publicada. O seletor mostra o nome da versão mais recente; o comando guarda a
 * versão escolhida.
 */
export function publishedChoices(published: PublishedProduct[], productId: string) {
  const byVersion = [...published].sort((a, b) => a.version - b.version);
  const products = [...new Map(byVersion.map((p) => [p.productId, p])).values()];
  const revisions = byVersion.filter((p) => p.productId === productId).reverse();
  return { products, revisions };
}

/** Título da etapa de liberação conforme o estado da OS e o início da execução. */
export function releaseHeading(order: Order, started: boolean): string {
  if (order.status === "closed") return "OS encerrada";
  if (started) return "Em andamento";
  if (order.status === "released") return order.materials.length ? "Reserva confirmada" : "OS liberada";
  return "Aguardando liberação";
}

export function releaseText(order: Order): string | undefined {
  if (order.partial) return "Roteiro do setor autorizado para esta ordem.";
  if (order.status === "closed") return order.closureReason;
  if (!order.materials.length) return "A liberação desta OS mantém os saldos de estoque.";
  if (order.status === "released") return "Acompanhe os saldos de material e as etapas das peças desta OS.";
  return "A liberação reserva os materiais da ficha para este lote e mantém o saldo físico.";
}
