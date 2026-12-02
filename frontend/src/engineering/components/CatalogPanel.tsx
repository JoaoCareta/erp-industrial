import React, { useState } from "react";
import { usePermission } from "../../shared/session/PlantSession";
import { itemPhotoPath } from "../api";
import {
  blankValue,
  kindLabels,
  kinds,
  matches,
  type Catalog,
  type Item,
  type ItemValue,
  type Kind,
  type PhotoChange,
} from "../domain/catalog";
import { ItemPhotoField } from "./ItemPhotoField";

type Props = {
  all: Catalog;
  initialKind: Kind;
  save: (kind: Kind, id: string, value: ItemValue & { photo?: PhotoChange }, reset: () => void) => void;
  close: () => void;
};

const activeOptions = (items: Item[]) =>
  items
    .filter((i) => i.value.active)
    .map((i) => (
      <option key={i.id} value={i.id}>
        {i.value.name}
      </option>
    ));

function TextInput({ label, value, set }: { label: string; value: string; set: (text: string) => void }) {
  return (
    <label>
      {label}
      <input required value={value} onChange={(e) => set(e.target.value)} />
    </label>
  );
}

function ReferenceSelects({ all, value, set }: { all: Catalog; value: ItemValue; set: (value: ItemValue) => void }) {
  return (["category", "unit"] as const).map((k) => {
    const field = k === "unit" ? "unitId" : "categoryId";
    return (
      <label key={k}>
        {kindLabels[k]} de referência
        <select required value={value[field] || ""} onChange={(e) => set({ ...value, [field]: e.target.value })}>
          <option value="">Selecione</option>
          {activeOptions(all[k])}
        </select>
      </label>
    );
  });
}

function SubproductField({ value, set }: { value: ItemValue; set: (value: ItemValue) => void }) {
  return (
    <>
      <label>
        Classificar como subproduto
        <input
          type="checkbox"
          checked={value.isSubproduct ?? false}
          aria-describedby="stock-classification-help"
          onChange={(e) => set({ ...value, isSubproduct: e.target.checked })}
        />
      </label>
      <small id="stock-classification-help">
        Saídas intermediárias de fichas publicadas também aparecem na aba Subprodutos.
      </small>
    </>
  );
}

/** Cadastros de categorias, unidades, matérias-primas, produtos e peças. */
export function CatalogPanel({ all, initialKind, save, close }: Props) {
  const canEdit = usePermission("engineering.edit");
  const [kind, setKind] = useState(initialKind);
  const [value, setValue] = useState<ItemValue>(blankValue);
  const [id, setId] = useState("");
  const [query, filter] = useState("");
  const [photo, setPhoto] = useState<PhotoChange>();
  // A chave remonta o campo de foto, descartando leitura e erro do arquivo anterior.
  const [photoEditor, setPhotoEditor] = useState(0);
  const resetPhoto = () => {
    setPhoto(undefined);
    setPhotoEditor((previous) => previous + 1);
  };
  const reset = () => {
    resetPhoto();
    setValue(blankValue());
    setId("");
    filter("");
  };
  const editing = all[kind].find((i) => i.id === id);
  return (
    <section className="catalog-panel">
      <h2>Cadastros</h2>
      <button onClick={close}>Fechar cadastros</button>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          save(kind, id, photo === undefined ? value : { ...value, photo }, reset);
        }}
      >
        <label>
          Tipo
          <select
            value={kind}
            onChange={(e) => {
              setKind(e.target.value as Kind);
              reset();
            }}
          >
            {kinds.map((k) => (
              <option key={k} value={k}>
                {kindLabels[k]}
              </option>
            ))}
          </select>
        </label>
        {canEdit && (
          <>
            <TextInput label="Código" value={value.code} set={(code) => setValue({ ...value, code })} />
            <TextInput label="Descrição" value={value.name} set={(name) => setValue({ ...value, name })} />
            {kind === "unit" && (
              <TextInput
                label="Dimensão"
                value={value.dimension}
                set={(dimension) => setValue({ ...value, dimension })}
              />
            )}
            {kind === "material" && <ReferenceSelects all={all} value={value} set={setValue} />}
            {kind === "material" && <SubproductField value={value} set={setValue} />}
            {(kind === "material" || kind === "product") && (
              <ItemPhotoField
                key={photoEditor}
                path={id ? itemPhotoPath(kind, id) : null}
                change={photo}
                onChange={setPhoto}
              />
            )}
            <label>
              Ativo
              <input
                type="checkbox"
                checked={value.active}
                onChange={(e) => setValue({ ...value, active: e.target.checked })}
              />
            </label>
            {editing && (
              <p role="status" className="catalog-editing">
                Editando {editing.value.code} · {editing.value.name}. Para cadastrar um item novo, use Limpar campos.
              </p>
            )}
            <button type="submit">{editing ? "Salvar alterações" : "Salvar cadastro"}</button>
            <button type="button" onClick={reset}>
              Limpar campos
            </button>
            <button type="button" onClick={close}>
              Cancelar cadastro
            </button>
          </>
        )}
      </form>
      <h3>Itens cadastrados · {kindLabels[kind]}</h3>
      <p>Clique em um item para editá-lo.</p>
      <label>
        Filtrar itens cadastrados
        <input
          value={query}
          placeholder="Código ou descrição"
          onChange={(e) => filter(e.target.value)}
        />
      </label>
      <ul>
        {all[kind]
          .filter((i) => matches(i, query))
          .map((i) => (
            <li key={i.id}>
              <button
                aria-pressed={id === i.id}
                onClick={() => {
                  resetPhoto();
                  setId(i.id);
                  setValue(i.value);
                }}
              >
                {i.value.code} · {i.value.name}
              </button>
            </li>
          ))}
      </ul>
    </section>
  );
}
