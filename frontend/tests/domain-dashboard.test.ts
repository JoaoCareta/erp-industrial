import { describe, expect, test } from "vitest";
import { dashboardAccess } from "../packages/dashboard/src/domain/access";
import {
  eventAmount,
  eventGroups,
  eventTotal,
  isFinalAssembly,
  partColor,
  plural,
  type ShiftEvent,
} from "../packages/dashboard/src/domain/indicators";
import type { Action } from "../packages/shared/src/session/PlantSession";

const reads: Action[] = ["production.read", "planning.read", "stock.read", "outsourcing.read", "sales.read"];
const readable = (canRead: (action: Action) => boolean) => reads.filter(canRead);
const kinds = ["order", "stage", "finished", "sale", "purchase", "other"];
const shown = (showKind: (kind: string) => boolean) => kinds.filter(showKind);

describe("acesso ao painel", () => {
  test("sem administração de usuários valem as concessões operacionais", () => {
    const access = dashboardAccess({ actions: ["production.read", "sales.read", "dashboard.management"] });
    expect(access.whole).toBe(true);
    expect(access.metrics).toEqual(["sales"]);
    expect(shown(access.showKind)).toEqual(["order", "stage", "finished", "sale"]);
    expect(readable(access.canRead)).toEqual(["production.read", "sales.read"]);
  });

  test("valores de Gestão exigem a leitura e a concessão de Gestão", () => {
    expect(dashboardAccess({ actions: ["sales.read", "outsourcing.read"], managed: false }).metrics).toEqual([]);
    const both: Action[] = ["dashboard.management", "sales.read", "outsourcing.read", "purchases.read"];
    const access = dashboardAccess({ actions: both });
    expect(access.metrics).toEqual(["sales", "outsourcing"]);
    expect(shown(access.showKind)).toEqual(["sale", "purchase"]);
  });

  const unitActions: Action[] = [
    "dashboard.unit",
    "board.open",
    "planning.unit",
    "stock.unit",
    "outsourcing.read",
    "sales.unit",
    "sales.read",
    "dashboard.management",
    "dashboard.data.prices",
  ];

  test("unidade gerenciada com o painel inteiro", () => {
    const access = dashboardAccess({ actions: unitActions, managed: true });
    expect(access.whole).toBe(true);
    expect(access.metrics).toEqual(["sales"]);
    expect(readable(access.canRead)).toEqual(["production.read", "planning.read", "stock.read"]);
    expect(shown(access.showKind)).toEqual(["stage", "sale"]);
  });

  test("Gestão da unidade: preços para vendas e custos para remessas", () => {
    const costs: Action[] = [...unitActions.filter((a) => a !== "dashboard.data.prices"), "outsourcing.unit"];
    expect(dashboardAccess({ actions: costs, managed: true }).metrics).toEqual([]);
    expect(dashboardAccess({ actions: [...costs, "dashboard.data.costs"], managed: true }).metrics).toEqual([
      "outsourcing",
    ]);
    const all: Action[] = [...costs, "dashboard.data.costs", "dashboard.data.prices"];
    const access = dashboardAccess({ actions: all, managed: true });
    expect(access.metrics).toEqual(["sales", "outsourcing"]);
    expect(readable(access.canRead)).toEqual(["production.read", "planning.read", "stock.read", "outsourcing.read"]);
  });

  test("compras e ordens dependem da concessão da unidade", () => {
    const base: Action[] = ["dashboard.unit", "purchases.unit", "orders.unit"];
    expect(shown(dashboardAccess({ actions: base, managed: true }).showKind)).toEqual(["order", "finished", "other"]);
    const prices: Action[] = [...base, "dashboard.data.prices"];
    expect(shown(dashboardAccess({ actions: prices, managed: true }).showKind)).toEqual([
      "order",
      "finished",
      "purchase",
      "other",
    ]);
    const noUnit: Action[] = ["dashboard.unit", "dashboard.data.prices", "sales.unit"];
    expect(shown(dashboardAccess({ actions: noUnit, managed: true }).showKind)).toEqual(["sale"]);
  });

  test("sem o painel da unidade restam os blocos do Kanban", () => {
    const actions = unitActions.filter((a) => a !== "dashboard.unit");
    const access = dashboardAccess({ actions: [...actions, "orders.unit", "purchases.unit"], managed: true });
    expect(access.whole).toBe(false);
    expect(access.metrics).toEqual([]);
    expect(readable(access.canRead)).toEqual(["production.read"]);
    expect(shown(access.showKind)).toEqual(["stage"]);
    const bare = dashboardAccess({ actions: ["planning.unit"], managed: true });
    expect(readable(bare.canRead)).toEqual([]);
    expect(shown(bare.showKind)).toEqual([]);
  });

  test("sem nenhum movimento liberado, o período avisa em vez de ficar vazio; a compra diz o campo que falta", () => {
    // Dia na fábrica, A1-44: a Compras tem o painel e Compras, mas não o campo de preços do Painel.
    const buyer: Action[] = ["dashboard.unit", "purchases.unit", "planning.unit", "stock.unit"];
    expect(dashboardAccess({ actions: buyer, managed: true }).periodNotice).toBe(
      "Nenhum movimento do período está liberado para o seu perfil. " +
        'As compras aparecem com "Preços e valores comerciais" do Painel do turno liberado no perfil.',
    );
    expect(dashboardAccess({ actions: ["dashboard.unit", "stock.unit"], managed: true }).periodNotice).toBe(
      "Nenhum movimento do período está liberado para o seu perfil.",
    );
    expect(dashboardAccess({ actions: ["stock.read"] }).periodNotice).toBe(
      "Nenhum movimento do período está liberado para o seu perfil.",
    );
    expect(dashboardAccess({ actions: [...buyer, "dashboard.data.prices"], managed: true }).periodNotice).toBeNull();
    expect(dashboardAccess({ actions: ["dashboard.unit", "orders.unit"], managed: true }).periodNotice).toBeNull();
    expect(dashboardAccess({ actions: ["purchases.read"] }).periodNotice).toBeNull();
    expect(
      dashboardAccess({ actions: ["dashboard.management", "outsourcing.read"], managed: false }).periodNotice,
    ).toBeNull();
  });
});

