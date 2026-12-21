import React from "react";
import { orderNumber } from "@erp/production";
import { counted } from "@erp/shared/domain/plural";
import { formatDate, isoWeek } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { displayInteger } from "@erp/shared/format/quantity";
import { useApi, useAllowed } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { registerReturn, registerSupplement } from "../api";
import {
  canCloseWithLoss,
  completion,
  lost,
  paymentText,
  returnCheck,
  supplementCheck,
  unitOf,
  type ContractUnit,
  type Shipment,
} from "../domain/lots";
import { CloseWithLoss } from "./CloseWithLoss";

export function LotQuantities({
  unit,
  planned,
  delivered,
  pending,
  lost,
}: {
  unit: ContractUnit;
  planned: number;
  delivered: number;
  pending: number;
  lost: number;
}) {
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

function History({ lot }: Readonly<{ lot: Shipment }>) {
  const unit = (count: number) => unitOf(lot.contractUnit, count);
  return (
    <>
      <h3>Entregas recebidas</h3>
      {lot.deliveries.length ? (
        <ul className="lot-history">
          {lot.deliveries.map((r) => (
            <li key={r.id}>
              <span>
                <time dateTime={r.date}>{formatDate(r.date)}</time> · {r.note}
              </span>
              <strong>
                {r.returned} {unit(r.returned)} · {counted(r.lost, "perda", "perdas")}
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
                  <time dateTime={r.date}>{formatDate(r.date)}</time> · {r.note}
                </span>
                <strong>
                  {r.quantity} {unit(r.quantity)}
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
  focus,
}: Readonly<{
  lot: Shipment;
  refresh: () => void;
  focus: () => void;
}>) {
  const api = useApi();
  const canWrite = useAllowed("outsourcing.write.unit", "outsourcing.write");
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
            Envio em {formatDate(lot.date)}
            {lot.unitPrice != null && (
              <>
                {" "}
                · {money(lot.unitPrice)}/{lot.contractUnit === "kit" ? "produto" : "peça"}
              </>
            )}
          </p>
          <p>Semana ISO do envio · {isoWeek(lot.date)}</p>
        </div>
        <strong>{completion(lot)}% concluído</strong>
      </header>
      <dl className="lot-numbers">
        <LotQuantities
          unit={lot.contractUnit}
          planned={lot.quantity}
          delivered={lot.delivered}
          pending={lot.pending}
          lost={lost(lot)}
        />
      </dl>
      <History lot={lot} />
      {paymentText(lot) !== null && <p className="lot-payment">{paymentText(lot)}</p>}
      <EntryArea open={canWrite && lot.withPartner > 0}>
        <details open>
          <summary>
            Registrar retorno ou perda · {lot.withPartner} {unitOf(lot.contractUnit, lot.withPartner)} com o terceiro
          </summary>
          <EntryForm
            command={"outsourcing.return:" + lot.id}
            label="Registrar retorno ou perda"
            fields={[
              { name: "date", label: "Data do retorno", kind: "date", min: lot.date },
              { name: "returned", label: "Devolvidas", kind: "integer", min: "0" },
              { name: "lost", label: "Perda confirmada", kind: "integer", min: "0" },
              { name: "note", label: "Observação", maxLength: 500 },
            ]}
            check={returnCheck(lot)}
            confirmation={"Retorno do lote " + lot.lotNumber + " registrado."}
            submit={async (id, v) => {
              await registerReturn(api, lot.id, id, v);
              focus();
            }}
            done={refresh}
          />
        </details>
      </EntryArea>
      <EntryArea open={canWrite && remainingLoss > 0}>
        <details>
          <summary>Repor perdas do lote {lot.lotNumber}</summary>
          <EntryForm
            command={"outsourcing.supplement:" + lot.id}
            label="Registrar complemento"
            fields={[
              { name: "date", label: "Data do complemento", kind: "date", min: lot.date },
              {
                name: "quantity",
                label: "Quantidade de reposição",
                kind: "integer",
                min: "1",
                max: String(remainingLoss),
              },
              { name: "note", label: "Motivo do complemento", maxLength: 500 },
            ]}
            check={supplementCheck(lot, remainingLoss)}
            confirmation={"Complemento do lote " + lot.lotNumber + " registrado."}
            submit={async (id, v) => {
              await registerSupplement(api, lot.id, id, v);
              focus();
            }}
            done={refresh}
          />
        </details>
      </EntryArea>
      <EntryArea open={canWrite && canCloseWithLoss(lot)}>
        <CloseWithLoss lot={lot} refresh={refresh} focus={focus} />
      </EntryArea>
    </article>
  );
}
