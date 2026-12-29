import React, { useId } from "react";
import { type ItemValue } from "../domain/catalog";

const familyHelp =
  "O Tipo já diz se o item é matéria-prima ou produto intermediário. Aqui você escolhe a família dele, como MDF, ferragens ou tintas. " +
  "As famílias são cadastradas em Tipo › Família do material.";

/**
 * A família da matéria-prima ou do produto intermediário (cadastro `category`). O rótulo fica separado do select para o ⓘ não entrar no nome
 * do campo; a explicação abre com o mouse, o toque ou o teclado, e Esc fecha.
 */
export function FamilySelect({
  options,
  value,
  set,
}: Readonly<{
  options: React.ReactNode;
  value: ItemValue;
  set: (value: ItemValue) => void;
}>) {
  const id = useId();
  return (
    <div className="family-field">
      <span className="family-label">
        <label htmlFor={id + "select"}>Família do material</label>
        <span className="info-tip">
          <button
            type="button"
            aria-label="Sobre a família do material"
            aria-describedby={id + "tip"}
            onKeyDown={(e) => e.key === "Escape" && e.currentTarget.blur()}
          >
            i
          </button>
          <span role="tooltip" id={id + "tip"}>
            {familyHelp}
          </span>
        </span>
      </span>
      <select
        id={id + "select"}
        required
        aria-describedby={id + "hint"}
        value={value.categoryId || ""}
        onChange={(e) => set({ ...value, categoryId: e.target.value })}
      >
        <option value="">Selecione</option>
        {options}
      </select>
      <small id={id + "hint"}>Ex.: MDF, ferragem, tinta</small>
    </div>
  );
}
