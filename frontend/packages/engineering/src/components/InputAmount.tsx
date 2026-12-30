import React, { useId } from "react";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import { numberLimits } from "@erp/shared/domain/numberLimits";
import { pluralOf } from "@erp/shared/domain/plural";
import { displayInteger } from "@erp/shared/format/quantity";
import { moneyText } from "@erp/shared/format/money";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import { eachText } from "../domain/cycle";
import type { PartLine } from "../domain/part";
import { Refusable } from "./Refusable";

type Props = { line: PartLine; unit: string | undefined; replace: (line: PartLine) => void };

/** O rendimento: quantas peças 1 unidade rende, de quantas em quantas ela sai do estoque e a conta por peça ao lado. */
function YieldFields({ line, unit = "unidade", replace }: Readonly<Props>) {
  const { piecesPerUnit, unitsPerCycle } = line;
  return (
    <div className="cycle-fields">
      <IntegerInput
        label={`1 ${unit} rende`}
        required
        min={1}
        max={numberLimits.perCycle}
        value={piecesPerUnit}
        onInteger={(pieces) => replace({ ...line, piecesPerUnit: pieces })}
      />
      <span>{pluralOf(piecesPerUnit ?? 0, "peça", "peças")}</span>
      <IntegerInput
        label="sai de"
        placeholder="1"
        min={1}
        max={numberLimits.perCycle}
        value={unitsPerCycle}
        onInteger={(units) => replace({ ...line, unitsPerCycle: units })}
      />
      <span>
        em {displayInteger(unitsPerCycle ?? 1)} {unit}
      </span>
      {piecesPerUnit && <strong>= {eachText(1 / piecesPerUnit, unit, "peça")}</strong>}
    </div>
  );
}

/** A escolha entre dizer a quantidade de cada um e dizer quantos 1 unidade rende. */
export function AmountChoice({ yields, choose }: Readonly<{ yields: boolean; choose: (yields: boolean) => void }>) {
  const group = useId();
  return (
    <div className="amount-choice">
      <label>
        <input type="radio" name={group} checked={!yields} onChange={() => choose(false)} /> Quantidade
      </label>
      <label>
        <input type="radio" name={group} checked={yields} onChange={() => choose(true)} /> Rendimento
      </label>
    </div>
  );
}

type QuantityProps = { label: string; value: string; unit: string | undefined; change: (value: string) => void };

/** A quantidade de matéria-prima, com até 4 casas, e a unidade ao lado. */
export const QuantityField = ({ label, value, unit, change }: Readonly<QuantityProps>) => (
  <div className="line-quantity">
    <Refusable missing="Informe a quantidade.">
      <label>
        {label}{" "}
        <AmountInput
          required
          places={SHEET_QUANTITY_DIGITS}
          value={moneyText(value, SHEET_QUANTITY_DIGITS)}
          onValue={change}
        />
      </label>
    </Refusable>
    <span className="sheet-line-unit">{unit}</span>
  </div>
);

/** Quanto do insumo vai em cada peça: a quantidade ou o rendimento. Trocar de um para o outro limpa o rendimento. */
export function InputAmount({ line, unit, replace }: Readonly<Props>) {
  const choose = (yields: boolean) => replace({ ...line, yields, piecesPerUnit: undefined, unitsPerCycle: undefined });
  return (
    <>
      <AmountChoice yields={line.yields} choose={choose} />
      {line.yields ? (
        <Refusable missing="Informe o rendimento.">
          <YieldFields line={line} unit={unit} replace={replace} />
        </Refusable>
      ) : (
        <QuantityField
          label="Quantidade por peça"
          value={line.perPiece}
          unit={unit}
          change={(perPiece) => replace({ ...line, perPiece })}
        />
      )}
    </>
  );
}
