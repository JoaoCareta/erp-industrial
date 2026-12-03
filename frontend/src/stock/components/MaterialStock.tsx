import React from "react";
import { formatDateTime } from "../../shared/format/dates";
import { displayQuantity as display } from "../../shared/format/quantity";
import { useRead } from "../../shared/reads/useRead";
import { useAllowed, useApi, useTimeZone } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { stockPaths } from "../api";
import { relatedItems } from "../domain/categories";
import { movementTitles, STOCK_READ_ERROR, type Balance, type StockMaterial } from "../domain/movements";
import { MaterialLedger } from "./MaterialLedger";
import { StockEntry } from "./StockEntry";
import { RelatedItems, StockSummary } from "./StockSummary";
import { useStockCommand } from "./useStockCommand";

function Releases({ balance }: { balance: Balance }) {
  if (!balance.releases?.length) return null;
  return (
    <section>
      <h2>Reservas liberadas por encerramento</h2>
      <ul>
        {balance.releases.map((r) => (
          <li key={r.orderId}>
            OS {r.orderId} · {display(r.quantity, balance.unitCode)} liberadas
          </li>
        ))}
      </ul>
    </section>
  );
}

export function MaterialStock({ material }: { material: StockMaterial }) {
  const api = useApi();
  const canWrite = useAllowed("stock.write.unit", "stock.write");
  const timeZone = useTimeZone();
  const stock = useRead<Balance>(api, stockPaths.material(material.id));
  const balance = stock.value && stock.value !== "error" ? stock.value : null;
  const { open, pending, busy, notice, source, confirm, send } = useStockCommand(
    material.id,
    material.unitId,
    balance,
    stock,
  );
  if (!stock.value) return <p role="status">Consultando saldo…</p>;
  if (!balance) return <ReadError retry={stock.reload} message={STOCK_READ_ERROR} />;
  const formatDate = (instant: string) => formatDateTime(instant, timeZone);
  const originLabels = new Map(
    balance.movements.map((m) => [m.requestId, movementTitles[m.kind] + " · " + formatDate(m.occurredAt)]),
  );
  return (
    <div className="stock-detail">
      <StockSummary
        item={material}
        category={material.category}
        physical={display(balance.physical, balance.unitCode)}
        reserved={display(balance.reserved, balance.unitCode)}
        available={display(balance.available, balance.unitCode)}
      />
      <RelatedItems category={material.category} items={relatedItems(material)} />
      {notice && <p role="status">{notice}</p>}
      {canWrite && (
        <section key={open?.requestId ?? source?.requestId ?? "entry"} aria-label="Lançamentos de estoque">
          <StockEntry
            pending={open}
            source={source}
            busy={busy}
            canReceive={material.canReceive}
            movementCount={balance.movements.length}
            unitCode={balance.unitCode}
            originLabels={originLabels}
            formatDate={formatDate}
            send={(operation) => void send(operation)}
            cancel={() => confirm(null)}
          />
        </section>
      )}
      <Releases balance={balance} />
      <MaterialLedger
        movements={balance.movements}
        unitCode={balance.unitCode}
        originLabels={originLabels}
        formatDate={formatDate}
        reverse={canWrite ? { disabled: !!pending, choose: confirm } : undefined}
      />
    </div>
  );
}
