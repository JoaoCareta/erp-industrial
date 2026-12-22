import React, { useState } from "react";
import { createPortal } from "react-dom";
import type { Catalog, Item, ItemValue } from "../domain/catalog";
import { FamilySelect } from "./FamilySelect";
import { NewUnitDialog } from "./NewUnitDialog";
import { Refusable } from "./Refusable";

const activeOptions = (items: Item[]) =>
  items
    .filter((i) => i.value.active)
    .map((i) => (
      <option key={i.id} value={i.id}>
        {i.value.name}
      </option>
    ));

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
      <Refusable missing="Escolha a família do material.">
        <FamilySelect options={activeOptions(all.category)} value={value} set={set} />
      </Refusable>
      {/* O botão fica fora do rótulo para o nome do campo continuar "Unidade de referência". */}
      <span className="unit-field">
        <Refusable missing="Escolha a unidade de referência.">
          <label>
            Unidade de referência{" "}
            <select required value={value.unitId || ""} onChange={(e) => set({ ...value, unitId: e.target.value })}>
              <option value="">Selecione</option>
              {activeOptions(all.unit)}
            </select>
          </label>
        </Refusable>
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

export function ActiveCheckbox({ value, set }: Readonly<{ value: ItemValue; set: (value: ItemValue) => void }>) {
  return (
    <label>
      Ativo{" "}
      <input type="checkbox" checked={value.active} onChange={(e) => set({ ...value, active: e.target.checked })} />
    </label>
  );
}
