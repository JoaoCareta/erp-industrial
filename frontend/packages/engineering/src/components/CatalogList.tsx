import React from "react";
import { DataTable } from "@erp/shared/ui/DataTable";
import { matches, type Item } from "../domain/catalog";

type ListProps = {
  items: Item[];
  /** As unidades de medida, quando o tipo listado é material; nos outros tipos a coluna não aparece. */
  units?: Item[];
  label: string;
  selected: string;
  query: string;
  setQuery: (query: string) => void;
  open: (item: Item) => void;
};

function Situation({ active }: Readonly<{ active: boolean }>) {
  return (
    <span className="status-tag" data-tone={active ? "done" : undefined}>
      {active ? "Ativo" : "Inativo"}
    </span>
  );
}

/** Itens já cadastrados do tipo escolhido, filtrados por código ou descrição; clicar na descrição abre a edição. */
export function CatalogList({ items, units, label, selected, query, setQuery, open }: Readonly<ListProps>) {
  const shown = items.filter((i) => matches(i, query));
  const unitOf = (item: Item) => units?.find((u) => u.id === item.value.unitId)?.value.code ?? "—";
  const text = (name: string) => ({ label: name, text: true }) as const;
  return (
    <>
      <h3>Itens cadastrados · {label}</h3>
      <label>
        Filtrar itens cadastrados{" "}
        <input value={query} placeholder="Código ou descrição" onChange={(e) => setQuery(e.target.value)} />
      </label>
      {shown.length > 0 ? (
        <DataTable
          label={"Itens cadastrados · " + label}
          columns={["Código", text("Descrição"), ...(units ? [text("Unidade")] : []), text("Situação")]}
          rows={shown.map((item) => ({
            id: item.id,
            cells: [
              item.value.code,
              <button
                key="open"
                type="button"
                aria-label={item.value.code + " · " + item.value.name + (item.value.active ? "" : " · inativo")}
                aria-pressed={selected === item.id}
                onClick={() => open(item)}
              >
                {item.value.name}
              </button>,
              ...(units ? [unitOf(item)] : []),
              <Situation key="active" active={item.value.active} />,
            ],
          }))}
        />
      ) : (
        <p>{items.length ? "Nenhum item com esse código ou descrição." : "Nenhum item cadastrado neste tipo."}</p>
      )}
    </>
  );
}
