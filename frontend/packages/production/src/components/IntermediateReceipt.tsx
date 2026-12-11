import React from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { pluralOf } from "@erp/shared/domain/plural";
import { displayQuantity, integerFormat } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { productionPaths, receiveIntermediate, type InternalBalance, type ReceiptLine } from "../api";
import type { OutputMaterial } from "../domain/order";
import { ProductionError } from "./common";
import { StatusLine } from "@erp/shared/ui/StatusLine";

/**
 * [costsHidden]: a pessoa não vê o bloco do custeio; sem a estimativa, a conferência avisa antes quem a registra (dia na
 * fábrica, A2-20).
 */
type Props = {
  orderId: string;
  output: OutputMaterial;
  canReceive: boolean;
  costsHidden?: boolean;
  refresh: () => void;
};

const ESTIMATE_MISSING =
  "Falta a estimativa de custo desta OS, e sem ela a conferência é recusada. Quem a registra é Custos, no Custeio da produção interna.";

function Totals({ balance, unit }: Readonly<{ balance: InternalBalance; unit: string }>) {
  const rows: [string, number][] = [
    ["Aprovadas", balance.received],
    ["Perdas", balance.lost],
    ["Restantes a conferir", balance.remaining],
    ["Disponível na fábrica", balance.stock],
  ];
  return (
    <dl className="order-log">
      {rows.map(([label, value]) => (
        <div key={label}>
          <dt>{label}</dt>
          <dd>{displayQuantity(String(value), unit)}</dd>
        </div>
      ))}
    </dl>
  );
}

/** Sem a estimativa, quem confere e não vê o custeio sabe antes quem a registra (dia na fábrica, A2-20). */
function EstimateMissing({ balance, shown }: Readonly<{ balance: InternalBalance; shown: boolean }>) {
  if (!shown || !balance.estimateMissing || balance.remaining <= 0) return null;
  return <p className="order-material-note">{ESTIMATE_MISSING}</p>;
}

/** Uma conferência registrada: "2 C-PL aprovadas · 1 perdida", na unidade do intermediário e no singular com 1. */
const checked = (line: ReceiptLine, unit: string) =>
  displayQuantity(String(line.quantity), unit) +
  " " +
  pluralOf(line.quantity, "aprovada", "aprovadas") +
  " · " +
  integerFormat.format(line.lost) +
  " " +
  pluralOf(line.lost, "perdida", "perdidas");

/** Falha de leitura com nova tentativa, ou a consulta em andamento. */
function Waiting({ failed, retry }: Readonly<{ failed: boolean; retry: () => void }>) {
  if (failed) return <ProductionError retry={retry} />;
  return <StatusLine>Consultando conferências…</StatusLine>;
}

/** Conferência do intermediário produzido: unidades aprovadas e perdas entram juntas, uma vez por chave. */
export function IntermediateReceipt({ orderId, output, canReceive, costsHidden = false, refresh }: Readonly<Props>) {
  const api = useApi();
  const timeZone = useTimeZone();
  const balance = useRead<InternalBalance>(api, productionPaths.finishedReceipts(orderId));
  const lines = useRead<ReceiptLine[]>(api, productionPaths.receiptLines(orderId));
  const reload = () => {
    balance.refresh();
    lines.refresh();
    refresh();
  };
  const ready = balance.value !== "error" && lines.value !== "error" ? { b: balance.value, l: lines.value } : null;
  return (
    <section className="internal-output no-print">
      <h2>Conferência do intermediário</h2>
      <p>
        {output.materialCode} · {output.materialName} ({output.unitCode})
      </p>
      {ready?.b && ready.l ? (
        <>
          <Totals balance={ready.b} unit={output.unitCode} />
          <EstimateMissing balance={ready.b} shown={canReceive && costsHidden} />
          {canReceive && (
            <EntryArea open={ready.b.remaining > 0}>
              <EntryForm
                command={"production.internal:" + orderId}
                label="Confirmar conferência"
                fields={[
                  {
                    name: "quantity",
                    label: "Unidades aprovadas",
                    kind: "integer",
                    min: "0",
                    max: String(ready.b.remaining),
                  },
                  {
                    name: "lost",
                    label: "Unidades com avaria",
                    kind: "integer",
                    min: "0",
                    max: String(ready.b.remaining),
                    defaultValue: "0",
                  },
                ]}
                submit={(key, v) =>
                  receiveIntermediate(api, orderId, key, { quantity: Number(v.quantity), lost: Number(v.lost) })
                }
                done={reload}
              />
            </EntryArea>
          )}
          {ready.l.length > 0 && (
            <details>
              <summary>Conferências registradas</summary>
              <ul>
                {ready.l.map((l) => (
                  <li key={l.id}>
                    <time dateTime={l.receivedAt}>{formatDateTime(l.receivedAt, timeZone)}</time> · {l.actor} ·{" "}
                    {checked(l, output.unitCode)}
                  </li>
                ))}
              </ul>
            </details>
          )}
        </>
      ) : (
        <Waiting failed={!ready} retry={reload} />
      )}
    </section>
  );
}
