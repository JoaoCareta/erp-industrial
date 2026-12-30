import React from "react";
import { textLimits } from "@erp/shared/domain/textLimits";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { minorUnits, money } from "@erp/shared/format/money";
import { orderNumber } from "@erp/shared/format/order";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { correctInternalEstimate, costPaths, estimateInternalCost, type Valuation } from "../api";

/** [onEstimated]: quem mais lê a estimativa, como a conferência do intermediário, relê depois do registro. */
type Props = { orderId: string; unitCode: string; canEstimate: boolean; revision: number; onEstimated?: () => void };
type Result = ReturnType<typeof useRead<Valuation>>;

/** Correção da estimativa, só do administrador e só com a OS aberta: o motivo vai para a auditoria. */
function EstimateCorrection({ orderId, result }: Readonly<{ orderId: string; result: Result }>) {
  const api = useApi();
  if (!usePermission("admin.open")) return null;
  return (
    <details className="action-disclosure">
      <summary>Corrigir estimativa de custo</summary>
      <EntryForm
        command={"costs.estimate.correction:" + orderId}
        label="Corrigir estimativa"
        fields={[
          { name: "unitCost", label: "Custo correto por unidade (R$)", kind: "money" },
          { name: "source", label: "Origem da correção", maxLength: textLimits.note },
          { name: "reason", label: "Motivo da correção", maxLength: textLimits.note },
        ]}
        submit={(_, v) => correctInternalEstimate(api, orderId, v)}
        done={result.refresh}
      />
    </details>
  );
}

function Closing({ cost, unitCode }: Readonly<{ cost: Valuation; unitCode: string }>) {
  if (cost.finalTotal === null) return null;
  return (
    <>
      <div>
        <dt>Custo total apurado</dt>
        <dd>{money(cost.finalTotal)}</dd>
      </div>
      {cost.finalUnitCost !== null && (
        <div>
          <dt>Custo final por {unitCode}</dt>
          <dd>{money(cost.finalUnitCost)}</dd>
        </div>
      )}
      <div>
        <dt>Diferença no encerramento</dt>
        <dd>{money(cost.adjustment)}</dd>
      </div>
      {minorUnits(cost.lossValue) !== 0n && (
        <div>
          <dt>Custo das perdas</dt>
          <dd>{money(cost.lossValue)}</dd>
        </div>
      )}
    </>
  );
}

function Costed({ cost, unitCode }: Readonly<{ cost: Valuation & { estimatedUnitCost: string }; unitCode: string }>) {
  return (
    <>
      <dl className="order-log">
        <div>
          <dt>Origem da estimativa</dt>
          <dd>{cost.estimateSource}</dd>
        </div>
        <div>
          <dt>Estimativa por {unitCode}</dt>
          <dd>{money(cost.estimatedUnitCost)}</dd>
        </div>
        <div>
          <dt>Valor provisório das entradas</dt>
          <dd>{money(cost.provisionalValue)}</dd>
        </div>
        <Closing cost={cost} unitCode={unitCode} />
        <div>
          <dt>Valor em estoque · {displayQuantity(cost.remainingQuantity, unitCode)}</dt>
          <dd>{money(cost.remainingValue)}</dd>
        </div>
      </dl>
      {cost.consumptions.length > 0 && (
        <details>
          <summary>Custos dos consumos vinculados</summary>
          <DataTable
            label="Custos dos consumos vinculados"
            columns={["OS", "Quantidade", "Valor", "Ajuste"]}
            rows={cost.consumptions.map((c) => ({
              id: c.movementId,
              cells: [
                orderNumber(c.orderNumber),
                displayQuantity(c.quantity, unitCode),
                money(c.value),
                money(c.adjustment),
              ],
            }))}
          />
        </details>
      )}
    </>
  );
}

function CostBody({
  orderId,
  unitCode,
  canEstimate,
  onEstimated,
  result,
}: Readonly<Omit<Props, "revision"> & { result: Result }>) {
  const api = useApi();
  const cost = result.value;
  if (cost === "error")
    return <ReadError retry={result.reload} message="Não foi possível carregar o custeio da produção interna." />;
  if (!cost) return <StatusLine>Consultando custos…</StatusLine>;
  const { estimatedUnitCost } = cost;
  // Os valores tomam o lugar do formulário, e a área mantém a confirmação da estimativa registrada logo abaixo deles.
  return (
    <>
      {estimatedUnitCost === null ? (
        <p>Estimativa aguardando registro.</p>
      ) : (
        <Costed cost={{ ...cost, estimatedUnitCost }} unitCode={unitCode} />
      )}
      {canEstimate && (
        <EntryArea open={estimatedUnitCost === null}>
          <EntryForm
            command={"costs.estimate:" + orderId}
            label="Registrar estimativa"
            fields={[
              {
                name: "unitCost",
                label: "Custo provisório por unidade (R$)",
                kind: "money",
                defaultValue: cost.suggestion?.unitCost.replace(".", ","),
              },
              {
                name: "source",
                label: "Origem da estimativa",
                maxLength: textLimits.note,
                defaultValue: cost.suggestion?.source,
              },
            ]}
            submit={(_, v) => estimateInternalCost(api, orderId, v)}
            done={() => {
              result.refresh();
              onEstimated?.();
            }}
          />
        </EntryArea>
      )}
      {estimatedUnitCost !== null && cost.finalTotal === null && (
        <EstimateCorrection orderId={orderId} result={result} />
      )}
    </>
  );
}

/** A diferença do fechamento alcança os consumos já vinculados e o valor do saldo remanescente. */
export function IntermediateCost({ orderId, unitCode, canEstimate, revision, onEstimated }: Readonly<Props>) {
  const api = useApi();
  const result = useRead<Valuation>(api, costPaths.internalOrder(orderId), revision);
  return (
    <section className="internal-output no-print">
      <h2>Custeio da produção interna</h2>
      <CostBody
        orderId={orderId}
        unitCode={unitCode}
        canEstimate={canEstimate}
        onEstimated={onEstimated}
        result={result}
      />
    </section>
  );
}
