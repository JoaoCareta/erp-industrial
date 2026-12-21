import React, { useState } from "react";
import { PageNav, withCursor } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { formatDateTime } from "@erp/shared/format/dates";
import { useApi, usePlantSession, useTimeZone } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { movePart, stockPaths, type PartDetail, type PartEntry } from "../api";
import { negativePartsWarning } from "@erp/shared/domain/partBalance";
import { relationLabels } from "../domain/categories";
import { STOCK_READ_ERROR } from "../domain/movements";
import { canMovePart, canReverse, moveTitle } from "../domain/partMovements";
import { offeredText } from "../domain/partStages";
import { PartMovementForm } from "./PartMovementForm";

function ReverseForm({ partId, entry, done }: Readonly<{ partId: string; entry: PartEntry; done: () => void }>) {
  const api = useApi();
  return (
    <EntryForm
      command={"stock.parts.reverse:" + entry.id}
      label="Confirmar estorno"
      fields={[{ name: "reason", label: "Motivo do estorno", maxLength: 500 }]}
      submit={(key, v) =>
        movePart(api, partId, key, {
          kind: "reversal",
          quantity: entry.quantity,
          reason: String(v.reason),
          origin: entry.id,
          stage: entry.stage ?? null,
        })
      }
      done={done}
    />
  );
}

function Totals({ part }: Readonly<{ part: PartDetail }>) {
  const [title, emptyMessage] = relationLabels.part;
  const warning = negativePartsWarning([part]);
  const offered = offeredText(part.free, part.offered);
  return (
    <>
      {warning && (
        <p className="field-refusal" role="alert">
          {warning}
        </p>
      )}
      <p>
        Produzidas nas OS {part.produced} · Inventário e ajustes {part.adjusted} · Usadas na montagem {part.assembled}
      </p>
      <p>
        Em estoque {part.physical} · Reservadas {part.reserved} · Livres {part.free}
      </p>
      {offered && <p>{offered}</p>}
      {part.stages.map((row) => (
        <p key={row.stage}>
          {row.stage}: Em estoque {row.physical} · Reservadas {row.reserved} · Livres {row.free}
        </p>
      ))}
      <section className="stock-relations" aria-labelledby="stock-part-uses">
        <h3 id="stock-part-uses">{title}</h3>
        {part.usedIn.length ? (
          <ul>
            {part.usedIn.map((use) => (
              <li key={use.productId}>
                {use.productName} ({use.perKit} por unidade)
              </li>
            ))}
          </ul>
        ) : (
          <p>{emptyMessage}</p>
        )}
      </section>
    </>
  );
}

/** Origem do saldo, onde a peça é usada e o histórico paginado; lança e estorna quem lança no estoque ou é administrador. */
export function PartStock({ partId, changed }: Readonly<{ partId: string; changed: () => void }>) {
  const canMove = canMovePart(usePlantSession().plant);
  const timeZone = useTimeZone();
  const [cursors, setCursors] = useState<string[]>([]);
  const read = useRead<PartDetail>(useApi(), withCursor(stockPaths.part(partId), cursors.at(-1)));
  if (!read.value) return <StatusLine>Consultando saldo…</StatusLine>;
  if (read.value === "error") return <ReadError retry={read.reload} message={STOCK_READ_ERROR} />;
  const part = read.value;
  const done = () => {
    setCursors([]);
    read.refresh();
    changed();
  };
  return (
    <div className="stock-detail">
      <h2>{part.name}</h2>
      <Totals part={part} />
      <h3>Histórico</h3>
      <ul>
        {part.history.items.map((entry) => (
          <li key={entry.id}>
            {entry.createdAt && (
              <>
                <time dateTime={entry.createdAt}>{formatDateTime(entry.createdAt, timeZone)}</time> ·{" "}
              </>
            )}
            {entry.actorName && entry.actorName + " · "}
            {moveTitle(entry)} · {entry.stage && entry.stage + " · "}
            {entry.quantity} · {entry.reason}
            {canMove && (
              <EntryArea open={canReverse(entry)}>
                <details>
                  <summary>Estornar movimento</summary>
                  <ReverseForm partId={partId} entry={entry} done={done} />
                </details>
              </EntryArea>
            )}
          </li>
        ))}
      </ul>
      <PageNav cursors={cursors} next={part.history.next} go={setCursors} />
      {canMove && <PartMovementForm partId={partId} part={part} done={done} />}
    </div>
  );
}
