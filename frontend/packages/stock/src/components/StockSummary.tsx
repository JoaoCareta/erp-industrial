import React, { type Ref } from "react";
import type { components } from "@erp/shared/api/schema";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { stockPaths } from "../api";
import type { BalanceCell } from "../domain/balances";
import { relationLabels, usedInLabels } from "../domain/categories";
import type { StockCategory, StockItem, UsedIn } from "../domain/movements";

/** Foto cadastrada na Engenharia; sem foto, o cartão não guarda lugar para ela. */
function ItemPhoto({ item }: Readonly<{ item: StockItem }>) {
  const photo = useRead<components["schemas"]["ItemPhoto"]>(useApi(), stockPaths.photo(item.id));
  if (photo.value === "error")
    return (
      <div className="stock-photo">
        <span>Foto indisponível</span>
        <button type="button" onClick={photo.reload}>
          Recarregar foto
        </button>
      </div>
    );
  if (!photo.value?.dataUrl) return null;
  return (
    <div className="stock-photo">
      <img src={photo.value.dataUrl} alt={"Foto de " + item.name} />
    </div>
  );
}

type Summary = {
  item: StockItem;
  /** O título recebe o foco quando o item é aberto. */
  heading: Ref<HTMLHeadingElement>;
  balances: BalanceCell[];
  /** De onde o saldo veio, em letra menor, como as peças produzidas e as usadas na montagem. */
  origin?: BalanceCell[];
  /** A peça não tem foto no cadastro. */
  photo?: boolean;
};

const Balances = ({ label, cells }: Readonly<{ label: string; cells: BalanceCell[] }>) => (
  <dl className="stock-summary-balances" aria-label={label}>
    {cells.map((cell) => (
      <div key={cell.label}>
        <dt>{cell.label}</dt>
        <dd className={cell.short ? "is-short" : undefined}>{cell.text}</dd>
      </div>
    ))}
  </dl>
);

/** O mesmo cartão de saldo nas quatro abas. */
export function StockSummary({ item, heading, balances, origin, photo = true }: Readonly<Summary>) {
  return (
    <div className="stock-summary">
      {photo && <ItemPhoto item={item} />}
      <div className="stock-identity">
        <small>{item.code}</small>
        <h2 ref={heading} tabIndex={-1}>
          {item.name}
        </h2>
        {/* Abaixo de zero, a baixa passou do saldo e o estoque precisa de uma entrada. */}
        {balances.some((cell) => cell.short) && (
          <p className="stock-negative" role="alert">
            Estoque negativo
          </p>
        )}
        <Balances label="Saldos do item" cells={balances} />
        {origin && <Balances label="Origem do saldo" cells={origin} />}
      </div>
    </div>
  );
}

/** Itens ligados ao saldo; o que é usado em outra ficha leva o tipo dela (produto intermediário, peça ou produto). */
export function RelatedItems({
  category,
  items,
}: Readonly<{ category: StockCategory; items: (StockItem | UsedIn)[] }>) {
  const [title, emptyMessage] = relationLabels[category];
  return (
    <section className="stock-relations" aria-labelledby="stock-relations-title">
      <h3 id="stock-relations-title">{title}</h3>
      {items.length ? (
        <ul>
          {items.map((item) => (
            <li key={item.id}>
              {"kind" in item && usedInLabels[item.kind] + " · "}
              {item.code} · {item.name}
            </li>
          ))}
        </ul>
      ) : (
        <p>{emptyMessage}</p>
      )}
    </section>
  );
}
