import React, { useState } from "react";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import type { PartStockRow } from "../api";
import { STOCK_READ_ERROR } from "../domain/movements";

type Props = {
  rows: PartStockRow[] | "error" | null;
  retry: () => void;
  selected: string;
  select: (partId: string) => void;
};

/** Produtos cuja ficha vigente usa alguma peça da lista, sem repetir, em ordem de nome. */
function productsOf(rows: PartStockRow[]) {
  const names = new Map<string, string>();
  for (const row of rows) for (const use of row.usedIn) names.set(use.productId, use.productName);
  return [...names].sort((a, b) => a[1].localeCompare(b[1], "pt-BR"));
}

/** Peças com o saldo de cada uma; o filtro Produto mostra só as peças usadas na ficha dele. */
export function PartTable({ rows, retry, selected, select }: Readonly<Props>) {
  const [product, setProduct] = useState("");
  if (!rows) return <StatusLine>Carregando peças…</StatusLine>;
  if (rows === "error") return <ReadError retry={retry} message={STOCK_READ_ERROR} />;
  if (!rows.length) return <p>Nenhuma peça disponível para esta unidade.</p>;
  const shown = product ? rows.filter((row) => row.usedIn.some((use) => use.productId === product)) : rows;
  return (
    <div className="stock-parts">
      <label className="stock-picker">
        Produto
        <select value={product} onChange={(e) => setProduct(e.target.value)}>
          <option value="">Todos os produtos</option>
          {productsOf(rows).map(([id, name]) => (
            <option key={id} value={id}>
              {name}
            </option>
          ))}
        </select>
      </label>
      <table>
        <thead>
          <tr>
            <th>Peça</th>
            <th>Em estoque</th>
            <th>Reservadas</th>
            <th>Livres</th>
            <th />
          </tr>
        </thead>
        <tbody>
          {shown.map((row) => (
            <tr key={row.partId} aria-selected={row.partId === selected}>
              <td>{row.name}</td>
              <td>{row.physical}</td>
              <td>{row.reserved}</td>
              <td>{row.free}</td>
              <td>
                <button type="button" aria-label={"Ver " + row.name} onClick={() => select(row.partId)}>
                  Ver
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
