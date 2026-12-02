import React from "react";
import { orderNumber } from "../../production";
import { isoWeek } from "../../shared/format/dates";
import { money } from "../../shared/format/money";
import { useApi, useAllowed } from "../../shared/session/PlantSession";
import { EntryForm } from "../../shared/ui/EntryForm";
import { registerReturn, registerSupplement } from "../api";
import { completion, paymentText, unitLabels, type Shipment } from "../domain/lots";

export function LotQuantities({
  unit,
  planned,
  delivered,
  pending,
}: {
  unit: string;
  planned: number;
  delivered: number;
  pending: number;
}) {
  const rows: [string, number][] = [
    ["Planejado", planned],
    ["Entregue", delivered],
    ["A entregar", pending],
  ];
  return rows.map(([label, value]) => (
    <div key={label}>
      <dt>{label}</dt>
      <dd>
        {value} <small>{unit}</small>
      </dd>
    </div>
  ));
}

function History({ lot, unit }: { lot: Shipment; unit: string }) {
  return (
    <>
      <h3>Entregas recebidas</h3>
      {lot.deliveries.length ? (
        <ul className="lot-history">
          {lot.deliveries.map((r) => (
            <li key={r.id}>
              <span>
                <time>{r.date}</time> · {r.note}
              </span>
              <strong>
                {r.returned} {unit} · {r.lost} perdas
              </strong>
            </li>
          ))}
        </ul>
      ) : (
        <p>Nenhuma entrega recebida.</p>
      )}
      {lot.supplements.length > 0 && (
        <>
          <h3>Complementos enviados</h3>
          <ul className="lot-history">
            {lot.supplements.map((r) => (
              <li key={r.id}>
                <span>
                  {r.date} · {r.note}
                </span>
                <strong>
                  {r.quantity} {unit}
                </strong>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}

/** Lote enviado a terceiro: entregas, complementos, pagamento e os registros de retorno e reposição. */
export function LotDetail({
  lot,
  refresh,
  confirmed,
}: {
  lot: Shipment;
  refresh: () => void;
  confirmed: (message: string) => void;
}) {
  const api = useApi();
  const canWrite = useAllowed("outsourcing.write.unit", "outsourcing.write");
  const unit = unitLabels[lot.contractUnit];
  const remainingLoss = lot.pending - lot.withPartner;
  return (
    <article className="lot-detail">
      <header>
        <div>
          <p>
            Lote {lot.lotNumber} · {lot.partner} · {orderNumber(lot.number)}
          </p>
          <h3>{lot.piece}</h3>
          <p>
            Envio em {lot.date}
            {lot.unitPrice != null && (
              <>
                {" "}
                · {money(lot.unitPrice)}/{lot.contractUnit === "kit" ? "kit" : "peça"}
              </>
            )}
          </p>
          <p>Semana ISO do envio · {isoWeek(lot.date)}</p>
        </div>
        <strong>{completion(lot)}% concluído</strong>
      </header>
      <dl className="lot-numbers">
        <LotQuantities unit={unit} planned={lot.quantity} delivered={lot.delivered} pending={lot.pending} />
      </dl>
      <History lot={lot} unit={unit} />
      {paymentText(lot) !== null && <p className="lot-payment">{paymentText(lot)}</p>}
      {canWrite && lot.withPartner > 0 && (
        <details>
          <summary>
            Receber lote {lot.lotNumber} · {lot.withPartner} {unit} com o terceiro
          </summary>
          <EntryForm
            command={"outsourcing.return:" + lot.id}
            label="Registrar retorno ou perda"
            fields={[
              { name: "date", label: "Data do retorno", kind: "date" },
              { name: "returned", label: "Devolvidas", kind: "integer", min: "0" },
              { name: "lost", label: "Perda confirmada", kind: "integer", min: "0" },
              { name: "note", label: "Observação", maxLength: 500 },
            ]}
            submit={async (id, v) => {
              await registerReturn(api, lot.id, id, v);
              confirmed("Retorno do lote " + lot.lotNumber + " registrado.");
            }}
            done={refresh}
          />
        </details>
      )}
      {canWrite && remainingLoss > 0 && (
        <details>
          <summary>Repor perdas do lote {lot.lotNumber}</summary>
          <EntryForm
            command={"outsourcing.supplement:" + lot.id}
            label="Registrar complemento"
            fields={[
              { name: "date", label: "Data do complemento", kind: "date" },
              {
                name: "quantity",
                label: "Quantidade de reposição",
                kind: "integer",
                min: "1",
                max: String(remainingLoss),
              },
              { name: "note", label: "Motivo do complemento", maxLength: 500 },
            ]}
            submit={async (id, v) => {
              await registerSupplement(api, lot.id, id, v);
              confirmed("Complemento do lote " + lot.lotNumber + " registrado.");
            }}
            done={refresh}
          />
        </details>
      )}
    </article>
  );
}
