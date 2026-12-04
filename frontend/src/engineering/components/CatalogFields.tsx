import React, { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { blankValue, type Catalog, type Item, type ItemValue } from "../domain/catalog";

const activeOptions = (items: Item[]) =>
  items
    .filter((i) => i.value.active)
    .map((i) => (
      <option key={i.id} value={i.id}>
        {i.value.name}
      </option>
    ));

type TextInputProps = { label: string; value: string; max: number; set: (text: string) => void };

/** Os tetos repetem os do servidor (`CatalogRules`). */
export function TextInput({ label, value, max, set }: TextInputProps) {
  return (
    <label>
      {label}
      <input required pattern=".*\S.*" maxLength={max} value={value} onChange={(e) => set(e.target.value)} />
    </label>
  );
}

/** O Tipo já diz que o item é matéria-prima; a categoria é a família dele, cadastrada em Tipo › Categoria. */
const referenceText = {
  category: { label: "Categoria", empty: "Família do material: MDF, ferragem, tinta…" },
  unit: { label: "Unidade de referência", empty: "Selecione" },
};

export function ReferenceSelects({
  all,
  value,
  set,
  saveUnit,
}: {
  all: Catalog;
  value: ItemValue;
  set: (value: ItemValue) => void;
  /** Grava a unidade do cadastro rápido aberto pelo "+". */
  saveUnit: (unit: ItemValue) => Promise<Item>;
}) {
  const [newUnit, setNewUnit] = useState(false);
  return (["category", "unit"] as const).map((k) => {
    const field = k === "unit" ? "unitId" : "categoryId";
    const select = (
      <label key={k}>
        {referenceText[k].label}
        <select required value={value[field] || ""} onChange={(e) => set({ ...value, [field]: e.target.value })}>
          <option value="">{referenceText[k].empty}</option>
          {activeOptions(all[k])}
        </select>
      </label>
    );
    if (k === "category") return select;
    // O botão fica fora do rótulo para o nome do campo continuar "Unidade de referência".
    return (
      <span key={k} className="unit-field">
        {select}
        <button
          type="button"
          className="new-unit-button"
          aria-label="Cadastrar nova unidade"
          title="Cadastrar nova unidade"
          onClick={() => setNewUnit(true)}
        >
          +
        </button>
        {/* Fora do formulário do material: formulário dentro de formulário não vale em HTML. */}
        {newUnit &&
          createPortal(
            <NewUnitDialog
              units={all.unit}
              save={saveUnit}
              chosen={(unit) => set({ ...value, unitId: unit.id })}
              close={() => setNewUnit(false)}
            />,
            document.body,
          )}
      </span>
    );
  });
}

const dimensions = ["contagem", "massa", "comprimento", "área", "volume"];

/**
 * Cadastro rápido de unidade aberto do material. Lista as unidades existentes para evitar duplicar "KG" e "Kg"; a
 * unidade gravada volta em `chosen` para já ficar escolhida.
 */
export function NewUnitDialog({
  units,
  save,
  chosen,
  close,
}: {
  units: Item[];
  save: (value: ItemValue) => Promise<Item>;
  chosen: (unit: Item) => void;
  close: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const [value, setValue] = useState<ItemValue>({ ...blankValue(), dimension: dimensions[0] });
  const { feedback, saving, send } = useSaveFeedback();
  // O modo estrito roda o efeito duas vezes; abrir uma janela já aberta é erro.
  useEffect(() => {
    if (!ref.current?.open) ref.current?.showModal();
  }, []);
  return (
    <dialog ref={ref} className="unit-dialog" aria-labelledby="unit-dialog-title" onClose={close}>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          // No React o envio sobe pelo portal até o formulário do material, que gravaria e limparia os campos.
          e.stopPropagation();
          send(save(value).then(chosen), "", () => ref.current?.close());
        }}
      >
        <h3 id="unit-dialog-title">Nova unidade de referência</h3>
        <p className="unit-dialog-existing">
          Já cadastradas: {units.map((u) => u.value.code + " · " + u.value.name).join(", ") || "nenhuma"}
        </p>
        <TextInput label="Código" value={value.code} max={40} set={(code) => setValue({ ...value, code })} />
        <TextInput label="Descrição" value={value.name} max={160} set={(name) => setValue({ ...value, name })} />
        <label>
          Dimensão
          <select value={value.dimension} onChange={(e) => setValue({ ...value, dimension: e.target.value })}>
            {dimensions.map((d) => (
              <option key={d} value={d}>
                {d[0].toUpperCase() + d.slice(1)}
              </option>
            ))}
          </select>
        </label>
        <button type="submit" disabled={saving}>
          Salvar e usar
        </button>
        <button type="button" onClick={() => ref.current?.close()}>
          Cancelar
        </button>
        {feedback?.role === "alert" && <SaveFeedback feedback={feedback} />}
      </form>
    </dialog>
  );
}

/** Resultado do último envio do cadastro: confirmação (`status`) ou erro do servidor (`alert`). */
export type Feedback = { role: "status" | "alert"; text: string } | null;

export function SaveFeedback({ feedback }: { feedback: Feedback }) {
  if (!feedback) return null;
  return (
    <p role={feedback.role} className="catalog-feedback">
      {feedback.text}
    </p>
  );
}

/**
 * Envia o cadastro e guarda o resultado para o painel: a confirmação limpa o formulário (`done`); na falha
 * os campos ficam como estão, para corrigir e reenviar.
 */
export function useSaveFeedback() {
  const [feedback, setFeedback] = useState<Feedback>(null);
  const [saving, setSaving] = useState(false);
  const send = (request: Promise<unknown>, text: string, done: () => void) => {
    setSaving(true);
    setFeedback(null);
    request
      .then(
        () => {
          done();
          setFeedback({ role: "status", text });
        },
        (error: Error) => setFeedback({ role: "alert", text: error.message }),
      )
      .finally(() => setSaving(false));
  };
  return { feedback, saving, send };
}

export function CatalogEntry({ item, selected, open }: { item: Item; selected: boolean; open: () => void }) {
  return (
    <li>
      <button aria-pressed={selected} onClick={open}>
        {item.value.code} · {item.value.name}
      </button>
    </li>
  );
}

export function ActiveCheckbox({ value, set }: { value: ItemValue; set: (value: ItemValue) => void }) {
  return (
    <label>
      Ativo
      <input type="checkbox" checked={value.active} onChange={(e) => set({ ...value, active: e.target.checked })} />
    </label>
  );
}
