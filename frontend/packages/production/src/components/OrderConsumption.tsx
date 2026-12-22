import React, { useState } from "react";
import { money } from "@erp/shared/format/money";
import { integerFormat } from "@erp/shared/format/quantity";
import { stageName } from "@erp/shared/navigation/routes";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { aligned } from "../domain/aligned";
import { quantityDifference, type ConsumptionSummary, type MaterialUsage, type StepUsage } from "../domain/order";
import { ProductionError } from "./common";

type Usage = Pick<StepUsage, "planned" | "actual" | "amount" | "uncosted">;

/** O R$ da linha; sem custo gravado, "sem custo"; com só parte sem custo, o R$ do resto e o aviso. */
function amountText({ amount, uncosted }: Usage) {
  if (amount === null) return "sem custo";
  return money(amount) + (uncosted ? " (parte sem custo)" : "");
}

/** Previsto, real, diferença e, com custos, o R$ de uma linha; [text] dá as mesmas casas ao material e às etapas dele. */
function Cells({ usage, text, costs }: Readonly<{ usage: Usage; text: (quantity: string) => string; costs: boolean }>) {
  return (
    <>
      <td data-label="Previsto">{text(usage.planned)}</td>
      <td data-label="Real">{text(usage.actual)}</td>
      <td data-label="Diferença">{text(quantityDifference(usage.actual, usage.planned))}</td>
      {costs && <td data-label="R$">{amountText(usage)}</td>}
    </>
  );
}

/** A linha do material; aberta, o detalhe por etapa e a perda do encerramento. */
function MaterialRows({ material, costs }: Readonly<{ material: MaterialUsage; costs: boolean }>) {
  const [open, setOpen] = useState(false);
  const text = aligned(
    [material, ...material.steps].flatMap((usage) => [usage.planned, usage.actual]),
    material.unitCode,
  );
  return (
    <>
      <tr>
        <th scope="row" data-label="Material">
          <button type="button" aria-expanded={open} onClick={() => setOpen(!open)}>
            {material.name}
          </button>
        </th>
        <Cells usage={material} text={text} costs={costs} />
      </tr>
      {open &&
        material.steps.map((step) => (
          <tr key={step.stage + ":" + step.pieceIndex + ":" + step.stepIndex} className="consumption-step">
            <td data-label="Etapa">{stageName(step.stage)}</td>
            <Cells usage={step} text={text} costs={costs} />
          </tr>
        ))}
    </>
  );
}

/** Aba Consumo: previsto, real e diferença de cada material; o R$ só para quem vê os custos (o servidor manda nulo). */
export function OrderConsumption({
  summary,
  retry,
}: Readonly<{ summary: ConsumptionSummary | "error" | null; retry: () => void }>) {
  if (summary === "error") return <ProductionError retry={retry} part="o consumo da OS" />;
  if (!summary) return <StatusLine>Consultando consumo…</StatusLine>;
  const costs = summary.net !== null;
  const parts = summary.stockParts;
  return (
    <section aria-label="Consumo" className="order-consumption">
      {parts && (
        <p className="consumption-stock-parts">
          {"Peças do estoque: " + integerFormat.format(parts.quantity)}
          {costs && " · " + (parts.amount === null ? "sem custo" : money(parts.amount))}
        </p>
      )}
      {summary.materials.length === 0 ? (
        <p>Nenhum apontamento de material nesta OS.</p>
      ) : (
        <div className="shift-table-scroll">
          <table className="shift-table" aria-label="Consumo da ordem">
            <thead>
              <tr>
                {["Material", "Previsto", "Real", "Diferença", ...(costs ? ["R$"] : [])].map((label) => (
                  <th scope="col" key={label}>
                    {label}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {summary.materials.map((material) => (
                <MaterialRows key={material.materialId} material={material} costs={costs} />
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
