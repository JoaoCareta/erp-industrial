import React, { useRef, useState } from "react";

/** Itens que a busca mostra de uma vez. */
const MAX_HITS = 12;

export type SearchItem = { id: string; value: { code: string; name: string; active?: boolean } };

const format = (item: SearchItem) => item.value.code + " · " + item.value.name;

/** Busca por código ou nome entre itens ativos. O campo só é válido com um item escolhido da lista. */
export function ItemSearch({
  label,
  items,
  id,
  choose,
  create,
}: Readonly<{
  label: string;
  items: SearchItem[];
  id: string;
  choose: (id: string) => void;
  create: { label: string; open: () => void };
}>) {
  const selected = items.find((item) => item.id === id);
  const [query, setQuery] = useState(selected ? format(selected) : "");
  const [open, setOpen] = useState(false);
  const input = useRef<HTMLInputElement>(null);
  const needle = query.trim().toLocaleLowerCase();
  const hits = items
    .filter((item) => item.value.active && format(item).toLocaleLowerCase().includes(needle))
    .slice(0, MAX_HITS);
  return (
    <div
      className="item-search"
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false);
      }}
    >
      <label>
        {label}
        <span>
          <input
            ref={input}
            required
            placeholder="Digite o código ou o nome"
            value={query}
            onFocus={(event) => event.target.select()}
            onChange={(event) => {
              const text = event.target.value;
              setQuery(text);
              setOpen(true);
              event.target.setCustomValidity(
                selected && text === format(selected) ? "" : "Selecione um item da lista.",
              );
            }}
          />
          <span aria-hidden="true" className="search-icon" />
        </span>
      </label>
      {open && (
        <div className="search-results">
          {hits.map((item) => (
            <button
              type="button"
              key={item.id}
              onClick={() => {
                input.current?.setCustomValidity("");
                setQuery(format(item));
                choose(item.id);
                setOpen(false);
              }}
            >
              {format(item)}
            </button>
          ))}
          {!hits.length && <span>Nenhum item encontrado</span>}
        </div>
      )}
      <button type="button" className="text-action" onClick={create.open}>
        {create.label}
      </button>
    </div>
  );
}
