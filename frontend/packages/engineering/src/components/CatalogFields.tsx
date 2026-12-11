import React, { useEffect, useRef, useState } from "react";
import { FamilySelect } from "./FamilySelect";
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

type TextInputProps = { label: string; value: string; max: number; set: (text: string) => void; invalid?: boolean };

/** O que barra o campo, no tom da regra do servidor ("Informe código de até 40 caracteres…"); vazio quando vale. */
export function textRefusal(label: string, value: string, max: number): string {
  const field = label.toLowerCase();
  if (!value.trim()) return "Informe " + field + ".";
  if (value.length > max) return "Informe " + field + " de até " + max + " caracteres (tem " + value.length + ").";
  return "";
}

/**
 * Os tetos repetem os do servidor (`CatalogRules`). Só espaços ou acima do teto, o navegador barra o envio com a mensagem
 * acima, e não com o balão genérico do formato; o texto colado longo não é cortado calado, fica marcado.
 */
export function TextInput({ label, value, max, set, invalid = false }: Readonly<TextInputProps>) {
  const input = useRef<HTMLInputElement>(null);
  const refusal = textRefusal(label, value, max);
  useEffect(() => input.current?.setCustomValidity(refusal), [refusal]);
  return (
    <label>
      {label}{" "}
      <input
        ref={input}
        required
        value={value}
        aria-invalid={invalid || (value !== "" && refusal !== "")}
        onChange={(e) => set(e.target.value)}
      />
    </label>
  );
}

type CodeProps = { value: string; set: (code: string) => void; feedback: Feedback };

/** O Código do cadastro: a recusa do servidor que fala do código ("Código já cadastrado") marca o campo. */
export function CodeInput({ value, set, feedback }: Readonly<CodeProps>) {
  const refused = feedback?.role === "alert" && feedback.text.startsWith("Código");
  return <TextInput label="Código" value={value} max={40} invalid={refused} set={set} />;
}

export function ReferenceSelects({
  all,
  value,
  set,
  saveUnit,
}: Readonly<{
  all: Catalog;
  value: ItemValue;
  set: (value: ItemValue) => void;
  /** Grava a unidade do cadastro rápido aberto pelo "+". */
  saveUnit: (unit: ItemValue) => Promise<Item>;
}>) {
  const [newUnit, setNewUnit] = useState(false);
  return (
    <>
      <FamilySelect options={activeOptions(all.category)} value={value} set={set} />
      {/* O botão fica fora do rótulo para o nome do campo continuar "Unidade de referência". */}
      <span className="unit-field">
        <label>
          Unidade de referência{" "}
          <select required value={value.unitId || ""} onChange={(e) => set({ ...value, unitId: e.target.value })}>
            <option value="">Selecione</option>
            {activeOptions(all.unit)}
          </select>
        </label>
        <button
          type="button"
          className="new-unit-button"
          aria-label="Cadastrar nova unidade"
          title="Cadastrar nova unidade"
          onClick={() => setNewUnit(true)}
        >
          {/* Desenhado, não digitado: o "+" da fonte fica abaixo do centro e desalinha da seta do select. */}
          <svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true">
            <path d="M8 2v12M2 8h12" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
          </svg>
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
    </>
  );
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
}: Readonly<{
  units: Item[];
  save: (value: ItemValue) => Promise<Item>;
  chosen: (unit: Item) => void;
  close: () => void;
}>) {
  const ref = useRef<HTMLDialogElement>(null);
  const [value, setValue] = useState<ItemValue>({ ...blankValue(), dimension: dimensions[0] });
  const { feedback, saving, send, clear } = useSaveFeedback();
  // O modo estrito roda o efeito duas vezes; abrir uma janela já aberta é erro.
  useEffect(() => {
    if (!ref.current?.open) ref.current?.showModal();
  }, []);
  return (
    <dialog ref={ref} className="unit-dialog" aria-labelledby="unit-dialog-title" onClose={close}>
      <form
        onChange={clear}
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
        <CodeInput value={value.code} feedback={feedback} set={(code) => setValue({ ...value, code })} />
        <TextInput label="Descrição" value={value.name} max={160} set={(name) => setValue({ ...value, name })} />
        <label>
          Dimensão{" "}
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

export function SaveFeedback({ feedback }: Readonly<{ feedback: Feedback }>) {
  if (!feedback) return null;
  return (
    <p role={feedback.role} className="catalog-feedback">
      {feedback.text}
    </p>
  );
}

/**
 * Envia o cadastro e guarda o resultado para o painel: a confirmação limpa o formulário (`done`); na falha
 * os campos ficam como estão, para corrigir e reenviar. `clear` tira a mensagem quando um campo muda: ela fala sempre do que
 * está na tela.
 */
export function useSaveFeedback() {
  const [feedback, setFeedback] = useState<Feedback>(null);
  const [saving, setSaving] = useState(false);
  /** [text] pode depender do que [request] devolve, como o aviso do preço gravado junto com o cadastro. */
  const send = <T,>(request: Promise<T>, text: string | ((value: T) => string), done: () => void) => {
    setSaving(true);
    setFeedback(null);
    request
      .then(
        (value) => {
          done();
          setFeedback({ role: "status", text: typeof text === "string" ? text : text(value) });
        },
        (error: Error) => setFeedback({ role: "alert", text: error.message }),
      )
      .finally(() => setSaving(false));
  };
  return { feedback, saving, send, clear: () => setFeedback(null) };
}

/** O item fora de uso (Ativo desmarcado) aparece apagado e com "inativo", sem precisar abri-lo. */
export function CatalogEntry({ item, selected, open }: Readonly<{ item: Item; selected: boolean; open: () => void }>) {
  return (
    <li>
      <button aria-pressed={selected} className={item.value.active ? undefined : "catalog-inactive"} onClick={open}>
        {item.value.code} · {item.value.name}
        {!item.value.active && " · inativo"}
      </button>
    </li>
  );
}

export function ActiveCheckbox({ value, set }: Readonly<{ value: ItemValue; set: (value: ItemValue) => void }>) {
  return (
    <label>
      Ativo{" "}
      <input type="checkbox" checked={value.active} onChange={(e) => set({ ...value, active: e.target.checked })} />
    </label>
  );
}
