import React from "react";
import { matches, type Item } from "../domain/catalog";
import { CatalogEntry } from "./CatalogFields";

type ListProps = {
  items: Item[];
  label: string;
  selected: string;
  query: string;
  setQuery: (query: string) => void;
  open: (item: Item) => void;
};

/** Itens já cadastrados do tipo escolhido, filtrados por código ou descrição; clicar abre a edição. */
export function CatalogList({ items, label, selected, query, setQuery, open }: Readonly<ListProps>) {
  return (
    <>
      <h3>Itens cadastrados · {label}</h3>
      <p>Clique em um item para editá-lo.</p>
      <label>
        Filtrar itens cadastrados{" "}
        <input value={query} placeholder="Código ou descrição" onChange={(e) => setQuery(e.target.value)} />
      </label>
      <ul>
        {items
          .filter((i) => matches(i, query))
          .map((i) => (
            <CatalogEntry key={i.id} item={i} selected={selected === i.id} open={() => open(i)} />
          ))}
      </ul>
    </>
  );
}
