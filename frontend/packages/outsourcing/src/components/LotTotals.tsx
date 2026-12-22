import React from "react";
import { displayInteger } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { outsourcingPaths } from "../api";
import { unitOf, type ContractUnit, type LotSummary } from "../domain/lots";

type Quantities = { unit: ContractUnit; planned: number; delivered: number; pending: number; lost: number };

export function LotQuantities({ unit, planned, delivered, pending, lost }: Readonly<Quantities>) {
  const rows: [string, number][] = [
    ["Planejado", planned],
    ["Entregue", delivered],
    ["Perdas", lost],
    ["A entregar", pending],
  ];
  return rows.map(([label, value]) => (
    <div key={label}>
      <dt>{label}</dt>
      <dd>
        {displayInteger(value)} <small>{unitOf(unit, value)}</small>
      </dd>
    </div>
  ));
}

/** Totais de todos os lotes da fábrica, em qualquer período, somados pelo servidor. */
export function LotTotals({ revision }: Readonly<{ revision: number }>) {
  const { value, reload } = useRead<LotSummary[]>(useApi(), outsourcingPaths.summary, revision);
  if (value === "error") return <ReadError message="Não foi possível carregar o total dos lotes." retry={reload} />;
  if (!value) return <p>Consultando o total dos lotes…</p>;
  return (
    <section>
      <h2>Total de todos os lotes</h2>
      {(["kit", "piece"] as const).map((unit) => {
        const group = value.find((s) => s.contractUnit === unit);
        if (!group) return null;
        return (
          <dl className="lot-numbers" key={unit}>
            <div>
              <dt>Lotes por {unit === "kit" ? "produto" : "peça"}</dt>
              <dd>{displayInteger(group.lots)}</dd>
            </div>
            <LotQuantities unit={unit} {...group} />
          </dl>
        );
      })}
      {value.length === 0 && <p>Nenhuma remessa registrada.</p>}
    </section>
  );
}
