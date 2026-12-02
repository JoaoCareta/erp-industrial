import React, { useRef, useState } from "react";
import { orderNumber } from "../../production";
import { useRead } from "../../shared/reads/useRead";
import { useApi, useAllowed } from "../../shared/session/PlantSession";
import { EntryForm } from "../../shared/ui/EntryForm";
import { ReadError } from "../../shared/ui/ReadError";
import { dispatchLot, outsourcingPaths } from "../api";
import { serviceOf, serviceOptions, totals, unitLabels, type Shipment, type SourceOrder } from "../domain/lots";
import { LotDetail, LotQuantities } from "./LotDetail";
import "../lots.css";

function Overview({ lots }: { lots: Shipment[] }) {
  return (
    <div className="lot-overview">
      <h2>Serviços de terceiros</h2>
      {(["kit", "piece"] as const).map((unit) => {
        const group = lots.filter((s) => s.contractUnit === unit);
        if (!group.length) return null;
        return (
          <dl className="lot-numbers" key={unit}>
            <div>
              <dt>Lotes por {unit === "kit" ? "kit" : "peça"}</dt>
              <dd>{group.length}</dd>
            </div>
            <LotQuantities unit={unitLabels[unit]} {...totals(group)} />
          </dl>
        );
      })}
      {lots.length === 0 && <p>Nenhuma remessa registrada.</p>}
    </div>
  );
}

function matches(s: Shipment, query: string) {
  return [orderNumber(s.number), s.lotNumber, s.piece, s.partner]
    .join(" ")
    .toLocaleLowerCase()
    .includes(query.toLocaleLowerCase());
}

/** Lotes enviados a terceiros, com remessa, retorno, perda e complemento idempotentes. */
export function OutsourcingPage({ lotId }: { lotId?: string }) {
  const api = useApi();
  const canWrite = useAllowed("outsourcing.write.unit", "outsourcing.write");
  const orders = useRead<SourceOrder[]>(api, canWrite ? outsourcingPaths.orders : null);
  const shipments = useRead<Shipment[]>(api, outsourcingPaths.shipments);
  const [query, search] = useState("");
  const [selected, select] = useState(lotId);
  const [confirmation, announce] = useState("");
  const heading = useRef<HTMLHeadingElement>(null);
  /** Depois de um registro, o foco volta ao detalhe, que segue na tela enquanto a lista é relida. */
  const confirmed = (message: string) => {
    announce(message);
    heading.current?.focus();
  };
  if (orders.value === "error" || shipments.value === "error")
    return (
      <ReadError
        retry={() => {
          orders.reload();
          shipments.reload();
        }}
      />
    );
  if (!shipments.value) return <p>Consultando remessas…</p>;
  const lots = shipments.value;
  const rows = lots.filter((s) => matches(s, query));
  const lot = rows.find((s) => s.id === selected) ?? rows[0];
  return (
    <>
      <Overview lots={lots} />
      <section className="lot-section">
        <h2 ref={heading} tabIndex={-1}>
          Detalhe do lote
        </h2>
        {confirmation && <p role="status">{confirmation}</p>}
        <label>
          Pesquisar OS, peça ou terceiro
          <input value={query} onChange={(e) => search(e.target.value)} />
        </label>
        <div className="lot-layout">
          <nav aria-label="Lotes de terceiros">
            {rows.map((s) => (
              <button
                type="button"
                key={s.id}
                aria-pressed={lot?.id === s.id}
                onClick={() => {
                  select(s.id);
                  announce("");
                }}
              >
                <strong>Lote {s.lotNumber}</strong>
                <span>
                  {s.piece} · {s.partner}
                </span>
              </button>
            ))}
          </nav>
          {lot ? (
            <LotDetail key={lot.id} lot={lot} refresh={shipments.refresh} confirmed={confirmed} />
          ) : (
            <p>Nenhum lote encontrado.</p>
          )}
        </div>
      </section>
      {canWrite && (
        <details>
          <summary>Nova remessa</summary>
          <EntryForm
            command="outsourcing.dispatch"
            label="Registrar remessa"
            fields={[
              { name: "piece", label: "OS e serviço", options: serviceOptions(orders.value ?? [], orderNumber) },
              { name: "partner", label: "Terceiro", maxLength: 160 },
              { name: "date", label: "Data de envio", kind: "date" },
              { name: "quantity", label: "Quantidade enviada", kind: "integer", min: "1" },
              { name: "unitPrice", label: "Valor unitário do serviço", kind: "decimal", min: "0" },
            ]}
            submit={async (id, { piece, ...v }) => {
              await dispatchLot(api, id, { ...v, ...serviceOf(String(piece)) });
              select(id);
              search("");
              confirmed("Remessa registrada.");
            }}
            done={shipments.refresh}
          />
        </details>
      )}
    </>
  );
}
