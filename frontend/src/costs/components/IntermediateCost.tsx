import React from "react";
import { minorUnits, money } from "../../shared/format/money";
import { displayQuantity } from "../../shared/format/quantity";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { EntryForm } from "../../shared/ui/EntryForm";
import { ReadError } from "../../shared/ui/ReadError";
import { costPaths, estimateInternalCost, type Valuation } from "../api";

type Props = { orderId: string; unitCode: string; canEstimate: boolean; revision: number };

const unitCost = (value: string) => "R$ " + displayQuantity(value, "").trim();

function Closing({ cost, unitCode }: { cost: Valuation; unitCode: string }) {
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
          <dd>{unitCost(cost.finalUnitCost)}</dd>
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

function Costed({ cost, unitCode }: { cost: Valuation & { estimatedUnitCost: string }; unitCode: string }) {
  return (
    <>
      <dl className="order-log">
        <div>
          <dt>Origem da estimativa</dt>
          <dd>{cost.estimateSource}</dd>
        </div>
        <div>
          <dt>Estimativa por {unitCode}</dt>
          <dd>{unitCost(cost.estimatedUnitCost)}</dd>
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
          <ul>
            {cost.consumptions.map((c) => (
              <li key={c.movementId}>
                OS {c.orderId} · Apontamento {c.reportId}
                {" · " +
                  displayQuantity(c.quantity, unitCode) +
                  " · " +
                  money(c.value) +
                  " · Ajuste " +
                  money(c.adjustment)}
              </li>
            ))}
          </ul>
        </details>
      )}
    </>
  );
}

/** A diferença do fechamento alcança os consumos já vinculados e o valor do saldo remanescente. */
export function IntermediateCost({ orderId, unitCode, canEstimate, revision }: Props) {
  const api = useApi();
  const result = useRead<Valuation>(api, costPaths.internalOrder(orderId), revision);
  const cost = result.value;
  return (
    <section className="internal-output no-print">
      <h2>Custeio da produção interna</h2>
      {cost === "error" ? (
        <ReadError retry={result.reload} message="Não foi possível carregar os dados da produção." />
      ) : !cost ? (
        <p role="status">Consultando custos…</p>
      ) : cost.estimatedUnitCost === null ? (
        <>
          <p>Estimativa aguardando registro.</p>
          {canEstimate && (
            <EntryForm
              command={"costs.estimate:" + orderId}
              label="Registrar estimativa"
              fields={[
                { name: "unitCost", label: "Custo provisório por unidade (R$)", kind: "decimal" },
                { name: "source", label: "Origem da estimativa", maxLength: 500 },
              ]}
              submit={(_, v) => estimateInternalCost(api, orderId, v)}
              done={result.refresh}
            />
          )}
        </>
      ) : (
        <Costed cost={{ ...cost, estimatedUnitCost: cost.estimatedUnitCost }} unitCode={unitCode} />
      )}
    </section>
  );
}
