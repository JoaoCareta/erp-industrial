import React, { useEffect, useRef, useState } from "react";
import { openDialog } from "@erp/shared/ui/motion";
import { itemAt } from "@erp/shared/domain/itemAt";
import { blankValue, dimensions, type Item, type ItemValue } from "../domain/catalog";
import { DimensionSelect } from "./DimensionSelect";
import { CodeInput, TextInput } from "./TextInput";
import { SaveFeedback, useSaveFeedback } from "./saveFeedback";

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
  const [value, setValue] = useState<ItemValue>({ ...blankValue(), dimension: itemAt(dimensions, 0) });
  const { feedback, saving, send, clear } = useSaveFeedback();
  useEffect(() => openDialog(ref.current), []);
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
        <DimensionSelect value={value.dimension} set={(dimension) => setValue({ ...value, dimension })} />
        <button type="submit" disabled={saving} aria-busy={saving}>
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
