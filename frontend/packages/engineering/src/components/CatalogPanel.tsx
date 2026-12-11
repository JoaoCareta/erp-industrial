import React, { useEffect, useRef, useState } from "react";
import { usePermission } from "@erp/shared/session/PlantSession";
import { itemPhotoPath } from "../api";
import "../engineering.css";
import {
  blankValue,
  formKinds,
  formLabels,
  itemsOf,
  storedKind,
  withClassification,
  type Catalog,
  type FormKind,
  type Item,
  type ItemValue,
  type Kind,
  type PhotoChange,
} from "../domain/catalog";
import { ActiveCheckbox, CodeInput, ReferenceSelects, SaveFeedback, TextInput, useSaveFeedback } from "./CatalogFields";
import { ItemPhotoField } from "./ItemPhotoField";
import { useMaterialPrice } from "./MaterialPriceField";
import { CatalogList } from "./CatalogList";
import { RemoveItem } from "./RemoveItem";

type Props = {
  all: Catalog;
  initialKind: FormKind;
  /** Grava o item; a promessa rejeitada traz a mensagem do servidor, mostrada no próprio painel. */
  save: (kind: Kind, id: string, value: ItemValue & { photo?: PhotoChange }) => Promise<Item>;
  /** Exclui de vez um cadastro sem uso; o servidor recusa o que já está em ficha, estoque ou outro registro. */
  remove: (kind: Kind, id: string) => Promise<void>;
  close: () => void;
};

function KindSelect({ kind, choose }: Readonly<{ kind: FormKind; choose: (next: FormKind) => void }>) {
  return (
    <label>
      Tipo{" "}
      <select value={kind} onChange={(e) => choose(e.target.value as FormKind)}>
        {formKinds.map((k) => (
          <option key={k} value={k}>
            {formLabels[k]}
          </option>
        ))}
      </select>
    </label>
  );
}

/** Cadastros de categorias, unidades, matérias-primas, subprodutos, produtos e peças. */
export function CatalogPanel({ all, initialKind, save, remove, close }: Readonly<Props>) {
  const canEdit = usePermission("engineering.edit");
  const [kind, setKind] = useState<FormKind>(initialKind);
  const [value, setValue] = useState<ItemValue>(blankValue);
  const [id, setId] = useState("");
  const [query, setQuery] = useState("");
  const [photo, setPhoto] = useState<PhotoChange>();
  // A chave remonta o campo de foto, descartando leitura e erro do arquivo anterior.
  const [photoEditor, setPhotoEditor] = useState(0);
  const { feedback, saving, send, clear } = useSaveFeedback();
  const stored = storedKind(kind);
  const editing = all[stored].find((i) => i.id === id);
  const unitCode = all.unit.find((u) => u.id === value.unitId)?.value.code;
  const price = useMaterialPrice(kind, unitCode, editing);
  const panel = useRef<HTMLElement>(null);
  // Aberto por um botão longe do topo (Cadastrar peça na composição), o painel vem até quem clicou.
  useEffect(() => {
    panel.current?.scrollIntoView({ behavior: "smooth", block: "start" });
    panel.current?.querySelector("select")?.focus({ preventScroll: true });
  }, []);
  /** Esquece o que era do item anterior: foto escolhida, preço digitado e a mensagem do último envio. */
  const forget = () => {
    clear();
    price.clear();
    setPhoto(undefined);
    setPhotoEditor((previous) => previous + 1);
  };
  const reset = () => {
    forget();
    setValue(blankValue());
    setId("");
    setQuery("");
  };
  const items = itemsOf(all, kind);
  const removeEditing = (item: Item) =>
    send(remove(stored, item.id), "Cadastro excluído: " + item.value.code + " · " + item.value.name, reset);
  return (
    <section className="catalog-panel" ref={panel}>
      <h2>Cadastros</h2>
      <button onClick={close}>Fechar cadastros</button>
      <form
        onChange={clear}
        onSubmit={(e) => {
          e.preventDefault();
          const classified = withClassification(kind, value);
          const done = (editing ? "Alterações salvas: " : "Cadastro salvo: ") + value.code + " · " + value.name;
          const body = photo === undefined ? classified : { ...classified, photo };
          const saved = price.check().then(() => save(stored, id, body));
          send(
            saved.then((item) => price.save(item, reset)),
            (note) => done + note,
            reset,
          );
        }}
      >
        <KindSelect
          kind={kind}
          choose={(next) => {
            setKind(next);
            // Entre matéria-prima e subproduto o cadastro em edição é o mesmo: trocar o tipo só reclassifica.
            if (!(editing && storedKind(next) === "material" && stored === "material")) reset();
          }}
        />
        {canEdit && (
          <>
            <CodeInput value={value.code} feedback={feedback} set={(code) => setValue({ ...value, code })} />
            <TextInput label="Descrição" value={value.name} max={160} set={(name) => setValue({ ...value, name })} />
            {kind === "unit" && (
              <TextInput
                label="Dimensão"
                value={value.dimension}
                max={80}
                set={(dimension) => setValue({ ...value, dimension })}
              />
            )}
            {stored === "material" && (
              <ReferenceSelects all={all} value={value} set={setValue} saveUnit={(unit) => save("unit", "", unit)} />
            )}
            {price.field}
            {(stored === "material" || stored === "product") && (
              <ItemPhotoField
                key={photoEditor}
                path={id ? itemPhotoPath(stored, id) : null}
                change={photo}
                onChange={setPhoto}
              />
            )}
            <ActiveCheckbox value={value} set={setValue} />
            {editing && (
              <p className="catalog-editing">
                <output>
                  Editando {editing.value.code} · {editing.value.name}. Para cadastrar um item novo, use Limpar campos.
                </output>
              </p>
            )}
            <button type="submit" disabled={saving}>
              {editing ? "Salvar alterações" : "Salvar cadastro"}
            </button>
            <button type="button" onClick={reset}>
              Limpar campos
            </button>
            <button type="button" onClick={close}>
              Cancelar cadastro
            </button>
            {editing && <RemoveItem item={editing} disabled={saving} remove={() => removeEditing(editing)} />}
            <SaveFeedback feedback={feedback} />
          </>
        )}
      </form>
      <CatalogList
        items={items}
        label={formLabels[kind]}
        selected={id}
        query={query}
        setQuery={setQuery}
        open={(i) => {
          forget();
          setId(i.id);
          setValue(i.value);
        }}
      />
    </section>
  );
}
