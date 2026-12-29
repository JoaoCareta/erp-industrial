import type { FortnightItem, FortnightView } from "../../packages/planning/src/domain/fortnight";

/** Um item da quinzena sem saída nem pedido; os testes trocam só o que importa. */
export function fortnightItem(overrides: Partial<FortnightItem> = {}): FortnightItem {
  return {
    id: "item",
    name: "Item",
    unit: null,
    daily: new Array<string>(15).fill("0"),
    total: "0",
    trend: { direction: "steady", change: "0", slope: "0" },
    forecast: null,
    demand: "0",
    free: "0",
    inProduction: null,
    suggestion: "0",
    sources: [],
    lines: [],
    ...overrides,
  };
}

/** A quinzena de 07/12 a 21/12/2026, sugestão até 05/01, sem item; vence à meia-noite de São Paulo. */
export function fortnightView(overrides: Partial<FortnightView> = {}): FortnightView {
  return {
    asOf: "2026-12-21T15:00:00Z",
    expiresAt: "2026-12-22T03:00:00Z",
    from: "2026-12-07",
    until: "2026-12-21",
    next: "2027-01-05",
    materials: [],
    intermediateProducts: [],
    parts: [],
    products: [],
    bundles: [],
    ...overrides,
  };
}
