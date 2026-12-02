import { urlPath, type ApiClient } from "../shared/api/http";

export type PurchaseMaterial = { id: string; name: string; unitId: string; unitCode: string; canReceive: boolean };
export type Purchase = {
  id: string;
  materialId: string;
  date: string;
  supplier: string;
  quantity: string;
  /** Ausente quando o perfil não libera os valores. */
  amount?: string | null;
  reversed: boolean;
};
export type PurchaseSummary = { quantity: string; amount: string | null; last: string | null; average: string | null };
export type PurchaseFilter = { material: string; supplier: string; from: string; until: string };

export const purchasePaths = {
  materials: "purchases/materials",
  purchases: "purchases",
  summary: ({ material, supplier, from, until }: PurchaseFilter) => {
    const params = new URLSearchParams({ materialId: material, supplier });
    if (from) params.set("from", from);
    if (until) params.set("until", until);
    return "purchases/summary?" + params;
  },
};

export const registerPurchase = (api: ApiClient, id: string, body: unknown) =>
  api(urlPath("purchases", id), "PUT", body);

export const reversePurchase = (api: ApiClient, id: string) => api(urlPath("purchases", id, "reversal"), "PUT");

/** Compras que atendem aos filtros da tela. As datas são civis (`AAAA-MM-DD`), comparáveis como texto. */
export function filterPurchases(purchases: Purchase[], selected: string, filter: PurchaseFilter): Purchase[] {
  const supplier = filter.supplier.toLowerCase();
  return purchases.filter(
    (p) =>
      (!selected || p.id === selected) &&
      (!filter.material || p.materialId === filter.material) &&
      p.supplier.toLowerCase().includes(supplier) &&
      (!filter.from || p.date >= filter.from) &&
      (!filter.until || p.date <= filter.until),
  );
}
