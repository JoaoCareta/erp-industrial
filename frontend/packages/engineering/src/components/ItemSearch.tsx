import React, { useEffect, useId, useRef, useState } from "react";
import { counted } from "@erp/shared/domain/plural";

/** Itens que a busca mostra de uma vez. */
const MAX_HITS = 12;

export type SearchItem = { id: string; value: { code: string; name: string; active?: boolean } };

const format = (item: SearchItem) => item.value.code + " · " + item.value.name;

/**
 * Busca por código ou nome entre itens ativos. O campo só é válido com um item escolhido da lista; o [optional] vale também
 * vazio, e apagar o texto desfaz a escolha (`choose("")`). A lista aberta é anunciada com a quantidade; as setas andam nela,
 * Enter escolhe, e Esc a fecha. A escolha devolve o foco ao campo. Quando o [id] muda por
 * fora, o texto acompanha: quem usa a busca não a remonta, o que largaria o foco.
 */
export function ItemSearch({
  label,
  items,
  id,
  choose,
  create,
  optional = false,
}: Readonly<{
  label: string;
  items: SearchItem[];
  id: string;
  choose: (id: string) => void;
  create?: { label: string; open: () => void };
  optional?: boolean;
}>) {
  const selected = items.find((item) => item.id === id);
  const [query, setQuery] = useState(selected ? format(selected) : "");
  const [shownId, setShownId] = useState(id);
  if (shownId !== id) {
    setShownId(id);
    setQuery(selected ? format(selected) : "");
  }
  const [open, setOpen] = useState(false);
  const input = useRef<HTMLInputElement>(null);
  const list = useRef<HTMLDialogElement>(null);
  const listId = useId();
  useEffect(() => input.current?.setCustomValidity(""), [id]);
  const needle = query.trim().toLocaleLowerCase();
  const found = items.filter((item) => item.value.active && format(item).toLocaleLowerCase().includes(needle));
  const hits = found.slice(0, MAX_HITS);
  /** Do campo, a seta para baixo abre a lista ou entra nela; do primeiro item, a seta para cima volta ao campo. */
  function walk(event: React.KeyboardEvent<HTMLElement>, step: 1 | -1) {
    const options = Array.from<HTMLElement>(list.current?.querySelectorAll("button") ?? []);
    const at = options.indexOf(event.currentTarget);
    if (step < 0 && at < 0) return;
    event.preventDefault();
    if (!open) setOpen(true);
    else if (at + step < 0) input.current?.focus();
    else options[Math.min(at + step, options.length - 1)]?.focus();
  }
  function press(event: React.KeyboardEvent<HTMLElement>) {
    if (event.key === "ArrowDown") walk(event, 1);
    if (event.key === "ArrowUp") walk(event, -1);
    if (!open || event.key !== "Escape") return;
    // Só a lista fecha: a janela ou o menu em volta não recebem este Esc.
    event.preventDefault();
    event.stopPropagation();
    input.current?.focus();
    setOpen(false);
  }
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
            role="combobox"
            aria-haspopup="dialog"
            aria-expanded={open}
            aria-controls={listId}
            required={!optional}
            placeholder="Digite o código ou o nome"
            value={query}
            onKeyDown={press}
            onFocus={(event) => event.target.select()}
            onChange={(event) => {
              const text = event.target.value;
              setQuery(text);
              setOpen(true);
              const cleared = optional && !text.trim();
              if (cleared && selected) choose("");
              event.target.setCustomValidity(
                cleared || (selected && text === format(selected)) ? "" : "Selecione um item da lista.",
              );
            }}
          />
          <span aria-hidden="true" className="search-icon" />
        </span>
      </label>
      <output className="sr-only">{open && counted(found.length, "item encontrado", "itens encontrados")}</output>
      {open && (
        // Já nasce aberto, sem `show()`, que levaria o foco do campo no meio da digitação.
        <dialog open ref={list} id={listId} aria-label={"Itens para " + label} className="search-results">
          {hits.map((item) => (
            <button
              type="button"
              key={item.id}
              onKeyDown={press}
              onClick={() => {
                input.current?.setCustomValidity("");
                setQuery(format(item));
                choose(item.id);
                input.current?.focus();
                setOpen(false);
              }}
            >
              {format(item)}
            </button>
          ))}
          {!hits.length && <span>Nenhum item encontrado</span>}
        </dialog>
      )}
      {create && (
        <button type="button" className="text-action" onKeyDown={press} onClick={create.open}>
          {create.label}
        </button>
      )}
    </div>
  );
}
