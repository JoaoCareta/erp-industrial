import React, { useState } from "react";
import { type Catalog, type Item, type ItemValue } from "../domain/catalog";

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
}: {
  all: Catalog;
  value: ItemValue;
  set: (value: ItemValue) => void;
}) {
  return (["category", "unit"] as const).map((k) => {
    const field = k === "unit" ? "unitId" : "categoryId";
    return (
      <label key={k}>
        {referenceText[k].label}
        <select required value={value[field] || ""} onChange={(e) => set({ ...value, [field]: e.target.value })}>
          <option value="">{referenceText[k].empty}</option>
          {activeOptions(all[k])}
        </select>
      </label>
    );
  });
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
