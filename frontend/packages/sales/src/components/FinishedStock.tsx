import React from "react";
import { displayInteger } from "@erp/shared/format/quantity";
import { DataTable } from "@erp/shared/ui/DataTable";
import type { FinishedProduct } from "../api";

type Balance = FinishedProduct["balance"];
/** [quiet]: a coluna de kit, de disputa ou de ajuste, que só aparece quando algum produto tem número nela. */
type Column = { label: string; value: (b: Balance) => number; quiet?: true };

/** O físico menos o reservado, os separados para kit e os em disputa por recontagem dá o disponível. */
const now: Column[] = [
  { label: "Disponível", value: (b) => b.available },
  { label: "Reservado à venda", value: (b) => b.reserved },
  { label: "Separados para kit", value: (b) => b.bundleSeparated ?? 0, quiet: true },
  { label: "Em disputa por recontagem", value: (b) => b.disputed, quiet: true },
  { label: "Físico", value: (b) => b.physical },
];
/** De onde vem o físico: o que entrou menos o que saiu, mais os ajustes do estoque (ADR 0055), que podem ser negativos. */
const history: Column[] = [
  { label: "Inicial", value: (b) => b.opening },
  { label: "Produzido líquido", value: (b) => b.produced },
  { label: "Devolvido aproveitável", value: (b) => b.returned },
  { label: "Expedido", value: (b) => b.sold },
  { label: "Usados em kits", value: (b) => b.bundleUsed ?? 0, quiet: true },
  { label: "Ajustes do estoque", value: (b) => b.adjusted, quiet: true },
];

type Props = { products: FinishedProduct[] };

function Balances({ label, columns, products }: Readonly<Props & { label: string; columns: Column[] }>) {
  const shown = columns.filter((c) => !c.quiet || products.some((p) => c.value(p.balance)));
  return (
    <DataTable
      label={label}
      columns={["Produto", ...shown.map((c) => c.label)]}
      rows={products.map((p) => ({
        id: p.productId,
        cells: [p.name, ...shown.map((c) => displayInteger(c.value(p.balance)))],
      }))}
    />
  );
}

/** O disponível de cada produto primeiro; as entradas e saídas ficam atrás de "Ver movimento". */
export function FinishedStock({ products }: Readonly<Props>) {
  if (!products.length) return null;
  return (
    <section className="finished-stock">
      <h2>Estoque de acabados</h2>
      <Balances label="Estoque de acabados" columns={now} products={products} />
      <details className="action-disclosure">
        <summary>Ver movimento</summary>
        <Balances label="Movimento de acabados" columns={history} products={products} />
      </details>
    </section>
  );
}
