import React, { useState } from "react";
import { negativePartsWarning } from "@erp/shared/domain/partBalance";
import { loaded } from "@erp/shared/reads/useRead";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import type { PartStockRow, StockProduct } from "../api";
import { found, materialRows, partRows, productRows, productsOf, type BalanceRow } from "../domain/balances";
import { categoryLabels, itemLabels } from "../domain/categories";
import { STOCK_READ_ERROR, type StockCategory, type StockMaterial } from "../domain/movements";
import { BalanceTable } from "./BalanceTable";

type Read<T> = T[] | "error" | null;
/** O que cada aba lê: os materiais servem às duas primeiras. */
export type StockReads = { materials: Read<StockMaterial>; products: Read<StockProduct>; parts: Read<PartStockRow> };

type Props = {
  tab: StockCategory;
  reads: StockReads;
  retry: () => void;
  select: (id: string) => void;
  /** O botão de cadastro, na ponta direita da linha da busca. */
  children: React.ReactNode;
};

/** Filtro Produto da aba Peças: "Todos os produtos" ou um produto de alguma ficha vigente. */
function PartFilter({
  rows,
  product,
  choose,
}: Readonly<{ rows: PartStockRow[]; product: string; choose: (id: string) => void }>) {
  return (
    <label className="stock-picker">
      Produto{" "}
      <select value={product} onChange={(e) => choose(e.target.value)}>
        <option value="">Todos os produtos</option>
        {productsOf(rows).map(([id, name]) => (
          <option key={id} value={id}>
            {name}
          </option>
        ))}
      </select>
    </label>
  );
}

const usedBy = (product: string) => (part: PartStockRow) =>
  !product || part.usedIn.some((use) => use.productId === product);

/** As linhas de uma leitura pronta; [total] conta os itens antes da busca. */
function rowsFrom<T extends { code: string; name: string }>(
  read: Read<T>,
  query: string,
  rows: (items: T[]) => BalanceRow[],
) {
  return Array.isArray(read) ? { total: read.length, rows: rows(found(read, query)) } : read;
}

/** As linhas da aba com a busca e o filtro de produto. */
function listed(tab: StockCategory, reads: StockReads, query: string, product: string) {
  const { materials, products, parts } = reads;
  if (tab === "part") return rowsFrom(parts, query, (items) => partRows(items.filter(usedBy(product))));
  if (tab === "product") return rowsFrom(products, query, productRows);
  const own = Array.isArray(materials) ? materials.filter((item) => item.category === tab) : materials;
  return rowsFrom(own, query, materialRows);
}

const noneOf = (tab: StockCategory) =>
  (tab === "part" ? "Nenhuma " : "Nenhum ") + itemLabels[tab].toLocaleLowerCase("pt-BR");

type Rows = ReturnType<typeof listed>;

/** A tabela, ou o que a tela diz sem ela: a leitura em andamento, a falha ou a lista vazia. */
function ListBody({ tab, list, retry, ...table }: Readonly<Omit<Props, "reads" | "children"> & { list: Rows }>) {
  if (!list) return <StatusLine>Carregando {categoryLabels[tab].toLocaleLowerCase("pt-BR")}…</StatusLine>;
  if (list === "error") return <ReadError retry={retry} message={STOCK_READ_ERROR} />;
  if (!list.total) return <p>{noneOf(tab)} disponível para esta unidade.</p>;
  if (!list.rows.length) return <p>{noneOf(tab)} com esse código ou nome.</p>;
  return <BalanceTable label={itemLabels[tab]} rows={list.rows} {...table} />;
}

/** Os saldos de todos os itens da aba, com a busca por código ou nome. */
export function StockList({ reads, children, ...props }: Readonly<Props>) {
  const [query, setQuery] = useState("");
  const [product, setProduct] = useState("");
  const list = listed(props.tab, reads, query, product);
  // A falha da leitura aparece no corpo da lista; sem ela não há peça a avisar nem a filtrar.
  const parts = (props.tab === "part" ? loaded(reads.parts) : null) ?? [];
  const warning = negativePartsWarning(parts);
  return (
    <>
      <div className="stock-toolbar">
        {list && list !== "error" && list.total > 0 && (
          <label className="stock-picker">
            Buscar por código ou nome <input type="search" value={query} onChange={(e) => setQuery(e.target.value)} />
          </label>
        )}
        {parts.length > 0 && <PartFilter rows={parts} product={product} choose={setProduct} />}
        {children}
      </div>
      {warning && (
        <p className="field-refusal" role="alert">
          {warning}
        </p>
      )}
      <ListBody list={list} {...props} />
    </>
  );
}
