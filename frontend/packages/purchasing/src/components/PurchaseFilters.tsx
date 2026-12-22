import React, { useState } from "react";
import { priceField, type PriceInUse } from "@erp/shared/domain/priceInUse";
import { withinYear } from "@erp/shared/format/dates";
import type { PurchaseFilter, PurchaseMaterial, PurchaseState } from "../api";
import "../purchasing.css";

export const noFilter: PurchaseFilter = { material: "", supplier: "", from: "", until: "", state: "" };

const states: Record<PurchaseState, string> = { "": "Todas", valid: "Válidas", reversed: "Estornadas" };

type Props = {
  filter: PurchaseFilter;
  materials: PurchaseMaterial[];
  /** O preço em uso do material escolhido; nulo sem material, sem preço ou sem o campo de preços. */
  price: PriceInUse | null;
  unit: string;
  set: (filter: PurchaseFilter) => void;
};

/**
 * O que a pessoa digitou no fornecedor que o sistema pôs ([system]): o nome do sistema sai e fica só o digitado depois dele;
 * apagar o fim do nome limpa o campo; o texto trocado de outro jeito (tudo selecionado, por exemplo) vale como está.
 */
export function typedOver(value: string, system: string): string {
  if (value.startsWith(system)) return value.slice(system.length).trimStart();
  return system.startsWith(value) ? "" : value;
}

/** O limite da busca no servidor (`Search.MAX`). */
const SEARCH_MAX = 100;

/**
 * Os filtros que o servidor recusa, para marcar o campo junto da recusa dele (Dia na fábrica, A1-27): o fornecedor acima do
 * limite da busca e o período invertido ou acima de 1 ano.
 */
export const refusedFilters = ({ supplier, from, until }: PurchaseFilter) => ({
  supplier: supplier.trim().length > SEARCH_MAX,
  period: from !== "" && until !== "" && (from > until || !withinYear(from, until)),
});

export const PRICE_SHOWN =
  "Fornecedor, data e preço do preço em uso; a lista mostra todas as compras até você mudar um desses campos.";

/**
 * Filtros do histórico (decisão de 11/12/2026). Com o material escolhido e nenhum filtro digitado, Pesquisar fornecedor e Data
 * inicial mostram o fornecedor e a data do preço em uso (a da compra; no preço digitado, a da alteração, sem fornecedor), e o
 * preço vem ao lado, só para leitura. Isso não filtra: a lista e o resumo seguem completos até a pessoa mudar um desses campos,
 * e aí o que o sistema pôs sai e vale só o que ela digitou.
 */
export function Filters({ filter, materials, price, unit, set }: Readonly<Props>) {
  // A pessoa mudou Fornecedor, Data inicial ou Data final: os campos mostram só o que ela digitou.
  const [typed, setTyped] = useState(false);
  const choose = (material: string) => {
    set({ ...filter, material });
    setTyped(filter.supplier !== "" || filter.from !== "" || filter.until !== "");
  };
  const type = (next: PurchaseFilter) => {
    setTyped(true);
    set(next);
  };
  const unitPrice = priceField(price);
  const refused = refusedFilters(filter);
  const shown = !typed && filter.material !== "" && unitPrice !== "" ? price : null;
  return (
    <>
      <div className="row pricing-fields purchase-filters">
        <label>
          Material{" "}
          <select value={filter.material} onChange={(e) => choose(e.target.value)}>
            <option value="">Todos</option>
            {materials.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name}
              </option>
            ))}
          </select>
        </label>
        <label>
          Pesquisar fornecedor{" "}
          <input
            aria-invalid={refused.supplier}
            value={shown ? (shown.supplier ?? "") : filter.supplier}
            onChange={(e) =>
              type({ ...filter, supplier: shown ? typedOver(e.target.value, shown.supplier ?? "") : e.target.value })
            }
          />
        </label>
        <label>
          Data inicial{" "}
          <input
            type="date"
            aria-invalid={refused.period}
            value={shown ? (shown.date ?? "") : filter.from}
            onChange={(e) => type({ ...filter, from: e.target.value })}
          />
        </label>
        <label>
          Data final{" "}
          <input
            type="date"
            aria-invalid={refused.period}
            value={filter.until}
            onChange={(e) => type({ ...filter, until: e.target.value })}
          />
        </label>
        <label>
          Situação{" "}
          <select value={filter.state} onChange={(e) => set({ ...filter, state: e.target.value as PurchaseState })}>
            {Object.entries(states).map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </label>
        {filter.material && unitPrice && (
          <label className="price-in-use-field">
            Preço em uso (R$ por {unit}) <input readOnly value={unitPrice} />
          </label>
        )}
      </div>
      {shown && <small className="price-in-use-hint">{PRICE_SHOWN}</small>}
    </>
  );
}
