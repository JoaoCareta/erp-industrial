import React, { useState } from "react";
import { priceField, type PriceInUse } from "@erp/shared/domain/priceInUse";
import type { PurchaseFilter, PurchaseMaterial } from "../api";
import "../purchasing.css";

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
  const shown = !typed && filter.material !== "" && unitPrice !== "" ? price : null;
  return (
    <>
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
          value={shown ? (shown.date ?? "") : filter.from}
          onChange={(e) => type({ ...filter, from: e.target.value })}
        />
      </label>
      <label>
        Data final{" "}
        <input type="date" value={filter.until} onChange={(e) => type({ ...filter, until: e.target.value })} />
      </label>
      {filter.material && unitPrice && (
        <label className="price-in-use-field">
          Preço em uso (R$ por {unit}) <input readOnly value={unitPrice} />
        </label>
      )}
      {shown && <small className="price-in-use-hint">{PRICE_SHOWN}</small>}
    </>
  );
}