describe("indicadores", () => {
  const event = (quantity: string): ShiftEvent => ({
    kind: "x",
    sourceId: "s",
    recordId: "r",
    orderId: null,
    label: "l",
    date: "2026-12-01",
    quantity,
    unit: "u",
  });

  test("grupos de movimentos", () => {
    expect(eventGroups).toEqual([
      { kind: "order", label: "Ordens criadas", action: "production.read" },
      { kind: "stage", label: "Peças apontadas nas etapas", action: "production.read" },
      { kind: "finished", label: "Produtos conferidos líquidos", action: "production.read" },
      { kind: "sale", label: "Produtos vendidos", action: "sales.read" },
      { kind: "purchase", label: "Compras líquidas (R$)", action: "purchases.read" },
    ]);
  });

  test("totais em centavos ou inteiros", () => {
    expect(eventTotal("purchase", [event("10.50"), event("-2.25")])).toBe("8,25");
    expect(eventTotal("purchase", [])).toBe("0,00");
    expect(eventTotal("sale", [event("1000"), event("2")])).toBe("1.002");
    expect(eventTotal("order", [])).toBe("0");
  });

  test("a quantidade não se separa da unidade na quebra de linha", () => {
    const moved = (quantity: string, unit: string) => ({ ...event(quantity), unit });
    expect(eventAmount(moved("-1", "kits"))).toBe("-1\u00a0unidade");
    expect(eventAmount(moved("1200", "peças"))).toBe("1.200\u00a0peças");
  });

  test("cor pela palavra inteira", () => {
    expect(["Peça Branca", "TAMPO BRANCO", "Aba dourada", "Aro Dourado", "verde-musgo"].map(partColor)).toEqual([
      "white",
      "white",
      "gold",
      "gold",
      "green",
    ]);
    expect(partColor("Douradinha")).toBeUndefined();
    expect(partColor("")).toBeUndefined();
  });

  test("montagem final entre colchetes", () => {
    const yes = ["[montagem final]", "  [ Montagem   Final ]  ", "[montagem final ]", "[ montagem final]"];
    expect(yes.map(isFinalAssembly)).toEqual([true, true, true, true]);
    const no = ["[montagem final] x", "x[montagem final]", "[montagemfinal]", "montagem final", "[montagem final"];
    expect(no.map(isFinalAssembly)).toEqual([false, false, false, false, false]);
  });

  test("plural simples", () => {
    expect(plural(1, "peça")).toBe("1 peça");
    expect(plural(3, "peça")).toBe("3 peças");
    expect(plural(0, "kit")).toBe("0 kits");
  });
});
