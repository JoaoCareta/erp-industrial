import React, { useState } from "react";
import { INT_MAX } from "@erp/shared/commands/intent";
import { typedDecimal } from "@erp/shared/domain/decimal";
import {
  prefilledConsumption,
  typedConsumption,
  type Consumption,
  type MaterialUse,
  type StepProgress,
} from "../domain/execution";
import { ConsumptionFields, type ConsumptionLine } from "./ConsumptionFields";
import { useExactPlanned } from "./useExactPlanned";

type Props = {
  orderId: string;
  pieceIndex: number;
  step: StepProgress;
  /** Os materiais da OS; vazio na visão do setor. */
  materials: MaterialUse[];
  save: (quantity: number, consumption: Consumption[], lost: number) => void;
};

/**
 * Peças concluídas e perdidas na etapa e o consumo real de cada material (Economia). O previsto acompanha concluídas mais
 * perdidas até o operador alterar o campo: o exato do servidor quando ele responde, senão o estimado proporcional. Só vai o
 * material que o operador alterou (o zero inclusive) ou incluiu; o resto o servidor baixa pelo seu previsto exato.
 */
export function ReportForm({ orderId, pieceIndex, step, materials, save }: Readonly<Props>) {
  const [pieces, setPieces] = useState("");
  const [losses, setLosses] = useState("");
  const [edited, setEdited] = useState<Record<string, string>>({});
  const [added, setAdded] = useState<string[]>([]);
  const [error, setError] = useState("");
  const max = Math.min(Number(step.available), INT_MAX);
  const quantity = Number(pieces || 0);
  const lost = Number(losses || 0);
  const counted = [quantity, lost].every((n) => Number.isInteger(n) && n >= 0);
  const estimate = prefilledConsumption(step, counted ? quantity + lost : 0);
  const exact = useExactPlanned(
    { orderId, pieceIndex, stepIndex: step.stepIndex, quantity, lost },
    counted && estimate.length > 0,
  );
  const planned = estimate.map((line) =>
    exact ? { ...line, planned: typedDecimal(exact[line.materialId] ?? "0") } : { ...line, estimated: true },
  );
  const listed = new Set([...planned.map((line) => line.materialId), ...added]);
  const lines: ConsumptionLine[] = [
    ...planned.map((line) => ({ ...line, real: edited[line.materialId] ?? line.planned })),
    ...materials
      .filter((m) => added.includes(m.materialId))
      .map(({ materialId, name, unitCode }) => ({ materialId, name, unitCode, real: edited[materialId] ?? "" })),
  ];
  function submit(e: React.FormEvent) {
    e.preventDefault();
    if (!counted || quantity + lost < 1 || quantity + lost > max)
      return setError(
        "Informe peças concluídas ou perdidas como quantidade inteira, somando até " + max + " (saldo da etapa).",
      );
    const consumption = typedConsumption(
      lines.filter((line) => line.materialId in edited || added.includes(line.materialId)),
    );
    if (typeof consumption === "string") return setError(consumption);
    save(quantity, consumption, lost);
  }
  return (
    <form className="report-form" onSubmit={submit}>
      <label>
        Peças concluídas{" "}
        <input type="number" min="0" step="1" max={max} value={pieces} onChange={(e) => setPieces(e.target.value)} />
      </label>
      <label>
        Peças perdidas{" "}
        <input type="number" min="0" step="1" max={max} value={losses} onChange={(e) => setLosses(e.target.value)} />
      </label>
      <ConsumptionFields
        lines={lines}
        others={materials.filter((m) => !listed.has(m.materialId))}
        change={(materialId, real) => setEdited({ ...edited, [materialId]: real })}
        include={(materialId) => setAdded([...added, materialId])}
      />
      {error && <p role="alert">{error}</p>}
      <button type="submit">Registrar apontamento</button>
    </form>
  );
}
