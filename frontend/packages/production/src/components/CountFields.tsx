import React, { useId } from "react";
import { countLabels, refusedCounts, type CountField } from "../domain/excess";
import type { PieceProgress } from "../domain/execution";
import { FieldError, refusedField } from "./common";

type CountsProps = {
  piece: PieceProgress;
  values: Record<CountField, string>;
  change: (name: CountField, text: string) => void;
  /** O motivo da recusa, uma vez só, embaixo dos dois campos: o teto é da soma deles. */
  refusal: string | undefined;
};

/** As peças (ou unidades) concluídas e perdidas do apontamento. */
export function CountFields({ piece, values, change, refusal }: Readonly<CountsProps>) {
  const errorId = useId();
  const labels = countLabels(piece);
  const refused = refusal ? refusedCounts(values) : [];
  const field = (name: CountField, label: string) => (
    <label>
      {label}{" "}
      <input
        type="number"
        inputMode="numeric"
        min="0"
        step="1"
        value={values[name]}
        {...refusedField(errorId, refused.includes(name) ? refusal : undefined)}
        onChange={(e) => change(name, e.target.value)}
      />
    </label>
  );
  return (
    <div className="report-counts">
      {field("pieces", labels.done)}
      {field("losses", labels.lost)}
      <FieldError id={errorId} text={refusal} />
    </div>
  );
}
