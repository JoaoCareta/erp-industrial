import React from "react";
import { displayQuantity as display } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { stockPaths } from "../api";
import { STOCK_READ_ERROR, type ProductBalance, type StockItem } from "../domain/movements";
import { RelatedItems, StockSummary } from "./StockSummary";
import { StatusLine } from "@erp/shared/ui/StatusLine";

const kits = (amount: number) => display(String(amount), amount === 1 ? "kit" : "kits");
const units = (amount: number) => display(String(amount), amount === 1 ? "unidade" : "unidades");

/** Saldo do produto acabado em kits; produtos não recebem lançamentos nesta tela. */
export function ProductStock({ item }: Readonly<{ item: StockItem }>) {
  const stock = useRead<ProductBalance>(useApi(), stockPaths.product(item.id));
  if (!stock.value) return <StatusLine>Consultando saldo…</StatusLine>;
  if (stock.value === "error") return <ReadError retry={stock.reload} message={STOCK_READ_ERROR} />;
  const { physical, reserved, available, disputed, bundleSeparated = 0, bundleUsed = 0, subproducts } = stock.value;
  return (
    <div className="stock-detail">
      <StockSummary
        item={item}
        category="product"
        physical={kits(physical)}
        reserved={kits(reserved)}
        available={kits(available)}
      />
      {disputed > 0 && <p>{kits(disputed)} em disputa por recontagem.</p>}
      {bundleSeparated > 0 && <p>Separados para kit: {units(bundleSeparated)}.</p>}
      {bundleUsed > 0 && <p>Usados em kits: {units(bundleUsed)}.</p>}
      <RelatedItems category="product" items={subproducts} />
    </div>
  );
}
