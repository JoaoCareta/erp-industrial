import React from "react";
import { orderNumber } from "@erp/production";
import { counted } from "@erp/shared/domain/plural";
import { textLimits } from "@erp/shared/domain/textLimits";
import { formatDate, isoWeek, todayIn } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { useApi, useAllowed, useTimeZone } from "@erp/shared/session/PlantSession";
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
  type Shipment,
} from "../domain/lots";
import { CloseWithLoss } from "./CloseWithLoss";
import { LotQuantities } from "./LotTotals";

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

/** "Semana 50 de 2026": a semana do envio, como a fábrica fala. */
const weekText = (date: string) => "Semana " + isoWeek(date).replace("/", " de ");

/** Lote enviado a terceiro: entregas, complementos, pagamento e os registros de retorno e reposição. */
export function LotDetail({
  lot,
  heading,
  refresh,
  focus,
}: Readonly<{
  lot: Shipment;
  heading: React.Ref<HTMLHeadingElement>;
  refresh: () => void;
  focus: () => void;
}>) {
  const api = useApi();
  const canWrite = useAllowed("outsourcing.write.unit", "outsourcing.write");
  // O complemento começa em hoje, no calendário da fábrica; o retorno, não (veja o campo).
  const today = todayIn(useTimeZone());
  const remainingLoss = lot.pending - lot.withPartner;
  return (
    <article className="lot-detail">
      <header>
        <div>
          <h2 ref={heading} tabIndex={-1}>
            Lote {lot.lotNumber} · {lot.piece}
          </h2>
          <p>
            {lot.partner} · {orderNumber(lot.number)}
          </p>
          <p>
            Envio em {formatDate(lot.date)} · {weekText(lot.date)}
            {lot.unitPrice != null && (
              <>
                {" "}
                · {money(lot.unitPrice)}/{lot.contractUnit === "kit" ? "produto" : "peça"}
              </>
            )}
          </p>
          {lot.actorName && <p>Enviado por {lot.actorName}</p>}
        </div>
        <strong data-state={lot.state}>{completion(lot)}% concluído</strong>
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
        <details className="action-disclosure" open>
          <summary>
            Registrar retorno ou perda · {lot.withPartner} {unitOf(lot.contractUnit, lot.withPartner)} com o terceiro
          </summary>
          <EntryForm
            command={"outsourcing.return:" + lot.id}
            label="Registrar retorno ou perda"
            fields={[
              // Começa vazia de propósito: ela define o mês do pagamento, e o retorno lançado com atraso cairia no mês errado.
              { name: "date", label: "Data do retorno", kind: "date", min: lot.date },
              { name: "returned", label: "Devolvidas", kind: "integer", min: "0" },
              { name: "lost", label: "Perda confirmada", kind: "integer", min: "0" },
              { name: "note", label: "Observação", maxLength: textLimits.note },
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
        <details className="action-disclosure">
          <summary>Repor perdas do lote {lot.lotNumber}</summary>
          {/* Um amarelo por vez: com peças no terceiro, a próxima ação é o retorno. */}
          <div className={lot.withPartner > 0 ? "lot-later" : undefined}>
            <EntryForm
              command={"outsourcing.supplement:" + lot.id}
              label="Registrar complemento"
              fields={[
                { name: "date", label: "Data do complemento", kind: "date", min: lot.date, defaultValue: today },
                {
                  name: "quantity",
                  label: "Quantidade de reposição",
                  kind: "integer",
                  min: "1",
                  max: String(remainingLoss),
                },
                { name: "note", label: "Motivo do complemento", maxLength: textLimits.note },
              ]}
              check={supplementCheck(lot, remainingLoss)}
              confirmation={"Complemento do lote " + lot.lotNumber + " registrado."}
              submit={async (id, v) => {
                await registerSupplement(api, lot.id, id, v);
                focus();
              }}
              done={refresh}
            />
          </div>
        </details>
      </EntryArea>
      <EntryArea open={canWrite && canCloseWithLoss(lot)}>
        <CloseWithLoss lot={lot} refresh={refresh} focus={focus} />
      </EntryArea>
    </article>
  );
}
