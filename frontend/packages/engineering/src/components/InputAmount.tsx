import React, { useId } from "react";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import { displayInteger } from "@erp/shared/format/quantity";
import { moneyText } from "@erp/shared/format/money";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import { eachText } from "../domain/cycle";
import type { PartLine } from "../domain/part";
import { PIECES_PER_PLATE_MAX } from "../domain/sheet";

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
        max={PIECES_PER_PLATE_MAX}
        value={piecesPerUnit}
        onInteger={(pieces) => replace({ ...line, piecesPerUnit: pieces })}
      />
      <span>peças</span>
      <IntegerInput
        label="sai de"
        placeholder="1"
        min={1}
        max={PIECES_PER_PLATE_MAX}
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

/** Quanto do insumo vai em cada peça: a quantidade ou o rendimento. Trocar de um para o outro limpa o rendimento. */
export function InputAmount({ line, unit, replace }: Readonly<Props>) {
  const group = useId();
  const choose = (yields: boolean) => replace({ ...line, yields, piecesPerUnit: undefined, unitsPerCycle: undefined });
  return (
    <>
      <div className="row">
        <label>
          <input type="radio" name={group} checked={!line.yields} onChange={() => choose(false)} /> Quantidade
        </label>
        <label>
          <input type="radio" name={group} checked={line.yields} onChange={() => choose(true)} /> Rendimento
        </label>
      </div>
      {line.yields ? (
        <YieldFields line={line} unit={unit} replace={replace} />
      ) : (
        <label>
          Quantidade por peça{" "}
          <AmountInput
            required
            places={SHEET_QUANTITY_DIGITS}
            value={moneyText(line.perPiece, SHEET_QUANTITY_DIGITS)}
            onValue={(perPiece) => replace({ ...line, perPiece })}
          />
        </label>
      )}
    </>
  );
}
