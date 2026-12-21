import React from "react";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { stockPaths } from "../api";
import { relationLabels, usedInLabels } from "../domain/categories";
import type { StockCategory, StockItem, UsedIn } from "../domain/movements";

const iconPaths: Record<StockCategory, string> = {
  raw: "M2 8l10-5 10 5-10 5z M2 12l10 5 10-5 M2 16l10 5 10-5",
  subproduct: "M2 11l9-5 11 6-9 5z M2 11v3l11 6 9-5v-3 M13 17v3",
  part: "M4 4h16v16H4z M9 9h6v6H9z",
  product: "M3 7l9-5 9 5v10l-9 5-9-5z M3 7l9 5 9-5 M12 12v10 M7.5 4.5l9 5",
};

/** Foto cadastrada na Engenharia ou o ícone da categoria quando o item não tem foto. */
function ItemPhoto({ item, category }: Readonly<{ item: StockItem; category: StockCategory }>) {
  const photo = useRead<{ dataUrl: string | null }>(useApi(), stockPaths.photo(item.id));
  if (photo.value === "error")
    return (
      <div className="stock-photo">
        <span>Foto indisponível</span>
        <button type="button" onClick={photo.reload}>
          Recarregar foto
        </button>
      </div>
    );
  return (
    <div className="stock-photo">
      {photo.value?.dataUrl ? (
        <img src={photo.value.dataUrl} alt={"Foto de " + item.name} />
      ) : (
        <svg
          viewBox="0 0 24 24"
          width="40"
          height="40"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.25"
          strokeLinejoin="round"
          strokeLinecap="round"
          aria-hidden="true"
        >
          <path d={iconPaths[category]} />
        </svg>
      )}
    </div>
  );
}

type Summary = {
  item: StockItem;
  category: StockCategory;
  physical: string;
  reserved: string;
  available: string;
  /** O livre ficou abaixo de zero: a baixa passou do saldo e o estoque precisa de uma entrada. */
  negative?: boolean;
  /** Preço por unidade em uso e o físico a esse preço, já formatados; só para quem vê os custos. */
  prices?: { unitCode: string; unit: string; total: string } | null;
};

export function StockSummary({ item, category, physical, reserved, available, negative, prices }: Readonly<Summary>) {
  return (
    <div className="stock-summary">
      <ItemPhoto item={item} category={category} />
      <div className="stock-identity">
        <small>{item.code}</small>
        <h2>{item.name}</h2>
        {negative && (
          <p className="stock-negative" role="alert">
            Estoque negativo
          </p>
        )}
        <dl className="stock-summary-balances" aria-label="Saldos do item">
          <div>
            <dt>Físico</dt>
            <dd>{physical}</dd>
          </div>
          <div>
            <dt>Reservado</dt>
            <dd>{reserved}</dd>
          </div>
          <div className="stock-available">
            <dt>Disponível</dt>
            <dd>{available}</dd>
          </div>
          {prices && (
            <>
              <div>
                <dt>Preço por {prices.unitCode}</dt>
                <dd>{prices.unit}</dd>
              </div>
              <div>
                <dt>Preço total</dt>
                <dd>{prices.total}</dd>
              </div>
            </>
          )}
        </dl>
      </div>
    </div>
  );
}

/** Itens ligados ao saldo; o que é usado em outra ficha leva o tipo dela (subproduto, peça ou produto). */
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
