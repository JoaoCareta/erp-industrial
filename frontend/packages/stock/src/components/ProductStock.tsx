import React from "react";
import { kits } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import { stockPaths, type StockProduct } from "../api";
import { productCells } from "../domain/balances";
import { STOCK_READ_ERROR, type ProductBalance } from "../domain/movements";
import { ProductOpening } from "./ProductOpening";
import { RelatedItems, StockSummary } from "./StockSummary";
import { useOpenedHeading } from "./useOpenedHeading";

/** Saldo do produto acabado em unidades; o único lançamento desta tela é o inventário inicial. */
export function ProductStock({ item, changed }: Readonly<{ item: StockProduct; changed: () => void }>) {
  const stock = useRead<ProductBalance>(useApi(), stockPaths.product(item.id));
  const heading = useOpenedHeading();
  if (!stock.value) return <Loading>Consultando saldo…</Loading>;
  if (stock.value === "error") return <ReadError retry={stock.reload} message={STOCK_READ_ERROR} />;
  const { disputed, bundleSeparated = 0, bundleUsed = 0, intermediateProducts } = stock.value;
  return (
    <div className="stock-detail">
      <StockSummary item={item} heading={heading} balances={productCells({ ...stock.value, opened: item.opened })} />
      {disputed > 0 && <p>{kits(disputed)} em disputa por recontagem.</p>}
      {bundleSeparated > 0 && <p>Separados para kit: {kits(bundleSeparated)}.</p>}
      {bundleUsed > 0 && <p>Usados em kits: {kits(bundleUsed)}.</p>}
      <RelatedItems category="product" items={intermediateProducts} />
      <ProductOpening
        product={item}
        changed={() => {
          stock.refresh();
          changed();
        }}
      />
    </div>
  );
}
