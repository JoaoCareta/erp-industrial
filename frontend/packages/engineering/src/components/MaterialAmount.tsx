import React from "react";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import { pluralOf } from "@erp/shared/domain/plural";
import { moneyText } from "@erp/shared/format/money";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import { eachText, type Words } from "../domain/cycle";
import { PER_CYCLE_MAX } from "../domain/sheet";
import type { SubproductLine } from "../domain/subproduct";
import { AmountChoice } from "./InputAmount";

type Props = {
  line: SubproductLine;
  unit: string | undefined;
  /** A unidade do subproduto em palavras: `placa`, `placas`. */
  words: Words;
  replace: (line: SubproductLine) => void;
};

/**
 * Quanto da matéria-prima vai em cada unidade do subproduto: a quantidade ou o rendimento ("1 GL rende 270 placas"), com a conta
 * ao lado. Sem o "sai de" do insumo da peça: a OS leva a fração exata, e não o galão inteiro.
 */
export function MaterialAmount({ line, unit, words, replace }: Readonly<Props>) {
  const { yields, unitsYielded } = line;
  return (
    <>
      <AmountChoice yields={yields} choose={(next) => replace({ ...line, yields: next, unitsYielded: undefined })} />
      {yields ? (
        <div className="cycle-fields">
          <IntegerInput
            label={`1 ${unit ?? "unidade"} rende`}
            required
            min={1}
            max={PER_CYCLE_MAX}
            value={unitsYielded}
            onInteger={(units) => replace({ ...line, unitsYielded: units })}
          />
          <span>{pluralOf(unitsYielded ?? 0, ...words)}</span>
          {unitsYielded && <strong>= {eachText(1 / unitsYielded, unit ?? "unidade", words[0])}</strong>}
        </div>
      ) : (
        <>
          <label>
            Quantidade por unidade{" "}
            <AmountInput
              required
              places={SHEET_QUANTITY_DIGITS}
              value={moneyText(line.perUnit, SHEET_QUANTITY_DIGITS)}
              onValue={(perUnit) => replace({ ...line, perUnit })}
            />
          </label>
          <span className="sheet-line-unit">{unit}</span>
        </>
      )}
    </>
  );
}
