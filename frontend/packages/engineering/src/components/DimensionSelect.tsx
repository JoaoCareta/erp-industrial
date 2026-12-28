import React from "react";
import { Refusable } from "./Refusable";
import { dimensions, knownDimension } from "../domain/catalog";

const labelOf = (dimension: string) => dimension.charAt(0).toUpperCase() + dimension.slice(1);

/**
 * A grandeza da unidade, com a mesma lista no cadastro e no cadastro rápido (achado 5 do manual). A que foi gravada como texto livre,
 * fora da lista, continua como opção da própria unidade.
 */
export function DimensionSelect({ value, set }: Readonly<{ value: string; set: (dimension: string) => void }>) {
  const current = knownDimension(value);
  const options = current && !dimensions.includes(current) ? [...dimensions, current] : dimensions;
  return (
    <Refusable missing="Escolha a dimensão.">
      <label>
        Dimensão{" "}
        <select required value={current} onChange={(e) => set(e.target.value)}>
          <option value="">Selecione</option>
          {options.map((dimension) => (
            <option key={dimension} value={dimension}>
              {labelOf(dimension)}
            </option>
          ))}
        </select>
      </label>
    </Refusable>
  );
}
