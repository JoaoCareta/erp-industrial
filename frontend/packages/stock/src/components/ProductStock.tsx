import React, { useState } from "react";
import { kits } from "@erp/shared/format/quantity";
import { PageNav, withCursor } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import { stockPaths, type StockProduct } from "../api";
import { productCells } from "../domain/balances";
import { STOCK_READ_ERROR, type ProductBalance } from "../domain/movements";
import { ProductLedger } from "./ProductLedger";
import { ProductOpening } from "./ProductOpening";
import { StockAdjustment } from "./StockAdjustment";
import { RelatedItems, StockSummary } from "./StockSummary";
import { useOpenedHeading } from "./useOpenedHeading";

/** Saldo do produto acabado em unidades; os lançamentos desta tela são o inventário inicial e o ajuste do estoque. */
export function ProductStock({ item, changed }: Readonly<{ item: StockProduct; changed: () => void }>) {
  const [cursors, setCursors] = useState<string[]>([]);
  const path = stockPaths.product(item.id);
  const stock = useRead<ProductBalance>(useApi(), withCursor(path, cursors.at(-1)));
  const heading = useOpenedHeading();
  if (!stock.value) return <Loading>Consultando saldo…</Loading>;
  if (stock.value === "error") return <ReadError retry={stock.reload} message={STOCK_READ_ERROR} />;
  const { physical, disputed, bundleSeparated = 0, bundleUsed = 0, intermediateProducts, adjustments } = stock.value;
  const done = () => {
    setCursors([]);
    stock.refresh();
    changed();
  };
  return (
    <div className="stock-detail">
      <StockSummary item={item} heading={heading} balances={productCells({ ...stock.value, opened: item.opened })} />
      <StockAdjustment path={path} unit="unidades" physical={() => physical} done={done} />
      {disputed > 0 && <p>{kits(disputed)} em disputa por recontagem.</p>}
      {bundleSeparated > 0 && <p>Separados para kit: {kits(bundleSeparated)}.</p>}
      {bundleUsed > 0 && <p>Usados em kits: {kits(bundleUsed)}.</p>}
      <RelatedItems category="product" items={intermediateProducts} />
      <ProductOpening product={item} changed={done} />
      <ProductLedger
        adjustments={adjustments.items}
        nav={<PageNav cursors={cursors} next={adjustments.next} go={setCursors} />}
      />
    </div>
  );
}
