import React from "react";
import { numberLimits } from "@erp/shared/domain/numberLimits";
import { pluralOf } from "@erp/shared/domain/plural";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import { eachText, type Words } from "../domain/cycle";
import type { IntermediateProductLine } from "../domain/intermediateProduct";
import { AmountChoice, QuantityField } from "./InputAmount";
import { Refusable } from "./Refusable";

type Props = {
  line: IntermediateProductLine;
  unit: string | undefined;
  /** A unidade do produto intermediário em palavras: `placa`, `placas`. */
  words: Words;
  replace: (line: IntermediateProductLine) => void;
};

/**
 * Quanto do insumo vai em cada unidade do produto intermediário: a quantidade ou o rendimento ("1 GL rende 270 placas"), com a conta
 * ao lado. Sem o "sai de" do insumo da peça: a OS leva a fração exata, e não o galão inteiro.
 */
export function MaterialAmount({ line, unit, words, replace }: Readonly<Props>) {
  const { yields, unitsYielded } = line;
  return (
    <>
      <AmountChoice yields={yields} choose={(next) => replace({ ...line, yields: next, unitsYielded: undefined })} />
      {yields ? (
        <Refusable missing="Informe o rendimento.">
          <div className="cycle-fields">
            <IntegerInput
              label={`1 ${unit ?? "unidade"} rende`}
              required
              min={1}
              max={numberLimits.perCycle}
              value={unitsYielded}
              onInteger={(units) => replace({ ...line, unitsYielded: units })}
            />
            <span>{pluralOf(unitsYielded ?? 0, ...words)}</span>
            {unitsYielded && <strong>= {eachText(1 / unitsYielded, unit ?? "unidade", words[0])}</strong>}
          </div>
        </Refusable>
      ) : (
        <QuantityField
          label="Quantidade por unidade"
          value={line.perUnit}
          unit={unit}
          change={(perUnit) => replace({ ...line, perUnit })}
        />
      )}
    </>
  );
}
