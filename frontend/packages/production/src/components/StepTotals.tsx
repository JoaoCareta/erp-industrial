import React from "react";
import { integerFormat } from "@erp/shared/format/quantity";
import { stageLabel } from "@erp/shared/navigation/routes";
import { overReported, overReportedNote } from "../domain/excess";
import type { Execution, StepProgress } from "../domain/execution";
import { StepParametersView } from "./StepParametersView";

/**
 * O custo, o preço e as comissões da OS que a concessão libera: valores da OS, num bloco à parte, e não parâmetros da etapa
 * (dia na fábrica, A2-21).
 */
function OrderValues({ fields = [] }: Readonly<{ fields?: NonNullable<StepProgress["fields"]> }>) {
  if (!fields.length) return null;
  return (
    <section className="order-values" aria-label="Valores da OS">
      <span className="order-label">Valores da OS</span>
      <dl className="work-totals">
        {fields.map((field) => (
          <div key={field.label}>
            <dt>{field.label}</dt>
            <dd>{field.value}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

type Props = {
  work: Execution;
  step: StepProgress;
  /** Aberta pelo cartão de Concluído: a etapa é a última da peça. */
  finished: boolean;
  perKit: number;
  /** O cartão anda em unidades do produto (o roteiro do produto), não em peças. */
  product: boolean;
};

/** O nome da etapa, o saldo dela, os parâmetros da ficha e os valores da OS. */
export function StepTotals({ work, step, finished, perKit, product }: Readonly<Props>) {
  return (
    <>
      {finished && <span className="order-label">Última etapa</span>}
      <h2>{stageLabel(step.name, product)}</h2>
      <dl className="work-totals">
        <div>
          <dt>Disponíveis para esta etapa</dt>
          <dd className={overReported(step) ? "is-short" : undefined}>
            {integerFormat.format(BigInt(step.available))}
            {overReported(step) && <small>{overReportedNote}</small>}
          </dd>
        </div>
        {(step.excess ?? "0") !== "0" && (
          <div>
            <dt>Excedente nesta etapa</dt>
            <dd>{integerFormat.format(BigInt(step.excess ?? "0"))}</dd>
          </div>
        )}
        <StepParametersView
          parameters={step.parameters ?? []}
          materials={work.materials}
          planned={step.planned}
          cardQuantity={Number(finished ? step.completed : step.available)}
          perKit={perKit}
          product={product}
        />
        <div>
          <dt>Apontadas nesta etapa</dt>
          <dd>{integerFormat.format(BigInt(step.completed))}</dd>
        </div>
      </dl>
      <OrderValues fields={step.fields} />
    </>
  );
}
